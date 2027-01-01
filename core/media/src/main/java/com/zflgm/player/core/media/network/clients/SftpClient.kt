package com.zflgm.player.core.media.network.clients

import com.zflgm.player.core.media.network.NetworkClient
import com.zflgm.player.core.media.network.PrefetchInputStream
import com.zflgm.player.core.media.network.keys.SshKeyStore
import com.zflgm.player.core.media.network.sftp.HostKeyConfirmationRequired
import com.zflgm.player.core.media.network.sftp.HostKeyMismatch
import com.zflgm.player.core.media.network.sftp.SftpHostKeyVerifier
import com.zflgm.player.core.media.network.sftp.SftpSecurityProvider
import com.zflgm.player.core.model.NetworkAuthentication
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import java.io.InputStream
import java.util.EnumSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.OpenMode
import net.schmizz.sshj.sftp.SFTPClient

class SftpClient(
    private val connection: NetworkConnection,
    private val sshKeyStore: SshKeyStore,
) : NetworkClient {

    private var sshClient: SSHClient? = null
    private var sftpClient: SFTPClient? = null

    /** One SFTP session is not reentrant; the pool now shares it across screens. */
    private val browseLock = Mutex()

    override val rootPath: String = connection.path
        .trim()
        .trim('/')
        .let { path -> if (path.isEmpty()) "/" else "/$path" }

    private val normalizedRootPath: String
        get() = normalizeRemotePath(rootPath).ifEmpty { "/" }

    override suspend fun connect(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            closeBrowsingClients()
            val ssh = newClient()
            try {
                ssh.connectAndAuthenticate()
                val sftp = ssh.newSFTPClient()
                try {
                    sftp.ls(rootPath)
                    sshClient = ssh
                    sftpClient = sftp
                } catch (error: Throwable) {
                    runCatching { sftp.close() }
                    throw error
                }
            } catch (error: Throwable) {
                runCatching { ssh.close() }
                rethrowStrictHostException(error)
            }
        }
    }

    override suspend fun disconnect(): Unit = withContext(Dispatchers.IO) {
        closeBrowsingClients()
    }

    override fun isConnected(): Boolean =
        sftpClient != null && sshClient?.isConnected == true && sshClient?.isAuthenticated == true

    override suspend fun listFiles(path: String): Result<List<NetworkFile>> = browseLock.withLock {
        listFilesUnlocked(path)
    }

    private suspend fun listFilesUnlocked(path: String): Result<List<NetworkFile>> = withContext(Dispatchers.IO) {
        runCatching {
            val client = sftpClient ?: error("Not connected")
            val directory = path.ifBlank { rootPath }
            client.ls(directory).mapNotNull { entry ->
                if (entry.name == "." || entry.name == "..") return@mapNotNull null
                NetworkFile(
                    name = entry.name,
                    path = "${directory.trimEnd('/')}/${entry.name}",
                    isDirectory = entry.isDirectory,
                    size = entry.attributes.size,
                    modified = entry.attributes.mtime.takeIf { it > 0 }?.times(MILLIS_PER_SECOND),
                )
            }
        }
    }

    override suspend fun fileSize(path: String): Long = browseLock.withLock {
        fileSizeUnlocked(path)
    }

    private suspend fun fileSizeUnlocked(path: String): Long = withContext(Dispatchers.IO) {
        runCatching {
            val client = sftpClient ?: error("Not connected")
            client.stat(path).size
        }.getOrDefault(-1L)
    }

    override suspend fun deleteFile(path: String): Result<Unit> = browseLock.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val client = sftpClient ?: error("Not connected")
                client.rm(path)
            }
        }
    }

    override suspend fun deletePath(path: String, isDirectory: Boolean): Result<Unit> = browseLock.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val client = sftpClient ?: error("Not connected")
                val clean = normalizeRemotePath(path).ifEmpty { "/" }
                check(clean != "/" && clean != normalizedRootPath) { "Refusing to delete the connection root" }
                deleteRecursively(client, clean, isDirectory, depth = 0)
            }
        }
    }

    private fun deleteRecursively(client: SFTPClient, path: String, isDirectory: Boolean, depth: Int) {
        check(depth <= MAX_DELETE_DEPTH) { "Folder nesting is too deep to delete safely" }
        if (!isDirectory) {
            client.rm(path)
            return
        }
        val children = client.ls(path)
        children.forEach { child ->
            if (child.name == "." || child.name == "..") return@forEach
            val childPath = "${path.trimEnd('/')}/${child.name}"
            // lstat does not follow symlinks, so a linked folder is removed as a link, not walked.
            val isRealDirectory = client.lstat(childPath).type == FileMode.Type.DIRECTORY
            deleteRecursively(client, childPath, isRealDirectory, depth + 1)
        }
        client.rmdir(path)
    }

    override suspend fun createDirectory(path: String): Result<Unit> = browseLock.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val client = sftpClient ?: error("Not connected")
                val clean = normalizeRemotePath(path)
                check(clean.isNotEmpty() && clean != "/" && clean != normalizedRootPath) {
                    "Refusing to create the connection root"
                }
                client.mkdir(clean)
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
                val client = sftpClient ?: error("Not connected")
                val source = normalizeRemotePath(sourcePath)
                val destination = normalizeRemotePath(destinationPath)
                check(source.isNotEmpty() && source != "/" && source != normalizedRootPath) {
                    "Refusing to move the connection root"
                }
                check(destination.isNotEmpty() && destination != "/" && destination != normalizedRootPath) {
                    "Invalid move destination"
                }
                check(client.statExistence(destination) == null) { "Destination already exists" }
                client.rename(source, destination)
            }
        }
    }

    override suspend fun openStream(path: String, offset: Long): InputStream = withContext(Dispatchers.IO) {
        val ssh = newClient()
        try {
            ssh.connectAndAuthenticate()
            val sftp = ssh.newSFTPClient()
            try {
                val remoteFile = sftp.open(path, EnumSet.of(OpenMode.READ))
                PrefetchInputStream(
                    reader = { fileOffset, buffer, destOffset, length ->
                        remoteFile.read(fileOffset, buffer, destOffset, length)
                    },
                    startOffset = offset,
                    onClosed = {
                        runCatching { remoteFile.close() }
                        runCatching { sftp.close() }
                        runCatching { ssh.close() }
                    },
                )
            } catch (error: Throwable) {
                runCatching { sftp.close() }
                throw error
            }
        } catch (error: Throwable) {
            runCatching { ssh.close() }
            rethrowStrictHostException(error)
        }
    }

    private fun newClient(): SSHClient {
        SftpSecurityProvider.install()
        return SSHClient().apply {
            connectTimeout = CONNECT_TIMEOUT_MILLIS
            timeout = SOCKET_TIMEOUT_MILLIS
            addHostKeyVerifier(SftpHostKeyVerifier(this@SftpClient.connection.hostKeyFingerprint))
        }
    }

    private fun SSHClient.connectAndAuthenticate() {
        connect(this@SftpClient.connection.host, this@SftpClient.connection.effectivePort)
        when (this@SftpClient.connection.authentication) {
            NetworkAuthentication.PASSWORD -> authPassword(
                this@SftpClient.connection.username,
                this@SftpClient.connection.password,
            )
            NetworkAuthentication.SSH_KEY -> {
                val keyFile = sshKeyStore.resolve(this@SftpClient.connection.privateKeyFileName)
                val keyProvider = loadKeys(
                    keyFile.absolutePath,
                    this@SftpClient.connection.privateKeyPassphrase.toCharArray(),
                )
                authPublickey(this@SftpClient.connection.username, keyProvider)
            }
        }
    }

    private fun closeBrowsingClients() {
        runCatching { sftpClient?.close() }
        runCatching { sshClient?.close() }
        sftpClient = null
        sshClient = null
    }

    private fun rethrowStrictHostException(error: Throwable): Nothing {
        val strictHostException = generateSequence(error) { it.cause }
            .firstOrNull { it is HostKeyConfirmationRequired || it is HostKeyMismatch }
        throw strictHostException ?: error
    }

    private companion object {
        const val CONNECT_TIMEOUT_MILLIS = 15_000
        const val SOCKET_TIMEOUT_MILLIS = 120_000
        const val MILLIS_PER_SECOND = 1_000L
        const val MAX_DELETE_DEPTH = 64
    }
}
