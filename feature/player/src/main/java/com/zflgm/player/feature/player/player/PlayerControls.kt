package com.zflgm.player.feature.player

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.state.ProgressStateWithTickInterval
import com.zflgm.player.core.model.ControlButtonsPosition
import com.zflgm.player.core.model.PlayerPreferences
import com.zflgm.player.core.ui.R
import com.zflgm.player.feature.player.extensions.formatted
import com.zflgm.player.feature.player.state.ChaptersState
import com.zflgm.player.feature.player.state.ControlBarHeights
import com.zflgm.player.feature.player.state.ControlsVisibilityState
import com.zflgm.player.feature.player.state.SeekGestureState
import com.zflgm.player.feature.player.state.VideoTransformState
import com.zflgm.player.feature.player.state.rememberPlaylistState
import com.zflgm.player.feature.player.state.seekAmountFormatted
import com.zflgm.player.feature.player.state.seekToPositionFormated
import com.zflgm.player.feature.player.ui.InfoView
import com.zflgm.player.feature.player.ui.OverlayView
import com.zflgm.player.feature.player.ui.controls.ControlsBottomView
import com.zflgm.player.feature.player.ui.controls.ControlsMiddleView
import com.zflgm.player.feature.player.ui.controls.ControlsTopView
import com.zflgm.player.feature.player.ui.isPortrait
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.DecoderMode
import kotlin.time.Duration.Companion.milliseconds

