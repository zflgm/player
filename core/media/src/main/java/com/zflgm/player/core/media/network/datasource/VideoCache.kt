package com.zflgm.player.core.media.network.datasource

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.zflgm.player.core.common.Logger
import com.zflgm.player.core.media.network.NetworkUri
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.annotation.Single

/**
 * Disk cache for network video streams. Only bytes the player actually reads (plus a small prefetch)
 * land here; the LRU evictor keeps it within [MAX_CACHE_BYTES] so a big library can never fill the
 * phone's storage.
 *
 * Caching is what makes a slow NAS share feel local on repeat views and seeks: a second play or a
 * scrub back over an already watched stretch reads from flash instead of asking the server again.
 */
@Single
class VideoCache(
    context: Context,
) {
    private val cacheDir = File(context.cacheDir, "network_video_cache")
    private val cache: Cache = SimpleCache(
        cacheDir,
        LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES),
        StandaloneDatabaseProvider(context),
    )

    /** Throttles the free-space check, which runs each time a network data source is created. */
    private val lastStorageCheckAt = AtomicLong(0L)

    fun asCache(): Cache = cache

    fun cachedBytes(): Long = cache.getCacheSpace()

    fun maxBytes(): Long = MAX_CACHE_BYTES

    /** Drops every cached video while leaving the cache directory and index usable. */
    fun clear() {
        cache.getKeys().forEach(cache::removeResource)
    }

    /**
     * Drops what is cached for one saved connection. Every URI of a saved connection carries
     * `cid=<id>`, so its chunks can be picked out even when several connections point at the same
     * host and the user only wanted to forget one of them.
     */
    fun removeConnection(connectionId: Long) {
        cache.getKeys()
            .filter { key -> NetworkUri.connectionIdOf(Uri.parse(key)) == connectionId }
            .forEach(cache::removeResource)
    }

    /**
     * A fixed ceiling alone would still let the cache fill a phone that is nearly out of space. When
     * free storage falls below [MIN_FREE_STORAGE_BYTES] the cache is dropped in the background so
     * the player keeps room to buffer. A reading of 0 means "unknown" and is ignored.
     */
    fun trimIfStorageLow() {
        val now = SystemClock.elapsedRealtime()
        val last = lastStorageCheckAt.get()
        if (now - last < STORAGE_CHECK_INTERVAL_MS) return
        if (!lastStorageCheckAt.compareAndSet(last, now)) return
        val freeBytes = cacheDir.usableSpace
        if (!isStorageLow(freeBytes)) return
        Logger.logInfo(
            "VideoCache",
            "Only ${freeBytes / (1024 * 1024)} MB free, dropping cached video",
        )
        CoroutineScope(Dispatchers.IO).launch { runCatching { clear() } }
    }

    fun release() = cache.release()

    internal companion object {
        const val MAX_CACHE_BYTES = 2L * 1024 * 1024 * 1024
        internal const val MIN_FREE_STORAGE_BYTES = 512L * 1024 * 1024
        internal const val STORAGE_CHECK_INTERVAL_MS = 60_000L

        /** True when the device is close enough to full that the cache should give its space back. */
        internal fun isStorageLow(freeBytes: Long): Boolean = freeBytes in 1 until MIN_FREE_STORAGE_BYTES
    }
}
