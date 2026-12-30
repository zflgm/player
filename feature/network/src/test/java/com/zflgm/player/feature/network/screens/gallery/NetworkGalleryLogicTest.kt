package com.zflgm.player.feature.network.screens.gallery

import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import com.zflgm.player.core.model.NetworkProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NetworkGalleryLogicTest {

    @Test
    fun `gallery images include only images sorted naturally and built with the connection id`() {
        val connection = connection()
        val images = buildGalleryImages(
            connection = connection,
            files = listOf(
                NetworkFile("Subfolder", "Photos/Subfolder", true),
                NetworkFile("photo 10.jpg", "Photos/photo 10.jpg", false),
                NetworkFile("photo 2.JPG", "Photos/photo 2.JPG", false),
                NetworkFile("clip.mp4", "Photos/clip.mp4", false),
                NetworkFile("notes.txt", "Photos/notes.txt", false),
                NetworkFile("last.webp", "Photos/last.webp", false),
            ),
        )

        assertEquals(listOf("last.webp", "photo 2.JPG", "photo 10.jpg"), images.map { it.name })
        assertEquals("Photos/photo 2.JPG", images[1].path)
        assertEquals("smb", images[1].uri.scheme)
        assertEquals("7", images[1].uri.getQueryParameter("cid"))
        assertEquals("/Photos/photo%202.JPG", images[1].uri.encodedPath)
    }

    @Test
    fun `start index matches the tapped image by path and falls back to the first image`() {
        val connection = connection()
        val images = buildGalleryImages(
            connection = connection,
            files = listOf(
                NetworkFile("a.jpg", "Photos/a.jpg", false),
                NetworkFile("b.jpg", "Photos/b.jpg", false),
                NetworkFile("c.jpg", "Photos/c.jpg", false),
            ),
        )

        assertEquals(1, galleryStartIndex(images, "Photos/b.jpg"))
        assertEquals(0, galleryStartIndex(images, "Photos/missing.jpg"))
        assertEquals(0, galleryStartIndex(emptyList(), "Photos/b.jpg"))
    }

    @Test
    fun `gallery skips folders and non-image files when the folder is empty`() {
        val images = buildGalleryImages(
            connection = connection(),
            files = listOf(
                NetworkFile("Subfolder", "Photos/Subfolder", true),
                NetworkFile("clip.mp4", "Photos/clip.mp4", false),
            ),
        )

        assertTrue(images.isEmpty())
        assertEquals(0, galleryStartIndex(images, "Photos/clip.mp4"))
    }

    private fun connection() = NetworkConnection(
        id = 7,
        name = "Media server",
        protocol = NetworkProtocol.SMB,
        host = "192.168.31.24",
        username = "media",
        password = "secret",
        path = "Media",
    )
}
