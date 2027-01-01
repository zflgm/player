package com.zflgm.player.core.media.network.datasource

import com.zflgm.player.core.media.network.RandomAccessReader
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkVideoWindowTest {

    private val data = ByteArray(64 * 10) { ((it * 7 + 3) and 0xFF).toByte() }

    @Test
    fun `reads across blocks and keeps the LRU window bounded`() {
        val reader = MemoryReader(data)
        val window = window(reader, blockSize = 64, maxBlocks = 3, prefetchAhead = 0)

        val out = ByteArray(500)
        assertEquals(500, window.readAt(17, out, 0, 500))
        assertArrayEquals(data.copyOfRange(17, 517), out)
        assertTrue(window.cachedBlockCount() <= 3)
        window.close()
    }

    @Test
    fun `seek startup chunk is served from RAM for tiny follow-up reads`() {
        val reader = MemoryReader(data)
        val window = window(
            reader,
            blockSize = 1024,
            maxBlocks = 4,
            prefetchAhead = 0,
            seekStartupBytes = 16,
            seekStartupMs = 5_000,
        )
        window.noteSeek()

        val first = ByteArray(1)
        assertEquals(1, window.readAt(0, first, 0, 1))
        assertEquals(data[0], first[0])
        val callsAfterFirst = reader.readCalls.get()

        val followUp = ByteArray(8)
        assertEquals(8, window.readAt(1, followUp, 0, 8))
        assertArrayEquals(data.copyOfRange(1, 9), followUp)
        // Media3 probes tiny NAL lengths; all of them must be copies from the 16-byte chunk.
        assertEquals(callsAfterFirst, reader.readCalls.get())
        assertEquals(16, reader.requestedLengths.first())
        window.close()
    }

    @Test
    fun `seek keeps the same reader handle and reads the new position correctly`() {
        val reader = MemoryReader(data)
        val window = window(reader, blockSize = 64, maxBlocks = 4, prefetchAhead = 0)

        val first = ByteArray(64)
        window.readAt(0, first, 0, 64)
        assertArrayEquals(data.copyOfRange(0, 64), first)

        window.noteSeek()
        val second = ByteArray(64)
        window.readAt(500, second, 0, 64)
        assertArrayEquals(data.copyOfRange(500, 564), second)
        assertEquals(0, reader.closeCalls.get())
        assertFalse(window.isBroken())
        window.close()
        assertEquals(1, reader.closeCalls.get())
    }

    @Test
    fun `prefetch fills blocks ahead of the playhead`() {
        val reader = MemoryReader(data)
        // One block per pipeline step keeps the small test block size aligned with production's
        // 8 MiB pipeline / 2 MiB block (= 4 blocks per step).
        val window = window(
            reader,
            blockSize = 64,
            maxBlocks = 8,
            prefetchAhead = 2,
            prefetchParallel = 2,
            pipelineBytes = 64,
        )

        val out = ByteArray(64)
        window.readAt(0, out, 0, 64)

        val deadline = System.nanoTime() + 2_000_000_000L
        while (System.nanoTime() < deadline && window.cachedBlockCount() < 3) {
            Thread.sleep(10)
        }
        assertTrue("expected block 0 and two prefetched blocks", window.cachedBlockCount() >= 3)
        window.close()
    }

    @Test
    fun `read failure surfaces IOException and keeps the window reusable`() {
        var fail = true
        val reader = object : RandomAccessReader {
            override val size: Long = data.size.toLong()
            override fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
                if (fail) throw IOException("connection dropped")
                val n = minOf(length.toLong(), size - offset).toInt()
                System.arraycopy(data, offset.toInt(), buffer, bufferOffset, n)
                return n
            }
            override fun close() = Unit
        }
        val window = NetworkVideoWindow(
            key = "test",
            reader = reader,
            blockSize = 128,
            maxBlocks = 4,
            prefetchAhead = 0,
            seekStartupMs = 0L,
        )

        assertThrows(IOException::class.java) {
            window.readAt(0, ByteArray(8), 0, 8)
        }
        assertFalse(window.isBroken())
        fail = false
        val out = ByteArray(8)
        assertEquals(8, window.readAt(0, out, 0, 8))
        assertArrayEquals(data.copyOfRange(0, 8), out)
        window.close()
    }

    @Test
    fun `a stale demand read cancelled by seek does not poison the shared window`() {
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val calls = AtomicInteger(0)
        val reader = object : RandomAccessReader {
            override val size: Long = data.size.toLong()
            override fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
                if (calls.getAndIncrement() == 0) {
                    entered.countDown()
                    release.await()
                }
                val max = if (offset == 0L) 16 else length
                val n = minOf(minOf(length, max).toLong(), size - offset).toInt()
                System.arraycopy(data, offset.toInt(), buffer, bufferOffset, n)
                return n
            }
            override fun close() = Unit
        }
        val window = window(
            reader,
            blockSize = 64,
            maxBlocks = 4,
            prefetchAhead = 0,
            seekStartupMs = 0L,
        )

        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        val result = executor.submit<Int> { window.readAt(0, ByteArray(64), 0, 64) }
        assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS))
        window.noteSeek() // simulate Media3 seeking while the old loader is still inside a read
        release.countDown()
        assertEquals(-1, result.get(2, java.util.concurrent.TimeUnit.SECONDS))
        assertFalse(window.isBroken())

        val fresh = ByteArray(16)
        assertEquals(16, window.readAt(128, fresh, 0, 16))
        assertArrayEquals(data.copyOfRange(128, 144), fresh)
        executor.shutdownNow()
        window.close()
    }

    @Test
    fun `interrupted demand read does not mark the shared window broken`() {
        val entered = java.util.concurrent.CountDownLatch(1)
        val calls = AtomicInteger(0)
        val loaderThread = java.util.concurrent.atomic.AtomicReference<Thread>()
        val closeCalls = AtomicInteger(0)
        val reader = object : RandomAccessReader {
            override val size: Long = data.size.toLong()
            override fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
                if (calls.getAndIncrement() == 0) {
                    loaderThread.set(Thread.currentThread())
                    entered.countDown()
                    try {
                        java.util.concurrent.CountDownLatch(1).await()
                    } catch (ie: InterruptedException) {
                        // smbj's Futures.get re-interrupts the loader thread before wrapping the
                        // failure, so the window sees an IOException on an interrupted thread while
                        // the epoch is still the old one (Media3 opens the next DataSource later).
                        Thread.currentThread().interrupt()
                        throw IOException("SMB read failed", ie)
                    }
                }
                val n = minOf(length.toLong(), size - offset).toInt()
                System.arraycopy(data, offset.toInt(), buffer, bufferOffset, n)
                return n
            }
            override fun close() {
                closeCalls.incrementAndGet()
            }
        }
        val window = window(reader, blockSize = 64, maxBlocks = 4, prefetchAhead = 0, seekStartupMs = 0L)
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        val result = executor.submit<Int> { window.readAt(0, ByteArray(64), 0, 64) }
        assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS))
        loaderThread.get().interrupt()

        assertEquals(-1, result.get(2, java.util.concurrent.TimeUnit.SECONDS))
        assertFalse(window.isBroken())

        // The next Media3 seek must still reuse this reader.
        window.noteSeek()
        val fresh = ByteArray(16)
        assertEquals(16, window.readAt(128, fresh, 0, 16))
        assertArrayEquals(data.copyOfRange(128, 144), fresh)
        assertEquals(0, closeCalls.get())
        executor.shutdownNow()
        window.close()
    }

    @Test
    fun `new epoch demand replaces a stuck old demand without joining it`() {
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val calls = AtomicInteger(0)
        val reader = object : RandomAccessReader {
            override val size: Long = data.size.toLong()
            override fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
                if (calls.getAndIncrement() == 0) {
                    entered.countDown()
                    // Simulate a read that ignores cancellation until the socket finally returns.
                    while (release.count > 0L) {
                        try {
                            release.await()
                        } catch (_: InterruptedException) {
                            // keep waiting; Thread.interrupted() cleared the flag like smbj's Futures.get
                        }
                    }
                }
                val n = minOf(length.toLong(), size - offset).toInt()
                System.arraycopy(data, offset.toInt(), buffer, bufferOffset, n)
                return n
            }
            override fun close() = Unit
        }
        val window = window(
            reader,
            blockSize = 64,
            maxBlocks = 4,
            prefetchAhead = 0,
            seekStartupMs = 0L,
            pipelineBytes = 64,
        )
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        val oldResult = executor.submit<Int> { window.readAt(0, ByteArray(64), 0, 64) }
        assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS))

        window.noteSeek()
        val fresh = ByteArray(64)
        assertEquals(64, window.readAt(0, fresh, 0, 64))
        assertArrayEquals(data.copyOfRange(0, 64), fresh)
        assertFalse(window.isBroken())

        release.countDown()
        assertEquals(-1, oldResult.get(2, java.util.concurrent.TimeUnit.SECONDS))
        assertFalse(window.isBroken())
        executor.shutdownNow()
        window.close()
    }

    @Test
    fun `delayed seek startup read cannot overwrite a newer seek chunk`() {
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val calls = AtomicInteger(0)
        val reader = object : RandomAccessReader {
            override val size: Long = data.size.toLong()
            override fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
                if (calls.getAndIncrement() == 0) {
                    entered.countDown()
                    try {
                        release.await()
                    } catch (ie: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw IOException("cancelled", ie)
                    }
                }
                val n = minOf(length.toLong(), size - offset).toInt()
                System.arraycopy(data, offset.toInt(), buffer, bufferOffset, n)
                return n
            }
            override fun close() = Unit
        }
        val window = window(
            reader,
            blockSize = 64,
            maxBlocks = 4,
            prefetchAhead = 0,
            seekStartupBytes = 16,
            seekStartupMs = 5_000L,
            pipelineBytes = 64,
        )
        window.noteSeek()
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        val oldResult = executor.submit<Int> { window.readAt(0, ByteArray(1), 0, 1) }
        assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS))
        window.noteSeek() // newer seek clears the startup chunk while the old fetch is in flight
        release.countDown()
        assertEquals(-1, oldResult.get(2, java.util.concurrent.TimeUnit.SECONDS))
        assertFalse(window.isBroken())

        val fresh = ByteArray(1)
        assertEquals(1, window.readAt(64, fresh, 0, 1))
        assertEquals(data[64], fresh[0])
        executor.shutdownNow()
        window.close()
    }

    @Test
    fun `noteDataSourceOpen ignores short probes and arms a seek on a non-zero resume`() {
        val probeReader = MemoryReader(data)
        val probeWindow = window(
            probeReader,
            blockSize = 64,
            maxBlocks = 4,
            prefetchAhead = 0,
            seekStartupBytes = 16,
            seekStartupMs = 5_000L,
            pipelineBytes = 64,
        )
        // A 16-byte moov/NAL probe must not be treated as a playback seek.
        probeWindow.noteDataSourceOpen(position = 0, remaining = 16, isMatroska = false, openEnded = false)
        assertEquals(1, probeWindow.readAt(0, ByteArray(1), 0, 1))
        assertEquals(64, probeReader.requestedLengths.first())
        probeWindow.close()

        val resumeReader = MemoryReader(data)
        val resumeWindow = window(
            resumeReader,
            blockSize = 64,
            maxBlocks = 4,
            prefetchAhead = 0,
            seekStartupBytes = 16,
            seekStartupMs = 5_000L,
            pipelineBytes = 64,
        )
        resumeWindow.noteDataSourceOpen(position = 128, remaining = 512, isMatroska = true, openEnded = false)
        assertEquals(1, resumeWindow.readAt(128, ByteArray(1), 0, 1))
        assertEquals(16, resumeReader.requestedLengths.first())
        resumeWindow.close()
    }

    @Test
    fun `first open at zero starts with the startup chunk instead of a full pipeline read`() {
        val reader = MemoryReader(data)
        val window = window(
            reader,
            blockSize = 64,
            maxBlocks = 4,
            prefetchAhead = 0,
            seekStartupBytes = 16,
            seekStartupMs = 5_000L,
            pipelineBytes = 64,
        )
        window.noteDataSourceOpen(
            position = 0,
            remaining = data.size.toLong(),
            isMatroska = false,
            openEnded = true,
        )
        val out = ByteArray(1)
        assertEquals(1, window.readAt(0, out, 0, 1))
        assertEquals(data[0], out[0])
        assertEquals(16, reader.requestedLengths.first())
        window.close()
    }

    @Test
    fun `startup window prefetches one chunk ahead and chains after consuming it`() {
        val reader = MemoryReader(data)
        val window = window(
            reader,
            blockSize = 1024,
            maxBlocks = 4,
            prefetchAhead = 0,
            seekStartupBytes = 16,
            seekStartupMs = 5_000L,
            pipelineBytes = 1024,
        )
        window.noteSeek()
        val first = ByteArray(1)
        assertEquals(1, window.readAt(0, first, 0, 1))

        val deadline = System.nanoTime() + 2_000_000_000L
        while (System.nanoTime() < deadline && reader.offsets.size < 2) Thread.sleep(5)
        assertTrue("expected the next startup chunk at 16", reader.offsets.take(2) == listOf(0L, 16L))

        val second = ByteArray(8)
        assertEquals(8, window.readAt(16, second, 0, 8))
        assertArrayEquals(data.copyOfRange(16, 24), second)

        val deadline2 = System.nanoTime() + 2_000_000_000L
        while (System.nanoTime() < deadline2 && reader.offsets.size < 3) Thread.sleep(5)
        assertTrue("expected chained prefetch at 32", reader.offsets.take(3) == listOf(0L, 16L, 32L))
        window.close()
    }

    @Test
    fun `close releases the reader exactly once`() {
        val reader = MemoryReader(data)
        val window = window(reader, blockSize = 64, maxBlocks = 2, prefetchAhead = 0)

        window.close()
        window.close()

        assertEquals(1, reader.closeCalls.get())
        assertTrue(window.isClosed())
    }

    private fun window(
        reader: RandomAccessReader,
        blockSize: Int,
        maxBlocks: Int,
        prefetchAhead: Int,
        prefetchParallel: Int = 2,
        seekStartupBytes: Int = 256 * 1024,
        seekStartupMs: Long = 3_000L,
        pipelineBytes: Int = 8 * 1024 * 1024,
    ) = NetworkVideoWindow(
        key = "test",
        reader = reader,
        blockSize = blockSize,
        maxBlocks = maxBlocks,
        prefetchAhead = prefetchAhead,
        prefetchParallel = prefetchParallel,
        seekStartupBytes = seekStartupBytes,
        seekStartupMs = seekStartupMs,
        pipelineBytes = pipelineBytes,
    )

    private class MemoryReader(private val source: ByteArray) : RandomAccessReader {
        val readCalls = AtomicInteger(0)
        val closeCalls = AtomicInteger(0)
        val requestedLengths = CopyOnWriteArrayList<Int>()
        val offsets = CopyOnWriteArrayList<Long>()

        override val size: Long = source.size.toLong()

        override fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
            readCalls.incrementAndGet()
            requestedLengths += length
            offsets += offset
            if (offset < 0 || offset >= source.size) return 0
            val n = minOf(length.toLong(), source.size - offset).toInt()
            System.arraycopy(source, offset.toInt(), buffer, bufferOffset, n)
            return n
        }

        override fun close() {
            closeCalls.incrementAndGet()
        }
    }
}
