package com.zflgm.player.core.media.network.image

import android.net.Uri
import coil3.ImageLoader
import coil3.Uri as CoilUri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.size.pxOrElse
import coil3.toAndroidUri
import com.zflgm.player.core.common.image.NetworkImageForegroundKey
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.datasource.NetworkOperationPriority
import com.zflgm.player.core.media.network.isNetworkImageFile
import java.util.concurrent.atomic.AtomicBoolean
import okio.Buffer
import okio.FileSystem
import okio.Source
import okio.Timeout
import okio.buffer
import okio.source

/**
 * Whether [uri] points at a supported image on a saved or ad-hoc network location.
 *
 * The file name is the last path segment, so query parameters such as `cid`/`fp` do not affect
 * classification. Local files and HTTP(S) URLs are left to Coil's built-in fetchers.
 */
fun isNetworkImageUri(uri: Uri): Boolean =
    NetworkUri.isNetworkUri(uri) && isNetworkImageFile(uri.pathSegments.lastOrNull().orEmpty())

/**
 * What the caller is going to draw, and therefore how the remote image should be prepared.
 *
 * Grid tiles, covers and dialog previews only need a small compressed JPEG, so they keep using the
 * 512/1024/2048 buckets. The full-screen reader asks for screen-sized pixels (well above
 * [MAX_THUMBNAIL_REQUEST_EDGE]) and gets the untouched original bytes instead: downscaling a 13 MB
 * photo to a 1024 px JPEG and then stretching it across a 3048 px tablet display is what made the
 * reader look blurry. Keeping the original bytes lets Coil sample and orient the image at the
 * requested display size without a lossy recompression pass.
 */
internal sealed interface NetworkImageFetchSpec {
    data class Thumbnail(val edgePx: Int) : NetworkImageFetchSpec

    data object Original : NetworkImageFetchSpec

    companion object {
        fun forRequestedEdge(requestedEdgePx: Int): NetworkImageFetchSpec = when {
            requestedEdgePx > MAX_THUMBNAIL_REQUEST_EDGE -> Original
            requestedEdgePx <= 0 -> Thumbnail(DEFAULT_THUMBNAIL_EDGE)
            requestedEdgePx <= 640 -> Thumbnail(512)
            requestedEdgePx <= 1280 -> Thumbnail(1024)
            else -> Thumbnail(2048)
        }
    }
}

/** Requests above this edge are reader-sized and keep original quality. */
internal const val MAX_THUMBNAIL_REQUEST_EDGE = 2048

/** Unknown/unbounded requests keep the old conservative thumbnail size. */
private const val DEFAULT_THUMBNAIL_EDGE = 1024

/**
 * Coil fetcher for images opened through the player's own network stack (`smb://`, `ftp://`,
 * `sftp://`, `webdav://`, `webdavs://`).
 *
 * The actual SMB read happens in [NetworkImageRepository], which stores either a small disk-backed
 * JPEG per thumbnail bucket or the original bytes for full-screen viewing. Coil only ever decodes
 * that local file, so repeated entries paint immediately from disk and remote failures never sit
 * inside Coil's fetch queue.
 */
class NetworkImageFetcher internal constructor(
    private val request: Uri,
    private val spec: NetworkImageFetchSpec,
    private val repository: NetworkImageRepository,
    private val foreground: Boolean,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        if (!isNetworkImageUri(request)) return null

        val priority = if (foreground) {
            NetworkOperationPriority.FOREGROUND
        } else {
            NetworkOperationPriority.BACKGROUND
        }
        val file = repository.cachedOrFetch(request, spec, priority)
        repository.retainFile(file)
        val source = try {
            ReleaseOnCloseSource(file.source()) { repository.releaseFile(file) }.buffer()
        } catch (error: Throwable) {
            repository.releaseFile(file)
            throw error
        }
        return try {
            SourceFetchResult(
                source = ImageSource(
                    source = source,
                    fileSystem = FileSystem.SYSTEM,
                ),
                mimeType = NetworkImageRepository.mimeTypeFor(file, request),
                dataSource = DataSource.DISK,
            )
        } catch (error: Throwable) {
            runCatching { source.close() }
            throw error
        }
    }

    class Factory(
        private val repository: NetworkImageRepository,
    ) : Fetcher.Factory<CoilUri> {
        override fun create(data: CoilUri, options: Options, imageLoader: ImageLoader): Fetcher? {
            // Coil 3 maps Android Uris to its own coil3.Uri before fetchers run, so this factory
            // must accept coil3.Uri; registering Factory<android.net.Uri> silently matches nothing.
            val uri = data.toAndroidUri()
            if (!isNetworkImageUri(uri)) return null
            val requested = maxOf(
                options.size.width.pxOrElse { 0 },
                options.size.height.pxOrElse { 0 },
            )
            return NetworkImageFetcher(
                request = uri,
                spec = NetworkImageFetchSpec.forRequestedEdge(requested),
                repository = repository,
                foreground = options.extras.get(NetworkImageForegroundKey) ?: false,
            )
        }
    }
}

/** Keeps a cache file protected from trim/invalidate until Coil closes its source. */
private class ReleaseOnCloseSource(
    private val delegate: Source,
    private val onClose: () -> Unit,
) : Source {
    private val closed = AtomicBoolean(false)

    override fun read(sink: Buffer, byteCount: Long): Long = delegate.read(sink, byteCount)

    override fun timeout(): Timeout = delegate.timeout()

    override fun close() {
        try {
            delegate.close()
        } finally {
            if (closed.compareAndSet(false, true)) onClose()
        }
    }
}
