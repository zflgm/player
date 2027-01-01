package com.zflgm.player.core.ui.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class GalleryReaderStateTest {

    @Test
    fun `reader mode button cycles vertical then horizontal then single then back`() {
        assertEquals(GalleryReadingMode.CONTINUOUS_VERTICAL, GalleryReadingMode.SINGLE.next())
        assertEquals(GalleryReadingMode.CONTINUOUS_HORIZONTAL, GalleryReadingMode.CONTINUOUS_VERTICAL.next())
        assertEquals(GalleryReadingMode.SINGLE, GalleryReadingMode.CONTINUOUS_HORIZONTAL.next())
        val start = GalleryReadingMode.CONTINUOUS_VERTICAL
        assertEquals(start, start.next().next().next())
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

    @Test
    fun `reader default mode is single photo`() {
        assertEquals(GalleryReadingMode.SINGLE, DEFAULT_GALLERY_READING_MODE)
    }

    @Test
    fun `reader bitmap limit scales with long screen side and stays within texture bound`() {
        assertEquals(7620, readerMaxBitmapSidePx(3048, 2032))
        assertEquals(7620, readerMaxBitmapSidePx(2032, 3048))
        assertEquals(6000, readerMaxBitmapSidePx(1080, 2400))
        assertEquals(4096, readerMaxBitmapSidePx(480, 800))
        assertEquals(8192, readerMaxBitmapSidePx(3840, 2160))
    }

    @Test
    fun `reader memory cache keys never collide across reader sizes or thumbnail uri key`() {
        val uri = "smb://192.168.31.24/photo.jpg?cid=3"
        val vertical = readerMemoryCacheKey(uri, 3048, 7620, 7620)
        val horizontal = readerMemoryCacheKey(uri, 7620, 2032, 7620)
        val single = readerMemoryCacheKey(uri, 3048, 2032, 7620)
        assertNotEquals(uri, vertical)
        assertNotEquals(vertical, horizontal)
        assertNotEquals(vertical, single)
        assertNotEquals(horizontal, single)
        assertEquals(vertical, readerMemoryCacheKey(uri, 3048, 7620, 7620))
    }
}
