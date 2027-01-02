package com.zflgm.player.core.media.network.clients

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2Dialect
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskEntry
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File as SmbFile
import com.zflgm.player.core.common.Logger
import com.zflgm.player.core.media.network.NetworkClient
import com.zflgm.player.core.media.network.PrefetchInputStream
import com.zflgm.player.core.media.network.RandomAccessNetworkClient
import com.zflgm.player.core.media.network.RandomAccessReader
import com.zflgm.player.core.media.network.VideoReadCancelledException
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import java.io.IOException
import java.io.InputStream
import java.util.EnumSet
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * SMB2/3 client backed by smbj. [NetworkConnection.path] holds only the share name; browse paths
 * are relative to the share root.
 */
class SmbClient(private val connection: NetworkConnection) : NetworkClient, RandomAccessNetworkClient {

    @Volatile private var client: SMBClient? = null
    @Volatile private var smbConnection: Connection? = null
    @Volatile private var session: Session? = null
    @Volatile private var diskShare: DiskShare? = null

    private val shareName: String get() = connection.path.trim('/')

    override val rootPath: String = ""

    override suspend fun connect(): Result<Unit> = connectInternal(verifyShare = true)

    override suspend fun connectForVideo(): Result<Unit> = connectInternal(verifyShare = false)

    private suspend fun connectInternal(verifyShare: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            // Closing a dead SMB session can block in the protocol CLOSE round trips until the
            // socket timeout. Detach it and close its objects asynchronously so reconnecting never
            // holds the reader lock (or the caller) for tens of seconds.
            closeCurrentConnection()
            require(shareName.isNotEmpty() && !shareName.contains('/')) {
                "Path must be just the share name (e.g. Media), without any folders."
            }
            // Disable signing/encryption: avoids Key.getEncoded() crashes on Android.
            val config = SmbConfig.builder()
                .withTimeout(30, TimeUnit.SECONDS)
                .withSoTimeout(35, TimeUnit.SECONDS)
                .withDialects(
                    SMB2Dialect.SMB_3_1_1,
                    SMB2Dialect.SMB_3_0_2,
                    SMB2Dialect.SMB_3_0,
                    SMB2Dialect.SMB_2_1,
                    SMB2Dialect.SMB_2_0_2,
                )
                .withDfsEnabled(false)
                .withMultiProtocolNegotiate(true)
                .withSigningRequired(false)
                .withEncryptData(false)
                // Add large buffer sizes (e.g., 8MB)
                .withReadBufferSize(8 * 1024 * 1024)
                .withWriteBufferSize(8 * 1024 * 1024)
                .withSocketFactory(SmbSocketFactory)
                .build()

            var createdClient: SMBClient? = null
            var createdConnection: Connection? = null
            var createdSession: Session? = null
            var createdShare: DiskShare? = null
            try {
                val smbClient = SMBClient(config).also { createdClient = it }
                val conn = smbClient.connect(connection.host, connection.effectivePort)
                    .also { createdConnection = it }
                val authContext = if (connection.isAnonymous) {
                    AuthenticationContext.anonymous()
                } else {
                    AuthenticationContext(connection.username, connection.password.toCharArray(), null)
                }
                val sess = conn.authenticate(authContext).also { createdSession = it }
                // Verify the share is reachable, then keep the tree connect open: file operations
                // reuse it instead of reconnecting per call. The dedicated video lane skips the
                // root listing because it opens a known file and wants the handshake as short as
                // possible.
                val share = sess.connectShare(shareName) as? DiskShare
                    ?: error("Share '$shareName' is not a disk share")
                createdShare = share
                if (verifyShare) share.list("")

                client = smbClient
                smbConnection = conn
                session = sess
                diskShare = share
                Logger.logInfo("SmbClient", "Connected to ${connection.host}/$shareName")
            } catch (t: Throwable) {
                runCatching { createdShare?.close() }
                runCatching { createdSession?.close() }
                runCatching { createdConnection?.close() }
                runCatching { createdClient?.close() }
                throw t
            }
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        closeCurrentConnection()
    }

