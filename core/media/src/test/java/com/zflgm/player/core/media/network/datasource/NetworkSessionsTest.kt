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

        val first = sessions.target("ftp://192.168.1.10/clip.mp4".toUri())
        val second = sessions.target("ftp://192.168.1.11/clip.mp4".toUri())

        assertNotSame(first.client, second.client)
        assertEquals(2, created.size)
    }

    @Test
    fun `ad hoc URIs on the same host reuse the pooled client`() = runTest {
        val created = mutableListOf<NetworkConnection>()
        val sessions = sessions(created)

        val first = sessions.target("ftp://192.168.1.10/clip.mp4".toUri())
        val second = sessions.target("ftp://192.168.1.10/other.mp4".toUri())

        assertSame(first.client, second.client)
        assertEquals(1, created.size)
    }

    private fun sessions(created: MutableList<NetworkConnection>) = NetworkSessions(
        resolver = NetworkConnectionResolver { error("saved connections are not used") },
        clientFactory = NetworkClientFactory { connection ->
            created += connection
            FakeClient()
        },
    )

    private class FakeClient : NetworkClient {
        override val rootPath: String = ""

        override suspend fun connect(): Result<Unit> = Result.success(Unit)

        override suspend fun disconnect() = Unit

        override fun isConnected(): Boolean = true

        override suspend fun listFiles(path: String): Result<List<NetworkFile>> =
            Result.success(emptyList())

        override suspend fun fileSize(path: String): Long = 0L

        override suspend fun openStream(path: String, offset: Long): InputStream =
            ByteArrayInputStream(ByteArray(0))
    }
}
