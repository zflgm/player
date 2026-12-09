package com.zflgm.player.feature.player.ui.controls

import androidx.activity.ComponentActivity
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.theme.PlayerTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ControlsTopViewTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /**
     * Entering the bar lands on the playlist button rather than the delete button: the queue is what
     * people come up here for, and a stray centre press on a destructive button costs a file. The two
     * buttons sit side by side, so the way back still passes through delete first.
     */
    @Test
    fun enteringGroupFocusesThePlaylistButtonWithoutTrappingNavigationToBack() {
        val groupFocusRequester = FocusRequester()
        var backClicked = false
        composeRule.setContent {
            PlayerTheme {
                ControlsTopView(
                    modifier = Modifier.focusRequester(groupFocusRequester),
                    title = "Video",
                    onBackClick = { backClicked = true },
                )
            }
        }
        val playlist = composeRule.onNodeWithTag(PLAYLIST_TEST_TAG)
        val delete = composeRule.onNodeWithTag(DELETE_TEST_TAG)

        composeRule.runOnIdle { groupFocusRequester.requestFocus() }
        playlist.assertIsFocused()

        // The right edge of the bar: there is nothing further right to wrap around to.
        playlist.performKeyInput { pressKey(Key.DirectionRight) }
        playlist.assertIsFocused()

        playlist.performKeyInput { pressKey(Key.DirectionLeft) }
        delete.assertIsFocused()
        delete.performKeyInput {
            pressKey(Key.DirectionLeft)
            pressKey(Key.DirectionCenter)
        }
        composeRule.runOnIdle { assertTrue(backClicked) }
    }

    @Test
    fun deleteButtonRemovesTheCurrentVideo() {
        var deleted = false
        composeRule.setContent {
            PlayerTheme {
                ControlsTopView(
                    title = "Video",
                    onDeleteClick = { deleted = true },
                )
            }
        }

        composeRule.onNodeWithTag(DELETE_TEST_TAG).assertIsDisplayed().performClick()

        composeRule.runOnIdle { assertTrue(deleted) }
    }

    /** A live stream has no file behind it, so the button is left out rather than refusing taps. */
    @Test
    fun deleteButtonIsNotOfferedForSourcesWithoutAFile() {
        composeRule.setContent {
            PlayerTheme {
                ControlsTopView(title = "Stream", showDelete = false)
            }
        }

        composeRule.onNodeWithTag(DELETE_TEST_TAG).assertDoesNotExist()
    }

    @Test
    fun decoderAudioAndSubtitleEntriesLeftTheTopBar() {
        composeRule.setContent {
            PlayerTheme {
                ControlsTopView(title = "Video")
            }
        }

        composeRule.onNodeWithContentDescription(composeRule.activity.getString(R.string.select_decoders))
            .assertDoesNotExist()
        composeRule.onNodeWithText(composeRule.activity.getString(R.string.decoder_mode_hardware)).assertDoesNotExist()
    }

    @Test
    fun queuePositionReadsUnderTheTitleWhileControlsAreUp() {
        val expected = composeRule.activity.getString(R.string.player_queue_position, 200, 3000)
        composeRule.setContent {
            PlayerTheme {
                ControlsTopView(
                    title = "Video",
                    queuePosition = expected,
                )
            }
        }

        composeRule.onNodeWithText("Video").assertIsDisplayed()
        composeRule.onNodeWithText(expected).assertIsDisplayed()
    }

    @Test
    fun aQueueOfOneSaysNothingAboutPosition() {
        composeRule.setContent {
            PlayerTheme {
                ControlsTopView(title = "Video")
            }
        }

        val anyPosition = composeRule.activity.getString(R.string.player_queue_position, 1, 1)
        composeRule.onNodeWithText(anyPosition).assertDoesNotExist()
    }
}
