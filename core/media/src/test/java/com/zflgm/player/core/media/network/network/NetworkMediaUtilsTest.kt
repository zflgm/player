package com.zflgm.player.core.media.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkMediaUtilsTest {

    @Test
    fun `video extensions keep their existing classification`() {
        assertEquals(NetworkMediaKind.VIDEO, networkMediaKind("movie.mp4"))
        assertEquals(NetworkMediaKind.VIDEO, networkMediaKind("EPISODE.MKV"))
        assertTrue(isNetworkVideoFile("clip.webm"))
    }

    @Test
    fun `image extensions are recognized case insensitively`() {
        val names = listOf(
            "a.jpg", "b.JPEG", "c.png", "d.webp", "e.gif", "f.bmp", "g.avif", "h.heic", "i.HEIF",
        )

        names.forEach { name ->
            assertEquals(name, NetworkMediaKind.IMAGE, networkMediaKind(name))
            assertTrue(name, isNetworkImageFile(name))
            assertTrue(name, isSupportedNetworkMediaFile(name))
        }
    }

    @Test
    fun `unknown and extensionless files are other`() {
        assertEquals(NetworkMediaKind.OTHER, networkMediaKind("readme.txt"))
        assertEquals(NetworkMediaKind.OTHER, networkMediaKind("no_extension"))
        assertEquals(NetworkMediaKind.OTHER, networkMediaKind("picture.jpg.exe"))
        assertFalse(isSupportedNetworkMediaFile("readme.txt"))
        assertFalse(isNetworkImageFile("poster.mp4"))
    }

    @Test
    fun `image mime types match the extension`() {
        assertEquals("image/jpeg", networkImageMimeType("a.JPG"))
        assertEquals("image/png", networkImageMimeType("a.png"))
        assertEquals("image/webp", networkImageMimeType("a.webp"))
        assertEquals("image/gif", networkImageMimeType("a.gif"))
        assertEquals("image/bmp", networkImageMimeType("a.bmp"))
        assertEquals("image/avif", networkImageMimeType("a.avif"))
        assertEquals("image/heif", networkImageMimeType("a.heic"))
    }
}
