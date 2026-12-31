package com.zflgm.player.feature.network.screens.gallery

/** Reading layout used by the full-screen image reader. */
enum class GalleryReadingMode {
    /** LocalViewer-style webtoon layout: images stacked vertically and filled to the screen width. */
    CONTINUOUS_VERTICAL,

    /** One image per screen, swiped horizontally. */
    HORIZONTAL_PAGER;

    fun toggled(): GalleryReadingMode = when (this) {
        CONTINUOUS_VERTICAL -> HORIZONTAL_PAGER
        HORIZONTAL_PAGER -> CONTINUOUS_VERTICAL
    }
}

/** Clamps a reader index into a valid range for a list with [size] images. */
internal fun normalizeGalleryIndex(index: Int, size: Int): Int =
    if (size <= 0) 0 else index.coerceIn(0, size - 1)
