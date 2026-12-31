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
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.isNetworkImageFile
import okio.FileSystem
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
 * Coil fetcher for images opened through the player's own network stack (`smb://`, `ftp://`,
 * `sftp://`, `webdav://`, `webdavs://`).
 *
 * The actual SMB read and downscale happen in [NetworkImageRepository], which stores a small
 * disk-backed JPEG per resolution bucket. Coil only ever decodes that local file, so repeated
 * entries paint immediately from disk and remote failures never sit inside Coil's fetch queue.
 */
class NetworkImageFetcher internal constructor(
    private val request: Uri,
    private val edgePx: Int,
    private val repository: NetworkImageRepository,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        if (!isNetworkImageUri(request)) return null

        val file = repository.cachedOrFetch(request, edgePx)
        val source = file.source().buffer()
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
            return NetworkImageFetcher(uri, resolutionBucket(options), repository)
        }
    }

    internal companion object {
        fun resolutionBucket(options: Options): Int {
            val requested = maxOf(
                options.size.width.pxOrElse { 0 },
                options.size.height.pxOrElse { 0 },
            )
            val normalized = if (requested <= 0 || requested > MAX_REASONABLE_EDGE) 1024 else requested
            return when {
                normalized <= 640 -> 512
                normalized <= 1280 -> 1024
                else -> 2048
            }
        }

        const val MAX_REASONABLE_EDGE = 4096
    }
}
