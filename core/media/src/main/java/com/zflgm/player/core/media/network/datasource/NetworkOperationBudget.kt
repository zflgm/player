package com.zflgm.player.core.media.network.datasource

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Interactive/playback work always wins over background thumbnail or prefetch work. */
enum class NetworkOperationPriority {
    FOREGROUND,
    BACKGROUND,
}

/**
 * Caps simultaneous network operations per host and gives playback/browsing priority over
 * background image prefetching. LocalViewer's SMB gateway solves the same problem with a
 * per-host operation budget; this is the small, protocol-agnostic version for Player's clients.
 *
 * Waiters park on a deferred instead of polling, and leave cleanly when their coroutine is
 * cancelled, so no thread or timer is held while a host is busy.
 */
class NetworkOperationBudget(
    private val foregroundLimit: Int = DEFAULT_FOREGROUND_LIMIT,
    private val backgroundLimit: Int = DEFAULT_BACKGROUND_LIMIT,
    private val backgroundLimitDuringPlayback: Int = DEFAULT_BACKGROUND_LIMIT_DURING_PLAYBACK,
) {
    init {
        require(foregroundLimit >= 1) { "foregroundLimit must be positive" }
        require(backgroundLimit >= 1) { "backgroundLimit must be positive" }
        require(backgroundLimitDuringPlayback >= 1) { "backgroundLimitDuringPlayback must be positive" }
    }

    private class HostState {
        var foreground = 0
        var background = 0
        val waiters = mutableListOf<CompletableDeferred<Unit>>()
    }

    private val lock = Any()
    private val hosts = mutableMapOf<String, HostState>()
    private val playbackCount = AtomicInteger(0)

    fun beginPlayback() {
        synchronized(lock) {
            playbackCount.incrementAndGet()
        }
    }

    fun endPlayback() {
        synchronized(lock) {
            playbackCount.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
            if (playbackCount.get() == 0) wakeAllLocked()
        }
    }

    fun isPlaybackActive(): Boolean = playbackCount.get() > 0

    suspend fun <T> withPermit(
        hostKey: String,
        priority: NetworkOperationPriority,
        block: suspend () -> T,
    ): T {
        acquire(hostKey, priority)
        try {
            return block()
        } finally {
            release(hostKey, priority)
        }
    }

    private suspend fun acquire(hostKey: String, priority: NetworkOperationPriority) {
        while (true) {
            currentCoroutineContext().ensureActive()
            var waiter: CompletableDeferred<Unit>? = null
            val acquired = synchronized(lock) {
                val state = hosts.getOrPut(hostKey) { HostState() }
                if (canAcquireLocked(state, priority)) {
                    when (priority) {
                        NetworkOperationPriority.FOREGROUND -> state.foreground++
                        NetworkOperationPriority.BACKGROUND -> state.background++
                    }
                    true
                } else {
                    val pending = CompletableDeferred<Unit>()
                    state.waiters += pending
                    waiter = pending
                    false
                }
            }
            if (acquired) return

            val pending = waiter ?: continue
            try {
                pending.await()
            } catch (cancellation: CancellationException) {
                synchronized(lock) {
                    val state = hosts[hostKey] ?: return@synchronized
                    state.waiters.remove(pending)
                    cleanupHostLocked(hostKey, state)
                }
                throw cancellation
            }
        }
    }

    private fun canAcquireLocked(state: HostState, priority: NetworkOperationPriority): Boolean =
        when (priority) {
            NetworkOperationPriority.FOREGROUND -> state.foreground < foregroundLimit
            NetworkOperationPriority.BACKGROUND -> state.background < backgroundLimitLocked()
        }

    private fun backgroundLimitLocked(): Int =
        if (isPlaybackActive()) {
            minOf(backgroundLimit, backgroundLimitDuringPlayback)
        } else {
            backgroundLimit
        }

    private fun release(hostKey: String, priority: NetworkOperationPriority) {
        synchronized(lock) {
            val state = hosts[hostKey] ?: return
            when (priority) {
                NetworkOperationPriority.FOREGROUND ->
                    state.foreground = (state.foreground - 1).coerceAtLeast(0)

                NetworkOperationPriority.BACKGROUND ->
                    state.background = (state.background - 1).coerceAtLeast(0)
            }
            wakeWaitersLocked(state)
            cleanupHostLocked(hostKey, state)
        }
    }

    private fun wakeAllLocked() {
        hosts.values.forEach(::wakeWaitersLocked)
    }

    private fun wakeWaitersLocked(state: HostState) {
        if (state.waiters.isEmpty()) return
        val pending = state.waiters.toList()
        state.waiters.clear()
        pending.forEach { it.complete(Unit) }
    }

    private fun cleanupHostLocked(hostKey: String, state: HostState) {
        if (state.foreground == 0 && state.background == 0 && state.waiters.isEmpty()) {
            hosts.remove(hostKey)
        }
    }

    companion object {
        const val DEFAULT_FOREGROUND_LIMIT = 6
        const val DEFAULT_BACKGROUND_LIMIT = 2
        const val DEFAULT_BACKGROUND_LIMIT_DURING_PLAYBACK = 1
    }
}