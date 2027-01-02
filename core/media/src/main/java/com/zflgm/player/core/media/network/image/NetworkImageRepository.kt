package com.zflgm.player.core.media.network.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.SystemClock
import com.zflgm.player.core.media.network.datasource.NetworkOperationPriority
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import com.zflgm.player.core.media.network.networkImageMimeType
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Debug-only timing sample emitted by [NetworkImageRepository] for image-load baseline checks. */
data class NetworkImageTiming(
    val stage: String,
    val spec: String,
    val durationMs: Long,
    val bytes: Long,
    /** Extra benchmark context, e.g. the SMB read shape used for a download. */
    val detail: String = "",
)

/**
 * App-managed disk cache for SMB/WebDAV images.
 *
 * The grid does not ask Coil to decode directly from a remote stream: every image is fetched once,
 * downsampled to a small JPEG (or kept as the original bytes if the platform decoder rejects it)
 * and written atomically into [directory]. Later requests — including after the process is killed —
 * are served from local disk, so already seen covers appear immediately and no longer depend on
 * Coil's disk cache write path.
 */
class NetworkImageRepository(
    private val directory: File,
    private val sessions: NetworkSessions,
    private val maxCacheBytes: Long = MAX_CACHE_BYTES,
    private val onTiming: ((NetworkImageTiming) -> Unit)? = null,
    private val trimDebounceMs: Long = TRIM_DEBOUNCE_MS,
    private val trimGraceMs: Long = TRIM_GRACE_MS,
) {
    private val slots = Semaphore(MAX_CONCURRENT_FETCHES)
    private val foregroundSlots = Semaphore(MAX_CONCURRENT_FOREGROUND_FETCHES)
    private val keyLocks = Array(LOCK_STRIPES) { Mutex() }
    private val trimLock = Any()
    private val trimSignal = Channel<Unit>(Channel.CONFLATED)
    private val trimScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fileStateLock = Any()
    private val activeFiles = mutableMapOf<String, Int>()
    private val pendingDeletes = mutableSetOf<String>()

    init {
        runCatching { directory.mkdirs() }
        trimScope.launch {
            for (ignored in trimSignal) {
                delay(trimDebounceMs)
                trimCache()
            }
        }
    }

    /**
     * Returns a local file for [uri] matching [spec]. Thumbnail requests download and compress the
     * image to their bucket; [NetworkImageFetchSpec.Original] requests keep the untouched bytes so
     * Coil can decode the full-screen reader at display resolution without a lossy JPEG pass.
     * Duplicate callers for the same key wait for the first download instead of racing it.
     */
    internal suspend fun cachedOrFetch(
        uri: Uri,
        spec: NetworkImageFetchSpec,
        priority: NetworkOperationPriority = NetworkOperationPriority.BACKGROUND,
    ): File {
        val startedAt = timingNow()
        val effectivePriority = if (
            priority == NetworkOperationPriority.FOREGROUND && !sessions.isPlaybackActive()
        ) {
            NetworkOperationPriority.FOREGROUND
        } else {
            NetworkOperationPriority.BACKGROUND
        }
        val baseName = cacheKey(uri, spec)
        val originalOnly = spec is NetworkImageFetchSpec.Original
        findExisting(baseName, originalOnly)?.let {
            reportTiming("cache_hit", spec, startedAt, it.length())
            return it
        }

        val lock = keyLocks[stripeOf(baseName)]
        return lock.withLock {
            findExisting(baseName, originalOnly)?.let {
                reportTiming("cache_hit", spec, startedAt, it.length())
                return@withLock it
            }
            if (spec is NetworkImageFetchSpec.Thumbnail) {
                thumbnailFromCachedOriginal(uri, spec, baseName)?.let {
                    scheduleTrim()
                    reportTiming("local_thumbnail", spec, startedAt, it.length())
                    return@withLock it
                }
            }
            val requestSlots = if (effectivePriority == NetworkOperationPriority.FOREGROUND) {
                foregroundSlots
            } else {
                slots
            }
            requestSlots.withPermit {
                currentCoroutineContext().ensureActive()
                findExisting(baseName, originalOnly)?.let {
                    reportTiming("cache_hit", spec, startedAt, it.length())
                    return@withPermit it
                }
                val fetched = downloadToCache(uri, spec, baseName, effectivePriority)
                reportTiming("fetch", spec, startedAt, fetched.length())
                fetched
            }
        }
    }

    /**
     * When a full-screen original is already cached, build the requested thumbnail from local
     * bytes instead of downloading the whole file from SMB again.
     */
    private fun thumbnailFromCachedOriginal(
        uri: Uri,
        spec: NetworkImageFetchSpec.Thumbnail,
        baseName: String,
    ): File? {
        val original = findExisting(cacheKey(uri, ORIGINAL_CACHE_TOKEN), originalOnly = true)
            ?: return null
        retainFile(original)
        try {
            val jpeg = File(directory, "$baseName.jpg")
            if (runCatching { decodeToJpeg(original, jpeg, spec.edgePx) }.getOrDefault(false)) {
                return jpeg
            }
            // Same fallback as remote thumbnail decoding: keep original bytes for Coil's decoder.
            val fallback = File(directory, "$baseName.orig")
            val temp = File.createTempFile("${baseName}_", ".thumbcopy", directory)
            try {
                original.copyTo(temp, overwrite = true)
                moveIntoPlace(temp, fallback)
            } finally {
                temp.delete()
            }
            return fallback
        } finally {
            releaseFile(original)
        }
    }

    /**
     * Returns an existing locally cached thumbnail for [uri] without touching the network, or null
     * when no readable bucket file is present. Used only as an instant full-screen placeholder.
     */
    fun cachedThumbnail(uri: Uri): File? {
        for (edgePx in RESOLUTION_BUCKETS.reversed()) {
            val baseName = cacheKey(uri, edgePx)
            val jpeg = File(directory, "$baseName.jpg")
            if (jpeg.isFile && jpeg.length() > 0L && !isPendingDelete(jpeg)) return touch(jpeg)
            val original = File(directory, "$baseName.orig")
            if (original.isFile && original.length() > 0L && !isPendingDelete(original)) return touch(original)
        }
        return null
    }

    /** Best-effort LRU touch for cache hits; trimCache orders files by lastModified. */
    private fun touch(file: File): File {
        runCatching { file.setLastModified(System.currentTimeMillis()) }
        return file
    }

    /**
     * Drops every cached resolution of [uri], typically after the remote file was deleted so a
     * later request cannot paint the old picture from local disk.
     */
    fun invalidate(uri: Uri) {
        val candidates = buildList {
            RESOLUTION_BUCKETS.forEach { edgePx ->
                val baseName = cacheKey(uri, edgePx)
                add(File(directory, "$baseName.jpg"))
                add(File(directory, "$baseName.orig"))
            }
            val originalBaseName = cacheKey(uri, ORIGINAL_CACHE_TOKEN)
            add(File(directory, "$originalBaseName.jpg"))
            add(File(directory, "$originalBaseName.orig"))
        }
        candidates.forEach { file -> deleteOrDefer(file) }
    }

    private fun findExisting(baseName: String, originalOnly: Boolean): File? {
        if (!originalOnly) {
            val jpeg = File(directory, "$baseName.jpg")
            if (jpeg.isFile && jpeg.length() > 0L && !isPendingDelete(jpeg)) return touch(jpeg)
        }
        val original = File(directory, "$baseName.orig")
        if (original.isFile && original.length() > 0L && !isPendingDelete(original)) return touch(original)
        return null
    }

    /**
     * Protects a cache file that Coil is about to open/read from trim and invalidate races. The
     * caller must balance this with [releaseFile] once the source is closed.
     */
    internal fun retainFile(file: File) {
        synchronized(fileStateLock) {
            val path = file.absolutePath
            activeFiles[path] = (activeFiles[path] ?: 0) + 1
        }
    }

    internal fun releaseFile(file: File) {
        val path = file.absolutePath
        val deleteNow = synchronized(fileStateLock) {
            val remaining = (activeFiles[path] ?: 1) - 1
            if (remaining > 0) activeFiles[path] = remaining else activeFiles.remove(path)
            remaining <= 0 && pendingDeletes.remove(path)
        }
        if (deleteNow) runCatching { File(path).delete() }
    }

    private fun isPendingDelete(file: File): Boolean = synchronized(fileStateLock) {
        file.absolutePath in pendingDeletes
    }

    private fun deleteOrDefer(file: File): Boolean {
        val path = file.absolutePath
        synchronized(fileStateLock) {
            if ((activeFiles[path] ?: 0) > 0) {
                pendingDeletes += path
                return false
            }
            pendingDeletes.remove(path)
        }
        return runCatching { file.delete() }.getOrDefault(false)
    }

    private fun clearPendingDelete(file: File) {
        synchronized(fileStateLock) {
            pendingDeletes.remove(file.absolutePath)
        }
    }

    private fun canDelete(file: File): Boolean = synchronized(fileStateLock) {
        val path = file.absolutePath
        (activeFiles[path] ?: 0) == 0 && path !in pendingDeletes
    }

    private suspend fun downloadToCache(
        uri: Uri,
        spec: NetworkImageFetchSpec,
        baseName: String,
        priority: NetworkOperationPriority,
    ): File {
        val downloadStartedAt = timingNow()
        val target = sessions.target(uri, priority)
        sessions.retain(target.client)
        var released = false
        val pipelineDepth = if (sessions.isPlaybackActive()) {
            IMAGE_PIPELINE_READS_DURING_PLAYBACK
        } else {
            IMAGE_PIPELINE_READS
        }
        val streamDetail = "pipeline=${pipelineDepth}x1MiB"
        try {
            val download = File.createTempFile("${baseName}_", ".download", directory)
            try {
                val downloadTimeout = if (spec is NetworkImageFetchSpec.Original) {
                    ORIGINAL_DOWNLOAD_TIMEOUT_MS
                } else {
                    DOWNLOAD_TIMEOUT_MS
                }
                withTimeoutOrNull(OPEN_TIMEOUT_MS + downloadTimeout) {
                    sessions.withOperation(target.hostKey, priority) {
                        withContext(Dispatchers.IO) {
                            val input = withTimeoutOrNull(OPEN_TIMEOUT_MS) {
                                target.client.openPipelinedStream(
                                    path = target.filePath,
                                    pipelineDepth = pipelineDepth,
                                )
                            } ?: throw IOException("Timed out opening $uri")
                            input.use { stream ->
                                withTimeoutOrNull(downloadTimeout) {
                                    FileOutputStream(download).use { output ->
                                        val buffer = ByteArray(COPY_BUFFER_BYTES)
                                        while (true) {
                                            // Stale prefetches are cancelled by the caller; check
                                            // between chunks so closing this stream cancels the
                                            // pipelined SMB reads instead of draining the whole file.
                                            currentCoroutineContext().ensureActive()
                                            val read = stream.read(buffer)
                                            if (read < 0) break
                                            output.write(buffer, 0, read)
                                        }
                                    }
                                } ?: throw IOException("Timed out reading $uri")
                            }
                        }
                    }
                } ?: throw IOException("Timed out downloading $uri")
                reportTiming("download", spec, downloadStartedAt, download.length(), streamDetail)

                if (spec is NetworkImageFetchSpec.Original) {
                    val original = File(directory, "$baseName.orig")
                    moveIntoPlace(download, original)
                    scheduleTrim()
                    return original
                }

                val edgePx = (spec as NetworkImageFetchSpec.Thumbnail).edgePx
                val jpeg = File(directory, "$baseName.jpg")
                val decodeStartedAt = timingNow()
                val decoded = runCatching { decodeToJpeg(download, jpeg, edgePx) }.getOrDefault(false)
                reportTiming("decode", spec, decodeStartedAt, jpeg.length())
                if (decoded) {
                    scheduleTrim()
                    return jpeg
                }

                // Unsupported or animated format: keep original bytes for Coil's platform decoder.
                val original = File(directory, "$baseName.orig")
                moveIntoPlace(download, original)
                scheduleTrim()
                return original
            } finally {
                download.delete()
            }
        } finally {
            if (!released) {
                released = true
                sessions.unpin(target.client)
            }
        }
    }

    private fun decodeToJpeg(source: File, destination: File, edgePx: Int): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) return false

        var sample = 1
        val longest = maxOf(width, height)
        while (longest / (sample * 2) >= edgePx) sample *= 2

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(source.absolutePath, options) ?: return false
        var bitmap = decoded
        bitmap = applyExifRotation(source, bitmap)
        val maxSide = maxOf(bitmap.width, bitmap.height)
        if (maxSide > edgePx) {
            val scale = edgePx.toFloat() / maxSide
            val scaled = Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true,
            )
            if (scaled !== bitmap) bitmap.recycle()
            bitmap = scaled
        }

        val temp = File.createTempFile("${destination.nameWithoutExtension}_", ".jpg.tmp", directory)
        try {
            val ok = FileOutputStream(temp).use { output ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
            }
            bitmap.recycle()
            if (!ok || temp.length() <= 0L) return false
            moveIntoPlace(temp, destination)
            return destination.isFile && destination.length() > 0L
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
            temp.delete()
        }
    }

    private fun applyExifRotation(source: File, bitmap: Bitmap): Bitmap {
        val degrees = runCatching {
            val exif = ExifInterface(source.absolutePath)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        if (degrees == 0f) return bitmap
        val matrix = Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    private fun moveIntoPlace(source: File, destination: File) {
        // renameTo replaces an existing destination atomically on Android/Linux. That keeps a
        // reader that has already opened the old inode working and avoids a missing-path window.
        if (source.renameTo(destination)) {
            clearPendingDelete(destination)
            return
        }
        if (destination.exists()) destination.delete()
        if (source.renameTo(destination)) {
            clearPendingDelete(destination)
            return
        }
        source.copyTo(destination, overwrite = true)
        source.delete()
        clearPendingDelete(destination)
    }

    private fun scheduleTrim() {
        trimSignal.trySend(Unit)
    }

    private fun trimCache() {
        synchronized(trimLock) {
            val files = directory.listFiles()
                ?.filter { it.isFile && (it.name.endsWith(".jpg") || it.name.endsWith(".orig")) }
                ?.sortedBy { it.lastModified() }
                ?: return
            var total = files.sumOf { it.length() }
            if (total <= maxCacheBytes) return
            val cutoff = System.currentTimeMillis() - trimGraceMs
            for (file in files) {
                if (total <= maxCacheBytes) break
                if (!canDelete(file)) continue
                if (file.lastModified() > cutoff) continue
                val size = file.length()
                if (file.delete()) total -= size
            }
        }
    }

    private fun stripeOf(key: String): Int = (key.hashCode() and 0x7fffffff) % LOCK_STRIPES

    private fun timingNow(): Long = if (onTiming != null) SystemClock.elapsedRealtime() else 0L

    private fun reportTiming(
        stage: String,
        spec: NetworkImageFetchSpec,
        startedAt: Long,
        bytes: Long,
        detail: String = "",
    ) {
        val sink = onTiming ?: return
        val specLabel = when (spec) {
            is NetworkImageFetchSpec.Thumbnail -> "thumb${spec.edgePx}"
            NetworkImageFetchSpec.Original -> "original"
        }
        val durationMs = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
        sink(NetworkImageTiming(stage, specLabel, durationMs, bytes, detail))
    }

    private fun cacheKey(uri: Uri, spec: NetworkImageFetchSpec): String = when (spec) {
        is NetworkImageFetchSpec.Thumbnail -> cacheKey(uri, spec.edgePx)
        NetworkImageFetchSpec.Original -> cacheKey(uri, ORIGINAL_CACHE_TOKEN)
    }

    private fun cacheKey(uri: Uri, token: Any): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$uri|$token".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val MAX_CONCURRENT_FETCHES = 3
        const val MAX_CONCURRENT_FOREGROUND_FETCHES = 2
        const val IMAGE_PIPELINE_READS = 4
        const val IMAGE_PIPELINE_READS_DURING_PLAYBACK = 2
        const val OPEN_TIMEOUT_MS = 20_000L
        const val DOWNLOAD_TIMEOUT_MS = 60_000L
        const val ORIGINAL_DOWNLOAD_TIMEOUT_MS = 120_000L
        const val JPEG_QUALITY = 85
        const val MAX_CACHE_BYTES = 512L * 1024 * 1024
        const val COPY_BUFFER_BYTES = 64 * 1024
        const val LOCK_STRIPES = 64
        const val TRIM_DEBOUNCE_MS = 2_000L
        const val TRIM_GRACE_MS = 5_000L

        /** Text token mixed into the cache key for full-quality original downloads. */
        private const val ORIGINAL_CACHE_TOKEN = "original"

        /** Must match the buckets returned by [NetworkImageFetchSpec.forRequestedEdge]. */
        private val RESOLUTION_BUCKETS = intArrayOf(512, 1024, 2048)

        fun mimeTypeFor(file: File, uri: Uri): String =
            if (file.extension.equals("jpg", ignoreCase = true)) {
                "image/jpeg"
            } else {
                networkImageMimeType(uri.lastPathSegment.orEmpty())
            }
    }
}
