package com.zflgm.player.core.media.network.clients

import com.zflgm.player.core.media.network.NetworkClient
import com.zflgm.player.core.media.network.PrefetchInputStream
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPReply
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/**
 * FTP client backed by Apache commons-net. Browse paths are absolute paths on the server.
 * Streaming uses a dedicated control connection with `REST` (restart offset) for seeking.
 */
class FtpClient(private val connection: NetworkConnection) : NetworkClient {

    private var ftpClient: FTPClient? = null

    /** One FTP control connection is not reentrant; the pool now shares it across screens. */
    private val browseLock = Mutex()

    override val rootPath: String = connection.path
        .trim()
        .trim('/')
        .let { path -> if (path.isEmpty()) "/" else "/$path" }

    private val normalizedRootPath: String
        get() = normalizeRemotePath(rootPath).ifEmpty { "/" }

    private fun newClient(): FTPClient = FTPClient().apply {
        controlEncoding = "UTF-8"
        connectTimeout = 15_000
        dataTimeout = 120.seconds.toJavaDuration()
        defaultTimeout = 120_000
    }

    private fun FTPClient.loginAndPrepare(): Boolean {
        connect(connection.host, connection.effectivePort)
        if (!FTPReply.isPositiveCompletion(replyCode)) {
            disconnect()
            return false
        }
        val ok = if (connection.isAnonymous) login("anonymous", "") else login(connection.username, connection.password)
        if (!ok) {
            disconnect()
            return false
        }
        setFileType(FTP.BINARY_FILE_TYPE)
        enterLocalPassiveMode()
        runCatching { sendCommand("OPTS UTF8 ON") }
        bufferSize = 64 * 1024
        return true
    }

    override suspend fun connect(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val client = newClient()
            try {
                check(client.loginAndPrepare()) { "FTP login failed" }
                ftpClient = client
            } catch (error: Throwable) {
                runCatching { if (client.isConnected) client.disconnect() }
                throw error
            }
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        ftpClient?.let { client ->
            runCatching {
                if (client.isConnected) {
                    client.logout()
                    client.disconnect()
                }
            }
        }
        ftpClient = null
    }

    override fun isConnected(): Boolean = ftpClient?.isConnected == true

    override suspend fun listFiles(path: String): Result<List<NetworkFile>> = browseLock.withLock {
        listFilesUnlocked(path)
    }

    private suspend fun listFilesUnlocked(path: String): Result<List<NetworkFile>> = withContext(Dispatchers.IO) {
        runCatching {
            val client = ftpClient ?: error("Not connected")
            val dir = path.ifBlank { rootPath }
            val files = client.listFiles(dir)
            check(FTPReply.isPositiveCompletion(client.replyCode)) {
                client.replyString.trim().ifEmpty { "Failed to list FTP directory: $dir" }
            }
            files.mapNotNull { file ->
                if (file.name == "." || file.name == "..") return@mapNotNull null
                NetworkFile(
                    name = file.name,
                    path = "${dir.trimEnd('/')}/${file.name}",
                    isDirectory = file.isDirectory,
                    size = file.size,
                    modified = file.timestamp?.timeInMillis,
                )
            }
        }
    }

    override suspend fun fileSize(path: String): Long = browseLock.withLock {
        fileSizeUnlocked(path)
    }

    private suspend fun fileSizeUnlocked(path: String): Long = withContext(Dispatchers.IO) {
        runCatching {
            val client = ftpClient ?: error("Not connected")
            // `SIZE` (RFC 3659) is a single round-trip and works in binary mode. Listing the file
            // path directly is unreliable — many servers only LIST directories, returning nothing.
            if (client.sendCommand("SIZE", path) == FTPReply.FILE_STATUS) {
                client.replyString.trim().substringAfterLast(' ').toLongOrNull() ?: -1L
            } else {
                // Fallback: find the entry in its parent directory listing.
                val parent = path.substringBeforeLast('/', "").ifEmpty { "/" }
                val name = path.substringAfterLast('/')
                client.listFiles(parent).firstOrNull { it.name == name && !it.isDirectory }?.size ?: -1L
            }
        }.getOrDefault(-1L)
    }

