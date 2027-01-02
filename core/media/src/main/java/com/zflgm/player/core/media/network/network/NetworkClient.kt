package com.zflgm.player.core.media.network

import com.zflgm.player.core.model.NetworkFile
import java.io.Closeable
import java.io.IOException
import java.io.InputStream

/**
 * Blocking random-access reader over one already-open remote file handle. Concurrent [readAt]
 * calls are expected on SMB and are multiplexed by the protocol client, so a video window can
 * issue demand reads and speculative prefetch reads without opening a new handle for every seek.
 */
interface RandomAccessReader : Closeable {

    /** Total file size in bytes, or a non-positive value when the server did not report it. */
    val size: Long

    /**
     * Reads at most [length] bytes at absolute file [offset] into [buffer] starting at
     * [bufferOffset]. Returns the number of bytes read, or a non-positive value at end of file.
     */
    @Throws(IOException::class)
    fun readAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int

    /**
     * Speculative/prefetch variant of [readAt]. Protocols with separate lanes can give demand
     * [readAt] priority over these so seek/playback never waits behind background prefetch chunks.
     */
    @Throws(IOException::class)
    fun prefetchReadAt(offset: Long, buffer: ByteArray, bufferOffset: Int, length: Int): Int =
        readAt(offset, buffer, bufferOffset, length)
}

/**
 * Thrown when a random-access read was stopped because the caller/player cancelled it.
 *
 * Media3 cancels a load by interrupting the loader thread *before* opening the next DataSource.
 * That cancellation must never be mistaken for a dead connection: the shared video window has to
 * survive the seek and reuse the same handle for the new position.
 */
class VideoReadCancelledException(
    message: String = "Video read cancelled",
    cause: Throwable? = null,
) : IOException(message, cause)

/** A [NetworkClient] that can expose a single remote file handle for random-access reads. */
interface RandomAccessNetworkClient {
    suspend fun openRandomAccess(path: String): RandomAccessReader
}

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

    /**
     * Connects for the dedicated video lane. Implementations may skip browse-only verification
     * work (for example listing the SMB share root) so a seek's reconnect stays fast.
     */
    suspend fun connectForVideo(): Result<Unit> = connect()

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
     * Opens a bulk read stream optimized for whole-file downloads such as an image. SMB keeps
     * several positioned 1 MiB READs in flight while the caller drains the stream in order;
     * protocols without a pipelined implementation fall back to [openDirectStream].
     */
    suspend fun openPipelinedStream(
        path: String,
        offset: Long = 0L,
        pipelineDepth: Int = 4,
    ): InputStream = openDirectStream(path, offset)

    /**
     * Permanently deletes the file at [path]. Directories are not supported: a folder is a container
     * the user built up, and deleting one by accident takes a whole season with it.
     *
     * Fails when the account may read but not write, so the caller has to surface the reason instead
     * of pretending the file is gone.
     */
    suspend fun deleteFile(path: String): Result<Unit>

    /**
     * Permanently deletes [path]. When [isDirectory] is true the folder and everything inside it is
     * removed recursively; callers must confirm destructive folder batches with the user first.
     */
    suspend fun deletePath(path: String, isDirectory: Boolean): Result<Unit> =
        if (isDirectory) {
            Result.failure(UnsupportedOperationException("Folder deletion is not supported by this connection"))
        } else {
            deleteFile(path)
        }

    /** Creates the folder at [path]. */
    suspend fun createDirectory(path: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Creating folders is not supported by this connection"))

    /** Renames or moves [sourcePath] to [destinationPath] within the same connection/share. */
    suspend fun renamePath(
        sourcePath: String,
        destinationPath: String,
        isDirectory: Boolean,
    ): Result<Unit> = Result.failure(UnsupportedOperationException("Renaming is not supported by this connection"))
}
