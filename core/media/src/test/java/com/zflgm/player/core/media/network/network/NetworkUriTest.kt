package com.zflgm.player.core.media.network

import androidx.core.net.toUri
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The playback uri is the media id the player stores playback position and history against, so a
 * client path must survive the round trip byte for byte.
 */
@RunWith(RobolectricTestRunner::class)
class NetworkUriTest {

    @Test
    fun `smb path stays relative to the share`() {
        assertRoundTrip(NetworkProtocol.SMB, "Movies/ep.mkv")
    }

    @Test
    fun `smb file at the share root stays relative`() {
        assertRoundTrip(NetworkProtocol.SMB, "ep.mkv")
    }

    @Test
    fun `paths needing encoding survive the round trip`() {
        assertRoundTrip(NetworkProtocol.SMB, "Shared #1/电影 (2024)/a+b.mkv")
    }

    @Test
    fun `uri is stable across calls`() {
        val connection = connection(NetworkProtocol.SMB)
        assertEquals(NetworkUri.build(connection, "a/b.mkv"), NetworkUri.build(connection, "a/b.mkv"))
    }

    @Test
    fun `snapshot source remembers its folder and whether subfolders were scanned`() {
        val source = NetworkUri.snapshotSource(connection(NetworkProtocol.SMB), "Movies/Shows", recursive = false).toUri()
        assertEquals("Movies/Shows", NetworkUri.filePathOf(source))
        assertFalse(NetworkUri.isRecursiveSnapshot(source))
    }

    @Test
    fun `snapshot source without the subfolders parameter still scans them`() {
        val source = NetworkUri.build(connection(NetworkProtocol.SMB), "Movies").buildUpon()
            .appendQueryParameter("subdirs", "true")
            .build()
        assertTrue(NetworkUri.isRecursiveSnapshot(source))
        val bare = NetworkUri.build(connection(NetworkProtocol.SMB), "Movies")
        assertTrue(NetworkUri.isRecursiveSnapshot(bare))
    }

    @Test
    fun `connections to the same host stay distinct`() {
        val first = connection(NetworkProtocol.SMB, id = 1)
        val second = connection(NetworkProtocol.SMB, id = 2)
        val firstUri = NetworkUri.build(first, "a.mkv")
        val secondUri = NetworkUri.build(second, "a.mkv")
        assertTrue(firstUri != secondUri)
        assertEquals(1L, NetworkUri.connectionIdOf(firstUri))
        assertEquals(2L, NetworkUri.connectionIdOf(secondUri))
    }

    @Test
    fun `port is included only when the connection sets one`() {
        assertFalse(NetworkUri.build(connection(NetworkProtocol.SMB), "a.mkv").toString().contains(":445"))
        assertTrue(
            NetworkUri.build(connection(NetworkProtocol.SMB).copy(port = 4450), "a.mkv")
                .toString().contains(":4450"),
        )
    }

    @Test
    fun `last path segment is the file name so the player can title the item`() {
        val uri = NetworkUri.build(connection(NetworkProtocol.SMB), "Movies/Shows/ep.mkv")
        assertEquals("ep.mkv", uri.lastPathSegment)
    }

    @Test
    fun `network uris are recognised and local ones are not`() {
        assertTrue(NetworkUri.isNetworkUri("smb://host/share/a.mkv".toUri()))
        assertFalse(NetworkUri.isNetworkUri("content://media/1".toUri()))
        assertFalse(NetworkUri.isNetworkUri("ftp://host/a.mkv".toUri()))
        assertFalse(NetworkUri.isNetworkUri("sftp://host/a.mkv".toUri()))
        assertFalse(NetworkUri.isNetworkUri("webdav://host/a.mkv".toUri()))
    }

    @Test
    fun `a uri without a connection id is rejected`() {
        assertNull(NetworkUri.connectionIdOf("smb://host/share/a.mkv".toUri()))
    }

    @Test
    fun `removed protocol schemes no longer resolve`() {
        assertNull(NetworkUri.adHocTargetOf("ftp://user:pass@host/dir/clip.mp4".toUri()))
        assertNull(NetworkUri.adHocTargetOf("sftp://user:pass@host/dir/clip.mp4".toUri()))
        assertNull(NetworkUri.adHocTargetOf("webdav://user:pass@host/dir/clip.mp4".toUri()))
        assertNull(NetworkUri.adHocTargetOf("webdavs://user:pass@host/dir/clip.mp4".toUri()))
    }

