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
 * and a disk-cached [NetworkDataSource] for the `smb`/`ftp`/`sftp`/`webdav` schemes it doesn't handle.
 *
 * Only network sources are cached: local files are already on the phone, and caching an http stream
 * here would duplicate the player's own downloading. A slow NAS share benefits from the disk cache
 * on repeat views and seeking, while a fresh stream still comes straight from the server.
 */
@UnstableApi
@Single
class NextDataSourceFactory(
    private val context: Context,
    private val sessions: NetworkSessions,
    private val videoCache: VideoCache,
) : DataSource.Factory {

    private val cachedNetworkSource = CacheDataSource.Factory()
        .setCache(videoCache.asCache())
        .setUpstreamDataSourceFactory(DataSource.Factory { NetworkDataSource(sessions) })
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
            network = cachedNetworkSource.createDataSource(),
        )
    }

    /** Disconnects the network client held for playback. Call when the player is released. */
    suspend fun release() = sessions.release()

    /**
     * Pre-connects the network client for [uri] so the handshake doesn't sit in front of playback.
     * Cheap to call for an already-warm connection; no-op for non-network uris.
     */
    suspend fun warmup(uri: Uri) {
        if (NetworkUri.isNetworkUri(uri)) runCatching { sessions.target(uri) }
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
    private val network: DataSource,
) : DataSource {

    private var delegate: DataSource? = null

    override fun open(dataSpec: DataSpec): Long {
        val target = if (NetworkUri.isNetworkUri(dataSpec.uri)) network else default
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
        network.addTransferListener(transferListener)
    }

    override fun getResponseHeaders(): Map<String, List<String>> =
        delegate?.responseHeaders ?: emptyMap()
}
