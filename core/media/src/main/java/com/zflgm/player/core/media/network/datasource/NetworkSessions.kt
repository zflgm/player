package com.zflgm.player.core.media.network.datasource

import android.net.Uri
import com.zflgm.player.core.common.Logger
import com.zflgm.player.core.media.network.NetworkClient
import com.zflgm.player.core.media.network.NetworkClientFactory
import com.zflgm.player.core.media.network.NetworkConnectionResolver
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.RandomAccessNetworkClient
import com.zflgm.player.core.media.network.RandomAccessReader
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkProtocol
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Single

/** A connected client and the path to read on it. */
class NetworkTarget(
    val client: NetworkClient,
    val filePath: String,
    /** Stable protocol/host/port key used for per-host operation budgets. */
    val hostKey: String,
)

/** Dedicated SMB connection/handle for the active video's sliding window. */
class NetworkVideoChannel(
    val uri: Uri,
    val client: NetworkClient,
    val reader: RandomAccessReader,
)

/**
 * The shared pool of connected [NetworkClient]s — one per connection, reused by both the browse
 * screens and the player.
 *
 * Previously every browse destination kept its own client, so walking five folders deep held five
 * NAS sessions open (and servers start refusing at their session cap), plus a separate one for
 * playback. The pool caps that at [MAX_POOLED_CONNECTIONS]; the least recently used client is
 * disconnected when a new one pushes past the cap. Clients reconnect on demand if a session died.
 *
 * All connection establishment and stream opening goes through [operationBudget]: foreground
 * playback/browsing gets its own slots while background prefetches are capped lower (and lower
 * still during playback), so thumbnails can never starve a video that is playing.
 */
