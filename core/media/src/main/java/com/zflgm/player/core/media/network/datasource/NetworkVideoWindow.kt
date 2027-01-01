package com.zflgm.player.core.media.network.datasource

import com.zflgm.player.core.common.Logger
import com.zflgm.player.core.media.network.RandomAccessReader
import com.zflgm.player.core.media.network.VideoReadCancelledException
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Shared sliding window over one remote video file, modelled on LocalViewer's
 * `VideoDirectLinkByteSource`.
 *
 * Media3 creates a fresh DataSource for every seek and cancels the old loader by interrupting its
 * thread *before* the next DataSource opens. This window lives above that boundary: the SMB handle,
 * the recently read blocks and the prefetch queue survive the seek, so a cancelled read is never
 * allowed to mark the shared window broken.
 *
 * - 2 MiB aligned blocks, up to 28 kept in memory (~56 MiB working set).
 * - Demand reads run on the caller's loader thread and never queue behind prefetch work.
 * - Random-access reads use a multi-block pipeline (8 MiB for SMB), so one call fills the current
 *   block plus the next ones and caches every block it touched.
 * - Up to 8 blocks ahead are prefetched on worker threads, stepping by the pipeline span.
 * - A seek cancels speculative work immediately, keeps already cached blocks, and serves the first
 *   3 seconds through a 256 KiB startup chunk so the first decoder reads return quickly.
 */
