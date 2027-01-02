package com.zflgm.player.feature.player

import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewScreenSizes
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.theme.PlayerTheme
import com.zflgm.player.feature.player.state.ControlsVisibilityState
import com.zflgm.player.feature.player.state.ItemDragState
import com.zflgm.player.feature.player.state.PlayerOrientationEffect
import com.zflgm.player.feature.player.state.rememberBrightnessState
import com.zflgm.player.feature.player.state.rememberControlBarHeights
import com.zflgm.player.feature.player.state.rememberControlsVisibilityState
import com.zflgm.player.feature.player.state.rememberErrorState
import com.zflgm.player.feature.player.state.rememberPictureInPictureState
import com.zflgm.player.feature.player.state.rememberSeekGestureState
import com.zflgm.player.feature.player.state.rememberTapGestureState
import com.zflgm.player.feature.player.state.rememberVideoTransformState
import com.zflgm.player.feature.player.state.rememberVolumeAndBrightnessGestureState
import com.zflgm.player.feature.player.state.rememberVolumeState
import com.zflgm.player.feature.player.ui.PlayerErrorDialogs
import com.zflgm.player.feature.player.ui.PlayerGestures
import com.zflgm.player.feature.player.ui.PlayerVerticalGestureIndicators
import com.zflgm.player.feature.player.ui.PrefetchNeighbourPosters
import com.zflgm.player.feature.player.ui.SubtitleConfiguration
import com.zflgm.player.feature.player.ui.isPortrait
import com.zflgm.player.feature.player.ui.preview.rememberPreviewPlayer
import kotlin.time.Duration.Companion.seconds

val LocalControlsVisibilityState = compositionLocalOf<ControlsVisibilityState?> { null }
val LocalUseMaterialYouControls = compositionLocalOf { false }

@OptIn(UnstableApi::class)
@Composable
fun MediaPlayerScreen(
    viewModel: PlayerViewModel,
    player: Player?,
    networkSessions: NetworkSessions? = null,
    onDeleteClick: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    MediaPlayerContent(
        player = player,
        state = state,
        onAction = viewModel::onAction,
        networkSessions = networkSessions,
        onDeleteClick = onDeleteClick,
    )
}

