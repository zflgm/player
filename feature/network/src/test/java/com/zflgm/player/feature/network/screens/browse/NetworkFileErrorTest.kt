package com.zflgm.player.feature.network.screens.browse

import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkFileErrorTest {
    @Test
    fun `maps SMB status codes to actionable kinds`() {
        val denied = IllegalStateException("STATUS_ACCESS_DENIED (0xc0000022) while deleting")
        assertEquals(NetworkFileErrorKind.PERMISSION_DENIED, classifyNetworkFileError(denied).kind)
        assertEquals(
            NetworkFileErrorKind.ALREADY_EXISTS,
            classifyNetworkFileError(IllegalStateException("STATUS_OBJECT_NAME_COLLISION")).kind,
        )
        assertEquals(
            NetworkFileErrorKind.NOT_FOUND,
            classifyNetworkFileError(IllegalStateException("STATUS_OBJECT_NAME_NOT_FOUND")).kind,
        )
        assertEquals(
            NetworkFileErrorKind.READ_ONLY,
            classifyNetworkFileError(IllegalStateException("STATUS_MEDIA_WRITE_PROTECTED")).kind,
        )
        assertEquals(
            NetworkFileErrorKind.IN_USE,
            classifyNetworkFileError(IllegalStateException("STATUS_SHARING_VIOLATION")).kind,
        )
        assertEquals(
            NetworkFileErrorKind.STORAGE_FULL,
            classifyNetworkFileError(IllegalStateException("STATUS_DISK_FULL")).kind,
        )
    }

    @Test
    fun `maps HTTP and FTP failures`() {
        assertEquals(
            NetworkFileErrorKind.NOT_FOUND,
            classifyNetworkFileError(IllegalStateException("HTTP 404 Not Found")).kind,
        )
        assertEquals(
            NetworkFileErrorKind.PERMISSION_DENIED,
            classifyNetworkFileError(IllegalStateException("HTTP 403 Forbidden")).kind,
        )
        assertEquals(
            NetworkFileErrorKind.ALREADY_EXISTS,
            classifyNetworkFileError(IllegalStateException("HTTP 409 Conflict")).kind,
        )
        assertEquals(
            NetworkFileErrorKind.NOT_FOUND,
            classifyNetworkFileError(IllegalStateException("550 No such file or directory")).kind,
        )
        assertEquals(
            NetworkFileErrorKind.PERMISSION_DENIED,
            classifyNetworkFileError(IllegalStateException("550 Permission denied")).kind,
        )
        assertEquals(
            NetworkFileErrorKind.INVALID_NAME,
            classifyNetworkFileError(IllegalStateException("553 File name not allowed")).kind,
        )
        assertEquals(
            NetworkFileErrorKind.STORAGE_FULL,
            classifyNetworkFileError(IllegalStateException("552 Disk full")).kind,
        )
        assertEquals(
            NetworkFileErrorKind.UNSUPPORTED,
            classifyNetworkFileError(IllegalStateException("502 Command not implemented")).kind,
        )
    }

    @Test
    fun `maps transport failures and keeps unknown detail`() {
        assertEquals(
            NetworkFileErrorKind.TIMEOUT,
            classifyNetworkFileError(SocketTimeoutException("read timed out")).kind,
        )
        assertEquals(
            NetworkFileErrorKind.NETWORK_UNAVAILABLE,
            classifyNetworkFileError(UnknownHostException("nas.local")).kind,
        )
        assertEquals(
            NetworkFileErrorKind.NETWORK_UNAVAILABLE,
            classifyNetworkFileError(ConnectException("Connection refused")).kind,
        )
        assertEquals(
            NetworkFileErrorKind.CONNECTION_LOST,
            classifyNetworkFileError(InterruptedIOException("connection closed")).kind,
        )
        assertEquals(
            NetworkFileErrorKind.PERMISSION_DENIED,
            classifyNetworkFileError(IllegalStateException("Refusing to delete the share root")).kind,
        )

        val unknown = classifyNetworkFileError(IllegalStateException("Unexpected server glitch"))
        assertEquals(NetworkFileErrorKind.UNKNOWN, unknown.kind)
        assertEquals("Unexpected server glitch", unknown.detail)
    }

    @Test
    fun `finds the relevant cause inside a wrapped exception chain`() {
        val wrapped = IllegalStateException("Move failed", RuntimeException("HTTP 403 Forbidden"))
        val failure = classifyNetworkFileError(wrapped)
        assertEquals(NetworkFileErrorKind.PERMISSION_DENIED, failure.kind)
        assertEquals("Move failed", failure.detail)
    }
}
