package com.zflgm.player.core.ui.gallery

import android.net.Uri
import kotlin.math.roundToInt

/** Reading layout used by the full-screen image reader. */
enum class GalleryReadingMode {
    /** LocalViewer-style webtoon layout: images stacked vertically and filled to the screen width. */
    CONTINUOUS_VERTICAL,

    /** LocalViewer-style sideways strip: images placed edge to edge and scrolled horizontally. */
    CONTINUOUS_HORIZONTAL,

    /** One photo per screen, swiped left/right, with double-tap zoom and drag to pan. */
    SINGLE;

    /** The top-bar button cycles single photo -> continuous vertical -> continuous horizontal. */
    fun next(): GalleryReadingMode = when (this) {
        CONTINUOUS_VERTICAL -> CONTINUOUS_HORIZONTAL
        CONTINUOUS_HORIZONTAL -> SINGLE
        SINGLE -> CONTINUOUS_VERTICAL
    }
}

/** New reader sessions open in single-photo mode; the top-bar button switches to the other layouts. */
internal val DEFAULT_GALLERY_READING_MODE = GalleryReadingMode.SINGLE

/** One image shown by [GalleryReaderView]. */
data class GalleryImageItem(
    val path: String,
    val name: String,
    val uri: Uri,
)

/** State shared by the network read-only preview and the playlist image reader. */
data class GalleryReaderUiState(
    val title: String = "",
    val images: List<GalleryImageItem> = emptyList(),
    val startIndex: Int = 0,
    val isLoading: Boolean = true,
    val error: String? = null,
    val isDeleting: Boolean = false,
    val canDelete: Boolean = false,
)

/** Clamps a reader index into a valid range for a list with [size] images. */
internal fun normalizeGalleryIndex(index: Int, size: Int): Int =
    if (size <= 0) 0 else index.coerceIn(0, size - 1)

/**
 * Largest bitmap side the full-screen reader may decode to.
 *
 * Coil defaults to a 4096px limit, which downsizes normal portrait photos in the vertical strip
 * and wide photos in the horizontal strip long before they reach the screen. Scale the limit with
 * the device's long screen side (capped at a texture-friendly 8192px) so common ratios stay sharp
 * without allowing unbounded bitmaps.
 */
internal fun readerMaxBitmapSidePx(screenWidthPx: Int, screenHeightPx: Int): Int {
    val longScreenSidePx = maxOf(screenWidthPx, screenHeightPx)
    val scaled = (longScreenSidePx * READER_BITMAP_SIDE_FACTOR).roundToInt()
    return scaled.coerceIn(READER_MIN_BITMAP_SIDE_PX, READER_MAX_BITMAP_SIDE_PX)
}

/**
 * Coil keys URI-backed memory cache entries by the URI alone. Without a reader-specific key a
 * full-screen request can reuse the tiny grid thumbnail already cached for the same URI (or the
 * grid can overwrite the reader's bitmap), which makes full-screen images look like enlarged
 * thumbnails even though the original bytes were fetched correctly.
 */
internal fun readerMemoryCacheKey(
    uri: String,
    widthPx: Int,
    heightPx: Int,
    maxBitmapSidePx: Int,
): String = "$uri|reader|${widthPx}x$heightPx|max=$maxBitmapSidePx"

private const val READER_MIN_BITMAP_SIDE_PX = 4096
private const val READER_MAX_BITMAP_SIDE_PX = 8192
private const val READER_BITMAP_SIDE_FACTOR = 2.5f