@Single
class NetworkSessions(
    private val resolver: NetworkConnectionResolver,
    private val clientFactory: NetworkClientFactory,
) {
    private val mutex = Mutex()
    private val operationBudget = NetworkOperationBudget()

    /**
     * Clients with an open read stream, by instance. Reads happen on a stream the pool has already
     * handed out, so a playing client sits at the tail of the access order and looks like the ideal
     * eviction candidate. Evicting it closes the SMB tree connect under a running stream, which
     * surfaces to the user as "Source error" a minute later when the buffered part runs out.
     */
    private val pinned = ConcurrentHashMap<NetworkClient, Int>()

    /** Access-ordered LRU keyed by connection identity; eviction disconnects the dropped client. */
    private val clients = object : LinkedHashMap<String, NetworkClient>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, NetworkClient>): Boolean {
            if (size <= MAX_POOLED_CONNECTIONS) return false
            if ((pinned[eldest.value] ?: 0) > 0) {
                // Skipping the eldest leaves the pool one over its cap until the stream ends. A live
                // stream is worth more than the cap: the next insert evicts this client once it is idle.
                return false
            }
            disconnectDetached(eldest.value, reason = "evict")
            return true
        }
    }

    /**
     * Resolves [uri] to a connected client, reusing the pooled one for its connection. Connection
     * establishment runs under the host's operation budget so browsing and playback cannot pile
     * simultaneous handshakes onto one NAS.
     */
    suspend fun target(
        uri: Uri,
        priority: NetworkOperationPriority = NetworkOperationPriority.FOREGROUND,
    ): NetworkTarget {
        val resolved = resolve(uri)
        val hostKey = hostKeyOf(resolved.connection)
        return withOperation(hostKey, priority) {
            val client = mutex.withLock { clientFor(resolved.connection) }
            NetworkTarget(client, resolved.filePath, hostKey)
        }
    }

    /**
     * Runs [block] under the per-host operation budget. Playback and browsing use
     * [NetworkOperationPriority.FOREGROUND]; image prefetching and other speculative work should
     * use [NetworkOperationPriority.BACKGROUND] so it yields while a video is playing.
     */
    suspend fun <T> withOperation(
        hostKey: String,
        priority: NetworkOperationPriority = NetworkOperationPriority.FOREGROUND,
        block: suspend () -> T,
    ): T = operationBudget.withPermit(hostKey, priority, block)

    /**
     * Resolves the pooled client for [connection] and runs [block] within one host operation slot.
     * Use this around a browse/list call or a background image read so it participates in the same
     * per-host budget as playback.
     */
    suspend fun <T> withClient(
        connection: NetworkConnection,
        priority: NetworkOperationPriority = NetworkOperationPriority.FOREGROUND,
        block: suspend (NetworkClient) -> T,
    ): T = withOperation(hostKeyOf(connection), priority) {
        val client = mutex.withLock { clientFor(connection) }
        block(client)
    }

    /** Marks the start of a playback stream so background work drops to its playback budget. */
    fun beginPlayback() = operationBudget.beginPlayback()

    /** Marks the end of a playback stream. */
    fun endPlayback() = operationBudget.endPlayback()

    /** Whether at least one playback stream is currently open. */
    fun isPlaybackActive(): Boolean = operationBudget.isPlaybackActive()

    /** The shared, connected client for [connection] — the same pool the player reads through. */
    suspend fun browseClient(
        connection: NetworkConnection,
        priority: NetworkOperationPriority = NetworkOperationPriority.FOREGROUND,
    ): NetworkClient = withOperation(hostKeyOf(connection), priority) {
        mutex.withLock { clientFor(connection) }
    }

    /**
     * Opens a dedicated video client outside the browse/thumbnail pool and returns one random-access
     * handle for [uri]. SMB is the first protocol with this lane; other protocols return `null` so
     * the player keeps using the existing stream path. The caller owns the returned channel and must
     * eventually close its reader and disconnect its client.
     */
    suspend fun openVideoChannel(uri: Uri): NetworkVideoChannel? {
        val resolved = resolve(uri)
        if (resolved.connection.protocol != NetworkProtocol.SMB) return null
        val hostKey = hostKeyOf(resolved.connection)
        return withOperation(hostKey, NetworkOperationPriority.FOREGROUND) {
            val client = clientFactory.create(resolved.connection)
            try {
                client.connectForVideo().getOrThrow()
                val randomClient = client as? RandomAccessNetworkClient
                if (randomClient == null) {
                    disconnectQuietly(client)
                    return@withOperation null
                }
                val reader = randomClient.openRandomAccess(resolved.filePath)
                NetworkVideoChannel(uri, client, reader)
            } catch (e: Throwable) {
                Logger.logError(
                    "VideoWindow",
                    "Failed to open video channel for ${uri.lastPathSegment}: ${e.message}",
                )
                disconnectQuietly(client)
                throw e
            }
        }
    }

    /** Cleans up a failed/cancelled channel open even when the caller's coroutine is cancelling. */
    private suspend fun disconnectQuietly(client: NetworkClient) {
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching { client.disconnect() }
        }
    }

    /**
     * Deletes the file [uri] points at, through the pooled client for its connection.
     *
     * The path is resolved under the lock, but the delete itself runs outside it: an unreachable NAS
     * can sit in a delete for the whole socket timeout, and browsing should not wait behind that.
     */
    suspend fun delete(uri: Uri): Result<Unit> = runCatching {
        val target = target(uri)
        withOperation(target.hostKey) {
            target.client.deleteFile(target.filePath).getOrThrow()
        }
    }

    /** Marks [client] as having an open stream, so eviction cannot close it under the reader. */
    fun retain(client: NetworkClient) {
        pinned.merge(client, 1, Int::plus)
    }

    /** Drops one open-stream mark from [client]; the client becomes evictable again. */
    fun unpin(client: NetworkClient) {
        pinned.computeIfPresent(client) { _, count -> (count - 1).takeIf { it > 0 } }
    }

    /** Disconnects every pooled client. The pool stays usable — the next request reconnects. */
    suspend fun release() = mutex.withLock {
        clients.values.forEach { disconnectDetached(it, reason = "release") }
        clients.clear()
        pinned.clear()
    }

    private suspend fun resolve(uri: Uri): NetworkUri.Target {
        val connectionId = NetworkUri.connectionIdOf(uri)
            ?: return NetworkUri.adHocTargetOf(uri)
                ?: error("Not a playable network uri: $uri")

        val saved = resolver.connection(connectionId)
            ?: error("No saved network connection with id $connectionId")
        return NetworkUri.Target(saved, NetworkUri.filePathOf(uri, saved.protocol))
    }

    private suspend fun clientFor(connection: NetworkConnection): NetworkClient {
        val key = keyOf(connection)
        clients[key]?.let { existing ->
            if (!existing.isConnected()) existing.connect().getOrThrow()
            return existing
        }

        val fresh = clientFactory.create(connection)
        fresh.connect().getOrThrow()
        clients[key] = fresh
        return fresh
    }

    /**
     * Ad-hoc connections all carry id 0, so keying the pool by id alone would reuse one client
     * across different servers. Saved connections keep their stable row id as the key.
     */
    private fun keyOf(connection: NetworkConnection): String =
        if (connection.id > 0L) {
            "saved:${connection.id}"
        } else {
            listOf(
                connection.protocol.name,
                connection.host,
                connection.port?.toString().orEmpty(),
                connection.username,
                connection.path,
                connection.useHttps.toString(),
                connection.hostKeyFingerprint,
            ).joinToString("|")
        }

    private fun hostKeyOf(connection: NetworkConnection): String =
        "${connection.protocol.name}|${connection.host.trim().lowercase()}:${connection.effectivePort}"

    private fun disconnectDetached(client: NetworkClient, reason: String) {
        Logger.logInfo("NetworkSessions", "Disconnecting pooled client ($reason): ${client.rootPath}")
        CoroutineScope(Dispatchers.IO).launch { runCatching { client.disconnect() } }
    }

    private companion object {
        const val MAX_POOLED_CONNECTIONS = 3
    }
}