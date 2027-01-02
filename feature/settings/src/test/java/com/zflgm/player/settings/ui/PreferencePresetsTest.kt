package com.zflgm.player.settings.ui

import com.zflgm.player.core.model.PlayerPreferences
import com.zflgm.player.core.model.Resume
import com.zflgm.player.core.model.ScreenOrientation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreferencePresetsTest {

    @Test
    fun defaultPlayerPreferencesMapToExpectedPresets() {
        val defaults = PlayerPreferences()

        assertTrue(PreferencePresets.resumeEnabled(defaults.resume))
        assertEquals(
            ControllerAutoHidePreset.FOUR,
            PreferencePresets.controllerAutoHidePreset(defaults.controllerAutoHideTimeout),
        )
        assertEquals(10, PreferencePresets.seekIncrementPreset(defaults.seekIncrement).seconds)
        assertEquals(
            SensitivityPreset.STANDARD,
            PreferencePresets.sensitivityPreset(defaults.seekSensitivity),
        )
        assertEquals(
            SensitivityPreset.STANDARD,
            PreferencePresets.sensitivityPreset(defaults.brightnessGestureSensitivity),
        )
        assertEquals(
            SensitivityPreset.STANDARD,
            PreferencePresets.sensitivityPreset(defaults.volumeGestureSensitivity),
        )
        assertEquals(
            LongPressSpeedPreset.TWO,
            PreferencePresets.longPressSpeedPreset(defaults.longPressControlsSpeed),
        )
        assertEquals(
            OrientationPreset.PORTRAIT,
            PreferencePresets.orientationPreset(defaults.playerScreenOrientation),
        )
    }

    @Test
    fun resumeToggleRoundTrips() {
        assertFalse(PreferencePresets.resumeEnabled(Resume.NO))
        assertEquals(Resume.YES, PreferencePresets.resumeFromEnabled(true))
        assertEquals(Resume.NO, PreferencePresets.resumeFromEnabled(false))
    }

    @Test
    fun sensitivityPresetUsesNearestLevel() {
        assertEquals(SensitivityPreset.LOW, PreferencePresets.sensitivityPreset(0.1f))
        assertEquals(SensitivityPreset.LOW, PreferencePresets.sensitivityPreset(0.42f))
        assertEquals(SensitivityPreset.STANDARD, PreferencePresets.sensitivityPreset(0.43f))
        assertEquals(SensitivityPreset.STANDARD, PreferencePresets.sensitivityPreset(0.50f))
        assertEquals(SensitivityPreset.STANDARD, PreferencePresets.sensitivityPreset(0.64f))
        assertEquals(SensitivityPreset.HIGH, PreferencePresets.sensitivityPreset(0.66f))
        assertEquals(SensitivityPreset.HIGH, PreferencePresets.sensitivityPreset(2.0f))
        assertEquals(0.35f, SensitivityPreset.LOW.value, 0.0001f)
        assertEquals(0.50f, SensitivityPreset.STANDARD.value, 0.0001f)
        assertEquals(0.80f, SensitivityPreset.HIGH.value, 0.0001f)
    }

    @Test
    fun seekIncrementPresetUsesNearestOption() {
        assertEquals(SeekIncrementPreset.FIVE, PreferencePresets.seekIncrementPreset(1))
        assertEquals(SeekIncrementPreset.FIVE, PreferencePresets.seekIncrementPreset(7))
        assertEquals(SeekIncrementPreset.TEN, PreferencePresets.seekIncrementPreset(8))
        assertEquals(SeekIncrementPreset.TEN, PreferencePresets.seekIncrementPreset(10))
        assertEquals(SeekIncrementPreset.FIFTEEN, PreferencePresets.seekIncrementPreset(13))
        assertEquals(SeekIncrementPreset.THIRTY, PreferencePresets.seekIncrementPreset(23))
        assertEquals(SeekIncrementPreset.THIRTY, PreferencePresets.seekIncrementPreset(60))
        assertEquals(listOf(5, 10, 15, 30), SeekIncrementPreset.entries.map { it.seconds })
    }

    @Test
    fun controllerAutoHidePresetHandlesNeverAndLegacyValues() {
        assertEquals(
            ControllerAutoHidePreset.NEVER,
            PreferencePresets.controllerAutoHidePreset(PreferencePresets.NEVER_HIDE_CONTROLS_SECONDS),
        )
        assertEquals(ControllerAutoHidePreset.NEVER, PreferencePresets.controllerAutoHidePreset(-3))
        assertEquals(ControllerAutoHidePreset.THREE, PreferencePresets.controllerAutoHidePreset(1))
        assertEquals(ControllerAutoHidePreset.THREE, PreferencePresets.controllerAutoHidePreset(3))
        assertEquals(ControllerAutoHidePreset.FOUR, PreferencePresets.controllerAutoHidePreset(4))
        assertEquals(ControllerAutoHidePreset.FOUR, PreferencePresets.controllerAutoHidePreset(5))
        assertEquals(ControllerAutoHidePreset.SIX, PreferencePresets.controllerAutoHidePreset(6))
        assertEquals(ControllerAutoHidePreset.SIX, PreferencePresets.controllerAutoHidePreset(60))
        assertEquals(
            listOf(3, 4, 6, 0),
            ControllerAutoHidePreset.entries.map { it.seconds },
        )
    }

    @Test
    fun longPressSpeedPresetUsesNearestOption() {
        assertEquals(LongPressSpeedPreset.TWO, PreferencePresets.longPressSpeedPreset(0.2f))
        assertEquals(LongPressSpeedPreset.TWO, PreferencePresets.longPressSpeedPreset(2.5f))
        assertEquals(LongPressSpeedPreset.THREE, PreferencePresets.longPressSpeedPreset(2.6f))
        assertEquals(LongPressSpeedPreset.THREE, PreferencePresets.longPressSpeedPreset(3.5f))
        assertEquals(LongPressSpeedPreset.FOUR, PreferencePresets.longPressSpeedPreset(3.6f))
        assertEquals(LongPressSpeedPreset.FOUR, PreferencePresets.longPressSpeedPreset(4.0f))
        assertEquals(listOf(2f, 3f, 4f), LongPressSpeedPreset.entries.map { it.speed })
    }

    @Test
    fun orientationPresetCoversAllStoredOrientations() {
        assertEquals(
            OrientationPreset.AUTOMATIC,
            PreferencePresets.orientationPreset(ScreenOrientation.AUTOMATIC),
        )
        assertEquals(
            OrientationPreset.LANDSCAPE,
            PreferencePresets.orientationPreset(ScreenOrientation.LANDSCAPE),
        )
        assertEquals(
            OrientationPreset.LANDSCAPE,
            PreferencePresets.orientationPreset(ScreenOrientation.LANDSCAPE_REVERSE),
        )
        assertEquals(
            OrientationPreset.LANDSCAPE,
            PreferencePresets.orientationPreset(ScreenOrientation.LANDSCAPE_AUTO),
        )
        assertEquals(
            OrientationPreset.PORTRAIT,
            PreferencePresets.orientationPreset(ScreenOrientation.PORTRAIT),
        )
        assertEquals(
            OrientationPreset.VIDEO,
            PreferencePresets.orientationPreset(ScreenOrientation.VIDEO_ORIENTATION),
        )
        assertEquals(
            listOf(
                ScreenOrientation.AUTOMATIC,
                ScreenOrientation.LANDSCAPE,
                ScreenOrientation.PORTRAIT,
                ScreenOrientation.VIDEO_ORIENTATION,
            ),
            OrientationPreset.entries.map { it.orientation },
        )
    }

    @Test
    fun subtitleTextSizePresetUsesNearestLevel() {
        assertEquals(SubtitleTextSizePreset.SMALL, PreferencePresets.subtitleSizePreset(10))
        assertEquals(SubtitleTextSizePreset.SMALL, PreferencePresets.subtitleSizePreset(14))
        assertEquals(SubtitleTextSizePreset.STANDARD, PreferencePresets.subtitleSizePreset(18))
        assertEquals(SubtitleTextSizePreset.STANDARD, PreferencePresets.subtitleSizePreset(20))
        assertEquals(SubtitleTextSizePreset.LARGE, PreferencePresets.subtitleSizePreset(25))
        assertEquals(SubtitleTextSizePreset.LARGE, PreferencePresets.subtitleSizePreset(28))
        assertEquals(SubtitleTextSizePreset.EXTRA_LARGE, PreferencePresets.subtitleSizePreset(33))
        assertEquals(SubtitleTextSizePreset.EXTRA_LARGE, PreferencePresets.subtitleSizePreset(60))
        assertEquals(listOf(14, 20, 28, 36), SubtitleTextSizePreset.entries.map { it.size })
    }

    @Test
    fun newVideoThresholdPresetUsesNearestOption() {
        assertEquals(NewVideoThresholdPreset.OFF, PreferencePresets.newVideoThresholdPreset(-1))
        assertEquals(NewVideoThresholdPreset.OFF, PreferencePresets.newVideoThresholdPreset(0))
        assertEquals(NewVideoThresholdPreset.OFF, PreferencePresets.newVideoThresholdPreset(1))
        assertEquals(NewVideoThresholdPreset.THREE_DAYS, PreferencePresets.newVideoThresholdPreset(5))
        assertEquals(NewVideoThresholdPreset.SEVEN_DAYS, PreferencePresets.newVideoThresholdPreset(10))
        assertEquals(NewVideoThresholdPreset.FOURTEEN_DAYS, PreferencePresets.newVideoThresholdPreset(12))
        assertEquals(NewVideoThresholdPreset.FOURTEEN_DAYS, PreferencePresets.newVideoThresholdPreset(20))
        assertEquals(NewVideoThresholdPreset.THIRTY_DAYS, PreferencePresets.newVideoThresholdPreset(25))
        assertEquals(listOf(0, 3, 7, 14, 30), NewVideoThresholdPreset.entries.map { it.days })
    }

    @Test
    fun thumbnailFramePositionPresetUsesNearestOption() {
        assertEquals(
            ThumbnailFramePositionPreset.TWENTY,
            PreferencePresets.thumbnailFramePositionPreset(0.05f),
        )
        assertEquals(
            ThumbnailFramePositionPreset.THIRTY_THREE,
            PreferencePresets.thumbnailFramePositionPreset(0.30f),
        )
        assertEquals(
            ThumbnailFramePositionPreset.FIFTY,
            PreferencePresets.thumbnailFramePositionPreset(0.45f),
        )
        assertEquals(
            ThumbnailFramePositionPreset.FIFTY,
            PreferencePresets.thumbnailFramePositionPreset(0.90f),
        )
        assertEquals(
            listOf(20, 33, 50),
            ThumbnailFramePositionPreset.entries.map { it.percent },
        )
    }

    @Test
    fun languageAndEncodingPresetsCoverExpectedOptions() {
        assertEquals(
            listOf("", "zho", "eng", "jpn", "kor"),
            LanguagePresets.AUDIO_OPTIONS,
        )
        assertEquals(
            listOf("", "zho", "eng", "jpn", "kor", PlayerPreferences.PREFERRED_SUBTITLE_LANGUAGE_NONE),
            LanguagePresets.SUBTITLE_OPTIONS,
        )
        assertEquals("none", LanguagePresets.SUBTITLE_NONE)
        assertEquals(listOf("", "UTF-8", "GBK", "Big5", "UTF-16"), PreferencePresets.SUBTITLE_ENCODING_CODES)
    }
}
