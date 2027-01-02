package com.zflgm.player.core.media.network.image

import android.net.Uri
import com.zflgm.player.core.media.network.NetworkClient
import com.zflgm.player.core.media.network.NetworkClientFactory
import com.zflgm.player.core.media.network.NetworkConnectionResolver
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.datasource.NetworkOperationPriority
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import com.zflgm.player.core.model.NetworkProtocol
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NetworkImageRepositoryTest {
    private lateinit var directory: File

    @Before
    fun setUp() {
        directory = Files.createTempDirectory("network-image-repository").toFile()
    }

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun originalRequestDownloadsOnceAndReusesDiskCache() = runBlocking {
        val data = "image-original-bytes".toByteArray()
        val opens = AtomicInteger()
        val repository = repository(data, opens)

        val first = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)
        val second = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)

        assertEquals(first.absolutePath, second.absolutePath)
        assertArrayEquals(data, first.readBytes())
        assertEquals(1, opens.get())
        assertFalse(directory.listFiles().orEmpty().any { it.name.endsWith(".download") })
    }

    @Test
    fun cacheHitRefreshesLastModifiedForLruTrim() = runBlocking {
        val repository = repository("lru-touch".toByteArray(), AtomicInteger())
        val cached = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)
        val old = System.currentTimeMillis() - 60_000L
        assertTrue(cached.setLastModified(old))
        val before = cached.lastModified()

        delay(20L)
        repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)

        assertTrue("cache hit should refresh mtime", cached.lastModified() > before)
    }

    @Test
    fun concurrentRequestsForTheSameOriginalShareOneDownload() = runBlocking {
        withTimeout(5_000L) {
            val data = "shared-download".toByteArray()
            val opens = AtomicInteger()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val repository = repository(data, opens) {
                entered.complete(Unit)
                release.await()
                data.inputStream()
            }

            val first = async(Dispatchers.Default) {
                repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)
            }
            entered.await()
            val second = async(Dispatchers.Default) {
                repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)
            }
            delay(100)
            assertEquals("second request must wait for the first download", 1, opens.get())

            release.complete(Unit)
            val firstFile = first.await()
            val secondFile = second.await()
            assertEquals(firstFile.absolutePath, secondFile.absolutePath)
            assertArrayEquals(data, secondFile.readBytes())
            assertEquals(1, opens.get())
        }
    }

    @Test
    fun failedDownloadLeavesNoPartialFilesAndAllowsRetry() = runBlocking {
        val data = "retry-works".toByteArray()
        val opens = AtomicInteger()
        var failFirst = true
        val repository = repository(data, opens) {
            if (failFirst) {
                failFirst = false
                object : InputStream() {
                    override fun read(): Int = throw IOException("simulated SMB read failure")
                }
            } else {
                data.inputStream()
            }
        }

        val failure = runCatching { repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original) }

        assertTrue(failure.isFailure)
        assertTrue(
            "failed download must not leave cache or temp files",
            directory.listFiles().orEmpty().none { it.isFile },
        )
        val retried = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)
        assertArrayEquals(data, retried.readBytes())
        assertEquals(2, opens.get())
    }

    @Test
    fun thumbnailAndOriginalCachesStaySeparateAndInvalidateRemovesAllBuckets() = runBlocking {
        val opens = AtomicInteger()
        val repository = repository(ONE_PIXEL_PNG, opens)

        val thumbnail = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Thumbnail(512))
        val original = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)

        assertTrue(thumbnail.isFile && thumbnail.length() > 0L)
        assertTrue(original.isFile && original.length() > 0L)
        assertTrue(thumbnail.absolutePath != original.absolutePath)
        assertEquals(2, opens.get())

        repository.invalidate(URI)

        assertTrue(
            "invalidate must delete every image cache entry for the URI",
            directory.listFiles().orEmpty().none { it.extension == "jpg" || it.extension == "orig" },
        )
        repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)
        assertEquals(3, opens.get())
    }

    @Test
    fun cachedThumbnailReturnsLocalBucketWithoutNetworkAndDisappearsAfterInvalidate() = runBlocking {
        val opens = AtomicInteger()
        val repository = repository("local-thumb".toByteArray(), opens)

        assertNull("empty cache must not produce a placeholder", repository.cachedThumbnail(URI))

        val thumbnail = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Thumbnail(512))
        assertEquals(thumbnail.absolutePath, repository.cachedThumbnail(URI)?.absolutePath)
        assertEquals("cachedThumbnail must not touch the network", 1, opens.get())

        repository.invalidate(URI)
        assertNull(repository.cachedThumbnail(URI))
    }

    @Test
    fun thumbnailIsGeneratedFromCachedOriginalWithoutNetwork() = runBlocking {
        val opens = AtomicInteger()
        val data = "cached-original".toByteArray()
        val repository = repository(data, opens)

        val original = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)
        val thumbnail = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Thumbnail(512))

        assertEquals("local thumbnail must not trigger another SMB fetch", 1, opens.get())
        assertTrue(original.exists())
        assertTrue(thumbnail.exists())
        assertTrue(thumbnail.absolutePath != original.absolutePath)
        assertEquals(thumbnail.absolutePath, repository.cachedThumbnail(URI)?.absolutePath)
    }

    @Test
    fun originalRequestDoesNotReuseCachedThumbnail() = runBlocking {
        val opens = AtomicInteger()
        val repository = repository(ONE_PIXEL_PNG, opens)

        val thumbnail = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Thumbnail(512))
        val original = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)

        assertEquals("full-screen request must still fetch the original", 2, opens.get())
        assertTrue(thumbnail.exists())
        assertArrayEquals(ONE_PIXEL_PNG, original.readBytes())
    }

    @Test
    fun invalidateClearsLocallyGeneratedThumbnailAndOriginal() = runBlocking {
        val opens = AtomicInteger()
        val repository = repository("local-thumb-invalidate".toByteArray(), opens)

        repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)
        repository.cachedOrFetch(URI, NetworkImageFetchSpec.Thumbnail(512))
        assertEquals(1, opens.get())

        repository.invalidate(URI)
        assertNull(repository.cachedThumbnail(URI))
        repository.cachedOrFetch(URI, NetworkImageFetchSpec.Thumbnail(512))
        assertEquals(2, opens.get())
    }

    @Test
    fun timingSamplesReportDownloadFetchAndCacheHit() = runBlocking {
        val events = mutableListOf<NetworkImageTiming>()
        val repository = NetworkImageRepository(
            directory = directory,
            sessions = sessions("timing-sample".toByteArray(), AtomicInteger()),
            onTiming = { events += it },
        )

        repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)
        repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)

        assertEquals(listOf("download", "fetch", "cache_hit"), events.map { it.stage })
        assertTrue(events.all { it.spec == "original" && it.durationMs >= 0L && it.bytes > 0L })
    }

    @Test
    fun imageDownloadUsesPipelinedStreamInsteadOfPrefetchStream() = runBlocking {
        val directOpens = AtomicInteger()
        val streamOpens = AtomicInteger()
        val pipelinedOpens = AtomicInteger()
        val pipelineDepths = mutableListOf<Int>()
        val repository = NetworkImageRepository(
            directory = directory,
            sessions = sessions(
                data = "pipelined-stream".toByteArray(),
                opens = AtomicInteger(),
                directOpens = directOpens,
                streamOpens = streamOpens,
                pipelinedOpens = pipelinedOpens,
                pipelineDepths = pipelineDepths,
            ),
        )

        repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)

        assertEquals(1, pipelinedOpens.get())
        assertEquals("image download must not use the buffered prefetch stream", 0, streamOpens.get())
        assertEquals("image download must use the pipelined bulk path", 0, directOpens.get())
        assertEquals(listOf(4), pipelineDepths)
    }

    @Test
    fun playbackReducesImagePipelineDepth() = runBlocking {
        val pipelineDepths = mutableListOf<Int>()
        val sessions = sessions(
            data = "playing-pipeline".toByteArray(),
            opens = AtomicInteger(),
            pipelineDepths = pipelineDepths,
        )
        val repository = NetworkImageRepository(directory = directory, sessions = sessions)
        sessions.beginPlayback()
        try {
            repository.cachedOrFetch(
                NetworkUri.build(CONNECTION, "Photos/playing-pipeline.png"),
                NetworkImageFetchSpec.Original,
            )
        } finally {
            sessions.endPlayback()
        }

        assertEquals(listOf(2), pipelineDepths)
    }

    @Test
    fun imageDownloadsRespectBackgroundBudgetWhilePlaybackIsIdle() = runBlocking {
        withTimeout(10_000L) {
            val active = AtomicInteger()
            val maxActive = AtomicInteger()
            val sessions = budgetSessions("budget-idle".toByteArray(), active, maxActive, delayMs = 80L)
            val repository = NetworkImageRepository(directory, sessions)

            val jobs = (1..3).map { index ->
                async(Dispatchers.Default) {
                    repository.cachedOrFetch(
                        NetworkUri.build(CONNECTION, "Photos/budget-idle-$index.png"),
                        NetworkImageFetchSpec.Original,
                    )
                }
            }
            jobs.awaitAll()

            assertTrue("max active reads=${maxActive.get()}", maxActive.get() <= 2)
            assertEquals(0, active.get())
        }
    }

    @Test
    fun imageDownloadsDropToSingleBackgroundSlotDuringPlayback() = runBlocking {
        withTimeout(10_000L) {
            val active = AtomicInteger()
            val maxActive = AtomicInteger()
            val sessions = budgetSessions("budget-playing".toByteArray(), active, maxActive, delayMs = 120L)
            val repository = NetworkImageRepository(directory, sessions)
            sessions.beginPlayback()
            try {
                val jobs = (1..2).map { index ->
                    async(Dispatchers.Default) {
                        repository.cachedOrFetch(
                            NetworkUri.build(CONNECTION, "Photos/budget-playing-$index.png"),
                            NetworkImageFetchSpec.Original,
                        )
                    }
                }
                jobs.awaitAll()
            } finally {
                sessions.endPlayback()
            }

            assertTrue("max active reads during playback=${maxActive.get()}", maxActive.get() <= 1)
            assertEquals(0, active.get())
        }
    }

    @Test
    fun foregroundImageStartsDespiteSaturatedBackgroundDownloads() = runBlocking {
        withTimeout(10_000L) {
            val active = AtomicInteger()
            val maxActive = AtomicInteger()
            val sessions = budgetSessions("priority".toByteArray(), active, maxActive, delayMs = 150L)
            val repository = NetworkImageRepository(directory, sessions)

            val background = (1..2).map { index ->
                async(Dispatchers.Default) {
                    repository.cachedOrFetch(
                        NetworkUri.build(CONNECTION, "Photos/bg-$index.png"),
                        NetworkImageFetchSpec.Original,
                        NetworkOperationPriority.BACKGROUND,
                    )
                }
            }
            withTimeout(2_000L) {
                while (active.get() < 2) delay(5)
            }
            val foreground = async(Dispatchers.Default) {
                repository.cachedOrFetch(
                    NetworkUri.build(CONNECTION, "Photos/foreground.png"),
                    NetworkImageFetchSpec.Original,
                    NetworkOperationPriority.FOREGROUND,
                )
            }
            withTimeout(2_000L) {
                while (active.get() < 3) delay(5)
            }
            (background + foreground).awaitAll()

            assertTrue("foreground should not wait behind background reads, max=${maxActive.get()}", maxActive.get() >= 3)
            assertEquals(0, active.get())
        }
    }

    @Test
    fun playbackDemotesForegroundImageToSingleBackgroundSlot() = runBlocking {
        withTimeout(10_000L) {
            val active = AtomicInteger()
            val maxActive = AtomicInteger()
            val sessions = budgetSessions("playback-priority".toByteArray(), active, maxActive, delayMs = 120L)
            val repository = NetworkImageRepository(directory, sessions)
            sessions.beginPlayback()
            try {
                val background = async(Dispatchers.Default) {
                    repository.cachedOrFetch(
                        NetworkUri.build(CONNECTION, "Photos/playing-bg.png"),
                        NetworkImageFetchSpec.Original,
                        NetworkOperationPriority.BACKGROUND,
                    )
                }
                withTimeout(2_000L) {
                    while (active.get() < 1) delay(5)
                }
                val foreground = async(Dispatchers.Default) {
                    repository.cachedOrFetch(
                        NetworkUri.build(CONNECTION, "Photos/playing-fg.png"),
                        NetworkImageFetchSpec.Original,
                        NetworkOperationPriority.FOREGROUND,
                    )
                }
                listOf(background, foreground).awaitAll()
            } finally {
                sessions.endPlayback()
            }

            assertTrue("max active reads during playback=${maxActive.get()}", maxActive.get() <= 1)
            assertEquals(0, active.get())
        }
    }

    @Test
    fun invalidatingAnActiveFileDefersDeletionUntilReleased() = runBlocking {
        val repository = repository("active-invalidate".toByteArray(), AtomicInteger())
        val file = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)

        repository.retainFile(file)
        repository.invalidate(URI)
        assertTrue("active cache file must survive invalidate", file.exists())

        repository.releaseFile(file)
        assertFalse("deferred deletion must run after the last reader closes", file.exists())
    }

    @Test
    fun refetchAfterInvalidatingActiveFileKeepsReplacementWhenOldReaderReleases() = runBlocking {
        val opens = AtomicInteger()
        val repository = repository("replacement".toByteArray(), opens)
        val oldFile = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)

        repository.retainFile(oldFile)
        repository.invalidate(URI)
        val replacement = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)

        assertEquals(2, opens.get())
        assertTrue(replacement.exists())
        repository.releaseFile(oldFile)
        assertTrue("releasing the old reader must not delete the replacement", replacement.exists())
    }

    @Test
    fun trimSkipsFilesPinnedByReader() = runBlocking {
        val repository = NetworkImageRepository(
            directory = directory,
            sessions = sessions("12345678".toByteArray(), AtomicInteger()),
            maxCacheBytes = 10L,
            trimDebounceMs = 20L,
        )
        val oldest = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)
        oldest.setLastModified(1_000L)
        repository.retainFile(oldest)
        val newest = repository.cachedOrFetch(OTHER_URI, NetworkImageFetchSpec.Original)

        delay(250)
        assertTrue("trim must not delete a file Coil is reading", oldest.exists())
        assertTrue(newest.exists())
        repository.releaseFile(oldest)
        assertTrue(oldest.exists())
    }

    @Test
    fun trimCacheEvictsTheOldestFileWhenOverBudget() = runBlocking {
        val data = "12345678".toByteArray()
        val opens = AtomicInteger()
        val repository = NetworkImageRepository(
            directory = directory,
            sessions = sessions(data, opens),
            maxCacheBytes = 10L,
            trimDebounceMs = 20L,
        )

        val oldest = repository.cachedOrFetch(URI, NetworkImageFetchSpec.Original)
        oldest.setLastModified(1_000L)
        val newest = repository.cachedOrFetch(OTHER_URI, NetworkImageFetchSpec.Original)

        withTimeout(2_000L) {
            while (oldest.exists()) delay(10)
        }
        assertFalse("oldest cache file should be evicted", oldest.exists())
        assertTrue("newest cache file should stay", newest.exists())
    }

    private fun repository(
        data: ByteArray,
        opens: AtomicInteger,
        streamFactory: (suspend () -> InputStream)? = null,
    ): NetworkImageRepository = NetworkImageRepository(
        directory = directory,
        sessions = sessions(data, opens, streamFactory),
    )

    private fun sessions(
        data: ByteArray,
        opens: AtomicInteger,
        streamFactory: (suspend () -> InputStream)? = null,
        directOpens: AtomicInteger? = null,
        streamOpens: AtomicInteger? = null,
        pipelinedOpens: AtomicInteger? = null,
        pipelineDepths: MutableList<Int>? = null,
    ): NetworkSessions = NetworkSessions(
        resolver = NetworkConnectionResolver { id -> if (id == CONNECTION.id) CONNECTION else null },
        clientFactory = NetworkClientFactory {
            object : NetworkClient {
                override val rootPath: String = ""

                override suspend fun connect(): Result<Unit> = Result.success(Unit)

                override suspend fun disconnect() = Unit

                override fun isConnected(): Boolean = true

                override suspend fun listFiles(path: String): Result<List<NetworkFile>> =
                    Result.success(emptyList())

                override suspend fun fileSize(path: String): Long = data.size.toLong()

                override suspend fun openStream(path: String, offset: Long): InputStream {
                    opens.incrementAndGet()
                    streamOpens?.incrementAndGet()
                    return if (streamFactory != null) {
                        streamFactory()
                    } else {
                        data.inputStream().also { it.skip(offset) }
                    }
                }

                override suspend fun openDirectStream(path: String, offset: Long): InputStream {
                    opens.incrementAndGet()
                    directOpens?.incrementAndGet()
                    return if (streamFactory != null) {
                        streamFactory()
                    } else {
                        data.inputStream().also { it.skip(offset) }
                    }
                }

                override suspend fun openPipelinedStream(
                    path: String,
                    offset: Long,
                    pipelineDepth: Int,
                ): InputStream {
                    opens.incrementAndGet()
                    pipelinedOpens?.incrementAndGet()
                    pipelineDepths?.add(pipelineDepth)
                    return if (streamFactory != null) {
                        streamFactory()
                    } else {
                        data.inputStream().also { it.skip(offset) }
                    }
                }

                override suspend fun deleteFile(path: String): Result<Unit> = Result.success(Unit)
            }
        },
    )

    private fun budgetSessions(
        data: ByteArray,
        active: AtomicInteger,
        maxActive: AtomicInteger,
        delayMs: Long,
    ): NetworkSessions = NetworkSessions(
        resolver = NetworkConnectionResolver { id -> if (id == CONNECTION.id) CONNECTION else null },
        clientFactory = NetworkClientFactory {
            object : NetworkClient {
                override val rootPath: String = ""

                override suspend fun connect(): Result<Unit> = Result.success(Unit)

                override suspend fun disconnect() = Unit

                override fun isConnected(): Boolean = true

                override suspend fun listFiles(path: String): Result<List<NetworkFile>> =
                    Result.success(emptyList())

                override suspend fun fileSize(path: String): Long = data.size.toLong()

                override suspend fun openStream(path: String, offset: Long): InputStream =
                    slowStream(data, active, maxActive, delayMs, offset)

                override suspend fun openDirectStream(path: String, offset: Long): InputStream =
                    slowStream(data, active, maxActive, delayMs, offset)

                override suspend fun deleteFile(path: String): Result<Unit> = Result.success(Unit)
            }
        },
    )

    private fun slowStream(
        data: ByteArray,
        active: AtomicInteger,
        maxActive: AtomicInteger,
        delayMs: Long,
        offset: Long,
    ): InputStream {
        val current = active.incrementAndGet()
        maxActive.updateAndGet { maxOf(it, current) }
        val closed = AtomicBoolean(false)
        return object : InputStream() {
            private var position = offset.toInt()

            override fun read(): Int {
                val single = ByteArray(1)
                val count = read(single, 0, 1)
                return if (count <= 0) -1 else single[0].toInt() and 0xFF
            }

            override fun read(buffer: ByteArray, bufferOffset: Int, length: Int): Int {
                Thread.sleep(delayMs)
                if (position >= data.size) return -1
                val count = minOf(length, data.size - position)
                System.arraycopy(data, position, buffer, bufferOffset, count)
                position += count
                return count
            }

            override fun close() {
                if (closed.compareAndSet(false, true)) active.decrementAndGet()
            }
        }
    }

    private companion object {
        val CONNECTION = NetworkConnection(
            id = 7,
            name = "NAS",
            protocol = NetworkProtocol.SMB,
            host = "192.168.1.10",
            path = "Media",
        )
        val URI: Uri = NetworkUri.build(CONNECTION, "Photos/a.png")
        val OTHER_URI: Uri = NetworkUri.build(CONNECTION, "Photos/b.png")

        /** Valid 1x1 PNG so the thumbnail path exercises decoding when Robolectric supports it, and fallback otherwise. */
        val ONE_PIXEL_PNG: ByteArray = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAusB9Y9ZlS0AAAAASUVORK5CYII=",
        )
    }
}
