package com.zflgm.player.core.media.network.datasource

import android.net.Uri
import com.zflgm.player.core.common.Logger
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Single

/**
 * Keeps a small LRU set of video windows alive across Media3's per-seek DataSource instances.
 *
 * A single "current" slot broke Media3 preloading (the next playlist item opens its own
 * DataSource while the current item is still playing) and external audio tracks. Windows are
 * therefore keyed by URI; the current video, a preloaded neighbour and an external audio track can
 * coexist, while old items are closed as they fall out of the small LRU.
 *
 * Each URI has its own open lock: a slow handshake for a preloaded neighbour must never hold up a
 * seek on the currently playing video. Active Media3 readers pin their window so the LRU cannot
 * close a handle that is still feeding playback.
 */
@Single
class NetworkVideoWindows(
    private val sessions: NetworkSessions,
) {
    private data class Entry(
        val key: String,
        val window: NetworkVideoWindow,
        val channel: NetworkVideoChannel,
    )

    private val entriesLock = Any()
    private val entries = LinkedHashMap<String, Entry>()
    private val keyLocks = ConcurrentHashMap<String, Mutex>()
    private val reaper = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "video-window-reaper").apply { isDaemon = true }
    }

    init {
        reaper.scheduleWithFixedDelay(
            { reapIdleWindows() },
            REAP_INTERVAL_MS,
            REAP_INTERVAL_MS,
            TimeUnit.MILLISECONDS,
        )
    }

    /**
     * Returns the shared window for [uri], creating a dedicated SMB channel when none is alive.
     * Returns `null` for protocols without a random-access reader. On success the returned window
     * carries one live-reader mark owned by the caller (Media3's DataSource), released by calling
     * [NetworkVideoWindow.releaseReader] from `DataSource.close()`.
     */
    suspend fun acquire(uri: Uri): NetworkVideoWindow? {
        val key = videoWindowKey(uri)
        val keyLock = keyLocks.computeIfAbsent(key) { Mutex() }
        return keyLock.withLock {
            val existing = synchronized(entriesLock) { entries[key] }
            if (existing != null && !existing.window.isClosed() && !existing.window.isBroken()) {
                existing.window.retainReader()
                Logger.logInfo("VideoWindow", "reuse key=$key")
                return@withLock existing.window
            }
            if (existing != null) {
                synchronized(entriesLock) { entries.remove(key) }
                Logger.logInfo(
                    "VideoWindow",
                    "discard unhealthy key=$key closed=${existing.window.isClosed()} " +
                        "broken=${existing.window.isBroken()}",
                )
                closeEntry(existing)
            }
            createWindowLocked(uri, key, retainReader = true)
        }
    }

    /**
     * Pre-connects and opens the dedicated video channel for [uri] without retaining a Media3 reader
     * pin, so the SMB handshake + open-file round trip happens before `Player.prepare()` asks for
     * the first byte. The window is reaped normally if the user never plays this item.
     */
    suspend fun prewarm(uri: Uri) {
        val key = videoWindowKey(uri)
        val keyLock = keyLocks.computeIfAbsent(key) { Mutex() }
        keyLock.withLock {
            val existing = synchronized(entriesLock) { entries[key] }
            if (existing != null && !existing.window.isClosed() && !existing.window.isBroken()) {
                existing.window.touchAccess()
                return
            }
            if (existing != null) {
                synchronized(entriesLock) { entries.remove(key) }
                closeEntry(existing)
            }
            runCatching { createWindowLocked(uri, key, retainReader = false) }
                .onFailure {
                    Logger.logInfo("VideoWindow", "prewarm failed key=$key: ${it.message}")
                }
        }
    }

    private suspend fun createWindowLocked(
        uri: Uri,
        key: String,
        retainReader: Boolean,
    ): NetworkVideoWindow? {
        Logger.logInfo("VideoWindow", "create key=$key")
        val channel = sessions.openVideoChannel(uri) ?: return null
        val size = channel.reader.size
        if (size <= 0L) {
            // Unknown size is a channel limitation, not a playback-fatal error: close the probe
            // channel and return null so NetworkDataSource falls back to the stream path.
            closeChannel(channel)
            Logger.logInfo("VideoWindow", "fallback unknown size key=$key")
            return null
        }
        val window = try {
            NetworkVideoWindow(
                key = key,
                reader = channel.reader,
                onClose = { sessions.endPlayback() },
            )
        } catch (t: Throwable) {
            closeChannel(channel)
            throw t
        }
        sessions.beginPlayback()
        if (retainReader) window.retainReader()
        synchronized(entriesLock) { entries[key] = Entry(key, window, channel) }
        evictOverflow(protectKey = key)
        return window
    }

    /** Closes all active video lanes. Called when the player service is released. */
    suspend fun release() {
        val snapshot = synchronized(entriesLock) {
            val copy = entries.values.toList()
            entries.clear()
            copy
        }
        withContext(NonCancellable) {
            snapshot.forEach { closeEntry(it) }
        }
    }

    private suspend fun evictOverflow(protectKey: String?) {
        while (true) {
            val victim = synchronized(entriesLock) {
                if (entries.size <= MAX_WINDOWS) return
                entries.values
                    .filter {
                        it.key != protectKey &&
                            it.window.activeReaderCount() == 0 &&
                            !it.window.isClosed()
                    }
                    .minByOrNull { it.window.lastAccessNanos() }
                    ?.also { entries.remove(it.key) }
            } ?: return
            Logger.logInfo("VideoWindow", "evict idle key=${victim.key}")
            closeEntry(victim)
        }
    }

    private fun reapIdleWindows() {
        val now = System.nanoTime()
        val victims = synchronized(entriesLock) {
            entries.values
                .filter {
                    !it.window.isClosed() &&
                        it.window.activeReaderCount() == 0 &&
                        now - it.window.lastAccessNanos() >= IDLE_TIMEOUT_NS
                }
                .also { list -> list.forEach { entries.remove(it.key) } }
        }
        if (victims.isEmpty()) return
        runBlocking {
            withContext(NonCancellable) {
                victims.forEach { closeEntry(it) }
            }
        }
    }

    private suspend fun closeEntry(entry: Entry) {
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching { entry.window.close() }
            runCatching { entry.channel.client.disconnect() }
        }
    }

    private suspend fun closeChannel(channel: NetworkVideoChannel) {
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching { channel.reader.close() }
            runCatching { channel.client.disconnect() }
        }
    }

    companion object {
        // Current video + Media3 preload of the next item + optional external audio track.
        private const val MAX_WINDOWS = 3
        private const val IDLE_TRIM_MS = 60_000L
        private const val REAP_INTERVAL_MS = 30_000L
        private val IDLE_TIMEOUT_NS: Long = TimeUnit.MILLISECONDS.toNanos(IDLE_TRIM_MS)
    }
}

/**
 * Window identity keeps the ad-hoc `sid` (unlike the disk-cache key): two throwaway sessions with
 * different credentials can point at the same host/path, and they must never share a live SMB
 * handle or its cached bytes.
 */
internal fun videoWindowKey(uri: Uri): String {
    val base = canonicalCacheKey(uri)
    val sid = uri.getQueryParameter("sid") ?: return base
    return "$base#sid=$sid"
}
