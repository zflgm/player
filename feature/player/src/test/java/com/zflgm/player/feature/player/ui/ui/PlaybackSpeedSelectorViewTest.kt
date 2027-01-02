package com.zflgm.player.feature.player.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.theme.PlayerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlaybackSpeedSelectorViewTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun sheetShowsQuarterSpeedPresetsAndNothingElse() {
        val player = composeRule.runOnIdle { TestPlayer() }
        try {
            composeRule.setContent {
                PlayerTheme {
                    Box {
                        PlaybackSpeedSelectorView(
                            show = true,
                            player = player,
                        )
                    }
                }
            }
            composeRule.onNodeWithText("1.0×").assertExists()
            composeRule.onNodeWithText("3.0×").assertDoesNotExist()
            composeRule.onNodeWithText(composeRule.activity.getString(R.string.skip_silence)).assertDoesNotExist()
        } finally {
            composeRule.runOnIdle { player.release() }
        }
    }

    @Test
    fun nearestSpeedIndexSnapsToTheWheelPresets() {
        org.junit.Assert.assertEquals(0, nearestSpeedIndex(0.25f))
        org.junit.Assert.assertEquals(3, nearestSpeedIndex(1.0f))
        org.junit.Assert.assertEquals(5, nearestSpeedIndex(1.4f))
        org.junit.Assert.assertEquals(
            com.zflgm.player.core.model.PLAYBACK_SPEED_PRESETS.lastIndex,
            nearestSpeedIndex(2.0f),
        )
    }

    private class TestPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        private var state = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().add(Player.COMMAND_SET_SPEED_AND_PITCH).build())
            .setPlaybackParameters(PlaybackParameters(1f))
            .build()

        override fun getState(): State = state
    }
}
