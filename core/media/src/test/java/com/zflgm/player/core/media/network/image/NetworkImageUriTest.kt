package com.zflgm.player.core.media.network.image

import android.net.Uri
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NetworkImageUriTest {

    @Test
    fun `only SMB image uris are recognized`() {
        listOf(
            "smb://192.168.31.24/Media/pictures/a.jpg?cid=1",
            "smb://192.168.31.24/Media/pictures/B.JPEG",
            "smb://192.168.31.24/Media/pictures/c.PNG",
            "smb://192.168.31.24/Media/pictures/d.webp",
            "smb://192.168.31.24/share/trip/e.heic?cid=2",
        ).forEach { raw ->
            assertTrue(raw, isNetworkImageUri(Uri.parse(raw)))
        }
        listOf(
            "ftp://user:pass@host/photos/B.JPEG",
            "sftp://user@host/photos/c.PNG",
            "webdav://host/photos/d.webp",
            "webdavs://host/share/trip/e.heic?cid=2",
        ).forEach { raw ->
            assertFalse(raw, isNetworkImageUri(Uri.parse(raw)))
        }
    }

    @Test
    fun `queries and nested folders do not hide the image extension`() {
        val uri = Uri.parse("smb://192.168.31.24/Media/2026/12/photo.avif?cid=7&fp=abc")
        assertTrue(isNetworkImageUri(uri))
    }

    @Test
    fun `videos extensionless files and local or http uris are not network images`() {
        listOf(
            "smb://host/share/movie.mp4?cid=1",
            "smb://host/share/readme.txt",
            "smb://host/share/no_extension",
            "file:///sdcard/Pictures/a.jpg",
            "https://example.com/a.jpg",
            "content://media/external/images/1",
        ).forEach { raw ->
            assertFalse(raw, isNetworkImageUri(Uri.parse(raw)))
        }
    }
}
