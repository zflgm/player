package com.zflgm.player.core.media.network.clients

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NetworkPathSafetyTest {
    @Test
    fun `absolute remote paths keep their shape and reject traversal segments`() {
        assertEquals("/Media/Album", normalizeRemotePath("/Media/Album/"))
        assertEquals("/", normalizeRemotePath("/"))
        assertEquals("/Media/a/b", normalizeRemotePath("/Media//a\\b/"))
        assertEquals("Media/Album", normalizeRemotePath("Media/Album"))

        assertThrows(IllegalArgumentException::class.java) {
            normalizeRemotePath("/Media/../etc")
        }
        assertThrows(IllegalArgumentException::class.java) {
            normalizeRemotePath("/Media/.")
        }
        assertThrows(IllegalArgumentException::class.java) {
            normalizeRemotePath("/Media/./Album")
        }
    }

    @Test
    fun `relative remote paths collapse to empty for root and reject traversal`() {
        assertEquals("", normalizeRelativeRemotePath(""))
        assertEquals("", normalizeRelativeRemotePath("/"))
        assertEquals("Album/photo.jpg", normalizeRelativeRemotePath("/Album/photo.jpg"))
        assertEquals("a/b", normalizeRelativeRemotePath("a\\b/"))

        assertThrows(IllegalArgumentException::class.java) {
            normalizeRelativeRemotePath("Album/..")
        }
        assertThrows(IllegalArgumentException::class.java) {
            normalizeRelativeRemotePath("../Album")
        }
    }
}
