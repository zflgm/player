package com.zflgm.player.core.media.network.datasource

import androidx.core.net.toUri
import com.zflgm.player.core.media.network.NetworkClient
import com.zflgm.player.core.media.network.NetworkClientFactory
import com.zflgm.player.core.media.network.NetworkConnectionResolver
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NetworkSessionsTest {

    @Test
    fun `ad hoc URIs on different hosts get separate pooled clients`() = runTest {
        val created = mutableListOf<NetworkConnection>()
        val sessions = sessions(created)

        val first = sessions.target("smb://192.168.1.10/share/clip.mp4".toUri())
        val second = sessions.target("smb://192.168.1.11/share/clip.mp4".toUri())

        assertNotSame(first.client, second.client)
        assertEquals(2, created.size)
    }

    @Test
    fun `ad hoc URIs on the same host reuse the pooled client`() = runTest {
        val created = mutableListOf<NetworkConnection>()
        val sessions = sessions(created)

        val first = sessions.target("smb://192.168.1.10/share/clip.mp4".toUri())
        val second = sessions.target("smb://192.168.1.10/share/other.mp4".toUri())

        assertSame(first.client, second.client)
        assertEquals(1, created.size)
    }

    /**
     * Reading happens on a stream the pool already handed out, so a playing client never touches the
     * access order again and always looks like the eldest entry. Evicting it closes the SMB tree
     * connect under the reader, which reaches the user as "Source error" once the buffer runs dry.
     */
    @Test
    fun `a client with an open stream is never evicted`() = runTest {
        val created = mutableListOf<NetworkConnection>()
        val sessions = sessions(created)

        val playing = sessions.target("smb://192.168.1.10/share/a.mp4".toUri())
        sessions.retain(playing.client)

        // Three more connections than the pool keeps, all opened after the one that is playing.
        sessions.target("smb://192.168.1.11/share/b.mp4".toUri())
        sessions.target("smb://192.168.1.12/share/c.mp4".toUri())
        sessions.target("smb://192.168.1.13/share/d.mp4".toUri())

        val again = sessions.target("smb://192.168.1.10/share/a.mp4".toUri())

        assertSame(playing.client, again.client)
    }

    /** The guard must not keep a client forever: once its stream ends it is evictable again. */
    @Test
    fun `an idle client is evicted when the pool is full`() = runTest {
        val created = mutableListOf<NetworkConnection>()
        val sessions = sessions(created)

        val first = sessions.target("smb://192.168.1.10/share/a.mp4".toUri())
        sessions.target("smb://192.168.1.11/share/b.mp4".toUri())
        sessions.target("smb://192.168.1.12/share/c.mp4".toUri())
        sessions.target("smb://192.168.1.13/share/d.mp4".toUri())

        val again = sessions.target("smb://192.168.1.10/share/a.mp4".toUri())

        assertNotSame(first.client, again.client)
    }

    @Test
    fun `delete goes to the pooled client of the URI's own host`() = runTest {
        val deleted = mutableListOf<String>()
        val sessions = NetworkSessions(
            resolver = NetworkConnectionResolver { error("saved connections are not used") },
            clientFactory = NetworkClientFactory { FakeClient(deleted) },
        )

        val result = sessions.delete("smb://192.168.1.10/share/Shows/Episode.mp4".toUri())

        assertEquals(Result.success(Unit), result)
        assertEquals(listOf("Shows/Episode.mp4"), deleted)
    }

    @Test
    fun `delete reports the server's refusal instead of pretending it worked`() = runTest {
        val sessions = NetworkSessions(
            resolver = NetworkConnectionResolver { error("saved connections are not used") },
            clientFactory = NetworkClientFactory {
                FakeClient(mutableListOf(), failure = IllegalStateException("550 Permission denied"))
            },
        )

        val result = sessions.delete("smb://192.168.1.10/share/Shows/Episode.mp4".toUri())

        assertEquals("550 Permission denied", result.exceptionOrNull()?.message)
    }

    private fun sessions(created: MutableList<NetworkConnection>) = NetworkSessions(
        resolver = NetworkConnectionResolver { error("saved connections are not used") },
        clientFactory = NetworkClientFactory { connection ->
            created += connection
            FakeClient()
        },
    )

    private class FakeClient(
        private val deleted: MutableList<String> = mutableListOf(),
        private val failure: Throwable? = null,
    ) : NetworkClient {
        override val rootPath: String = ""

        override suspend fun connect(): Result<Unit> = Result.success(Unit)

        override suspend fun disconnect() = Unit

        override fun isConnected(): Boolean = true

        override suspend fun listFiles(path: String): Result<List<NetworkFile>> =
            Result.success(emptyList())

        override suspend fun fileSize(path: String): Long = 0L

        override suspend fun openStream(path: String, offset: Long): InputStream =
            ByteArrayInputStream(ByteArray(0))

        override suspend fun deleteFile(path: String): Result<Unit> {
            if (failure != null) return Result.failure(failure)
            deleted += path
            return Result.success(Unit)
        }
    }
}
