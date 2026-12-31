package com.zflgm.player.feature.network.screens.gallery

import org.junit.Assert.assertEquals
import org.junit.Test

class GalleryReaderStateTest {

    @Test
    fun `reader defaults to continuous vertical and toggles to continuous horizontal`() {
        assertEquals(GalleryReadingMode.CONTINUOUS_VERTICAL, GalleryReadingMode.CONTINUOUS_VERTICAL.toggled().toggled())
        assertEquals(GalleryReadingMode.CONTINUOUS_HORIZONTAL, GalleryReadingMode.CONTINUOUS_VERTICAL.toggled())
        assertEquals(GalleryReadingMode.CONTINUOUS_VERTICAL, GalleryReadingMode.CONTINUOUS_HORIZONTAL.toggled())
    }

    @Test
    fun `gallery index is clamped into the available image range`() {
        assertEquals(0, normalizeGalleryIndex(-1, 3))
        assertEquals(2, normalizeGalleryIndex(9, 3))
        assertEquals(1, normalizeGalleryIndex(1, 3))
    }

    @Test
    fun `empty gallery always normalizes to zero`() {
        assertEquals(0, normalizeGalleryIndex(5, 0))
        assertEquals(0, normalizeGalleryIndex(0, 0))
    }
}
