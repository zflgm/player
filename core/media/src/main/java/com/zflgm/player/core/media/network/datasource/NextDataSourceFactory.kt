package com.zflgm.player.core.media.network.datasource

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import com.zflgm.player.core.common.Logger
import com.zflgm.player.core.media.network.NetworkUri
import org.koin.core.annotation.Single

/**
 * The player's data source factory: Media3's own [DefaultDataSource] for local and http(s) media,
 * the dedicated SMB random-access window for `smb`, and a disk-cached [NetworkDataSource] for the
 * remaining network schemes (`ftp`/`sftp`/`webdav`).
 *
 * SMB video deliberately bypasses [CacheDataSource]: the sliding window already serves cached
 * blocks from RAM and prefetches ahead on the same SMB handle, while a disk cache in front would
 * write multi-megabyte chunks on every seek and duplicate the buffering work. FTP/SFTP/WebDAV keep
 * the disk cache on repeat views.
 */
@UnstableApi
@Single
class NextDataSourceFactory(
    private val context: Context,
    private val sessions: NetworkSessions,
    private val videoCache: VideoCache,
    private val videoWindows: NetworkVideoWindows,
) : DataSource.Factory {

    private val uncachedNetworkSource = DataSource.Factory { NetworkDataSource(sessions, videoWindows) }

    private val cachedNetworkSource = CacheDataSource.Factory()
        .setCache(videoCache.asCache())
        .setUpstreamDataSourceFactory(uncachedNetworkSource)
        // A failed read must never be mistaken for a valid cache chunk: let the upstream error reach
        // the player's retry policy instead of serving a half-written file.
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        .setCacheKeyFactory(CacheKeyFactory { dataSpec -> canonicalCacheKey(dataSpec.uri) })
        .setEventListener(object : CacheDataSource.EventListener {
            /** Fires on close with how much of this play came from disk instead of the NAS. */
            override fun onCachedBytesRead(cacheSizeBytes: Long, cachedBytesRead: Long) {
                Logger.logInfo(
                    "VideoCache",
                    "cachedBytesRead=$cachedBytesRead of $cacheSizeBytes (total=${
                        videoCache.cachedBytes()
                    })",
                )
            }

            override fun onCacheIgnored(reason: Int) {
                Logger.logInfo("VideoCache", "cacheIgnored reason=$reason")
            }
        })

    override fun createDataSource(): DataSource {
        // Playback is about to buffer from the network; if the phone is nearly full, hand back the
        // cached bytes first so the loader still has room to write segments.
        videoCache.trimIfStorageLow()
        return SchemeDispatchingDataSource(
            default = DefaultDataSource.Factory(context).createDataSource(),
            cachedNetwork = cachedNetworkSource.createDataSource(),
            smbNetwork = uncachedNetworkSource.createDataSource(),
        )
    }

    /** Disconnects the network client held for playback. Call when the player is released. */
    suspend fun release() {
        videoWindows.release()
        sessions.release()
    }

    /**
     * Pre-connects the network client for [uri] so the handshake doesn't sit in front of playback.
     * Cheap to call for an already-warm connection; no-op for non-network uris.
     */
    suspend fun warmup(uri: Uri) {
        if (!NetworkUri.isNetworkUri(uri)) return
        if (NetworkUri.isSmbUri(uri)) {
            // Playback uses the dedicated video window lane, not the browse pool. Warm that exact
            // channel so the SMB negotiate/auth/open-file handshake is off the first-frame path.
            runCatching { videoWindows.prewarm(uri) }
        } else {
            runCatching { sessions.target(uri) }
        }
    }
}

/**
 * The cache key for a playable [uri]. Ad-hoc connections get a fresh `sid` on every launch; dropping
 * it lets cached bytes survive a restart, while `cid`/`fp`, host and path stay in the key so two
 * different shares or machines cannot read each other's chunks.
 */
internal fun canonicalCacheKey(uri: Uri): String {
    if (!NetworkUri.isNetworkUri(uri)) return uri.toString()
    val builder = uri.buildUpon().clearQuery()
    uri.getQueryParameter("cid")?.let { builder.appendQueryParameter("cid", it) }
    uri.getQueryParameter("fp")?.let { builder.appendQueryParameter("fp", it) }
    return builder.build().toString()
}

/**
 * Picks the delegate on the first [open], since the scheme is only known then. Media3 asks the
 * factory for a source before it knows which item it will play.
 */
@UnstableApi
private class SchemeDispatchingDataSource(
    private val default: DataSource,
    private val cachedNetwork: DataSource,
    private val smbNetwork: DataSource,
) : DataSource {

    private var delegate: DataSource? = null

    override fun open(dataSpec: DataSpec): Long {
        val target = when {
            NetworkUri.isSmbUri(dataSpec.uri) -> smbNetwork
            NetworkUri.isNetworkUri(dataSpec.uri) -> cachedNetwork
            else -> default
        }
        delegate = target
        return target.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        checkNotNull(delegate) { "read() before open()" }.read(buffer, offset, length)

    override fun getUri(): Uri? = delegate?.uri

    override fun close() {
        delegate?.close()
        delegate = null
    }

    override fun addTransferListener(transferListener: TransferListener) {
        default.addTransferListener(transferListener)
        cachedNetwork.addTransferListener(transferListener)
        smbNetwork.addTransferListener(transferListener)
    }

    override fun getResponseHeaders(): Map<String, List<String>> =
        delegate?.responseHeaders ?: emptyMap()
}
