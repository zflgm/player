package com.zflgm.player.core.model

/**
 * Global text scale options for the app UI. Only sp text sizes are scaled — dp icons, buttons and
 * spacing stay untouched.
 */
enum class UiFontSize(val scale: Float) {
    SMALL(0.90f),
    STANDARD(1.00f),
    LARGE(1.12f),
    EXTRA_LARGE(1.26f),
}
