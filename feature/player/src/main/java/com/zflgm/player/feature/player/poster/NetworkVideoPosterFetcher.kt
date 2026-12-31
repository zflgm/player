package com.zflgm.player.feature.player.poster

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaDataSource as AndroidMediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import coil3.ImageLoader
import coil3.Uri as CoilUri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.toAndroidUri
import com.zflgm.player.core.common.Logger
import com.zflgm.player.core.media.network.NetworkVideoPoster
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.datasource.NetworkOperationPriority
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import io.github.anilbeesetti.nextlib.mediainfo.MediaThumbnailRetriever
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.FileSystem
import okio.Path.Companion.toOkioPath

/**
 * Coil fetcher for the still frame of a network video (`smb://`, `ftp://`, `sftp://`, `webdav://`).
 *
 * A network video cannot be handed to the thumbnail decoder directly: the decoders need a local,
 * seekable file. The poster is generated on demand and cached as a local JPEG:
 *
 * 1. Fast path: a random-access [AndroidMediaDataSource] lets the platform retriever read the
 *    container index and first keyframe over the network in small buffered windows, without
 *    downloading the file. A direct, non-prefetching stream is used for each window so a poster
 *    never pulls the multi-megabyte read-ahead the player's prefetch stream allocates.
 * 2. Fallback: only when the platform retriever cannot decode the codec/container, a small prefix
 *    (a few megabytes, stopping as soon as a frame decodes) is fetched and decoded locally with
 *    NextLib's FFmpeg retriever.
 *
 * The generated JPEGs live in a dedicated directory, independent of the playback video cache, so
 * browsing a large playlist never fills the video cache or evicts playback buffers.
 */
class NetworkVideoPosterFetcher internal constructor(
    private val request: Uri,
    private val generator: NetworkVideoPosterGenerator,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        val mediaUri = NetworkVideoPoster.mediaUriOf(request) ?: return null
        val poster = generator.posterFor(mediaUri) ?: return null
        return SourceFetchResult(
            source = ImageSource(poster.toOkioPath(), FileSystem.SYSTEM),
            mimeType = MIME_JPEG,
            dataSource = DataSource.DISK,
        )
    }

    class Factory(
        context: Context,
        networkSessions: NetworkSessions,
    ) : Fetcher.Factory<CoilUri> {
        private val generator = NetworkVideoPosterGenerator(context.applicationContext, networkSessions)

        override fun create(data: CoilUri, options: Options, imageLoader: ImageLoader): Fetcher? {
            // Coil 3 maps Android Uris to coil3.Uri before fetchers run; accept that type.
            val uri = data.toAndroidUri()
            if (!NetworkVideoPoster.isPosterUri(uri)) return null
            return NetworkVideoPosterFetcher(uri, generator)
        }
    }

    private companion object {
        const val MIME_JPEG = "image/jpeg"
    }
}

