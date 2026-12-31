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
import coil3.toAndroidUri
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.datasource.NetworkOperationPriority
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import com.zflgm.player.core.media.network.isNetworkImageFile
import com.zflgm.player.core.media.network.networkImageMimeType
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
 * Coil fetcher for images opened through the player's own network stack (`smb://`, `ftp://`,
 * `sftp://`, `webdav://`, `webdavs://`).
 *
 * Reading goes through [NetworkSessions] instead of a separate client so image browsing shares the
 * pooled connection, hops into the per-host concurrency budget as [NetworkOperationPriority.BACKGROUND]
 * (and therefore yields while a video is playing), and never opens a second set of credentials.
 * The stream is handed to Coil without buffering the whole image in memory: Coil decodes at the
 * requested size and manages its own memory/disk caches. The client is retained while the stream is
 * alive and unpinned when Coil closes the source, including on cancellation.
 */
class NetworkImageFetcher internal constructor(
    private val request: Uri,
    private val sessions: NetworkSessions,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        if (!isNetworkImageUri(request)) return null

        val target = sessions.target(request, NetworkOperationPriority.BACKGROUND)
        val release = ReleaseOnce { sessions.unpin(target.client) }
        sessions.retain(target.client)
        try {
            val stream = withTimeoutOrNull(OPEN_TIMEOUT_MS) {
                sessions.withOperation(target.hostKey, NetworkOperationPriority.BACKGROUND) {
                    withContext(Dispatchers.IO) {
                        target.client.openStream(target.filePath)
                    }
                }
            } ?: throw IOException("Timed out opening $request")

            val buffered = UnpinningSource(stream.source(), release).buffer()
            return try {
                SourceFetchResult(
                    source = ImageSource(
                        source = buffered,
                        fileSystem = FileSystem.SYSTEM,
                    ),
                    mimeType = networkImageMimeType(request.lastPathSegment.orEmpty()),
                    dataSource = DataSource.NETWORK,
                )
            } catch (error: Throwable) {
                runCatching { buffered.close() }
                throw error
            }
        } catch (error: Throwable) {
            release.once()
            throw error
        }
    }

    class Factory(
        private val sessions: NetworkSessions,
    ) : Fetcher.Factory<CoilUri> {
        override fun create(data: CoilUri, options: Options, imageLoader: ImageLoader): Fetcher? {
            // Coil 3 maps Android Uris to its own coil3.Uri before fetchers run, so this factory
            // must accept coil3.Uri; registering Factory<android.net.Uri> silently matches nothing.
            val uri = data.toAndroidUri()
            return if (isNetworkImageUri(uri)) NetworkImageFetcher(uri, sessions) else null
        }
    }

    private companion object {
        /** Bounded so a stalled share surfaces as a load error instead of a stuck grid cell. */
        const val OPEN_TIMEOUT_MS = 20_000L
    }
}

/**
 * Forwards to the stream source and releases the pinned pool entry exactly once when Coil closes
 * the image source. Coil closes the source after decoding, on a decode error, and on cancellation.
 */
private class UnpinningSource(
    private val delegate: Source,
    private val release: ReleaseOnce,
) : Source {

    override fun read(sink: Buffer, byteCount: Long): Long = delegate.read(sink, byteCount)

    override fun timeout(): Timeout = delegate.timeout()

    override fun close() {
        try {
            delegate.close()
        } finally {
            release.once()
        }
    }
}

private class ReleaseOnce(private val action: () -> Unit) {
    private val released = AtomicBoolean(false)

    fun once() {
        if (released.compareAndSet(false, true)) action()
    }
}
