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
import com.hierynomus.smbj.share.DiskShare
import com.zflgm.player.core.common.Logger
import com.zflgm.player.core.media.network.NetworkClient
import com.zflgm.player.core.media.network.PrefetchInputStream
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import java.io.InputStream
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * SMB2/3 client backed by smbj. [NetworkConnection.path] holds only the share name; browse paths
 * are relative to the share root.
 */
class SmbClient(private val connection: NetworkConnection) : NetworkClient {

    private var client: SMBClient? = null
    private var smbConnection: Connection? = null
    private var session: Session? = null
    private var diskShare: DiskShare? = null

    private val shareName: String get() = connection.path.trim('/')

    override val rootPath: String = ""

    override suspend fun connect(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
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
                .build()

            val smbClient = SMBClient(config)
            val conn = smbClient.connect(connection.host, connection.effectivePort)
            val authContext = if (connection.isAnonymous) {
                AuthenticationContext.anonymous()
            } else {
                AuthenticationContext(connection.username, connection.password.toCharArray(), null)
            }
            val sess = conn.authenticate(authContext)
            // Verify the share is reachable, then keep the tree connect open: file operations
            // reuse it instead of reconnecting per call.
            val share = sess.connectShare(shareName) as? DiskShare
                ?: error("Share '$shareName' is not a disk share")
            share.list("")

            client = smbClient
            smbConnection = conn
            session = sess
            diskShare = share
            Logger.logInfo("SmbClient", "Connected to ${connection.host}/$shareName")
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        runCatching { diskShare?.close() }
        runCatching { session?.close() }
        runCatching { smbConnection?.close() }
        runCatching { client?.close() }
        diskShare = null
        session = null
        smbConnection = null
        client = null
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

    private fun openReadFile(share: DiskShare, path: String) = share.openFile(
        smbPath(path.trim('/')),
        EnumSet.of(AccessMask.GENERIC_READ),
        null,
        EnumSet.of(SMB2ShareAccess.FILE_SHARE_READ),
        SMB2CreateDisposition.FILE_OPEN,
        null,
    )

    private fun smbPath(relative: String): String = relative.replace('/', '\\')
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