    private fun closeCurrentConnection() {
        val oldShare = diskShare
        val oldSession = session
        val oldConnection = smbConnection
        val oldClient = client
        diskShare = null
        session = null
        smbConnection = null
        client = null
        if (oldShare == null && oldSession == null && oldConnection == null && oldClient == null) return
        closeAsync {
            runCatching { oldShare?.close() }
            runCatching { oldSession?.close() }
            runCatching { oldConnection?.close() }
            runCatching { oldClient?.close() }
        }
    }

    private fun closeAsync(block: () -> Unit) {
        runCatching {
            asyncCloseExecutor.execute {
                runCatching(block)
            }
        }
    }

    /**
     * A live session and socket are not enough: when the transport dies (Wi-Fi blip, server-side
     * abort, socket timeout) smbj closes the tree connect but leaves the two objects above reporting
     * connected. Handing such a client out again makes every read fail with "DiskShare has already
     * been closed" and no retry can recover, so the share's own state is part of the answer.
     */
    override fun isConnected(): Boolean =
        session != null &&
            smbConnection?.isConnected == true &&
            diskShare?.isConnected == true

    override suspend fun listFiles(path: String): Result<List<NetworkFile>> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isConnected()) connect().getOrThrow()
            val relative = path.trim('/')
            ensureShare().list(smbPath(relative)).mapNotNull { info ->
                val name = info.fileName
                if (name == "." || name == ".." || name.endsWith("$")) return@mapNotNull null
                val isDirectory = info.fileAttributes and 0x10L != 0L // FILE_ATTRIBUTE_DIRECTORY
                NetworkFile(
                    name = name,
                    path = if (relative.isEmpty()) name else "$relative/$name",
                    isDirectory = isDirectory,
                    size = if (isDirectory) 0 else info.endOfFile,
                    modified = info.lastWriteTime?.toEpochMillis(),
                )
            }
        }
    }

    override suspend fun fileSize(path: String): Long = withContext(Dispatchers.IO) {
        runCatching {
            if (!isConnected()) connect().getOrThrow()
            val file = openReadFile(ensureShare(), path)
            try {
                // Cached on the open handle, so repeat calls cost no round trips.
                file.fileInformation.standardInformation.endOfFile
            } finally {
                runCatching { file.close() }
            }
        }.getOrDefault(-1L)
    }

    override suspend fun openStream(path: String, offset: Long): InputStream = withContext(Dispatchers.IO) {
        if (!isConnected()) connect().getOrThrow()
        // Every stream owns its own SMB handle. Reusing one handle across seeks let abandoned
        // prefetch threads read through the same handle as the newly opened stream; closing this
        // handle on close is also what releases the old reader threads promptly.
        val file = openReadFile(ensureShare(), path)
        PrefetchInputStream(
            reader = { fileOffset, buffer, destOffset, length ->
                file.read(buffer, fileOffset, destOffset, length)
            },
            startOffset = offset,
            onClosed = { runCatching { file.close() } },
        )
    }

    override suspend fun openDirectStream(path: String, offset: Long): InputStream = withContext(Dispatchers.IO) {
        if (!isConnected()) connect().getOrThrow()
        val file = openReadFile(ensureShare(), path)
        DirectSmbInputStream(
            reader = { fileOffset, buffer, destOffset, length ->
                file.read(buffer, fileOffset, destOffset, length)
            },
            startOffset = offset,
            onClosed = { runCatching { file.close() } },
        )
    }

    override suspend fun openPipelinedStream(
        path: String,
        offset: Long,
        pipelineDepth: Int,
    ): InputStream = withContext(Dispatchers.IO) {
        if (!isConnected()) connect().getOrThrow()
        val file = openReadFile(ensureShare(), path)
        val size = try {
            file.fileInformation.standardInformation.endOfFile
        } catch (t: Throwable) {
            runCatching { file.close() }
            throw t
        }
        if (size <= 0L || offset >= size) {
            return@withContext DirectSmbInputStream(
                reader = { fileOffset, buffer, destOffset, length ->
                    file.read(buffer, fileOffset, destOffset, length)
                },
                startOffset = offset,
                onClosed = { runCatching { file.close() } },
            )
        }
        try {
            SmbPipelinedInputStream(
                size = size,
                startOffset = offset,
                pipelineDepth = pipelineDepth,
                executor = imagePipelineExecutor,
                reader = { fileOffset, buffer, destOffset, length ->
                    file.read(buffer, fileOffset, destOffset, length)
                },
                onClosed = { closeAsync { runCatching { file.close() } } },
            )
        } catch (t: Throwable) {
            closeAsync { runCatching { file.close() } }
            throw t
        }
    }

    /**
     * One SMB file handle that supports concurrent positioned reads. This is the video lane's
     * sticky handle: seeks only move the read offset, so the TCP session and tree connect stay
     * warm instead of opening and closing a handle on every DataSource.open().
     */
    override suspend fun openRandomAccess(path: String): RandomAccessReader = withContext(Dispatchers.IO) {
        if (!isConnected()) connectForVideo().getOrThrow()
        val normalized = path.trim('/')
        val file = openReadFile(ensureShare(), normalized)
        val size = try {
            file.fileInformation.standardInformation.endOfFile
        } catch (t: Throwable) {
            runCatching { file.close() }
            throw t
        }
        SmbRandomAccessReader(normalized, file, size)
    }

    private fun ensureShare(): DiskShare {
        diskShare?.let { return it }
        val sess = session ?: error("Not connected")
        return (sess.connectShare(shareName) as DiskShare).also { diskShare = it }
    }

    override suspend fun deleteFile(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isConnected()) connect().getOrThrow()
            ensureShare().rm(smbPath(path.trim('/')))
        }
    }

    override suspend fun deletePath(path: String, isDirectory: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isConnected()) connect().getOrThrow()
            val relative = normalizeRelativeRemotePath(path)
            check(relative.isNotEmpty()) { "Refusing to delete the share root" }
            val share = ensureShare()
            if (isDirectory) share.rmdir(smbPath(relative), true) else share.rm(smbPath(relative))
        }
    }

    override suspend fun createDirectory(path: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isConnected()) connect().getOrThrow()
            val relative = normalizeRelativeRemotePath(path)
            check(relative.isNotEmpty()) { "Refusing to create the share root" }
            ensureShare().mkdir(smbPath(relative))
        }
    }

    override suspend fun renamePath(
        sourcePath: String,
        destinationPath: String,
        isDirectory: Boolean,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isConnected()) connect().getOrThrow()
            val source = normalizeRelativeRemotePath(sourcePath)
            val destination = normalizeRelativeRemotePath(destinationPath)
            check(source.isNotEmpty() && destination.isNotEmpty()) { "Refusing to move the share root" }
            val share = ensureShare()
            val shareAccess = SMB2ShareAccess.ALL
            val access = EnumSet.of(AccessMask.DELETE, AccessMask.FILE_READ_ATTRIBUTES)
            val entry: DiskEntry = if (isDirectory) {
                share.openDirectory(
                    smbPath(source),
                    access,
                    null,
                    shareAccess,
                    SMB2CreateDisposition.FILE_OPEN,
                    null,
                )
            } else {
                share.openFile(
                    smbPath(source),
                    access,
                    null,
                    shareAccess,
                    SMB2CreateDisposition.FILE_OPEN,
                    null,
                )
            }
            try {
                entry.rename(smbPath(destination), false)
            } finally {
                runCatching { entry.close() }
            }
        }
    }

    private fun openReadFile(share: DiskShare, path: String) = share.openFile(
        smbPath(path.trim('/')),
        EnumSet.of(AccessMask.GENERIC_READ),
        null,
        EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
        SMB2CreateDisposition.FILE_OPEN,
        null,
    )

    private fun smbPath(relative: String): String = relative.replace('/', '\\')

    /**
     * Video-lane random reader. Large reads are split into four rolling 1 MiB SMB READs (the same
     * shape LocalViewer uses for its 8 MiB range), a cancelled/interrupted read is reported as
     * [VideoReadCancelledException] instead of poisoning the window, and short transport failures
     * reconnect the dedicated client without rebuilding the whole window.
     */
    private inner class SmbRandomAccessReader(
        private val path: String,
        initialFile: SmbFile,
        initialSize: Long,
    ) : RandomAccessReader {

        @Volatile private var file: SmbFile = initialFile
        @Volatile private var currentSize: Long = initialSize

        private val closed = AtomicBoolean(false)
        private val generation = AtomicInteger(0)
        private val suspectGeneration = AtomicInteger(-1)
        private val reconnectLock = Any()
        private val lastReadAtNs = AtomicLong(System.nanoTime())

        private val urgentReadExecutor = java.util.concurrent.ThreadPoolExecutor(
            2,
            16,
            30L,
            TimeUnit.SECONDS,
            java.util.concurrent.SynchronousQueue(),
            { runnable -> Thread(runnable, "smb-video-urgent").apply { isDaemon = true } },
            java.util.concurrent.ThreadPoolExecutor.CallerRunsPolicy(),
        )
        private val prefetchReadExecutor = Executors.newFixedThreadPool(READ_PIPELINE) { runnable ->
            Thread(runnable, "smb-video-prefetch").apply { isDaemon = true }
        }
        private val pingExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "smb-video-ping").apply { isDaemon = true }
        }

        init {
            pingExecutor.scheduleWithFixedDelay(
                { pingIfIdle() },
                IDLE_PING_MS,
                IDLE_PING_MS,
                TimeUnit.MILLISECONDS,
            )
        }

        override val size: Long
            get() = currentSize

        override fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int =
            readAtInternal(offset, buffer, bufferOffset, length, urgent = true)

        override fun prefetchReadAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int =
            readAtInternal(offset, buffer, bufferOffset, length, urgent = false)

        private fun readAtInternal(
            offset: Long,
            buffer: ByteArray,
            bufferOffset: Int,
            length: Int,
            urgent: Boolean,
        ): Int {
            if (closed.get()) throw IOException("SMB random-access handle is closed")
            if (length == 0) return 0
            if (offset < 0L || bufferOffset < 0 || bufferOffset > buffer.size || length > buffer.size - bufferOffset) {
                throw IOException("Invalid SMB read range offset=$offset length=$length")
            }
            if (Thread.currentThread().isInterrupted) {
                throw VideoReadCancelledException("SMB read cancelled before offset=$offset")
            }
            lastReadAtNs.set(System.nanoTime())

            if (urgent) {
                val suspect = suspectGeneration.get()
                if (suspect >= 0 && suspect == generation.get()) {
                    try {
                        reconnectIfGeneration(suspect)
                    } catch (t: Throwable) {
                        if (t is InterruptedException) {
                            Thread.currentThread().interrupt()
                            throw VideoReadCancelledException("SMB reconnect cancelled", t)
                        }
                        if (t is VideoReadCancelledException || isCancellation(t) || Thread.currentThread().isInterrupted) {
                            throw t as? VideoReadCancelledException
                                ?: VideoReadCancelledException("SMB reconnect cancelled", t)
                        }
                        // The normal read/retry path below will try the connection again.
                    }
                }
            }

            var failedAttempts = 0
            while (true) {
                if (closed.get()) throw IOException("SMB random-access handle is closed")
                if (Thread.currentThread().isInterrupted) {
                    throw VideoReadCancelledException("SMB read cancelled at offset=$offset")
                }
                val gen = generation.get()
                val current = file
                try {
                    val n = readOnce(current, offset, buffer, bufferOffset, length, urgent)
                    if (n > 0) return n
                    if (offset >= currentSize) return n
                    throw IOException("SMB read returned $n at offset=$offset (size=$currentSize)")
                } catch (t: Throwable) {
                    if (t is VideoReadCancelledException || isCancellation(t)) {
                        throw t as? VideoReadCancelledException
                            ?: VideoReadCancelledException("SMB read cancelled at offset=$offset", t)
                    }
                    if (!urgent) {
                        // Prefetch is best-effort: never let a speculative failure reconnect the
                        // sticky handle out from under an active demand read.
                        throw t as? IOException ?: IOException("SMB prefetch failed at offset=$offset", t)
                    }
                    failedAttempts++
                    if (failedAttempts >= MAX_READ_ATTEMPTS) {
                        throw t as? IOException ?: IOException("SMB read failed at offset=$offset", t)
                    }
                    // Rides out a short Wi-Fi/NAS blip with a seconds-long, interruptible budget
                    // instead of failing the whole video window after a few tens of milliseconds.
                    try {
                        Thread.sleep(retryDelayMs(failedAttempts))
                    } catch (ie: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw VideoReadCancelledException("SMB read cancelled at offset=$offset", ie)
                    }
                    try {
                        reconnectIfGeneration(gen)
                    } catch (re: Throwable) {
                        if (re is InterruptedException) {
                            Thread.currentThread().interrupt()
                            throw VideoReadCancelledException("SMB reconnect cancelled", re)
                        }
                        if (re is VideoReadCancelledException || isCancellation(re)) {
                            throw re as? VideoReadCancelledException
                                ?: VideoReadCancelledException("SMB reconnect cancelled", re)
                        }
                        // Keep the original read failure; the next attempt may still succeed or
                        // will surface after the bounded retry count.
                    }
                }
            }
        }

        private fun readOnce(
            f: SmbFile,
            offset: Long,
            buffer: ByteArray,
            bufferOffset: Int,
            length: Int,
            urgent: Boolean,
        ): Int {
            return if (length <= READ_CHUNK) {
                f.read(buffer, offset, bufferOffset, length)
            } else {
                readRolling(f, offset, buffer, bufferOffset, length, urgent)
            }
        }

        /**
         * Up to four rolling 1 MiB SMB READs over an up-to-8 MiB range, written directly into the
         * caller's buffer slices. Demand and prefetch use separate executors so a seek never queues
         * behind speculative chunks; a sliding window refills each slot as soon as the previous
         * chunk arrives.
         */
        private fun readRolling(
            f: SmbFile,
            offset: Long,
            buffer: ByteArray,
            bufferOffset: Int,
            length: Int,
            urgent: Boolean,
        ): Int {
            val executor = if (urgent) urgentReadExecutor else prefetchReadExecutor
            // Demand reads keep at most two 1 MiB chunks on the wire. Four already saturate a
            // ~50 Mbps LAN, while two shorten the wait a new seek's 256 KiB startup read spends
            // behind an older bulk range; prefetch keeps the full pipeline.
            val pipeline = if (urgent) URGENT_READ_PIPELINE else READ_PIPELINE
            val pending = java.util.ArrayDeque<Future<Int>>(pipeline)
            var submitted = 0
            var filled = 0

            fun submitNext() {
                if (Thread.currentThread().isInterrupted) {
                    throw VideoReadCancelledException("SMB chunk cancelled")
                }
                val at = submitted
                val chunk = minOf(READ_CHUNK, length - at)
                submitted += chunk
                pending.addLast(
                    executor.submit<Int> {
                        if (Thread.currentThread().isInterrupted) {
                            throw VideoReadCancelledException("SMB chunk cancelled")
                        }
                        var got = 0
                        while (got < chunk) {
                            if (Thread.currentThread().isInterrupted) {
                                throw VideoReadCancelledException("SMB chunk cancelled")
                            }
                            val n = f.read(buffer, offset + at + got, bufferOffset + at + got, chunk - got)
                            if (n <= 0) return@submit got
                            got += n
                        }
                        if (Thread.currentThread().isInterrupted) {
                            throw VideoReadCancelledException("SMB chunk cancelled")
                        }
                        got
                    },
                )
            }

            try {
                repeat(pipeline) {
                    if (submitted < length) submitNext()
                }
                while (pending.isNotEmpty()) {
                    if (Thread.currentThread().isInterrupted) {
                        throw VideoReadCancelledException("SMB range read cancelled")
                    }
                    val expected = minOf(READ_CHUNK, length - filled)
                    val got = try {
                        pending.removeFirst().get()
                    } catch (e: ExecutionException) {
                        when (val cause = e.cause) {
                            is VideoReadCancelledException -> throw cause
                            is Throwable -> throw cause
                            else -> throw IOException("SMB range read failed", e)
                        }
                    } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw VideoReadCancelledException("SMB range read cancelled", e)
                    }
                    filled += got
                    if (got < expected) break
                    if (submitted < length) submitNext()
                }
                return filled
            } catch (t: Throwable) {
                pending.forEach { it.cancel(true) }
                throw t
            }
        }

        private fun retryDelayMs(failedAttempts: Int): Long = when (failedAttempts) {
            1 -> 100L
            2 -> 300L
            3 -> 800L
            else -> 1_500L
        }

        private fun reconnectIfGeneration(failedGeneration: Int) {
            synchronized(reconnectLock) {
                if (closed.get()) throw IOException("SMB random-access handle is closed")
                if (generation.get() != failedGeneration) return
                val oldFile = file
                // Never run a graceful SMB CLOSE under reconnectLock: on a half-open socket it can
                // wait for the 35s SO_TIMEOUT while every other retry queues behind us.
                closeAsync { runCatching { oldFile.close() } }
                val result = runBlocking { this@SmbClient.connectForVideo() }
                val error = result.exceptionOrNull()
                if (error != null) {
                    throw error as? IOException ?: IOException("SMB video reconnect failed", error)
                }
                val fresh = openReadFile(ensureShare(), path)
                val newSize = try {
                    fresh.fileInformation.standardInformation.endOfFile
                } catch (t: Throwable) {
                    runCatching { fresh.close() }
                    throw t
                }
                if (closed.get()) {
                    runCatching { fresh.close() }
                    throw IOException("SMB random-access handle is closed")
                }
                file = fresh
                currentSize = newSize
                generation.incrementAndGet()
                suspectGeneration.set(-1)
                Logger.logInfo("SmbClient", "Reopened video handle for ${path.substringAfterLast('/')}")
            }
        }

        private fun pingIfIdle() {
            if (closed.get()) return
            val now = System.nanoTime()
            if (now - lastReadAtNs.get() < IDLE_PING_NS) return
            val gen = generation.get()
            try {
                // A lightweight metadata round trip keeps the dedicated TCP session alive while
                // paused, before the NAS idle timeout can silently drop it.
                file.fileInformation.standardInformation.endOfFile
            } catch (_: Throwable) {
                if (!closed.get()) suspectGeneration.set(gen)
            }
        }

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            pingExecutor.shutdownNow()
            urgentReadExecutor.shutdownNow()
            prefetchReadExecutor.shutdownNow()
            val oldFile = file
            closeAsync { runCatching { oldFile.close() } }
        }
    }

    private companion object {
        const val READ_CHUNK = 1024 * 1024
        const val READ_PIPELINE = 4
        const val URGENT_READ_PIPELINE = 2
        const val MAX_READ_ATTEMPTS = 5
        const val IDLE_PING_MS = 45_000L
        val IDLE_PING_NS: Long = TimeUnit.MILLISECONDS.toNanos(IDLE_PING_MS)

        // Graceful SMB CLOSE/TREE_DISCONNECT can block on a half-open socket until SO_TIMEOUT.
        // Run all teardown work off the reader/reconnect threads; daemon threads never hold up exit.
        val asyncCloseExecutor: java.util.concurrent.ExecutorService =
            Executors.newCachedThreadPool { runnable ->
                Thread(runnable, "smb-async-close").apply { isDaemon = true }
            }

        // Shared by whole-file image streams. At most a few downloads run at once (foreground +
        // background budgets), each keeping up to four 1 MiB SMB READs in flight.
        val imagePipelineExecutor: java.util.concurrent.ExecutorService =
            Executors.newFixedThreadPool(12) { runnable ->
                Thread(runnable, "smb-image-pipeline").apply { isDaemon = true }
            }

        private fun isCancellation(t: Throwable): Boolean {
            var current: Throwable? = t
            var depth = 0
            while (current != null && depth++ < 10) {
                if (current is InterruptedException || current is CancellationException) return true
                current = current.cause
            }
            return Thread.currentThread().isInterrupted
        }
    }
}


/** Minimal stream over an already-open SMB2 file handle: no read-ahead threads, no 6 MB buffer. */
private class DirectSmbInputStream(
    private val reader: (fileOffset: Long, buffer: ByteArray, destOffset: Int, length: Int) -> Int,
    startOffset: Long,
    private val onClosed: () -> Unit,
) : InputStream() {
    private var position = startOffset
    private var closed = false

    override fun read(): Int {
        val one = ByteArray(1)
        val n = reader(position, one, 0, 1)
        if (n <= 0) return -1
        position += 1
        return one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (closed) throw java.io.IOException("Stream closed")
        val n = reader(position, b, off, len)
        if (n <= 0) return -1
        position += n
        return n
    }

    override fun close() {
        if (closed) return
        closed = true
        onClosed()
    }
}
