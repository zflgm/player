package com.zflgm.player.core.media.network.clients

import java.io.IOException
import java.io.InputStream
import java.util.ArrayDeque
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException

/**
 * Stream for whole-file SMB image downloads that keeps several positioned 1 MiB READs in flight.
 *
 * The plain [DirectSmbInputStream] issues one 64 KiB SMB READ at a time, so Wi-Fi/NAS round trips
 * cap a single image at a few MB/s. This stream splits a known-sized file into 1 MiB chunks and
 * lets the SMB client pipeline up to [pipelineDepth] chunks at once, while [read] still exposes a
 * normal ordered stream to callers. Memory stays bounded by `pipelineDepth * chunkSize` and all
 * futures are cancelled when the stream is closed or a short/EOF chunk ends the file.
 */
internal class SmbPipelinedInputStream(
    private val size: Long,
    startOffset: Long,
    pipelineDepth: Int,
    private val chunkSize: Int = CHUNK_BYTES,
    private val executor: ExecutorService,
    private val reader: (fileOffset: Long, buffer: ByteArray, destOffset: Int, length: Int) -> Int,
    private val onClosed: () -> Unit,
) : InputStream() {

    private val lock = Any()
    private val depth = pipelineDepth.coerceIn(1, MAX_PIPELINE_DEPTH)
    private val pending = ArrayDeque<Chunk>()
    private var nextSubmitOffset = startOffset.coerceAtLeast(0L)
    private var closed = false
    private var exhausted = false

    init {
        require(chunkSize > 0) { "chunkSize must be positive" }
        synchronized(lock) {
            fillPipelineLocked()
        }
    }

    override fun read(): Int {
        val one = ByteArray(1)
        val count = read(one, 0, 1)
        return if (count <= 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (off < 0 || len < 0 || len > b.size - off) {
            throw IndexOutOfBoundsException("offset=$off length=$len size=${b.size}")
        }
        if (len == 0) return 0
        while (true) {
            val chunk = synchronized(lock) {
                if (closed) throw IOException("SMB pipelined stream is closed")
                if (pending.isEmpty()) {
                    if (exhausted) return -1
                    fillPipelineLocked()
                    if (pending.isEmpty()) return -1
                }
                pending.first()
            }

            val resolved = awaitResolvedLength(chunk)
            if (resolved <= 0) {
                synchronized(lock) {
                    if (closed) throw IOException("SMB pipelined stream is closed")
                    if (pending.peekFirst() === chunk) pending.removeFirst()
                    exhausted = true
                    cancelPendingLocked()
                }
                return -1
            }

            var retry = false
            val copied = synchronized(lock) {
                if (closed) throw IOException("SMB pipelined stream is closed")
                val consumed = chunk.consumed
                val available = resolved - consumed
                if (available <= 0) {
                    if (pending.peekFirst() === chunk) pending.removeFirst()
                    if (resolved < chunk.length) {
                        exhausted = true
                        cancelPendingLocked()
                    } else {
                        fillPipelineLocked()
                    }
                    retry = true
                    0
                } else {
                    val copy = minOf(len, available)
                    System.arraycopy(chunk.data, consumed, b, off, copy)
                    chunk.consumed = consumed + copy
                    if (chunk.consumed >= resolved) {
                        if (pending.peekFirst() === chunk) pending.removeFirst()
                        if (resolved < chunk.length) {
                            // A short READ means the remote file ended earlier than reported; never
                            // read more chunks past it and wake any already submitted futures.
                            exhausted = true
                            cancelPendingLocked()
                        } else {
                            fillPipelineLocked()
                        }
                    }
                    copy
                }
            }
            if (!retry) return copied
        }
    }

    override fun close() {
        val toCancel: List<Chunk>
        synchronized(lock) {
            if (closed) return
            closed = true
            toCancel = pending.toList()
            pending.clear()
            exhausted = true
        }
        toCancel.forEach { it.future.cancel(true) }
        runCatching { onClosed() }
    }

    private fun fillPipelineLocked() {
        while (!closed && !exhausted && pending.size < depth && nextSubmitOffset < size) {
            val start = nextSubmitOffset
            val length = minOf(chunkSize.toLong(), size - start).toInt()
            nextSubmitOffset += length
            val data = ByteArray(length)
            val future = try {
                executor.submit<Int> {
                    var got = 0
                    while (got < length) {
                        val n = reader(start + got, data, got, length - got)
                        if (n <= 0) break
                        got += n
                    }
                    got
                }
            } catch (e: RejectedExecutionException) {
                throw IOException("SMB pipelined read executor rejected task", e)
            }
            pending.addLast(Chunk(start, length, data, future))
        }
    }

    private fun awaitResolvedLength(chunk: Chunk): Int {
        chunk.resolvedLength?.let { return it }
        val got = try {
            chunk.future.get()
        } catch (e: CancellationException) {
            throw IOException(
                if (isClosed()) "SMB pipelined stream is closed" else "SMB pipelined read was cancelled",
                e,
            )
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("SMB pipelined read was interrupted", e)
        } catch (e: ExecutionException) {
            val cause = e.cause
            throw cause as? IOException ?: IOException("SMB pipelined read failed", cause ?: e)
        }
        val normalized = got.coerceIn(0, chunk.length)
        chunk.resolvedLength = normalized
        return normalized
    }

    private fun cancelPendingLocked() {
        pending.forEach { it.future.cancel(true) }
        pending.clear()
    }

    private fun isClosed(): Boolean = synchronized(lock) { closed }

    private class Chunk(
        val start: Long,
        val length: Int,
        val data: ByteArray,
        val future: Future<Int>,
    ) {
        @Volatile var consumed: Int = 0
        @Volatile var resolvedLength: Int? = null
    }

    companion object {
        const val CHUNK_BYTES = 1024 * 1024
        const val MAX_PIPELINE_DEPTH = 4
    }
}
