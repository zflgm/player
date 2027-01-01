package com.zflgm.player.feature.player.state

import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
): SeekGestureState {
    val seekGestureState = remember {
        SeekGestureState(
            player = player,
            sensitivity = sensitivity,
            enableSeekGesture = enableSeekGesture,
        )
    }
    return seekGestureState
}

@Stable
class SeekGestureState(
    private val player: Player,
    private val enableSeekGesture: Boolean = true,
    private val sensitivity: Float = 0.5f,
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

    fun onSeek(value: Long) {
        if (!isSeeking) {
            isSeeking = true
            seekStartPosition = player.currentPosition
            lastSeekTargetMs = previewSeekTarget(player.currentPosition)
            player.setIsScrubbingModeEnabled(true)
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
            reset()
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

        player.setIsScrubbingModeEnabled(true)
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
        reset()
        // Same finalization as the seekbar: restore SeekParameters/leave scrubbing first,
        // then seek exactly to the position the drag previewed.
        player.seekTo(target)
    }

    private fun reset() {
        player.setIsScrubbingModeEnabled(false)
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