class NetworkVideoWindow(
    val key: String,
    private val reader: RandomAccessReader,
    private val onClose: () -> Unit = {},
    private val blockSize: Int = DEFAULT_BLOCK_SIZE,
    private val maxBlocks: Int = DEFAULT_WINDOW_BLOCKS,
    private val prefetchAhead: Int = DEFAULT_PREFETCH_AHEAD,
    prefetchParallel: Int = DEFAULT_PREFETCH_PARALLEL,
    private val seekStartupBytes: Int = DEFAULT_SEEK_STARTUP_BYTES,
    private val seekStartupMs: Long = DEFAULT_SEEK_STARTUP_MS,
    private val pipelineBytes: Int = DEFAULT_PIPELINE_BYTES,
) : Closeable {

    init {
        require(blockSize > 0) { "blockSize must be positive" }
        require(maxBlocks > 0) { "maxBlocks must be positive" }
        require(prefetchAhead >= 0) { "prefetchAhead must be non-negative" }
        require(seekStartupBytes > 0) { "seekStartupBytes must be positive" }
        require(pipelineBytes > 0) { "pipelineBytes must be positive" }
    }

    private data class Block(val bytes: ByteArray, var length: Int)

    private data class InFlight(
        val future: Future<Block?>,
        val speculative: Boolean,
        val epoch: Int,
    )

    /** Bytes copied by the latest seek fetch, reused by Media3's tiny follow-up reads. */
    private class SeekChunk {
        var offset: Long = -1L
        var bytes: ByteArray? = null
        var length: Int = 0

        fun clear() {
            offset = -1L
            bytes = null
            length = 0
        }
    }

    private val lock = Any()
    private val closed = AtomicBoolean(false)
    private val broken = AtomicBoolean(false)
    private val epoch = AtomicInteger(0)
    private val lastDemandBlock = AtomicLong(-1L)
    private val lastPlayheadPosition = AtomicLong(Long.MIN_VALUE)
    private val lastAccessNs = AtomicLong(System.nanoTime())
    private val activeReaders = AtomicInteger(0)
    private val smallReadUntilNs = AtomicLong(Long.MIN_VALUE)
    private val seekChunk = SeekChunk()
    private val seekChunkNext = SeekChunk()

    // Guarded by [lock]. At most one 256 KiB chunk is prefetched ahead of the current startup chunk,
    // so consecutive small reads do not each pay a serial network round trip.
    private var nextSeekFetch: Future<*>? = null
    private var nextSeekFetchOffset = -1L
    private var nextSeekFetchLength = 0L
    private var seekPrefetchExecutor: ExecutorService? = null

    private val blocks = object : LinkedHashMap<Long, Block>(maxBlocks, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Block>?): Boolean =
            size > maxBlocks
    }

    private val inFlight = HashMap<Long, InFlight>()
    private val prefetchExecutor: ExecutorService? =
        if (prefetchAhead > 0 && prefetchParallel > 0) {
            Executors.newFixedThreadPool(minOf(prefetchAhead, prefetchParallel)) { runnable ->
                Thread(runnable, "video-window-prefetch").apply {
                    isDaemon = true
                }
            }
        } else {
            null
        }

    val size: Long get() = reader.size

    fun isClosed(): Boolean = closed.get()

    fun isBroken(): Boolean = broken.get()

    /** Marks this window as carrying one live Media3 reader; the LRU skips pinned windows. */
    fun retainReader() {
        activeReaders.incrementAndGet()
        lastAccessNs.set(System.nanoTime())
    }

    /** Releases one Media3 reader mark taken by [retainReader]. */
    fun releaseReader() {
        activeReaders.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
        lastAccessNs.set(System.nanoTime())
    }

    fun activeReaderCount(): Int = activeReaders.get()

    fun lastAccessNanos(): Long = lastAccessNs.get()

    /** Keeps a pre-warmed but not-yet-played window out of the idle reaper's way. */
    fun touchAccess() {
        lastAccessNs.set(System.nanoTime())
    }

    /**
     * Called by Media3 when it opens a DataSource. Only a real playback open (a long streaming
     * DataSpec, or an open-ended MKV leg) may arm the seek startup chunk; short header/moov probes
     * and a sequential reopen after a buffer boundary must leave the prefetch pipeline alone.
     *
     * Mirrors LocalViewer's `StreamDocDataSource.beginNetworkRead`: resuming at a non-zero position
     * is a seek, starting at zero is not, and a long open far away from the current demand block is
     * a seek. Moving within the already-prefetched run is handled by [noteDemand].
     */
    fun noteDataSourceOpen(
        position: Long,
        remaining: Long,
        isMatroska: Boolean,
        openEnded: Boolean,
    ) {
        if (closed.get()) return
        val streaming = remaining > blockSize
        val playbackOpen = streaming || (isMatroska && openEnded)
        if (!playbackOpen) return

        val previous = lastPlayheadPosition.getAndSet(position)
        val block = position / blockSize
        val shouldSeek = when {
            // The very first open — even at byte 0 — must not synchronously pull the 8 MiB block
            // pipeline before Media3 has parsed the container header. It starts on the 256 KiB
            // startup window, then falls through to normal blocks when the window expires.
            previous == Long.MIN_VALUE -> true
            position == previous -> false
            // Any jump to a block that is not completely cached gets the fast startup window,
            // including a small backward step that the old ±2-block threshold missed.
            else -> !isBlockComplete(block)
        }
        if (shouldSeek) noteSeek()
    }

    /**
     * Called when a real playback seek starts. Cancels speculative work from the old playhead and
     * arms the quick-start chunk for [seekStartupMs].
     */
    fun noteSeek() {
        if (closed.get()) return
        smallReadUntilNs.set(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(seekStartupMs))
        epoch.incrementAndGet()
        val stale = synchronized(lock) {
            seekChunk.clear()
            seekChunkNext.clear()
            val pending = nextSeekFetch
            nextSeekFetch = null
            nextSeekFetchOffset = -1L
            nextSeekFetchLength = 0L
            pending
        }
        stale?.cancel(true)
        lastDemandBlock.set(-1L)
        cancelAllSpeculative()
    }

    private fun isBlockComplete(blockIndex: Long): Boolean {
        val expected = blockBytes(blockIndex)
        if (expected <= 0) return false
        synchronized(lock) {
            val slot = blocks[blockIndex]
            return slot != null && slot.length >= expected
        }
    }

    /**
     * Reads at absolute file [offset] into [buffer] at [bufferOffset].
     * Returns the number of bytes copied, 0 at end of file, or -1 when the read was cancelled or
     * the window is closed. Throws [IOException] on a real read failure.
     */
    @Throws(IOException::class)
    fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int {
        if (length <= 0) return 0
        if (closed.get()) return -1
        if (broken.get()) throw IOException("Video window is no longer usable")
        if (Thread.currentThread().isInterrupted) return -1
        val total = size
        if (offset < 0L || bufferOffset < 0 || bufferOffset > buffer.size || length > buffer.size - bufferOffset) {
            throw IOException("Invalid video read range offset=$offset length=$length")
        }
        if (total <= 0L) throw IOException("Unknown video size")
        if (offset >= total) return 0
        lastAccessNs.set(System.nanoTime())

        val want = minOf(length.toLong(), total - offset).toInt()
        var copied = 0
        val firstBlock = offset / blockSize
        noteDemand(firstBlock)
        // Capture the epoch *after* noteDemand: a jump inside this read is our own demand, not a
        // concurrent seek, and a failure in it must still mark the window broken.
        val epochAtStart = epoch.get()

        try {
            if (smallReadWindow()) {
                // During the startup window serve small sequential reads from a 256 KiB chunk and
                // keep one next chunk in flight, so Media3 NAL/header reads do not each pay a
                // serial round trip. At most one network wait per readAt call keeps the first
                // bytes moving to the extractor as soon as they arrive.
                var networkTouched = false
                while (copied < want) {
                    if (closed.get()) return if (copied > 0) copied else -1
                    if (Thread.currentThread().isInterrupted) return if (copied > 0) copied else -1
                    if (epoch.get() != epochAtStart) return if (copied > 0) copied else -1
                    val absolute = offset + copied
                    val blockIndex = absolute / blockSize
                    val blockStart = blockIndex * blockSize
                    val inBlock = (absolute - blockStart).toInt()
                    val need = minOf(want - copied, blockSize - inBlock, seekStartupBytes)
                    val cached = copyCached(blockIndex, inBlock, buffer, bufferOffset + copied, need)
                    if (cached > 0) {
                        copied += cached
                        continue
                    }
                    val chunk = copySeekChunk(absolute, buffer, bufferOffset + copied, want - copied)
                    if (chunk.count > 0) {
                        copied += chunk.count
                        if (chunk.promoted) scheduleNextSeekChunk(epochAtStart)
                        continue
                    }
                    if (networkTouched) break
                    if (awaitNextSeekChunk(absolute, epochAtStart)) {
                        networkTouched = true
                        continue
                    }
                    if (closed.get() || epoch.get() != epochAtStart || Thread.currentThread().isInterrupted) {
                        return if (copied > 0) copied else -1
                    }
                    networkTouched = true
                    val continues = seekChunkContinues(absolute)
                    val playbackSized = continues || (want - copied) >= seekStartupBytes
                    val fetch = if (playbackSized) {
                        minOf(seekStartupBytes.toLong(), total - absolute).toInt()
                    } else {
                        need
                    }
                    if (fetch <= 0) return if (copied > 0) copied else -1
                    if (playbackSized) {
                        val stale = cancelNextSeekPrefetch()
                        stale?.cancel(true)
                        val n = readSeekChunk(
                            absolute,
                            blockIndex,
                            inBlock,
                            buffer,
                            bufferOffset + copied,
                            want - copied,
                            fetch,
                            epochAtStart,
                        )
                        if (n > 0) {
                            copied += n
                            scheduleNextSeekChunk(epochAtStart)
                            continue
                        }
                        return if (copied > 0) copied else n
                    }
                    val n = readUncached(
                        absolute,
                        blockIndex,
                        inBlock,
                        buffer,
                        bufferOffset + copied,
                        need,
                        epochAtStart,
                    )
                    if (n > 0) copied += n
                    return if (copied > 0) copied else n
                }
                return copied
            }

            while (copied < want) {
                if (closed.get()) return if (copied > 0) copied else -1
                if (Thread.currentThread().isInterrupted) return if (copied > 0) copied else -1
                if (epoch.get() != epochAtStart) return if (copied > 0) copied else -1
                val absolute = offset + copied
                val blockIndex = absolute / blockSize
                val blockStart = blockIndex * blockSize
                val inBlock = (absolute - blockStart).toInt()
                val block = getOrLoadBlock(blockIndex)
                if (block == null) {
                    if (closed.get() || epoch.get() != epochAtStart || Thread.currentThread().isInterrupted) {
                        return if (copied > 0) copied else -1
                    }
                    throw IOException("Failed to load video block $blockIndex")
                }
                if (closed.get() || epoch.get() != epochAtStart || Thread.currentThread().isInterrupted) {
                    return if (copied > 0) copied else -1
                }
                if (inBlock >= block.length) {
                    return if (copied > 0) copied else throw IOException("Short video block $blockIndex")
                }
                val n = minOf(want - copied, block.length - inBlock)
                System.arraycopy(block.bytes, inBlock, buffer, bufferOffset + copied, n)
                copied += n
            }
        } catch (e: VideoReadCancelledException) {
            // Media3 cancelled the old load by interrupting this thread. The window is healthy;
            // the next seek must reuse it instead of rebuilding the SMB channel.
            return if (copied > 0) copied else -1
        } catch (e: IOException) {
            // A concurrent seek increments the epoch; the old reader must not poison the shared
            // window when its cancelled read returns after the new seek has already started.
            if (closed.get() || epoch.get() != epochAtStart || Thread.currentThread().isInterrupted) {
                return if (copied > 0) copied else -1
            }
            // A transient transport failure must not destroy the whole 56 MiB window and its SMB
            // handle. The reader has its own reconnect/retry budget, Media3's load policy retries
            // the failing loader, and the cached blocks stay reusable by the next read.
            throw e
        }
        schedulePrefetch(firstBlock)
        return copied
    }

    private fun smallReadWindow(): Boolean = System.nanoTime() < smallReadUntilNs.get()

    private fun noteDemand(blockIndex: Long) {
        val previous = lastDemandBlock.getAndSet(blockIndex)
        if (previous < 0L) return
        if (kotlin.math.abs(blockIndex - previous) <= 1L) return
        epoch.incrementAndGet()
        cancelStalePrefetch(keep = blockIndex)
    }

    private fun copyCached(
        blockIndex: Long,
        inBlock: Int,
        buffer: ByteArray,
        bufferOffset: Int,
        need: Int,
    ): Int {
        synchronized(lock) {
            val slot = blocks[blockIndex] ?: return 0
            if (slot.length <= inBlock) return 0
            val n = minOf(need, slot.length - inBlock)
            System.arraycopy(slot.bytes, inBlock, buffer, bufferOffset, n)
            return n
        }
    }

    private data class ChunkCopy(val count: Int, val promoted: Boolean)

    private fun copySeekChunk(
        absolute: Long,
        buffer: ByteArray,
        bufferOffset: Int,
        need: Int,
    ): ChunkCopy {
        if (need <= 0) return ChunkCopy(0, false)
        synchronized(lock) {
            val primary = copyChunkLocked(seekChunk, absolute, buffer, bufferOffset, need)
            if (primary > 0) return ChunkCopy(primary, false)
            val next = copyChunkLocked(seekChunkNext, absolute, buffer, bufferOffset, need)
            if (next > 0) {
                // Continue from the prefetched chunk as the new primary and prefetch the one after
                // it on demand; the background side never reads more than one chunk ahead.
                seekChunk.offset = seekChunkNext.offset
                seekChunk.bytes = seekChunkNext.bytes
                seekChunk.length = seekChunkNext.length
                seekChunkNext.clear()
                return ChunkCopy(next, true)
            }
            return ChunkCopy(0, false)
        }
    }

    private fun copyChunkLocked(
        chunk: SeekChunk,
        absolute: Long,
        buffer: ByteArray,
        bufferOffset: Int,
        need: Int,
    ): Int {
        val bytes = chunk.bytes ?: return 0
        val base = chunk.offset
        val len = chunk.length
        if (base < 0L || len <= 0 || absolute < base || absolute >= base + len) return 0
        val n = minOf(need.toLong(), base + len - absolute).toInt()
        if (n <= 0) return 0
        System.arraycopy(bytes, (absolute - base).toInt(), buffer, bufferOffset, n)
        return n
    }

    private fun seekChunkContinues(absolute: Long): Boolean {
        synchronized(lock) {
            val primary = seekChunk
            val next = seekChunkNext
            if (primary.bytes == null && next.bytes == null) return true
            if (covers(primary, absolute)) return true
            if (covers(next, absolute)) return true
            if (nextSeekFetch != null && nextSeekFetchOffset >= 0L &&
                absolute >= nextSeekFetchOffset && absolute <= nextSeekFetchOffset + nextSeekFetchLength
            ) {
                return true
            }
            return false
        }
    }

    private fun covers(chunk: SeekChunk, absolute: Long): Boolean {
        if (chunk.bytes == null || chunk.offset < 0L || chunk.length <= 0) return false
        return absolute >= chunk.offset && absolute <= chunk.offset + chunk.length
    }

    private fun awaitNextSeekChunk(absolute: Long, epochAtStart: Int): Boolean {
        val task = synchronized(lock) {
            if (nextSeekFetch != null && nextSeekFetchOffset == absolute) nextSeekFetch else null
        } ?: return false
        try {
            task.get()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw VideoReadCancelledException("Startup chunk wait cancelled", e)
        } catch (_: Throwable) {
            return false
        }
        if (closed.get() || epoch.get() != epochAtStart) return false
        if (Thread.currentThread().isInterrupted) {
            throw VideoReadCancelledException("Startup chunk wait interrupted")
        }
        synchronized(lock) {
            val next = seekChunkNext
            val bytes = next.bytes ?: return false
            val base = next.offset
            val len = next.length
            return bytes.isNotEmpty() && base >= 0L && len > 0 && absolute >= base && absolute < base + len
        }
    }

    private fun scheduleNextSeekChunk(epochAtStart: Int) {
        if (closed.get() || epoch.get() != epochAtStart || !smallReadWindow()) return
        synchronized(lock) {
            if (closed.get() || epoch.get() != epochAtStart || !smallReadWindow()) return
            val primary = seekChunk
            if (primary.bytes == null || primary.offset < 0L || primary.length <= 0) return
            if (seekChunkNext.bytes != null || nextSeekFetch != null) return
            val offset = primary.offset + primary.length
            val total = size
            if (offset >= total) return
            val length = minOf(seekStartupBytes.toLong(), total - offset).toInt()
            if (length <= 0) return
            val executor = seekPrefetchExecutor ?: Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "video-window-startup").apply { isDaemon = true }
            }.also { seekPrefetchExecutor = it }
            lateinit var task: Future<*>
            try {
                task = executor.submit<Unit> {
                    val scratch = ByteArray(length)
                    val got = try {
                        reader.prefetchReadAt(offset, scratch, 0, length)
                    } catch (_: Throwable) {
                        0
                    }
                    synchronized(lock) {
                        if (nextSeekFetch === task) {
                            nextSeekFetch = null
                            nextSeekFetchOffset = -1L
                            nextSeekFetchLength = 0L
                            if (got > 0 && !closed.get() && epoch.get() == epochAtStart &&
                                smallReadWindow()
                            ) {
                                seekChunkNext.offset = offset
                                seekChunkNext.bytes = scratch
                                seekChunkNext.length = got
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                return
            }
            nextSeekFetch = task
            nextSeekFetchOffset = offset
            nextSeekFetchLength = length.toLong()
        }
    }

    private fun cancelNextSeekPrefetch(): Future<*>? {
        synchronized(lock) {
            val pending = nextSeekFetch
            nextSeekFetch = null
            nextSeekFetchOffset = -1L
            nextSeekFetchLength = 0L
            seekChunkNext.clear()
            return pending
        }
    }

    private fun readSeekChunk(
        absolute: Long,
        blockIndex: Long,
        inBlock: Int,
        buffer: ByteArray,
        bufferOffset: Int,
        want: Int,
        fetch: Int,
        epochAtStart: Int,
    ): Int {
        val scratch = ByteArray(fetch)
        val got = readReader(absolute, scratch, 0, fetch, urgent = true)
        if (got <= 0) return got
        if (closed.get() || epoch.get() != epochAtStart || Thread.currentThread().isInterrupted) {
            // A newer seek already replaced the startup chunk; never write stale bytes into it.
            throw VideoReadCancelledException("Seek startup read superseded at $absolute")
        }
        synchronized(lock) {
            if (!closed.get() && epoch.get() == epochAtStart) {
                seekChunk.offset = absolute
                seekChunk.bytes = scratch
                seekChunk.length = got
            }
        }
        remember(blockIndex, inBlock, scratch, 0, got)
        val give = minOf(want, got)
        System.arraycopy(scratch, 0, buffer, bufferOffset, give)
        return give
    }

    private fun readUncached(
        absolute: Long,
        blockIndex: Long,
        inBlock: Int,
        buffer: ByteArray,
        bufferOffset: Int,
        need: Int,
        epochAtStart: Int,
    ): Int {
        val n = readReader(absolute, buffer, bufferOffset, need, urgent = true)
        if (n > 0 && epoch.get() == epochAtStart && !closed.get() && !Thread.currentThread().isInterrupted) {
            remember(blockIndex, inBlock, buffer, bufferOffset, n)
        }
        return n
    }

    private fun readReader(
        offset: Long,
        buffer: ByteArray,
        bufferOffset: Int,
        length: Int,
        urgent: Boolean,
    ): Int {
        return try {
            if (urgent) {
                reader.readAt(offset, buffer, bufferOffset, length)
            } else {
                reader.prefetchReadAt(offset, buffer, bufferOffset, length)
            }
        } catch (e: VideoReadCancelledException) {
            throw e
        } catch (e: IOException) {
            throw e
        } catch (e: Throwable) {
            if (Thread.currentThread().isInterrupted) throw VideoReadCancelledException("Video read interrupted", e)
            throw IOException("Video read failed at $offset", e)
        }
    }

    private fun remember(
        blockIndex: Long,
        inBlock: Int,
        source: ByteArray,
        sourceOffset: Int,
        count: Int,
    ) {
        val expected = blockBytes(blockIndex)
        if (expected <= 0 || inBlock < 0 || count <= 0 || inBlock + count > expected) return
        synchronized(lock) {
            if (closed.get()) return
            var slot = blocks[blockIndex]
            if (slot == null) {
                if (inBlock != 0) return
                slot = Block(ByteArray(expected), 0)
                blocks[blockIndex] = slot
            }
            if (slot.length != inBlock) return
            System.arraycopy(source, sourceOffset, slot.bytes, inBlock, count)
            slot.length += count
        }
    }

    private fun blockBytes(blockIndex: Long): Int {
        if (blockIndex < 0L) return 0
        val blockStart = blockIndex * blockSize
        if (blockStart >= size) return 0
        return minOf(blockSize.toLong(), size - blockStart).toInt()
    }

    private fun getOrLoadBlock(blockIndex: Long): Block? {
        if (blockIndex < 0L || blockIndex * blockSize >= size) return null
        while (!closed.get()) {
            if (Thread.currentThread().isInterrupted) throw VideoReadCancelledException()
            var join: Future<Block?>? = null
            var runLocal: FutureTask<Block?>? = null
            var superseded: Future<Block?>? = null
            val expected = blockBytes(blockIndex)
            if (expected <= 0) return null
            val myEpoch = epoch.get()
            synchronized(lock) {
                if (closed.get()) return null
                blocks[blockIndex]?.let { if (it.length >= expected) return it }
                val existing = inFlight[blockIndex]
                if (existing != null && !existing.speculative && existing.epoch == myEpoch) {
                    join = existing.future
                } else {
                    if (existing != null) {
                        // Never join a demand future started in an older epoch: after a seek it
                        // returns null, which the new epoch would otherwise misread as a failure.
                        inFlight.remove(blockIndex)
                        superseded = existing.future
                    }
                    lateinit var task: FutureTask<Block?>
                    task = FutureTask {
                        try {
                            loadBlockBytes(blockIndex, urgent = true)
                        } finally {
                            synchronized(lock) { removeInFlight(blockIndex, task) }
                        }
                    }
                    inFlight[blockIndex] = InFlight(task, speculative = false, epoch = myEpoch)
                    runLocal = task
                }
            }
            superseded?.cancel(true)
            if (runLocal != null) {
                runLocal.run()
                return awaitBlock(runLocal)
            }
            if (join != null) return awaitBlock(join)
        }
        return null
    }

    private fun awaitBlock(future: Future<Block?>): Block? = try {
        future.get()
    } catch (e: ExecutionException) {
        when (val cause = e.cause) {
            is VideoReadCancelledException -> throw cause
            is IOException -> throw cause
            else -> throw IOException("Video block load failed", cause)
        }
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw VideoReadCancelledException("Interrupted while loading video", e)
    } catch (e: CancellationException) {
        Thread.currentThread().interrupt()
        throw VideoReadCancelledException("Video block load cancelled", e)
    } catch (e: Exception) {
        throw IOException("Video block load failed", e)
    }

    private fun loadBlockBytes(blockIndex: Long, urgent: Boolean): Block? {
        if (closed.get()) return null
        val blockStart = blockIndex * blockSize
        if (blockStart >= size) return null
        val expected = minOf(blockSize.toLong(), size - blockStart).toInt()
        if (expected <= 0) return null

        val bytes = ByteArray(expected)
        var filled = synchronized(lock) {
            val slot = blocks[blockIndex]
            if (slot != null && slot.length > 0) {
                System.arraycopy(slot.bytes, 0, bytes, 0, slot.length)
                slot.length
            } else {
                0
            }
        }
        val epochAtStart = epoch.get()
        while (filled < expected) {
            if (closed.get()) return null
            if (Thread.currentThread().isInterrupted) throw VideoReadCancelledException()
            if (epoch.get() != epochAtStart) return null
            val from = blockStart + filled
            val pipeline = minOf(pipelineBytes.toLong(), size - from).toInt()
            if (pipeline <= 0) break
            val readBuf = ByteArray(pipeline)
            val n = readReader(from, readBuf, 0, pipeline, urgent = urgent)
            if (n > 0) {
                var left = n
                var srcOff = 0
                var abs = from
                while (left > 0) {
                    val idx = abs / blockSize
                    val inBlock = (abs - idx * blockSize).toInt()
                    val piece = minOf(left, blockSize - inBlock)
                    if (idx == blockIndex) {
                        System.arraycopy(readBuf, srcOff, bytes, inBlock, piece)
                        filled = inBlock + piece
                    } else {
                        remember(idx, inBlock, readBuf, srcOff, piece)
                    }
                    left -= piece
                    srcOff += piece
                    abs += piece
                }
                continue
            }
            if (n <= 0 && from >= size) break
            if (closed.get() || epoch.get() != epochAtStart || Thread.currentThread().isInterrupted) {
                if (Thread.currentThread().isInterrupted) throw VideoReadCancelledException()
                return null
            }
            throw IOException("Video read ended early at $from of $size")
        }
        if (closed.get()) return null
        if (epoch.get() != epochAtStart || Thread.currentThread().isInterrupted) {
            if (Thread.currentThread().isInterrupted) throw VideoReadCancelledException()
            return null
        }
        if (filled <= 0) return null
        val block = Block(bytes, filled)
        if (filled == expected) {
            synchronized(lock) {
                if (!closed.get()) {
                    val current = blocks[blockIndex]
                    if (current == null || current.length < block.length) {
                        blocks[blockIndex] = block
                    }
                }
            }
        }
        return block
    }

    private fun schedulePrefetch(fromBlock: Long) {
        val executor = prefetchExecutor ?: return
        if (closed.get() || prefetchAhead <= 0) return
        val myEpoch = epoch.get()
        val step = (pipelineBytes / blockSize).coerceAtLeast(1)
        for (i in step..prefetchAhead step step) {
            val blockIndex = fromBlock + i
            if (blockIndex * blockSize >= size) break
            lateinit var task: FutureTask<Block?>
            synchronized(lock) {
                if (closed.get() || myEpoch != epoch.get()) return
                val expected = blockBytes(blockIndex)
                val slot = blocks[blockIndex]
                if ((slot != null && slot.length >= expected) || inFlight.containsKey(blockIndex)) continue
                if (inFlight.values.count { it.speculative } >= prefetchAhead) return
                task = FutureTask {
                    try {
                        if (closed.get() || myEpoch != epoch.get()) null
                        else loadBlockBytes(blockIndex, urgent = false)
                    } catch (_: Throwable) {
                        null
                    } finally {
                        synchronized(lock) { removeInFlight(blockIndex, task) }
                    }
                }
                inFlight[blockIndex] = InFlight(task, speculative = true, epoch = myEpoch)
            }
            try {
                executor.execute(task)
            } catch (_: RuntimeException) {
                synchronized(lock) { removeInFlight(blockIndex, task) }
                task.cancel(false)
            }
        }
    }

    private fun removeInFlight(blockIndex: Long, future: Future<*>) {
        val current = inFlight[blockIndex]
        if (current?.future === future) inFlight.remove(blockIndex)
    }

    private fun cancelStalePrefetch(keep: Long) {
        val doomed = synchronized(lock) {
            val drop = inFlight.filter { (index, load) ->
                load.speculative && index != keep &&
                    (index < keep - 1L || index > keep + prefetchAhead)
            }
            drop.keys.forEach { inFlight.remove(it) }
            drop.values.map { it.future }
        }
        doomed.forEach { it.cancel(true) }
    }

    private fun cancelAllSpeculative() {
        val doomed = synchronized(lock) {
            val drop = inFlight.filterValues { it.speculative }
            drop.keys.forEach { inFlight.remove(it) }
            drop.values.map { it.future }
        }
        doomed.forEach { it.cancel(true) }
    }

    /** Number of complete/partial blocks currently held, for diagnostics and tests. */
    internal fun cachedBlockCount(): Int = synchronized(lock) { blocks.size }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        epoch.incrementAndGet()
        val pending = synchronized(lock) {
            val snapshot = inFlight.values.map { it.future } + listOfNotNull(nextSeekFetch)
            inFlight.clear()
            nextSeekFetch = null
            nextSeekFetchOffset = -1L
            nextSeekFetchLength = 0L
            blocks.clear()
            seekChunk.clear()
            seekChunkNext.clear()
            snapshot
        }
        pending.forEach { it.cancel(true) }
        prefetchExecutor?.shutdownNow()
        seekPrefetchExecutor?.shutdownNow()
        runCatching { reader.close() }
        runCatching { onClose() }
    }

    companion object {
        const val DEFAULT_BLOCK_SIZE = 2 * 1024 * 1024
        const val DEFAULT_WINDOW_BLOCKS = 28
        // Media3's own loader already keeps a multi-second read-ahead buffer ahead of the
        // playhead. Extra parallel 8 MiB speculative fills only compete with demand on the
        // single SMB link, which is what makes the first seek chunk wait behind bulk READs.
        // Keep the machinery (tests/diagnostics can opt in) but default it off for playback.
        const val DEFAULT_PREFETCH_AHEAD = 0
        const val DEFAULT_PREFETCH_PARALLEL = 4
        const val DEFAULT_SEEK_STARTUP_BYTES = 256 * 1024
        const val DEFAULT_SEEK_STARTUP_MS = 3_000L
        const val DEFAULT_PIPELINE_BYTES = 8 * 1024 * 1024
    }
}
