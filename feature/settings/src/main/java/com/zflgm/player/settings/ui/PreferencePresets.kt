package com.zflgm.player.settings.ui

import com.zflgm.player.core.model.PlayerPreferences
import com.zflgm.player.core.model.Resume
import com.zflgm.player.core.model.ScreenOrientation
import kotlin.math.abs

/**
 * Pure mappings between the discrete options shown in the settings host and the legacy persisted values.
 * Old builds could store arbitrary slider values, so nearest-preset fallbacks keep existing preferences usable.
 */
object PreferencePresets {
    const val NEVER_HIDE_CONTROLS_SECONDS = 0

    private const val SENSITIVITY_LOW_THRESHOLD = 0.425f
    private const val SENSITIVITY_STANDARD_THRESHOLD = 0.65f

    private val SEEK_INCREMENTS = SeekIncrementPreset.entries
    private val AUTO_HIDE_OPTIONS = listOf(
        ControllerAutoHidePreset.THREE,
        ControllerAutoHidePreset.FOUR,
        ControllerAutoHidePreset.SIX,
    )

    fun resumeEnabled(resume: Resume): Boolean = resume == Resume.YES

    fun resumeFromEnabled(enabled: Boolean): Resume = if (enabled) Resume.YES else Resume.NO

    fun sensitivityPreset(value: Float): SensitivityPreset = when {
        value <= SENSITIVITY_LOW_THRESHOLD -> SensitivityPreset.LOW
        value <= SENSITIVITY_STANDARD_THRESHOLD -> SensitivityPreset.STANDARD
        else -> SensitivityPreset.HIGH
    }

    fun seekIncrementPreset(seconds: Int): SeekIncrementPreset = SEEK_INCREMENTS.minBy { abs(it.seconds - seconds) }

    fun controllerAutoHidePreset(seconds: Int): ControllerAutoHidePreset {
        if (seconds <= NEVER_HIDE_CONTROLS_SECONDS) return ControllerAutoHidePreset.NEVER
        return AUTO_HIDE_OPTIONS.minBy { abs(it.seconds - seconds) }
    }

    fun longPressSpeedPreset(speed: Float): LongPressSpeedPreset = when {
        speed <= 2.5f -> LongPressSpeedPreset.TWO
        speed <= 3.5f -> LongPressSpeedPreset.THREE
        else -> LongPressSpeedPreset.FOUR
    }

    fun orientationPreset(orientation: ScreenOrientation): OrientationPreset = when (orientation) {
        ScreenOrientation.AUTOMATIC -> OrientationPreset.AUTOMATIC
        ScreenOrientation.LANDSCAPE,
        ScreenOrientation.LANDSCAPE_REVERSE,
        ScreenOrientation.LANDSCAPE_AUTO -> OrientationPreset.LANDSCAPE
        ScreenOrientation.PORTRAIT -> OrientationPreset.PORTRAIT
        ScreenOrientation.VIDEO_ORIENTATION -> OrientationPreset.VIDEO
    }

    fun subtitleSizePreset(size: Int): SubtitleTextSizePreset = SubtitleTextSizePreset.entries.minBy {
        abs(it.size - size)
    }

    fun newVideoThresholdPreset(days: Int): NewVideoThresholdPreset = NewVideoThresholdPreset.entries.minBy {
        abs(it.days - days)
    }

    fun thumbnailFramePositionPreset(position: Float): ThumbnailFramePositionPreset =
        ThumbnailFramePositionPreset.entries.minBy { abs(it.fraction - position) }

    val SUBTITLE_ENCODING_CODES = listOf("", "UTF-8", "GBK", "Big5", "UTF-16")
}

object LanguagePresets {
    const val AUTO = ""
    const val CHINESE = "zho"
    const val ENGLISH = "eng"
    const val JAPANESE = "jpn"
    const val KOREAN = "kor"
    const val SUBTITLE_NONE = PlayerPreferences.PREFERRED_SUBTITLE_LANGUAGE_NONE

    val AUDIO_OPTIONS = listOf(AUTO, CHINESE, ENGLISH, JAPANESE, KOREAN)
    val SUBTITLE_OPTIONS = listOf(AUTO, CHINESE, ENGLISH, JAPANESE, KOREAN, SUBTITLE_NONE)
}

enum class SensitivityPreset(val value: Float) {
    LOW(0.35f),
    STANDARD(0.50f),
    HIGH(0.80f),
}

enum class SeekIncrementPreset(val seconds: Int) {
    FIVE(5),
    TEN(10),
    FIFTEEN(15),
    THIRTY(30),
}

enum class ControllerAutoHidePreset(val seconds: Int) {
    THREE(3),
    FOUR(4),
    SIX(6),
    NEVER(PreferencePresets.NEVER_HIDE_CONTROLS_SECONDS),
}

enum class LongPressSpeedPreset(val speed: Float) {
    TWO(2f),
    THREE(3f),
    FOUR(4f),
}

enum class OrientationPreset(val orientation: ScreenOrientation) {
    AUTOMATIC(ScreenOrientation.AUTOMATIC),
    LANDSCAPE(ScreenOrientation.LANDSCAPE),
    PORTRAIT(ScreenOrientation.PORTRAIT),
    VIDEO(ScreenOrientation.VIDEO_ORIENTATION),
}

enum class SubtitleTextSizePreset(val size: Int) {
    SMALL(14),
    STANDARD(20),
    LARGE(28),
    EXTRA_LARGE(36),
}

enum class NewVideoThresholdPreset(val days: Int) {
    OFF(0),
    THREE_DAYS(3),
    SEVEN_DAYS(7),
    FOURTEEN_DAYS(14),
    THIRTY_DAYS(30),
}

enum class ThumbnailFramePositionPreset(val fraction: Float, val percent: Int) {
    TWENTY(0.20f, 20),
    THIRTY_THREE(0.33f, 33),
    FIFTY(0.50f, 50),
}