    override suspend fun deleteFile(path: String): Result<Unit> = browseLock.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val client = ftpClient ?: error("Not connected")
                // `DELE` answers 250 on success; a 550 is the usual "read-only account" answer and is
                // worth surfacing verbatim, since the reason is the only thing the user can act on.
                check(client.deleteFile(path)) {
                    client.replyString.trim().ifEmpty { "FTP server refused to delete $path" }
                }
            }
        }
    }

    override suspend fun deletePath(path: String, isDirectory: Boolean): Result<Unit> = browseLock.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val client = ftpClient ?: error("Not connected")
                val clean = normalizeRemotePath(path).ifEmpty { "/" }
                check(clean != "/" && clean != normalizedRootPath) { "Refusing to delete the connection root" }
                deleteRecursively(client, clean, isDirectory, depth = 0)
            }
        }
    }

    private fun deleteRecursively(client: FTPClient, path: String, isDirectory: Boolean, depth: Int) {
        check(depth <= MAX_DELETE_DEPTH) { "Folder nesting is too deep to delete safely" }
        if (!isDirectory) {
            check(client.deleteFile(path)) {
                client.replyString.trim().ifEmpty { "FTP server refused to delete $path" }
            }
            return
        }
        val children = client.listFiles(path)
        check(FTPReply.isPositiveCompletion(client.replyCode)) {
            client.replyString.trim().ifEmpty { "FTP server refused to list $path" }
        }
        children.forEach { child ->
            if (child.name == "." || child.name == "..") return@forEach
            val childPath = "${path.trimEnd('/')}/${child.name}"
            deleteRecursively(client, childPath, child.isDirectory, depth + 1)
        }
        check(client.removeDirectory(path)) {
            client.replyString.trim().ifEmpty { "FTP server refused to delete folder $path" }
        }
    }

    override suspend fun createDirectory(path: String): Result<Unit> = browseLock.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val client = ftpClient ?: error("Not connected")
                val clean = normalizeRemotePath(path)
                check(clean.isNotEmpty() && clean != "/" && clean != normalizedRootPath) {
                    "Refusing to create the connection root"
                }
                check(client.makeDirectory(clean)) {
                    client.replyString.trim().ifEmpty { "FTP server refused to create $clean" }
                }
            }
        }
    }

    override suspend fun renamePath(
        sourcePath: String,
        destinationPath: String,
        isDirectory: Boolean,
    ): Result<Unit> = browseLock.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val client = ftpClient ?: error("Not connected")
                val source = normalizeRemotePath(sourcePath)
                val destination = normalizeRemotePath(destinationPath)
                check(source.isNotEmpty() && source != "/" && source != normalizedRootPath) {
                    "Refusing to move the connection root"
                }
                check(destination.isNotEmpty() && destination != "/" && destination != normalizedRootPath) {
                    "Invalid move destination"
                }
                // FTP RNTO may silently overwrite an existing target on many servers. Check first
                // so a move can never replace an unrelated NAS file. A case-only rename of the
                // same path is exempt because the listing would otherwise match the source itself.
                val isCaseOnlyRename = source.equals(destination, ignoreCase = true)
                check(isCaseOnlyRename || !remoteEntryExists(client, destination)) {
                    "Destination already exists"
                }
                check(client.rename(source, destination)) {
                    client.replyString.trim().ifEmpty { "FTP server refused to move $source" }
                }
            }
        }
    }

    private fun remoteEntryExists(client: FTPClient, path: String): Boolean {
        val clean = normalizeRemotePath(path)
        val parent = clean.substringBeforeLast('/', "").ifEmpty { "/" }
        val name = clean.substringAfterLast('/')
        if (name.isEmpty()) return true
        val entries = client.listFiles(parent)
        check(FTPReply.isPositiveCompletion(client.replyCode)) {
            client.replyString.trim().ifEmpty { "FTP server refused to list $parent" }
        }
        // Compare case-insensitively to stay safe on Windows/IIS FTP servers as well.
        return entries.any { it.name.equals(name, ignoreCase = true) }
    }

    override suspend fun openStream(path: String, offset: Long): InputStream = withContext(Dispatchers.IO) {
        // A fresh control connection per stream avoids conflicting with browsing / other streams.
        val streamClient = newClient()
        check(streamClient.loginAndPrepare()) { "FTP login failed" }
        if (offset > 0) {
            if (streamClient.sendCommand("REST", offset.toString()) != 350) {
                runCatching { streamClient.disconnect() }
                error("FTP server does not support byte ranges")
            }
            streamClient.restartOffset = offset
        }
        val raw = streamClient.retrieveFileStream(path)
            ?: run {
                runCatching { streamClient.disconnect() }
                error("Failed to open FTP stream for $path")
            }
        PrefetchInputStream(
            reader = { _, buffer, destOffset, length -> raw.read(buffer, destOffset, length) },
            startOffset = offset,
            readers = 1,
            onClosed = {
                runCatching { raw.close() }
                runCatching {
                    if (streamClient.isConnected) {
                        streamClient.completePendingCommand()
                        streamClient.logout()
                        streamClient.disconnect()
                    }
                }
            },
        )
    }

    private companion object {
        const val MAX_DELETE_DEPTH = 64
    }
}
