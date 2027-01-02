package com.zflgm.player.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Size presets for the sidebar (navigation rail) buttons.
 *
 * Legacy serial names are preserved so preferences saved by older builds keep their relative size.
 */
@Serializable
enum class NavButtonSize {
    @SerialName("STANDARD")
    SMALL,

    @SerialName("LARGE")
    MEDIUM,

    @SerialName("EXTRA_LARGE")
    LARGE,
}
