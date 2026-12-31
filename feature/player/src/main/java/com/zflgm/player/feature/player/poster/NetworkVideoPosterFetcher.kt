package com.zflgm.player.feature.player.poster

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaDataSource as AndroidMediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource as MediaDataSource
import androidx.media3.datasource.DataSpec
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
import com.zflgm.player.core.media.network.datasource.NextDataSourceFactory
import com.zflgm.player.core.media.network.NetworkVideoPoster
import io.github.anilbeesetti.nextlib.mediainfo.MediaThumbnailRetriever
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toOkioPath

/**
 * Coil fetcher for the still frame of a network video (`smb://`, `ftp://`, `sftp://`, `webdav://`).
 *
 * A network video cannot be handed to the thumbnail decoder directly: the decoders need a local,
 * seekable file. So the poster is produced by reading the first few megabytes of the stream
 * through the player's own [NextDataSourceFactory] into a local prefix file, extracting a frame
 * with the platform retriever (falling back to NextLib's FFmpeg retriever for containers the
 * platform one rejects), and caching the JPEG. The read goes through the same disk cache the
 * player uses, so the bytes fetched for the poster also shorten the wait when the item is opened.
 *
 * Generation runs with a small bounded concurrency and negative results are remembered for a
 * while: a grid fills several posters at a time, while a slow or unreachable share is not
 * hammered once per drag and only a few prefix reads compete with playback at once.
 */
@OptIn(UnstableApi::class)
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
        dataSourceFactory: NextDataSourceFactory,
    ) : Fetcher.Factory<CoilUri> {
        private val generator = NetworkVideoPosterGenerator(context.applicationContext, dataSourceFactory)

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

@OptIn(UnstableApi::class)
internal class NetworkVideoPosterGenerator(
    context: Context,
    private val dataSourceFactory: MediaDataSource.Factory,
) {
    private val directory = File(context.cacheDir, "network_video_posters")
    // A grid can show dozens of cards at once. Generating one poster at a time made a full screen
    // take half a minute; a few parallel prefix reads keep the grid filling while still leaving
    // the SMB link and decoder headroom for playback.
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
        val prefix = File(directory, "$key.prefix")
        prefix.delete()
        try {
            val dataSource = dataSourceFactory.createDataSource()
            try {
                dataSource.open(DataSpec.Builder().setUri(Uri.parse(mediaUri)).build())
                FileOutputStream(prefix).use { output ->
                    val buffer = ByteArray(READ_BUFFER_BYTES)
                    var total = 0L
                    var nextThreshold = 0
                    var lastAttemptBytes = -1L

                    while (total < MAX_PREFIX_BYTES) {
                        currentCoroutineContext().ensureActive()
                        val read = dataSource.read(buffer, 0, buffer.size)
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
                                extractFirstFrame(prefix)?.let { frame ->
                                    return saveFrame(frame, target)
                                }
                            }
                        }
                    }

                    if (total > 0L && total != lastAttemptBytes) {
                        output.flush()
                        extractFirstFrame(prefix)?.let { frame ->
                            return saveFrame(frame, target)
                        }
                    }
                }
            } finally {
                runCatching { dataSource.close() }
            }
            // Some MP4/MOV files keep their moov index at the end of the file, or their first
            // keyframe sits past the 14 MiB prefix. A random-access MediaDataSource lets the
            // platform retriever read only the index/tail it needs instead of downloading the
            // whole video, and still decodes the first sync frame locally.
            extractWithRemoteRetriever(mediaUri)?.let { frame ->
                return saveFrame(frame, target)
            }
            Logger.logInfo(TAG, "No frame could be extracted from $mediaUri")
            return null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Logger.logError(TAG, "Couldn't read poster prefix for $mediaUri: ${error.message}")
            return null
        } finally {
            prefix.delete()
        }
    }

    private fun extractFirstFrame(prefix: File): Bitmap? {
        val path = prefix.absolutePath
        return extractWithFramework(path) ?: extractWithFfmpeg(path)
    }

    private fun extractWithFramework(path: String): Bitmap? = try {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(path)
            retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } finally {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                retriever.close()
            } else {
                retriever.release()
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun extractWithFfmpeg(path: String): Bitmap? = try {
        MediaThumbnailRetriever().use { retriever ->
            retriever.setDataSource(path)
            retriever.getFrameAtTime(0L)
        }
    } catch (_: Exception) {
        null
    }

    private fun extractWithRemoteRetriever(mediaUri: String): Bitmap? {
        val source = RemoteMediaDataSource(Uri.parse(mediaUri), dataSourceFactory)
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(source)
            retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (_: Exception) {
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
     * Random-access bridge from the platform [MediaMetadataRetriever] to the player's own
     * network [MediaDataSource]. The retriever can seek to a trailing MP4 moov atom or a
     * distant keyframe without downloading the whole file; reopening a stream at an arbitrary
     * offset is supported by every network client.
     */
    private class RemoteMediaDataSource(
        private val uri: Uri,
        private val factory: MediaDataSource.Factory,
    ) : AndroidMediaDataSource() {
        private var source: MediaDataSource? = null
        private var sourcePosition = -1L
        private var totalSize = -1L

        @Synchronized
        override fun getSize(): Long {
            if (totalSize >= 0L) return totalSize
            val probe = factory.createDataSource()
            return try {
                val size = probe.open(DataSpec.Builder().setUri(uri).build())
                totalSize = size
                size
            } finally {
                runCatching { probe.close() }
            }
        }

        @Synchronized
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            if (totalSize >= 0L && position >= totalSize) return -1
            try {
                if (source == null || sourcePosition != position) {
                    closeSource()
                    val opened = factory.createDataSource()
                    opened.open(
                        DataSpec.Builder()
                            .setUri(uri)
                            .setPosition(position)
                            .build(),
                    )
                    source = opened
                    sourcePosition = position
                }
                val wanted = if (totalSize >= 0L) {
                    minOf(size.toLong(), (totalSize - position).coerceAtLeast(0L)).toInt()
                } else {
                    size
                }
                if (wanted <= 0) return -1
                var total = 0
                while (total < wanted) {
                    val read = source?.read(buffer, offset + total, wanted - total) ?: -1
                    if (read <= 0) break
                    total += read
                }
                return if (total == 0) -1 else total
            } catch (error: Exception) {
                closeSource()
                throw IOException("Remote read failed at $position", error)
            }
        }

        @Synchronized
        override fun close() {
            closeSource()
        }

        private fun closeSource() {
            runCatching { source?.close() }
            source = null
            sourcePosition = -1L
        }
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

    private companion object {
        const val TAG = "NetworkPoster"
        const val MAX_CONCURRENT_GENERATIONS = 3
        const val JPEG_QUALITY = 85
        const val READ_BUFFER_BYTES = 256 * 1024
        const val MAX_POSTER_SIDE_PX = 1280
        const val MAX_PREFIX_BYTES = 14L * 1024 * 1024

        /**
         * Try a frame as soon as enough of the stream has arrived for the header and first
         * keyframe (MP4 faststart / MKV), then again after larger slices for files whose index or
         * first cluster sits further in. Reading stops as soon as a frame is found.
         */
        val PREFIX_THRESHOLDS_BYTES = longArrayOf(
            2L * 1024 * 1024,
            6L * 1024 * 1024,
            14L * 1024 * 1024,
        )

        /** A failed extraction is retried after this long, so a share that came back is not lost. */
        const val FAILURE_RETRY_DELAY_MS = 60_000L
    }
}
