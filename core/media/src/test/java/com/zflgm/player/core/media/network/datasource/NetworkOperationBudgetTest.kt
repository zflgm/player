package com.zflgm.player.core.media.network.datasource

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkOperationBudgetTest {

    @Test
    fun `foreground operations are capped per host`() = runTest {
        val budget = NetworkOperationBudget(foregroundLimit = 2, backgroundLimit = 1)
        val started = mutableListOf<Int>()
        val gates = List(3) { CompletableDeferred<Unit>() }

        val jobs = (0..2).map { index ->
            launch {
                budget.withPermit("host", NetworkOperationPriority.FOREGROUND) {
                    started += index
                    gates[index].await()
                }
            }
        }
        advanceUntilIdle()
        assertEquals(listOf(0, 1), started)

        gates[0].complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(0, 1, 2), started)

        gates.forEach { it.complete(Unit) }
        advanceUntilIdle()
        jobs.forEach { it.join() }
    }

    @Test
    fun `separate hosts do not share a budget`() = runTest {
        val budget = NetworkOperationBudget(foregroundLimit = 1, backgroundLimit = 1)
        val started = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()

        val first = launch {
            budget.withPermit("host-a", NetworkOperationPriority.FOREGROUND) {
                started += "a"
                gate.await()
            }
        }
        val second = launch {
            budget.withPermit("host-b", NetworkOperationPriority.FOREGROUND) {
                started += "b"
            }
        }
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), started)

        gate.complete(Unit)
        first.join()
        second.join()
    }

    @Test
    fun `background concurrency drops to one while playback is active`() = runTest {
        val budget = NetworkOperationBudget(foregroundLimit = 4, backgroundLimit = 2)
        budget.beginPlayback()
        val started = mutableListOf<Int>()
        val gates = List(2) { CompletableDeferred<Unit>() }

        val jobs = (0..1).map { index ->
            launch {
                budget.withPermit("host", NetworkOperationPriority.BACKGROUND) {
                    started += index
                    gates[index].await()
                }
            }
        }
        advanceUntilIdle()
        assertEquals("only one background op may run during playback", listOf(0), started)

        gates.forEach { it.complete(Unit) }
        advanceUntilIdle()
        jobs.forEach { it.join() }
        budget.endPlayback()
    }

    @Test
    fun `background budget returns to normal after playback ends`() = runTest {
        val budget = NetworkOperationBudget(
            foregroundLimit = 2,
            backgroundLimit = 2,
            backgroundLimitDuringPlayback = 1,
        )
        budget.beginPlayback()
        val started = mutableListOf<Int>()
        val gates = List(2) { CompletableDeferred<Unit>() }

        val jobs = (0..1).map { index ->
            launch {
                budget.withPermit("host", NetworkOperationPriority.BACKGROUND) {
                    started += index
                    gates[index].await()
                }
            }
        }
        advanceUntilIdle()
        assertEquals(listOf(0), started)

        budget.endPlayback()
        advanceUntilIdle()
        assertEquals(listOf(0, 1), started)

        gates.forEach { it.complete(Unit) }
        advanceUntilIdle()
        jobs.forEach { it.join() }
    }

    @Test
    fun `waiting background work never blocks foreground work`() = runTest {
        val budget = NetworkOperationBudget(foregroundLimit = 2, backgroundLimit = 1)
        val backgroundGate = CompletableDeferred<Unit>()
        val background = launch {
            budget.withPermit("host", NetworkOperationPriority.BACKGROUND) {
                backgroundGate.await()
            }
        }
        advanceUntilIdle()

        var foregroundRan = false
        val foreground = launch {
            budget.withPermit("host", NetworkOperationPriority.FOREGROUND) {
                foregroundRan = true
            }
        }
        advanceUntilIdle()
        assertTrue(foregroundRan)

        backgroundGate.complete(Unit)
        foreground.join()
        background.join()
    }

    @Test
    fun `cancelling a queued background operation does not leak a permit`() = runTest {
        val budget = NetworkOperationBudget(foregroundLimit = 1, backgroundLimit = 1)
        val hold = CompletableDeferred<Unit>()
        val first = launch {
            budget.withPermit("host", NetworkOperationPriority.BACKGROUND) {
                hold.await()
            }
        }
        advanceUntilIdle()

        var cancelledRan = false
        val queued = launch {
            budget.withPermit("host", NetworkOperationPriority.BACKGROUND) {
                cancelledRan = true
            }
        }
        advanceUntilIdle()
        queued.cancelAndJoin()

        hold.complete(Unit)
        first.join()

        var afterCancellationRan = false
        val next = launch {
            budget.withPermit("host", NetworkOperationPriority.BACKGROUND) {
                afterCancellationRan = true
            }
        }
        advanceUntilIdle()
        assertFalse(cancelledRan)
        assertTrue(afterCancellationRan)
        next.join()
    }

    @Test
    fun `playback tracking is reference counted and never goes negative`() {
        val budget = NetworkOperationBudget()
        budget.endPlayback()
        assertFalse(budget.isPlaybackActive())

        budget.beginPlayback()
        budget.beginPlayback()
        assertTrue(budget.isPlaybackActive())
        budget.endPlayback()
        assertTrue(budget.isPlaybackActive())
        budget.endPlayback()
        assertFalse(budget.isPlaybackActive())
    }
}