internal class NetworkVideoPosterGenerator(
    context: Context,
    private val sessions: NetworkSessions? = null,
) {
    // A versioned directory keeps posters from the old prefix-heavy pipeline (which downloaded
    // up to 14 MiB per poster through the playback cache) from being reused.
    private val directory = File(context.cacheDir, "network_video_posters_v3")
    // Generation is latency-bound on a LAN (a handful of small range reads), so a few parallel
    // requests keep a 5-column grid filling almost immediately without saturating SMB.
    private val generationSlots = Semaphore(MAX_CONCURRENT_GENERATIONS)
    private val failedAt = ConcurrentHashMap<String, Long>()

    suspend fun posterFor(mediaUri: String): File? {
        val key = cacheKeyFor(mediaUri)
        val target = File(directory, "$key.jpg")
        if (target.isFile && target.length() > 0L) return target
        if (isRecentlyFailed(mediaUri)) return null

        return generationSlots.withPermit {
            if (target.isFile && target.length() > 0L) return@withPermit target
            if (isRecentlyFailed(mediaUri)) return@withPermit null

            val poster = withContext(Dispatchers.IO) { generate(mediaUri, key, target) }
            if (poster == null) {
                failedAt[mediaUri] = SystemClock.elapsedRealtime()
            } else {
                failedAt.remove(mediaUri)
            }
            poster
        }
    }

    private fun isRecentlyFailed(mediaUri: String): Boolean {
        val failed = failedAt[mediaUri] ?: return false
        return SystemClock.elapsedRealtime() - failed < FAILURE_RETRY_DELAY_MS
    }

    private fun cacheKeyFor(mediaUri: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(mediaUri.toByteArray())
            .take(12)
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private suspend fun generate(mediaUri: String, key: String, target: File): File? {
        if (!directory.exists() && !directory.mkdirs()) return null
        val failures = mutableListOf<String>()

        // Fast path: random-access platform retriever over the network. On a typical MP4/MOV this
        // reads only the moov box and the first keyframe (a few hundred KiB) instead of a prefix.
        extractWithRemoteRetriever(Uri.parse(mediaUri), failures)?.let { frame ->
            saveFrame(frame, target)?.let { return it }
        }

        // Fallback for codecs the platform extractor cannot decode (e.g. MPEG-4 Part 2 / mp4v):
        // pull a small local prefix via a direct stream and decode with NextLib's FFmpeg retriever.
        val uri = Uri.parse(mediaUri)
        val extension = containerExtensionOf(uri)
        val prefix = File(directory, "$key.$extension")
        prefix.delete()
        try {
            readPrefixAndExtract(uri, prefix, failures)?.let { frame ->
                saveFrame(frame, target)?.let { return it }
            }

            // Some MP4/MOV files keep their moov index at the end and use a codec the platform
            // retriever cannot decode (e.g. mp4v). The prefix alone has no index, so assemble a
            // sparse local file with the real length: the prefix at offset 0 plus the tail box.
            // FFmpeg then reads the moov from its true offset and decodes the first keyframe from
            // the prefix without downloading the whole video.
            if (extension in SPARSE_CONTAINER_EXTENSIONS) {
                val totalSize = runCatching { sizeOf(uri) }.getOrDefault(-1L)
                val prefixBytes = prefix.length()
                if (totalSize > prefixBytes && prefixBytes > 0L && totalSize <= MAX_SPARSE_FILE_BYTES) {
                    val sparse = File(directory, "$key-sparse.$extension")
                    sparse.delete()
                    try {
                        val tailStart = maxOf(0L, totalSize - TAIL_READ_BYTES)
                        if (assembleSparseFile(uri, prefix, sparse, totalSize, tailStart)) {
                            extractWithFramework(sparse.absolutePath, failures)
                                ?.let { frame -> saveFrame(frame, target)?.let { return it } }
                            extractWithFfmpeg(sparse.absolutePath, failures)
                                ?.let { frame -> saveFrame(frame, target)?.let { return it } }
                        } else {
                            failures += "sparse: tail assembly incomplete"
                        }
                    } finally {
                        sparse.delete()
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            failures += "prefix ${error.javaClass.simpleName}: ${error.message}"
        } finally {
            prefix.delete()
        }

        val reason = failures.distinct().joinToString("; ")
        Logger.logInfo(TAG, "No frame could be extracted from $mediaUri ($reason)")
        return null
    }

    /**
     * Writes [prefix] at offset 0 and the file's tail (from [tailStart] to EOF) at its true offset
     * into a file of the real length. Gaps stay sparse holes; no full download is involved.
     */
    private suspend fun assembleSparseFile(
        uri: Uri,
        prefix: File,
        destination: File,
        totalSize: Long,
        tailStart: Long,
    ): Boolean {
        return RandomAccessFile(destination, "rw").use { output ->
            output.setLength(totalSize)
            FileInputStream(prefix).use { input ->
                val buffer = ByteArray(READ_BUFFER_BYTES)
                var position = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.seek(position)
                    output.write(buffer, 0, read)
                    position += read
                }
            }
            val remainingTotal = totalSize - tailStart
            if (remainingTotal <= 0L) return@use true
            openStreamAt(uri, tailStart).use { input ->
                val buffer = ByteArray(READ_BUFFER_BYTES)
                var position = tailStart
                var remaining = remainingTotal
                while (remaining > 0L) {
                    currentCoroutineContext().ensureActive()
                    val want = minOf(buffer.size.toLong(), remaining).toInt()
                    val read = input.read(buffer, 0, want)
                    if (read <= 0) break
                    output.seek(position)
                    output.write(buffer, 0, read)
                    position += read
                    remaining -= read
                }
                remaining == 0L
            }
        }
    }

    private fun containerExtensionOf(uri: Uri): String {
        val raw = uri.lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase()
        return raw.takeIf { it in KNOWN_CONTAINER_EXTENSIONS } ?: "mp4"
    }

    /**
     * Reads at most [MAX_PREFIX_BYTES] sequentially from [uri], trying a local decode at each
     * threshold and stopping as soon as a frame is produced. A truncated file smaller than the
     * first threshold is tried at EOF.
     */
    private suspend fun readPrefixAndExtract(
        uri: Uri,
        prefix: File,
        failures: MutableList<String>,
    ): Bitmap? {
        val input = openStreamAt(uri, 0L)
        input.use { stream ->
            FileOutputStream(prefix).use { output ->
                val buffer = ByteArray(READ_BUFFER_BYTES)
                var total = 0L
                var nextThreshold = 0
                var lastAttemptBytes = -1L

                while (total < MAX_PREFIX_BYTES) {
                    currentCoroutineContext().ensureActive()
                    val want = minOf(buffer.size.toLong(), MAX_PREFIX_BYTES - total).toInt()
                    val read = stream.read(buffer, 0, want)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    total += read

                    if (
                        nextThreshold < PREFIX_THRESHOLDS_BYTES.size &&
                        total >= PREFIX_THRESHOLDS_BYTES[nextThreshold]
                    ) {
                        nextThreshold++
                        if (total != lastAttemptBytes) {
                            lastAttemptBytes = total
                            output.flush()
                            extractFirstFrame(prefix, failures)?.let { return it }
                        }
                    }
                }

                if (total > 0L && total != lastAttemptBytes) {
                    output.flush()
                    extractFirstFrame(prefix, failures)?.let { return it }
                }
            }
        }
        return null
    }

    private fun extractFirstFrame(prefix: File, failures: MutableList<String>): Bitmap? {
        val path = prefix.absolutePath
        return extractWithFramework(path, failures) ?: extractWithFfmpeg(path, failures)
    }

    private fun extractWithFramework(path: String, failures: MutableList<String>): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (frame == null) failures += "framework: returned no frame"
            frame
        } catch (error: Exception) {
            failures += "framework ${error.javaClass.simpleName}: ${error.message}"
            null
        } finally {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching { retriever.close() }
            } else {
                runCatching { retriever.release() }
            }
        }
    }

    private fun extractWithFfmpeg(path: String, failures: MutableList<String>): Bitmap? {
        return try {
            MediaThumbnailRetriever().use { retriever ->
                retriever.setDataSource(path)
                val frame = retriever.getFrameAtTime(0L)
                if (frame == null) failures += "ffmpeg: returned no frame"
                frame
            }
        } catch (error: Exception) {
            failures += "ffmpeg ${error.javaClass.simpleName}: ${error.message}"
            null
        }
    }

    private fun extractWithRemoteRetriever(uri: Uri, failures: MutableList<String>): Bitmap? {
        val source = RemoteMediaDataSource(uri)
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(source)
            val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            if (frame == null) failures += "remote: returned no frame"
            frame
        } catch (error: Exception) {
            failures += "remote ${error.javaClass.simpleName}: ${error.message}"
            null
        } finally {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching { retriever.close() }
            } else {
                runCatching { retriever.release() }
            }
            runCatching { source.close() }
        }
    }

    /**
     * Random-access bridge from the platform [MediaMetadataRetriever] to a network (or local) file.
     * The retriever asks for arbitrary offsets (header at 0, a trailing moov atom, a keyframe);
     * reads are satisfied from a [WINDOW_BYTES] buffer filled through a direct, non-prefetching
     * stream, so one poster costs a few window reads instead of a multi-megabyte prefix download.
     */
    private inner class RemoteMediaDataSource(
        private val uri: Uri,
    ) : AndroidMediaDataSource() {
        private val window = ByteArray(WINDOW_BYTES)
        private var windowStart = -1L
        private var windowLength = 0
        private var stream: InputStream? = null
        private var streamPos = -1L
        private var totalSize = -1L
        private var sizeKnown = false

        @Synchronized
        override fun getSize(): Long {
            if (!sizeKnown) {
                totalSize = runCatching { runBlocking { sizeOf(uri) } }.getOrDefault(-1L)
                sizeKnown = true
            }
            return totalSize
        }

        @Synchronized
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            if (position < 0L) return -1
            if (!sizeKnown) getSize()
            if (totalSize >= 0L && position >= totalSize) return -1

            val inWindow = position - windowStart
            if (windowStart < 0L || inWindow < 0L || inWindow >= windowLength) {
                if (!fillWindow(position)) return -1
            }
            val start = (position - windowStart).toInt()
            if (start < 0 || start >= windowLength) return -1
            val toCopy = minOf(size, windowLength - start)
            System.arraycopy(window, start, buffer, offset, toCopy)
            return toCopy
        }

        private fun fillWindow(position: Long): Boolean {
            val start = position
            val maxLength = if (totalSize >= 0L) {
                minOf(WINDOW_BYTES.toLong(), totalSize - start).toInt()
            } else {
                WINDOW_BYTES
            }
            if (maxLength <= 0) return false
            return try {
                var input = stream
                if (input == null || streamPos != start) {
                    closeStream()
                    input = runBlocking { openStreamAt(uri, start) }
                    stream = input
                }
                var filled = 0
                while (filled < maxLength) {
                    val read = input.read(window, filled, maxLength - filled)
                    if (read <= 0) break
                    filled += read
                }
                if (filled <= 0) {
                    closeStream()
                    false
                } else {
                    windowStart = start
                    windowLength = filled
                    streamPos = start + filled
                    true
                }
            } catch (_: Exception) {
                closeStream()
                false
            }
        }

        @Synchronized
        override fun close() {
            closeStream()
        }

        private fun closeStream() {
            runCatching { stream?.close() }
            stream = null
            streamPos = -1L
            windowStart = -1L
            windowLength = 0
        }
    }

    private suspend fun openStreamAt(uri: Uri, offset: Long): InputStream {
        if (NetworkUri.isNetworkUri(uri)) {
            val manager = sessions ?: throw IOException("Network sessions unavailable")
            val target = withTimeoutOrNull(OPEN_TIMEOUT_MS) {
                manager.target(uri, NetworkOperationPriority.BACKGROUND)
            } ?: throw IOException("Timed out connecting for $uri")

            manager.retain(target.client)
            try {
                val stream = withTimeoutOrNull(OPEN_TIMEOUT_MS) {
                    manager.withOperation(target.hostKey, NetworkOperationPriority.BACKGROUND) {
                        withContext(Dispatchers.IO) {
                            target.client.openDirectStream(target.filePath, offset)
                        }
                    }
                } ?: throw IOException("Timed out opening $uri")
                return PinnedInputStream(stream) { manager.unpin(target.client) }
            } catch (error: Throwable) {
                manager.unpin(target.client)
                throw error
            }
        }

        val path = uri.path ?: throw IOException("Unsupported poster uri: $uri")
        val input = FileInputStream(File(path))
        try {
            if (offset > 0L) {
                val channel = input.channel
                channel.position(minOf(offset, channel.size()))
            }
            return input
        } catch (error: Throwable) {
            runCatching { input.close() }
            throw error
        }
    }

    private suspend fun sizeOf(uri: Uri): Long {
        if (!NetworkUri.isNetworkUri(uri)) {
            return uri.path?.let { File(it).length() } ?: -1L
        }
        val manager = sessions ?: return -1L
        return withTimeoutOrNull(SIZE_TIMEOUT_MS) {
            val target = manager.target(uri, NetworkOperationPriority.BACKGROUND)
            manager.withOperation(target.hostKey, NetworkOperationPriority.BACKGROUND) {
                withContext(Dispatchers.IO) { target.client.fileSize(target.filePath) }
            }
        } ?: -1L
    }

    private fun saveFrame(frame: Bitmap, target: File): File? {
        val scaled = downscale(frame)
        val temp = File(target.parentFile, "${target.name}.tmp")
        return try {
            var written = false
            FileOutputStream(temp).use { output ->
                written = scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
            }
            when {
                !written -> {
                    temp.delete()
                    null
                }

                temp.renameTo(target) -> target

                else -> {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                    target
                }
            }
        } catch (_: Exception) {
            temp.delete()
            null
        } finally {
            scaled.recycle()
        }
    }

    private fun downscale(frame: Bitmap): Bitmap {
        val longest = maxOf(frame.width, frame.height)
        if (longest <= MAX_POSTER_SIDE_PX) return frame
        val ratio = MAX_POSTER_SIDE_PX / longest.toFloat()
        val width = (frame.width * ratio).roundToInt().coerceAtLeast(1)
        val height = (frame.height * ratio).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(frame, width, height, true)
        if (scaled !== frame) frame.recycle()
        return scaled
    }

    private class PinnedInputStream(
        private val inner: InputStream,
        private val onClosed: () -> Unit,
    ) : InputStream() {
        private var closed = false

        override fun read(): Int = inner.read()

        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len)

        override fun close() {
            if (closed) return
            closed = true
            try {
                runCatching { inner.close() }
            } finally {
                onClosed()
            }
        }
    }

    private companion object {
        const val TAG = "NetworkPoster"
        const val MAX_CONCURRENT_GENERATIONS = 4
        const val JPEG_QUALITY = 85
        const val READ_BUFFER_BYTES = 128 * 1024
        const val MAX_POSTER_SIDE_PX = 1280
        const val WINDOW_BYTES = 512 * 1024
        const val MAX_PREFIX_BYTES = 8L * 1024 * 1024
        const val TAIL_READ_BYTES = 2L * 1024 * 1024
        const val MAX_SPARSE_FILE_BYTES = 300L * 1024 * 1024
        const val OPEN_TIMEOUT_MS = 15_000L
        const val SIZE_TIMEOUT_MS = 10_000L

        val KNOWN_CONTAINER_EXTENSIONS = setOf(
            "mp4", "mov", "m4v", "3gp", "mkv", "webm", "avi", "ts", "m2ts", "flv", "wmv",
        )

        /** Containers whose index (moov) may sit at the end and can be read from a sparse file. */
        val SPARSE_CONTAINER_EXTENSIONS = setOf("mp4", "mov", "m4v", "3gp")

        /**
         * After the remote retriever fails (usually an unsupported codec), a local decode is tried
         * once the first keyframe is likely present, then again with enough data for files whose
         * index or first cluster sits further in. Reading stops as soon as a frame is found.
         */
        val PREFIX_THRESHOLDS_BYTES = longArrayOf(
            2L * 1024 * 1024,
            8L * 1024 * 1024,
        )

        /** A failed extraction is retried after this long, so a share that came back is not lost. */
        const val FAILURE_RETRY_DELAY_MS = 60_000L
    }
}
