package com.zflgm.player.core.media.network

import com.zflgm.player.core.model.NetworkFile
import java.io.InputStream

/**
 * Client for browsing and reading files over a network protocol (SMB, FTP, SFTP, WebDAV).
 *
 * Implementations must be able to [openStream] at an arbitrary byte [offset] so the local
 * streaming proxy can satisfy HTTP range requests (seeking) from the media player.
 */
interface NetworkClient {

    /** The path at which browsing should start for this connection. */
    val rootPath: String

    suspend fun connect(): Result<Unit>

    suspend fun disconnect()

    fun isConnected(): Boolean

    suspend fun listFiles(path: String): Result<List<NetworkFile>>

    /** Size in bytes of the file at [path], or `-1` if it can't be determined. */
    suspend fun fileSize(path: String): Long

    /** Opens a read stream starting at [offset] bytes. The caller is responsible for closing it. */
    suspend fun openStream(path: String, offset: Long = 0L): InputStream

    /**
     * Opens a plain read stream at [offset] without speculative read-ahead. Helper reads such as
     * video poster headers/frames only need a few hundred kilobytes; the default [openStream]
     * pipelines megabytes ahead and spawns reader threads, which is wasteful for tiny range reads.
     * Protocols that cannot random-access may keep the default (fall back to [openStream]).
     */
    suspend fun openDirectStream(path: String, offset: Long = 0L): InputStream = openStream(path, offset)

    /**
     * Permanently deletes the file at [path]. Directories are not supported: a folder is a container
     * the user built up, and deleting one by accident takes a whole season with it.
     *
     * Fails when the account may read but not write, so the caller has to surface the reason instead
     * of pretending the file is gone.
     */
    suspend fun deleteFile(path: String): Result<Unit>
}
