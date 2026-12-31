package com.zflgm.player.core.media.network.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import com.zflgm.player.core.media.network.datasource.NetworkOperationPriority
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import com.zflgm.player.core.media.network.networkImageMimeType
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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
) {
    private val slots = Semaphore(MAX_CONCURRENT_FETCHES)
    private val keyLocks = ConcurrentHashMap<String, Mutex>()
    private val trimLock = Any()

    init {
        runCatching { directory.mkdirs() }
    }

    /**
     * Returns a local file for [uri] at one of the fixed resolution buckets. The first caller for a
     * missing key downloads and compresses the image while duplicate callers wait for the same key.
     */
    suspend fun cachedOrFetch(uri: Uri, edgePx: Int): File {
        val baseName = cacheKey(uri, edgePx)
        findExisting(baseName)?.let { return it }

        val lock = keyLocks.computeIfAbsent(baseName) { Mutex() }
        return lock.withLock {
            findExisting(baseName)?.let { return@withLock it }
            slots.withPermit {
                currentCoroutineContext().ensureActive()
                findExisting(baseName)?.let { return@withPermit it }
                downloadAndEncode(uri, edgePx, baseName)
            }
        }
    }

    /**
     * Drops every cached resolution of [uri], typically after the remote file was deleted so a
     * later request cannot paint the old picture from local disk.
     */
    fun invalidate(uri: Uri) {
        RESOLUTION_BUCKETS.forEach { edgePx ->
            val baseName = cacheKey(uri, edgePx)
            File(directory, "$baseName.jpg").delete()
            File(directory, "$baseName.orig").delete()
        }
    }

    private fun findExisting(baseName: String): File? {
        val jpeg = File(directory, "$baseName.jpg")
        if (jpeg.isFile && jpeg.length() > 0L) return jpeg
        val original = File(directory, "$baseName.orig")
        if (original.isFile && original.length() > 0L) return original
        return null
    }

    private suspend fun downloadAndEncode(uri: Uri, edgePx: Int, baseName: String): File {
        val target = sessions.target(uri, NetworkOperationPriority.BACKGROUND)
        sessions.retain(target.client)
        var released = false
        try {
            val stream = withTimeoutOrNull(OPEN_TIMEOUT_MS) {
                sessions.withOperation(target.hostKey, NetworkOperationPriority.BACKGROUND) {
                    withContext(Dispatchers.IO) {
                        target.client.openStream(target.filePath)
                    }
                }
            } ?: throw IOException("Timed out opening $uri")

            val download = File.createTempFile("${baseName}_", ".download", directory)
            try {
                stream.use { input ->
                    withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) {
                        withContext(Dispatchers.IO) {
                            FileOutputStream(download).use { output ->
                                input.copyTo(output, COPY_BUFFER_BYTES)
                            }
                        }
                    } ?: throw IOException("Timed out reading $uri")
                }

                val jpeg = File(directory, "$baseName.jpg")
                if (runCatching { decodeToJpeg(download, jpeg, edgePx) }.getOrDefault(false)) {
                    trimCache()
                    return jpeg
                }

                // Unsupported or animated format: keep original bytes for Coil's platform decoder.
                val original = File(directory, "$baseName.orig")
                moveIntoPlace(download, original)
                trimCache()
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
        if (destination.exists()) destination.delete()
        if (source.renameTo(destination)) return
        source.copyTo(destination, overwrite = true)
        source.delete()
    }

    private fun trimCache() {
        synchronized(trimLock) {
            val files = directory.listFiles()
                ?.filter { it.isFile && (it.name.endsWith(".jpg") || it.name.endsWith(".orig")) }
                ?.sortedBy { it.lastModified() }
                ?: return
            var total = files.sumOf { it.length() }
            if (total <= MAX_CACHE_BYTES) return
            for (file in files) {
                if (total <= MAX_CACHE_BYTES) break
                val size = file.length()
                if (file.delete()) total -= size
            }
        }
    }

    private fun cacheKey(uri: Uri, edgePx: Int): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$uri|$edgePx".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val MAX_CONCURRENT_FETCHES = 3
        const val OPEN_TIMEOUT_MS = 20_000L
        const val DOWNLOAD_TIMEOUT_MS = 60_000L
        const val JPEG_QUALITY = 85
        const val MAX_CACHE_BYTES = 512L * 1024 * 1024
        const val COPY_BUFFER_BYTES = 64 * 1024

        /** Must match the buckets returned by [NetworkImageFetcher.Factory.resolutionBucket]. */
        private val RESOLUTION_BUCKETS = intArrayOf(512, 1024, 2048)

        fun mimeTypeFor(file: File, uri: Uri): String =
            if (file.extension.equals("jpg", ignoreCase = true)) {
                "image/jpeg"
            } else {
                networkImageMimeType(uri.lastPathSegment.orEmpty())
            }
    }
}