@OptIn(UnstableApi::class)
@Composable
internal fun MediaPlayerContent(
    player: Player?,
    state: PlayerUiState,
    onAction: (PlayerAction) -> Unit,
    networkSessions: NetworkSessions? = null,
    onDeleteClick: () -> Unit = {},
) {
    val playerPreferences = state.playerPreferences
    val isPreview = LocalInspectionMode.current
    // Layout previews have neither a PlayerActivity nor a live video/audio session.
    val volumeState = if (!isPreview) {
        rememberVolumeState(
            player = player,
            showVolumePanelIfHeadsetIsOn = playerPreferences.showSystemVolumePanel,
        )
    } else {
        null
    }
    if (player == null) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        return
    }
    val context = LocalContext.current
    // Root-relative top/bottom of the fitted video surface, reported by PlayerContentFrame. The
    // playback info badge uses these to stay in the black letterbox whenever there is room.
    var pictureTop by remember { mutableFloatStateOf(0f) }
    var pictureBottom by remember { mutableFloatStateOf(0f) }
    val isPortrait = LocalConfiguration.current.isPortrait
    val controlsVisibilityState = rememberControlsVisibilityState(
        player = player,
        hideAfter = playerPreferences.controllerAutoHideTimeout.seconds,
    )
    val controlBarHeights = rememberControlBarHeights()
    val tapGestureState = rememberTapGestureState(
        player = player,
        doubleTapGesture = playerPreferences.doubleTapGesture,
        seekIncrementMillis = playerPreferences.seekIncrement.seconds.inWholeMilliseconds,
        useLongPressGesture = playerPreferences.useLongPressControls,
        longPressSpeed = playerPreferences.longPressControlsSpeed,
    )
    val seekGestureState = rememberSeekGestureState(
        player = player,
        sensitivity = playerPreferences.seekSensitivity,
        enableSeekGesture = playerPreferences.useSeekControls,
        fastSeek = playerPreferences.fastSeek,
    )
    val pictureInPictureState = if (!isPreview) {
        rememberPictureInPictureState(
            player = player,
            autoEnter = playerPreferences.autoPip,
        )
    } else {
        null
    }
    val videoTransformState = rememberVideoTransformState(
        player = player,
        enableZoomGesture = playerPreferences.useZoomControls,
        enablePanGesture = playerPreferences.enablePanGesture,
        onEvent = { onAction(PlayerAction.OnVideoZoomEvent(it)) },
    )
    val brightnessState = if (!isPreview) rememberBrightnessState() else null
    // The portrait swipe moves the real surface, so the panel it uncovers is drawn behind it, in the content frame.
    val dragCoroutineScope = rememberCoroutineScope()
    val itemDragState = remember(dragCoroutineScope) { ItemDragState(dragCoroutineScope) }
    val volumeAndBrightnessGestureState = if (volumeState != null && brightnessState != null) {
        rememberVolumeAndBrightnessGestureState(
            volumeState = volumeState,
            brightnessState = brightnessState,
            enableVolumeGesture = playerPreferences.enableVolumeSwipeGesture,
            enableBrightnessGesture = playerPreferences.enableBrightnessSwipeGesture,
            volumeGestureSensitivity = playerPreferences.volumeGestureSensitivity,
            brightnessGestureSensitivity = playerPreferences.brightnessGestureSensitivity,
        )
    } else {
        null
    }
    if (!isPreview) {
        PlayerOrientationEffect(
            player = player,
            screenOrientation = playerPreferences.playerScreenOrientation,
        )
    }
    val errorState = rememberErrorState(player = player)

    LaunchedEffect(pictureInPictureState?.isInPictureInPictureMode) {
        if (pictureInPictureState?.isInPictureInPictureMode == true) controlsVisibilityState.hideControls()
    }
    LaunchedEffect(tapGestureState.isLongPressGestureInAction) {
        if (tapGestureState.isLongPressGestureInAction) controlsVisibilityState.hideControls()
    }
    if (brightnessState != null) {
        LifecycleEventEffect(Lifecycle.Event.ON_START) {
            if (playerPreferences.rememberPlayerBrightness) {
                brightnessState.setBrightness(playerPreferences.playerBrightness)
            }
        }
        LaunchedEffect(brightnessState.currentBrightness) {
            if (playerPreferences.rememberPlayerBrightness) {
                onAction(PlayerAction.UpdatePlayerBrightness(brightnessState.currentBrightness))
            }
        }
    }

    if (!isPreview && isPortrait) {
        PrefetchNeighbourPosters(player)
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (pictureInPictureState != null) {
            PlayerContentFrame(
                player = player,
                pictureInPictureState = pictureInPictureState,
                itemDragState = itemDragState,
                videoTransformState = videoTransformState,
                onPictureBoundsChanged = { top, bottom ->
                    pictureTop = top
                    pictureBottom = bottom
                },
                subtitleConfiguration = SubtitleConfiguration(
                    useSystemCaptionStyle = playerPreferences.useSystemCaptionStyle,
                    showBackground = playerPreferences.subtitleBackground,
                    font = playerPreferences.subtitleFont,
                    textSize = playerPreferences.subtitleTextSize,
                    textBold = playerPreferences.subtitleTextBold,
                    applyEmbeddedStyles = playerPreferences.applyEmbeddedStyles,
                ),
            )
            if (volumeAndBrightnessGestureState != null) {
                PlayerGestures(
                    player = player,
                    controlsVisibilityState = controlsVisibilityState,
                    tapGestureState = tapGestureState,
                    pictureInPictureState = pictureInPictureState,
                    seekGestureState = seekGestureState,
                    videoTransformState = videoTransformState,
                    volumeAndBrightnessGestureState = volumeAndBrightnessGestureState,
                    isPortrait = isPortrait,
                    controlBarHeights = controlBarHeights,
                    itemDragState = itemDragState,
                    onSwipeToPreviousItem = { player.seekToPreviousMediaItem() },
                    onSwipeToNextItem = { player.seekToNextMediaItem() },
                )
            }
        }
        MediaPlayerControls(
            player = player,
            state = state,
            onAction = onAction,
            networkSessions = networkSessions,
            pictureTop = pictureTop,
            pictureBottom = pictureBottom,
            showPlaybackInfo = pictureInPictureState?.isInPictureInPictureMode != true,
            onDeleteClick = onDeleteClick,
            controlsVisibilityState = controlsVisibilityState,
            tapGestureState = tapGestureState,
            seekGestureState = seekGestureState,
            videoTransformState = videoTransformState,
            isPipSupported = pictureInPictureState?.isPipSupported == true,
            controlBarHeights = controlBarHeights,
            onPictureInPictureClick = {
                pictureInPictureState?.let {
                    if (!it.hasPipPermission) {
                        Toast.makeText(context, R.string.enable_pip_from_settings, Toast.LENGTH_SHORT).show()
                        it.openPictureInPictureSettings()
                    } else {
                        it.enterPictureInPictureMode()
                    }
                }
            },
        )
        if (volumeAndBrightnessGestureState != null && volumeState != null && brightnessState != null) {
            PlayerVerticalGestureIndicators(
                activeGesture = volumeAndBrightnessGestureState.activeGesture,
                volumePercentage = volumeState.volumePercentage,
                maxVolumePercentage = volumeState.maxVolumePercentage,
                brightnessPercentage = brightnessState.brightnessPercentage,
            )
        }
    }

    PlayerErrorDialogs(
        decoderRecoveryState = state.decoderServiceState.recoveryState,
        playbackError = errorState.playbackError,
        hasNextMediaItem = player.hasNextMediaItem(),
        onTryDecoderFallback = { onAction(PlayerAction.TryDecoderFallback) },
        onRetry = {
            errorState.dismiss()
            player.prepare()
            player.play()
        },
        onPlayNextVideo = {
            errorState.dismiss()
            player.seekToNext()
            player.play()
        },
        onExit = {
            errorState.dismiss()
            onAction(PlayerAction.NavigateUp)
        },
    )
}

@OptIn(UnstableApi::class)
@Preview(name = "Landscape", widthDp = 960, heightDp = 540)
@Preview(name = "Portrait", widthDp = 540, heightDp = 960)
@Composable
private fun MediaPlayerContentPreview() {
    PlayerTheme(darkTheme = true) {
        MediaPlayerContent(
            player = rememberPreviewPlayer(),
            state = PlayerUiState(),
            onAction = {},
        )
    }
}