@OptIn(UnstableApi::class)
@Composable
fun PlayerControls(
    player: Player?,
    title: String,
    playerPreferences: PlayerPreferences,
    videoDecoderMode: DecoderMode?,
    controlsVisibilityState: ControlsVisibilityState,
    seekGestureState: SeekGestureState,
    videoTransformState: VideoTransformState,
    progressState: ProgressStateWithTickInterval,
    chaptersState: ChaptersState,
    isPipSupported: Boolean,
    controlBarHeights: ControlBarHeights,
    onShowOverlay: (OverlayView) -> Unit,
    onBackClick: () -> Unit,
    onDeleteClick: () -> Unit = {},
    canDeleteCurrentVideo: Boolean = true,
    onToggleTimeDisplay: () -> Unit,
    onPictureInPictureClick: () -> Unit,
    modifier: Modifier = Modifier,
    fileSizeText: String? = null,
    pictureTop: Float = 0f,
    pictureBottom: Float = 0f,
    showPlaybackInfo: Boolean = true,
    middleControlsModifier: Modifier = Modifier,
) {
    val isPortrait = LocalConfiguration.current.isPortrait
    // Where a finger is holding the seekbar, reported up by the bar below. It lives at this level because the
    // middle of the screen - the only place it can be read without looking away from the picture - is drawn here.
    var scrubTargetMs by remember { mutableStateOf<Float?>(null) }
    // The queue index is the same number the playlist panel rows are drawn in, so the two can never disagree.
    // A single-item queue has nothing to count, and 0 total means the timeline command hasn't landed yet.
    val playlistState = player?.let { rememberPlaylistState(it) }
    val queueIndex = playlistState?.currentMediaItemIndex ?: C.INDEX_UNSET
    val queueTotal = playlistState?.mediaItemCount ?: 0
    val queuePosition = if (queueIndex != C.INDEX_UNSET && queueTotal > 1) {
        stringResource(R.string.player_queue_position, queueIndex + 1, queueTotal)
    } else {
        null
    }
    val playbackInfo = when {
        queuePosition != null && fileSizeText != null -> "$queuePosition · $fileSizeText"
        queuePosition != null -> queuePosition
        fileSizeText != null -> fileSizeText
        else -> null
    }
    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val layoutDirection = LocalLayoutDirection.current
        val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
        val screenHeightPx = with(density) { maxHeight.toPx() }
        val topInsetPx = with(density) { insets.calculateTopPadding().toPx() }
        val bottomInsetPx = with(density) { insets.calculateBottomPadding().toPx() }
        val startInsetDp = insets.calculateStartPadding(layoutDirection)
        val startInsetPx = with(density) { startInsetDp.toPx() }
        val controlsVisible = controlsVisibilityState.controlsVisible
        val topBlockedPx = if (controlsVisible) {
            maxOf(controlBarHeights.top.toFloat(), topInsetPx)
        } else {
            topInsetPx
        }
        val bottomBlockedPx = if (controlsVisible) {
            maxOf(controlBarHeights.bottom.toFloat(), bottomInsetPx)
        } else {
            bottomInsetPx
        }
        val gapPx = with(density) { 6.dp.toPx() }
        var badgeHeightPx by remember { mutableIntStateOf(with(density) { 26.dp.roundToPx() }) }
        val requiredSpace = badgeHeightPx + gapPx
        val topSpace = (pictureTop - topBlockedPx).coerceAtLeast(0f)
        val bottomSpace = (screenHeightPx - bottomBlockedPx - pictureBottom).coerceAtLeast(0f)
        val badgeTopPx = when {
            bottomSpace >= requiredSpace -> pictureBottom + gapPx
            topSpace >= requiredSpace -> pictureTop - gapPx - badgeHeightPx
            else -> (topBlockedPx + gapPx).coerceAtMost(
                (screenHeightPx - bottomBlockedPx - badgeHeightPx - gapPx)
                    .coerceAtLeast(topInsetPx),
            )
        }
        val badgeStartPx = startInsetPx + with(density) { 16.dp.toPx() }

        Column {
            AnimatedVisibility(
                visible = controlsVisibilityState.controlsVisible,
                modifier = Modifier.onSizeChanged { controlBarHeights.top = it.height },
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                ControlsTopView(
                    title = title,
                    queuePosition = null,
                    onDeleteClick = onDeleteClick,
                    showDelete = canDeleteCurrentVideo,
                    onPlaylistClick = { onShowOverlay(OverlayView.PLAYLIST) },
                    onBackClick = onBackClick,
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            AnimatedVisibility(
                visible = controlsVisibilityState.controlsVisible && !controlsVisibilityState.controlsLocked,
                modifier = Modifier.onSizeChanged { controlBarHeights.bottom = it.height },
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                ControlsBottomView(
                    player = player,
                    progressState = progressState,
                    chaptersState = chaptersState,
                    onChaptersClick = { onShowOverlay(OverlayView.CHAPTERS) },
                    controlsAlignment = when (playerPreferences.controlButtonsPosition) {
                        ControlButtonsPosition.LEFT -> Alignment.Start
                        ControlButtonsPosition.RIGHT -> Alignment.End
                    },
                    isPipSupported = isPipSupported,
                    isPortrait = isPortrait,
                    showRemainingTime = playerPreferences.showRemainingTime,
                    videoDecoderMode = videoDecoderMode,
                    onDecoderClick = { onShowOverlay(OverlayView.DECODER_SELECTOR) },
                    onAudioClick = { onShowOverlay(OverlayView.AUDIO_SELECTOR) },
                    onSubtitleClick = { onShowOverlay(OverlayView.SUBTITLE_SELECTOR) },
                    onToggleTimeDisplay = onToggleTimeDisplay,
                    onSeek = seekGestureState::onSeek,
                    onSeekEnd = { seekGestureState.onSeekEnd(it) },
                    scrubbingPositionMs = scrubTargetMs,
                    onScrubbing = { scrubTargetMs = it },
                    onPlaybackSpeedClick = { onShowOverlay(OverlayView.PLAYBACK_SPEED) },
                    onLockControlsClick = {
                        controlsVisibilityState.showControls()
                        controlsVisibilityState.lockControls()
                    },
                    onContentRotateClick = {
                        controlsVisibilityState.showControls()
                        videoTransformState.rotateCanvas()
                    },
                    contentRotated = videoTransformState.rotationDegrees != 0,
                    onPictureInPictureClick = onPictureInPictureClick,
                )
            }
        }
        val scrubTarget = scrubTargetMs
        when {
            seekGestureState.seekAmount != null -> InfoView(info = "${seekGestureState.seekAmountFormatted}\n[${seekGestureState.seekToPositionFormated}]")
            scrubTarget != null -> InfoView(info = scrubTarget.toLong().milliseconds.formatted())
            videoTransformState.isZooming -> InfoView(info = "${(videoTransformState.zoom * 100).toInt()}%")
            controlsVisibilityState.controlsVisible -> ControlsMiddleView(
                player = player,
                isPortrait = isPortrait,
                modifier = middleControlsModifier,
            )
        }
        if (showPlaybackInfo && playbackInfo != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset { IntOffset(badgeStartPx.roundToInt(), badgeTopPx.roundToInt()) }
                    .onSizeChanged { badgeHeightPx = it.height }
                    .testTag(PLAYBACK_INFO_TEST_TAG),
                shape = RoundedCornerShape(6.dp),
                color = Color.Black.copy(alpha = 0.62f),
            ) {
                Text(
                    text = playbackInfo,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White,
                    maxLines = 1,
                )
            }
        }
    }
}

const val PLAYBACK_INFO_TEST_TAG = "playbackInfo"