    @Test
    fun `ad-hoc smb uri puts the first segment in the share and the rest in the path`() {
        val target = NetworkUri.adHocTargetOf("smb://user:pass@192.168.1.24/Media/Movies/a.mkv".toUri())!!
        assertEquals(NetworkProtocol.SMB, target.connection.protocol)
        assertEquals("Media", target.connection.path)
        assertEquals("Movies/a.mkv", target.filePath)
        assertEquals("user", target.connection.username)
        assertEquals("pass", target.connection.password)
    }

    @Test
    fun `ad-hoc uri takes credentials and port from the uri`() {
        val target = NetworkUri.adHocTargetOf("smb://alice:s3cret@host:4450/share/dir/clip.mp4".toUri())!!
        assertEquals("alice", target.connection.username)
        assertEquals("s3cret", target.connection.password)
        assertEquals(4450, target.connection.port)
        assertEquals("clip.mp4", target.filePath.substringAfterLast('/'))
    }

    @Test
    fun `ad-hoc uri with a username but no password stays usable`() {
        val target = NetworkUri.adHocTargetOf("smb://guest@host/share/a.mkv".toUri())!!
        assertEquals("guest", target.connection.username)
        assertEquals("", target.connection.password)
    }

    @Test
    fun `ad-hoc smb uri naming only a share has no file to play`() {
        assertNull(NetworkUri.adHocTargetOf("smb://host/share".toUri()))
    }

    @Test
    fun `uris that name no file or no host are rejected`() {
        assertNull(NetworkUri.adHocTargetOf("smb:///share/a.mkv".toUri()))
        assertNull(NetworkUri.adHocTargetOf("smb://host".toUri()))
        assertNull(NetworkUri.adHocTargetOf("smb://host/share/".toUri()))
    }

    @Test
    fun `saved uri keeps the connection id in its query`() {
        val saved = NetworkUri.build(connection(NetworkProtocol.SMB, id = 9), "share/a.mkv")
        assertEquals(9L, NetworkUri.connectionIdOf(saved))
    }

    @Test
    fun `sanitize strips credentials and keeps playback resolvable`() {
        val sanitized = NetworkUri.sanitizeForTransport("smb://alice:s3cret@host/share/a.mkv".toUri())
        assertFalse(sanitized.toString().contains("alice"))
        assertFalse(sanitized.toString().contains("s3cret"))
        val target = NetworkUri.adHocTargetOf(sanitized)!!
        assertEquals("alice", target.connection.username)
        assertEquals("s3cret", target.connection.password)
        assertEquals("share", target.connection.path)
        assertEquals("a.mkv", target.filePath)
    }

    @Test
    fun `sanitize is idempotent`() {
        val once = NetworkUri.sanitizeForTransport("smb://alice:s3cret@host/share/a.mkv".toUri())
        val twice = NetworkUri.sanitizeForTransport(once)
        assertEquals(once, twice)
    }

    @Test
    fun `a sanitized uri whose session is gone resolves to nothing`() {
        val clean = "smb://host/share/a.mkv".toUri().buildUpon()
            .appendQueryParameter("sid", "missing-session")
            .build()
        assertNull(NetworkUri.adHocTargetOf(clean))
    }

    @Test
    fun `parent folder source points at the folder holding the file`() {
        val file = NetworkUri.build(connection(NetworkProtocol.SMB, id = 3), "Movies/Shows/ep.mkv")
        val folder = NetworkUri.parentFolderSourceOf(file)!!.toUri()
        assertEquals("Movies/Shows", NetworkUri.filePathOf(folder))
        assertEquals(3L, NetworkUri.connectionIdOf(folder))
        assertFalse(NetworkUri.isRecursiveSnapshot(folder))
    }

    @Test
    fun `a file at the share root has no folder to refresh`() {
        val file = NetworkUri.build(connection(NetworkProtocol.SMB, id = 3), "ep.mkv")
        assertNull(NetworkUri.parentFolderSourceOf(file))
    }

    @Test
    fun `an ad-hoc uri names no saved connection to refresh`() {
        assertNull(NetworkUri.parentFolderSourceOf("smb://user:pass@host/share/Movies/ep.mkv".toUri()))
    }

    private fun assertRoundTrip(protocol: NetworkProtocol, path: String) {
        val connection = connection(protocol)
        val uri = NetworkUri.build(connection, path)
        assertEquals(path, NetworkUri.filePathOf(uri, protocol))
    }

    private fun connection(protocol: NetworkProtocol, id: Long = 7) = NetworkConnection(
        id = id,
        name = "NAS",
        protocol = protocol,
        host = "192.168.1.10",
        path = "share",
        username = "guest",
    )
}
