package com.zflgm.player.core.media.network.clients

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SmbPipelinedInputStreamTest {

    private val executor = Executors.newFixedThreadPool(4) { runnable ->
        Thread(runnable, "smb-pipeline-test").apply { isDaemon = true }
    }

    @After
    fun tearDown() {
        executor.shutdownNow()
    }

    @Test
    fun readsWholeFileInOrderWhilePipeliningChunks() {
        val data = ByteArray(3 * 1024 * 1024 + 12345) { index -> (index % 251).toByte() }
        val active = AtomicInteger()
        val maxActive = AtomicInteger()
        val reads = AtomicInteger()
        val closed = AtomicBoolean(false)
        val stream = SmbPipelinedInputStream(
            size = data.size.toLong(),
            startOffset = 0L,
            pipelineDepth = 4,
            executor = executor,
            reader = { fileOffset, buffer, destOffset, length ->
                reads.incrementAndGet()
                val now = active.incrementAndGet()
                maxActive.updateAndGet { maxOf(it, now) }
                try {
                    Thread.sleep(20L)
                    val available = minOf(length, data.size - fileOffset.toInt())
                    if (available <= 0) {
                        0
                    } else {
                        System.arraycopy(data, fileOffset.toInt(), buffer, destOffset, available)
                        available
                    }
                } finally {
                    active.decrementAndGet()
                }
            },
            onClosed = { closed.set(true) },
        )

        val output = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
        stream.close()

        assertArrayEquals(data, output.toByteArray())
        assertTrue("pipeline should overlap chunks, maxActive=${maxActive.get()}", maxActive.get() >= 2)
        assertTrue("pipeline should stay bounded, maxActive=${maxActive.get()}", maxActive.get() <= 4)
        assertTrue("reads should be chunked, reads=${reads.get()}", reads.get() >= 4)
        assertTrue("close callback should run", closed.get())
    }

    @Test
    fun readsFromOffsetAcrossChunkBoundaries() {
        val data = ByteArray(2 * 1024 * 1024 + 77) { index -> ((index * 7) % 253).toByte() }
        val startOffset = 1024 * 1024 - 333
        val stream = SmbPipelinedInputStream(
            size = data.size.toLong(),
            startOffset = startOffset.toLong(),
            pipelineDepth = 3,
            executor = executor,
            reader = { fileOffset, buffer, destOffset, length ->
                val available = minOf(length, data.size - fileOffset.toInt())
                if (available <= 0) {
                    0
                } else {
                    System.arraycopy(data, fileOffset.toInt(), buffer, destOffset, available)
                    available
                }
            },
            onClosed = {},
        )

        val output = ByteArrayOutputStream()
        val buffer = ByteArray(100_003)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
        stream.close()

        assertArrayEquals(data.copyOfRange(startOffset, data.size), output.toByteArray())
    }

    @Test
    fun shortReadEndsStreamAndCancelsLaterChunks() {
        val data = ByteArray(4 * 1024 * 1024 + 10) { 7 }
        val stream = SmbPipelinedInputStream(
            size = data.size.toLong(),
            startOffset = 0L,
            pipelineDepth = 4,
            executor = executor,
            reader = { fileOffset, buffer, destOffset, length ->
                if (fileOffset >= 1024 * 1024) {
                    // Later chunks block until close cancels them; they must never be needed.
                    Thread.sleep(5_000L)
                    0
                } else if (fileOffset < 1000) {
                    val available = minOf(length, 1000 - fileOffset.toInt())
                    System.arraycopy(data, fileOffset.toInt(), buffer, destOffset, available)
                    available
                } else {
                    0
                }
            },
            onClosed = {},
        )

        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
        stream.close()

        assertTrue("short first chunk should stop before 1 MiB", output.size() < 1024 * 1024)
        assertTrue(output.size() > 0)
    }

    @Test
    fun closeIsIdempotentAndReadingAfterCloseFails() {
        val closed = AtomicInteger()
        val stream = SmbPipelinedInputStream(
            size = 2L * 1024 * 1024,
            startOffset = 0L,
            pipelineDepth = 4,
            executor = executor,
            reader = { fileOffset, buffer, destOffset, length ->
                Thread.sleep(50L)
                val available = minOf(length, 1024 * 1024)
                if (available > 0) {
                    java.util.Arrays.fill(buffer, destOffset, destOffset + available, 1)
                }
                available
            },
            onClosed = { closed.incrementAndGet() },
        )

        stream.close()
        stream.close()

        assertEquals(1, closed.get())
        assertThrows(IOException::class.java) {
            stream.read(ByteArray(16), 0, 16)
        }
    }
}
