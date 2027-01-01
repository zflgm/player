package com.zflgm.player.feature.player.state

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.zflgm.player.feature.player.extensions.formatted
import com.zflgm.player.feature.player.extensions.setIsScrubbingModeEnabled
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

@UnstableApi
@Composable
fun rememberSeekGestureState(
    player: Player,
    sensitivity: Float = 0.5f,
    enableSeekGesture: Boolean,
    fastSeek: Boolean = true,
): SeekGestureState {
    val fastSeekState = rememberUpdatedState(fastSeek)
    val seekGestureState = remember {
        SeekGestureState(
            player = player,
            sensitivity = sensitivity,
            enableSeekGesture = enableSeekGesture,
            fastSeek = { fastSeekState.value },
        )
    }
    return seekGestureState
}

@Stable
class SeekGestureState(
    private val player: Player,
    private val enableSeekGesture: Boolean = true,
    private val sensitivity: Float = 0.5f,
    /** Reads the current "快速定位" preference: keep CLOSEST_SYNC for the release seek too. */
    private val fastSeek: () -> Boolean = { true },
) {
    var isSeeking: Boolean by mutableStateOf(false)
        private set

    var seekStartPosition: Long? by mutableStateOf(null)
        private set

    var seekAmount: Long? by mutableStateOf(null)
        private set

    private var seekStartX = 0f
    private var lastSeekTargetMs: Long? = null
    private var lastRawDragTargetMs: Long? = null

    // MediaController queues player commands until the end of the current main-loop turn
    // (flushCommandQueue), while sendCustomCommand is dispatched immediately. Disabling
    // scrubbing in the same call would therefore run before the queued seek, restoring
    // exact SeekParameters too early. Each scrubbing session gets a token so a deferred
    // disable cannot turn off a newer gesture.
    private var scrubbingToken = 0

    fun onSeek(value: Long) {
        if (!isSeeking) {
            isSeeking = true
            seekStartPosition = player.currentPosition
            lastSeekTargetMs = previewSeekTarget(player.currentPosition)
            startScrubbing()
        }

        val start = seekStartPosition ?: return
        val target = previewSeekTarget(value)
        seekAmount = (target - start).coerceIn(
            minimumValue = -start,
            maximumValue = (player.duration.takeIf { it != C.TIME_UNSET } ?: target).coerceAtLeast(target) - start,
        )

        if (target == lastSeekTargetMs) return
        lastSeekTargetMs = target
        player.seekTo(target)
    }

    fun onSeekEnd(finalPositionMs: Long? = null) {
        val fallback = lastRawDragTargetMs ?: lastSeekTargetMs ?: player.currentPosition
        val target = commitSeekTarget(finalPositionMs ?: fallback)
        if (isSeeking) {
            if (shouldUseFastSeek(target)) {
                // Queue the commit seek while scrubbing/CLOSEST_SYNC are still on. It is flushed
                // by MediaController at the end of this main-loop turn; the disable is posted
                // after that flush so it runs only once the seek has been handed to ExoPlayer.
                // This mirrors LocalViewer's default "Fast seek" behaviour.
                player.seekTo(target)
                reset(disableScrubbingAfterSeek = true)
                return
            }
            reset()
        } else if (shouldUseFastSeek(target)) {
            // A tap never entered scrubbing mode: enable it immediately, queue the single seek,
            // and disable scrubbing only after the controller flushes that seek.
            startScrubbing()
            player.seekTo(target)
            scheduleScrubbingDisable()
            return
        }
        // Issued after setIsScrubbingModeEnabled(false), so the player restores the pre-scrub
        // SeekParameters first and this final seek lands on the exact frame, not a keyframe.
        player.seekTo(target)
    }

    fun onDragStart(offset: Offset) {
        if (!enableSeekGesture) return
        if (player.currentPosition == C.TIME_UNSET) return
        if (player.duration == C.TIME_UNSET) return
        if (!player.isCurrentMediaItemSeekable) return

        isSeeking = true
        seekStartX = offset.x
        seekStartPosition = player.currentPosition
        lastSeekTargetMs = previewSeekTarget(player.currentPosition)
        lastRawDragTargetMs = commitSeekTarget(player.currentPosition)

        startScrubbing()
    }

    @OptIn(UnstableApi::class)
    fun onDrag(change: PointerInputChange, dragAmount: Float) {
        val start = seekStartPosition ?: return
        if (player.duration == C.TIME_UNSET) return
        if (!player.isCurrentMediaItemSeekable) return
        if (change.isConsumed) return

        val rawPosition = start + ((change.position.x - seekStartX) * (sensitivity * 100)).toInt()
        val commitPosition = commitSeekTarget(rawPosition)
        val previewPosition = previewSeekTarget(rawPosition)
        lastRawDragTargetMs = commitPosition
        seekAmount = (previewPosition - start).coerceIn(
            minimumValue = -start,
            maximumValue = player.duration.coerceAtLeast(start) - start,
        )

        if (previewPosition == lastSeekTargetMs) return
        lastSeekTargetMs = previewPosition
        player.seekTo(previewPosition)
    }

    fun onDragEnd() {
        if (!isSeeking) return
        val target = commitSeekTarget(lastRawDragTargetMs ?: lastSeekTargetMs ?: player.currentPosition)
        if (shouldUseFastSeek(target)) {
            // Same ordering as the seekbar release: queue the final seek while scrubbing is on,
            // then post the disable so it lands nearest keyframe instead of an exact seek.
            player.seekTo(target)
            reset(disableScrubbingAfterSeek = true)
            return
        }
        reset()
        // Same finalization as the seekbar: restore SeekParameters/leave scrubbing first,
        // then seek exactly to the position the drag previewed.
        player.seekTo(target)
    }

    private fun shouldUseFastSeek(target: Long): Boolean {
        if (!fastSeek()) return false
        val duration = player.duration
        // Leaving the video's very end to the exact seek keeps end-of-item behaviour intact,
        // matching LocalViewer's `target == duration` exception.
        return duration == C.TIME_UNSET || target < duration
    }

    private fun startScrubbing() {
        scrubbingToken++
        player.setIsScrubbingModeEnabled(true)
    }

    private fun stopScrubbing() {
        scrubbingToken++
        player.setIsScrubbingModeEnabled(false)
    }

    private fun scheduleScrubbingDisable() {
        val token = ++scrubbingToken
        Handler(Looper.getMainLooper()).post {
            if (token == scrubbingToken) {
                player.setIsScrubbingModeEnabled(false)
            }
        }
    }

    private fun reset(disableScrubbingAfterSeek: Boolean = false) {
        if (disableScrubbingAfterSeek) scheduleScrubbingDisable() else stopScrubbing()
        isSeeking = false
        seekStartPosition = null
        seekAmount = null

        seekStartX = 0f
        lastSeekTargetMs = null
        lastRawDragTargetMs = null
    }

    private fun previewSeekTarget(positionMs: Long): Long {
        val duration = player.duration
        if (duration == C.TIME_UNSET) return positionMs.coerceAtLeast(0L)
        val max = (duration.coerceAtLeast(1L) - 1L).coerceAtLeast(0L)
        return positionMs.coerceIn(0L, max)
    }

    private fun commitSeekTarget(positionMs: Long): Long {
        val duration = player.duration
        if (duration == C.TIME_UNSET) return positionMs.coerceAtLeast(0L)
        return positionMs.coerceIn(0L, duration.coerceAtLeast(0L))
    }
}

val SeekGestureState.seekAmountFormatted: String
    get() {
        val seekAmount = seekAmount ?: return ""
        val sign = if (seekAmount < 0) "-" else "+"
        return sign + abs(seekAmount).milliseconds.formatted()
    }

val SeekGestureState.seekToPositionFormated: String
    get() {
        val position = seekStartPosition ?: return ""
        val seekAmount = seekAmount ?: return ""
        return (position + seekAmount).milliseconds.formatted()
    }
