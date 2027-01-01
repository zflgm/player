package com.zflgm.player.core.media.network.datasource

import android.net.Uri
import androidx.media3.datasource.DataSpec
import com.zflgm.player.core.media.network.NetworkClient
import com.zflgm.player.core.media.network.NetworkClientFactory
import com.zflgm.player.core.media.network.NetworkConnectionResolver
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.RandomAccessNetworkClient
import com.zflgm.player.core.media.network.RandomAccessReader
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import com.zflgm.player.core.model.NetworkProtocol
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NetworkVideoReuseTest {

    private val data = ByteArray(4096) { (it % 251).toByte() }

    @Test
    fun `seeking reuses the same dedicated SMB handle and keeps playback marked until release`() = runTest {
        val created = AtomicInteger(0)
        val disconnects = AtomicInteger(0)
        val sessions = NetworkSessions(
            resolver = NetworkConnectionResolver { id -> if (id == CONNECTION.id) CONNECTION else null },
            clientFactory = NetworkClientFactory {
                created.incrementAndGet()
                FakeSmbClient(data, disconnects)
            },
        )
        val windows = NetworkVideoWindows(sessions)
        val first = NetworkDataSource(sessions, windows)
        val second = NetworkDataSource(sessions, windows)

        first.open(spec(0))
        val head = ByteArray(16)
        assertEquals(16, first.read(head, 0, 16))
        assertArrayEquals(data.copyOfRange(0, 16), head)
        assertTrue(sessions.isPlaybackActive())
        first.close()

        // A seek is a new Media3 DataSource; it must land on the same SMB client/handle.
        second.open(spec(2000))
        val tail = ByteArray(32)
        assertEquals(32, second.read(tail, 0, 32))
        assertArrayEquals(data.copyOfRange(2000, 2032), tail)
        second.close()

        assertEquals(1, created.get())
        assertTrue(sessions.isPlaybackActive())
        assertTrue(disconnects.get() == 0)

        windows.release()
        assertFalse(sessions.isPlaybackActive())
        assertEquals(1, disconnects.get())
    }

    @Test
    fun `preloading another video keeps the playing video's window alive`() = runTest {
        val created = AtomicInteger(0)
        val disconnects = AtomicInteger(0)
        val sessions = NetworkSessions(
            resolver = NetworkConnectionResolver { id -> if (id == CONNECTION.id) CONNECTION else null },
            clientFactory = NetworkClientFactory {
                created.incrementAndGet()
                FakeSmbClient(data, disconnects)
            },
        )
        val windows = NetworkVideoWindows(sessions)
        val playing = NetworkDataSource(sessions, windows)
        val preload = NetworkDataSource(sessions, windows)

        playing.open(spec(0))
        val a = ByteArray(8)
        assertEquals(8, playing.read(a, 0, 8))

        preload.open(spec(3000, OTHER_URI))
        val b = ByteArray(8)
        assertEquals(8, preload.read(b, 0, 8))

        // The first window must still serve its in-flight playback after the second URI opened.
        val a2 = ByteArray(8)
        assertEquals(8, playing.read(a2, 0, 8))
        assertArrayEquals(data.copyOfRange(8, 16), a2)

        playing.close()
        preload.close()
        assertEquals(2, created.get())
        windows.release()
        assertEquals(2, disconnects.get())
    }

    @Test
    fun `a seek after Media3 interrupts the old read reuses the same SMB handle`() = runTest {
        val created = AtomicInteger(0)
        val opens = AtomicInteger(0)
        val disconnects = AtomicInteger(0)
        val entered = java.util.concurrent.CountDownLatch(1)
        val loaderThread = java.util.concurrent.atomic.AtomicReference<Thread>()
        val calls = AtomicInteger(0)
        val sessions = NetworkSessions(
            resolver = NetworkConnectionResolver { id -> if (id == CONNECTION.id) CONNECTION else null },
            clientFactory = NetworkClientFactory {
                created.incrementAndGet()
                object : NetworkClient, RandomAccessNetworkClient {
                    override val rootPath: String = ""
                    override suspend fun connect(): Result<Unit> = Result.success(Unit)
                    override suspend fun disconnect() {
                        disconnects.incrementAndGet()
                    }
                    override fun isConnected(): Boolean = true
                    override suspend fun listFiles(path: String): Result<List<NetworkFile>> =
                        Result.success(emptyList())
                    override suspend fun fileSize(path: String): Long = data.size.toLong()
                    override suspend fun openStream(path: String, offset: Long): InputStream =
                        data.inputStream().let { it.skip(offset); it }
                    override suspend fun deleteFile(path: String): Result<Unit> = Result.success(Unit)
                    override suspend fun openRandomAccess(path: String): RandomAccessReader {
                        opens.incrementAndGet()
                        return object : RandomAccessReader {
                            override val size: Long = data.size.toLong()
                            override fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
                                if (calls.getAndIncrement() == 0) {
                                    loaderThread.set(Thread.currentThread())
                                    entered.countDown()
                                    try {
                                        java.util.concurrent.CountDownLatch(1).await()
                                    } catch (ie: InterruptedException) {
                                        Thread.currentThread().interrupt()
                                        throw java.io.IOException("SMB read failed", ie)
                                    }
                                }
                                val n = minOf(length.toLong(), data.size - offset).toInt()
                                System.arraycopy(data, offset.toInt(), buffer, bufferOffset, n)
                                return n
                            }
                            override fun close() = Unit
                        }
                    }
                }
            },
        )
        val windows = NetworkVideoWindows(sessions)
        val first = NetworkDataSource(sessions, windows)
        val second = NetworkDataSource(sessions, windows)
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            // Media3's Loader interrupts the old read before the next DataSource opens. That old
            // read fails on an interrupted thread while the window epoch is still unchanged.
            first.open(spec(0))
            val oldRead = executor.submit<Int> { first.read(ByteArray(16), 0, 16) }
            assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS))
            loaderThread.get().interrupt()
            val failure = try {
                oldRead.get(2, java.util.concurrent.TimeUnit.SECONDS)
                null
            } catch (e: java.util.concurrent.ExecutionException) {
                e.cause
            }
            assertTrue("cancelled read must surface IOException, not EOF", failure is java.io.IOException)
            first.close()

            second.open(spec(2000))
            val tail = ByteArray(32)
            assertEquals(32, second.read(tail, 0, 32))
            assertArrayEquals(data.copyOfRange(2000, 2032), tail)
            second.close()

            assertEquals("window must be reused, not rebuilt", 1, created.get())
            assertEquals("the SMB random reader must not be reopened", 1, opens.get())
            assertEquals(0, disconnects.get())
        } finally {
            executor.shutdownNow()
            windows.release()
        }
        assertEquals(1, disconnects.get())
    }

    @Test
    fun `prewarm opens the dedicated video channel once and acquire reuses it`() = runTest {
        val created = AtomicInteger(0)
        val disconnects = AtomicInteger(0)
        val sessions = NetworkSessions(
            resolver = NetworkConnectionResolver { id -> if (id == CONNECTION.id) CONNECTION else null },
            clientFactory = NetworkClientFactory {
                created.incrementAndGet()
                FakeSmbClient(data, disconnects)
            },
        )
        val windows = NetworkVideoWindows(sessions)
        try {
            windows.prewarm(URI)
            windows.prewarm(URI)
            assertEquals("prewarm must create the dedicated channel once", 1, created.get())
            val window = windows.acquire(URI)!!
            assertEquals("acquire must reuse the prewarmed channel", 1, created.get())
            assertEquals(1, window.activeReaderCount())
            window.releaseReader()
        } finally {
            windows.release()
        }
        assertEquals(1, disconnects.get())
    }

    @Test
    fun `reopening a data source without close releases the old reader pin`() = runTest {
        val sessions = NetworkSessions(
            resolver = NetworkConnectionResolver { id -> if (id == CONNECTION.id) CONNECTION else null },
            clientFactory = NetworkClientFactory { FakeSmbClient(data, AtomicInteger(0)) },
        )
        val windows = NetworkVideoWindows(sessions)
        val source = NetworkDataSource(sessions, windows)
        try {
            source.open(spec(0))
            val shared = windows.acquire(URI)!!
            assertEquals(2, shared.activeReaderCount())
            shared.releaseReader()

            source.open(spec(100))
            assertEquals(1, shared.activeReaderCount())
            source.close()
            assertEquals(0, shared.activeReaderCount())
        } finally {
            source.close()
            windows.release()
        }
    }

    @Test
    fun `unknown channel size falls back instead of throwing`() = runTest {
        val created = AtomicInteger(0)
        val disconnects = AtomicInteger(0)
        val readerCloses = AtomicInteger(0)
        val sessions = NetworkSessions(
            resolver = NetworkConnectionResolver { id -> if (id == CONNECTION.id) CONNECTION else null },
            clientFactory = NetworkClientFactory {
                created.incrementAndGet()
                object : NetworkClient, RandomAccessNetworkClient {
                    override val rootPath: String = ""
                    override suspend fun connect(): Result<Unit> = Result.success(Unit)
                    override suspend fun disconnect() {
                        disconnects.incrementAndGet()
                    }
                    override fun isConnected(): Boolean = true
                    override suspend fun listFiles(path: String): Result<List<NetworkFile>> =
                        Result.success(emptyList())
                    override suspend fun fileSize(path: String): Long = -1L
                    override suspend fun openStream(path: String, offset: Long): InputStream =
                        data.inputStream().let { it.skip(offset); it }
                    override suspend fun deleteFile(path: String): Result<Unit> = Result.success(Unit)
                    override suspend fun openRandomAccess(path: String): RandomAccessReader =
                        object : RandomAccessReader {
                            override val size: Long = -1L
                            override fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int = -1
                            override fun close() {
                                readerCloses.incrementAndGet()
                            }
                        }
                }
            },
        )
        val windows = NetworkVideoWindows(sessions)
        try {
            assertNull(windows.acquire(URI))
            assertEquals(1, created.get())
            assertEquals(1, readerCloses.get())
            assertEquals(1, disconnects.get())
        } finally {
            windows.release()
        }
    }

    @Test
    fun `active readers pin their windows when more than three videos open`() = runTest {
        val created = AtomicInteger(0)
        val disconnects = AtomicInteger(0)
        val sessions = NetworkSessions(
            resolver = NetworkConnectionResolver { id -> if (id == CONNECTION.id) CONNECTION else null },
            clientFactory = NetworkClientFactory {
                created.incrementAndGet()
                FakeSmbClient(data, disconnects)
            },
        )
        val windows = NetworkVideoWindows(sessions)
        val sources = (1..4).map { index ->
            NetworkDataSource(sessions, windows).also { it.open(spec(0, uriFor(index))) }
        }
        try {
            assertEquals(4, created.get())
            assertEquals("active windows must not be evicted", 0, disconnects.get())
        } finally {
            sources.forEach { it.close() }
            windows.release()
        }
        assertEquals(4, disconnects.get())
    }

    private fun uriFor(index: Int): Uri = NetworkUri.build(CONNECTION, "Movies/item$index.mkv")

    private fun spec(position: Long, uri: Uri = URI) = DataSpec.Builder()
        .setUri(uri)
        .setPosition(position)
        .build()

    private class FakeSmbClient(
        private val data: ByteArray,
        private val disconnects: AtomicInteger,
    ) : NetworkClient, RandomAccessNetworkClient {
        override val rootPath: String = ""

        override suspend fun connect(): Result<Unit> = Result.success(Unit)
        override suspend fun disconnect() {
            disconnects.incrementAndGet()
        }
        override fun isConnected(): Boolean = true
        override suspend fun listFiles(path: String): Result<List<NetworkFile>> = Result.success(emptyList())
        override suspend fun fileSize(path: String): Long = data.size.toLong()
        override suspend fun openStream(path: String, offset: Long): InputStream =
            data.inputStream().let { it.skip(offset); it }
        override suspend fun deleteFile(path: String): Result<Unit> = Result.success(Unit)

        override suspend fun openRandomAccess(path: String): RandomAccessReader = object : RandomAccessReader {
            override val size: Long = data.size.toLong()
            override fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
                if (offset >= data.size) return 0
                val n = minOf(length.toLong(), data.size - offset).toInt()
                System.arraycopy(data, offset.toInt(), buffer, bufferOffset, n)
                return n
            }
            override fun close() = Unit
        }
    }

    private companion object {
        val CONNECTION = NetworkConnection(
            id = 7,
            name = "NAS",
            protocol = NetworkProtocol.SMB,
            host = "192.168.1.10",
        )
        val URI: Uri = NetworkUri.build(CONNECTION, "Movies/4k.mkv")
        val OTHER_URI: Uri = NetworkUri.build(CONNECTION, "Movies/other.mkv")
    }
}
