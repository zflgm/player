package com.zflgm.player.feature.player.state

import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ControlsVisibilityStateTest {

    @Test
    fun zeroHideAfterKeepsControlsVisible() = runTest {
        val player = TestPlayer(playing = true)
        try {
            val visibility = ControlsVisibilityState(
                player = player,
                hideAfter = Duration.ZERO,
                scope = this,
            )
            visibility.showControls()

            advanceTimeBy(30.seconds)

            assertTrue(visibility.controlsVisible)
        } finally {
            player.release()
        }
    }

    @Test
    fun positiveHideAfterStillAutoHides() = runTest {
        val player = TestPlayer(playing = true)
        try {
            val visibility = ControlsVisibilityState(
                player = player,
                hideAfter = 3.seconds,
                scope = this,
            )
            visibility.showControls()

            advanceTimeBy(4.seconds)

            assertFalse(visibility.controlsVisible)
        } finally {
            player.release()
        }
    }

    private class TestPlayer(playing: Boolean) : SimpleBasePlayer(Looper.getMainLooper()) {
        private var state = State.Builder()
            .setAvailableCommands(
                Player.Commands.Builder()
                    .addAll(
                        Player.COMMAND_GET_TIMELINE,
                        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                        Player.COMMAND_PLAY_PAUSE,
                    )
                    .build(),
            )
            .setPlaylist(List(1) { MediaItemData.Builder(0).setDurationUs(60_000_000).build() })
            .setPlayWhenReady(playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(Player.STATE_READY)
            .build()

        override fun getState(): State = state

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            state = state
                .buildUpon()
                .setPlayWhenReady(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .build()
            invalidateState()
            shadowOf(Looper.getMainLooper()).idle()
            return Futures.immediateVoidFuture()
        }
    }
}
