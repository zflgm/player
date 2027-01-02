package com.zflgm.player.feature.network.screens.browse

import androidx.annotation.StringRes
import com.zflgm.player.core.ui.R
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException

/**
 * User-actionable categories for failures raised by remote file operations.
 *
 * SMB surfaces status codes and plain IO errors. The UI must never dump those raw strings into a
 * toast; it classifies the failure once so the ViewModel can show one consistent, localized
 * message while keeping the original detail for diagnostics.
 */
enum class NetworkFileErrorKind {
    PERMISSION_DENIED,
    READ_ONLY,
    NOT_FOUND,
    ALREADY_EXISTS,
    INVALID_NAME,
    IN_USE,
    CONNECTION_LOST,
    TIMEOUT,
    NETWORK_UNAVAILABLE,
    STORAGE_FULL,
    UNSUPPORTED,
    UNKNOWN,
}

@get:StringRes
val NetworkFileErrorKind.messageRes: Int
    get() = when (this) {
        NetworkFileErrorKind.PERMISSION_DENIED -> R.string.browse_error_permission_denied
        NetworkFileErrorKind.READ_ONLY -> R.string.browse_error_read_only
        NetworkFileErrorKind.NOT_FOUND -> R.string.browse_error_not_found
        NetworkFileErrorKind.ALREADY_EXISTS -> R.string.browse_error_already_exists
        NetworkFileErrorKind.INVALID_NAME -> R.string.browse_error_invalid_name
        NetworkFileErrorKind.IN_USE -> R.string.browse_error_in_use
        NetworkFileErrorKind.CONNECTION_LOST -> R.string.browse_error_connection_lost
        NetworkFileErrorKind.TIMEOUT -> R.string.browse_error_timeout
        NetworkFileErrorKind.NETWORK_UNAVAILABLE -> R.string.browse_error_network
        NetworkFileErrorKind.STORAGE_FULL -> R.string.browse_error_storage_full
        NetworkFileErrorKind.UNSUPPORTED -> R.string.browse_error_unsupported
        NetworkFileErrorKind.UNKNOWN -> R.string.browse_error_unknown
    }

data class NetworkFileFailure(
    val kind: NetworkFileErrorKind,
    val detail: String?,
)

internal fun classifyNetworkFileError(error: Throwable): NetworkFileFailure {
    val chain = generateSequence(error) { it.cause }.take(MAX_ERROR_CHAIN).toList()
    val detail = chain.firstNotNullOfOrNull { it.message?.trim()?.takeIf(String::isNotEmpty) }
    val combined = chain.joinToString(" | ") { current ->
        "${current.javaClass.name}: ${current.message.orEmpty()}"
    }
    val upper = combined.uppercase()
    val lower = combined.lowercase()

    fun chainHasSimpleName(name: String): Boolean = chain.any { it.javaClass.simpleName == name }

    val kind = when {
        upper.contains("STATUS_OBJECT_NAME_COLLISION") ||
            upper.contains("STATUS_OBJECT_NAME_EXISTS") ||
            upper.contains("STATUS_OBJECT_NAME_ALREADY_EXISTS") ||
            lower.contains("destination already exists") ||
            lower.contains("already exists") -> NetworkFileErrorKind.ALREADY_EXISTS

        upper.contains("STATUS_MEDIA_WRITE_PROTECTED") ||
            upper.contains("STATUS_FILE_IS_READ_ONLY") ||
            lower.contains("read-only file system") ||
            lower.contains("readonly file system") ||
            lower.contains("write protected") -> NetworkFileErrorKind.READ_ONLY

        upper.contains("STATUS_DISK_FULL") ||
            upper.contains("STATUS_QUOTA_EXCEEDED") ||
            lower.contains("no space left") ||
            lower.contains("disk full") ||
            lower.contains("quota exceeded") -> NetworkFileErrorKind.STORAGE_FULL

        upper.contains("STATUS_SHARING_VIOLATION") ||
            upper.contains("STATUS_FILE_LOCK_CONFLICT") ||
            lower.contains("being used by another") ||
            lower.contains("file is in use") -> NetworkFileErrorKind.IN_USE

        chain.any { it is SocketTimeoutException || it is TimeoutException } ->
            NetworkFileErrorKind.TIMEOUT

        chain.any { it is UnknownHostException || it is ConnectException || it is NoRouteToHostException } ||
            lower.contains("unknown host") ||
            lower.contains("failed to connect") ||
            lower.contains("connection refused") -> NetworkFileErrorKind.NETWORK_UNAVAILABLE

        chain.any { it is InterruptedIOException } ||
            upper.contains("STATUS_CONNECTION_DISCONNECTED") ||
            upper.contains("STATUS_CONNECTION_RESET") ||
            upper.contains("STATUS_NETWORK_NAME_DELETED") ||
            upper.contains("STATUS_NETWORK_SESSION_EXPIRED") ||
            lower.contains("connection reset") ||
            lower.contains("broken pipe") ||
            lower.contains("connection closed") ||
            lower.contains("already been closed") ||
            lower.contains("not connected") ||
            lower.contains("socket closed") ||
            lower.contains("timed out") ||
            lower.contains("timeout") -> NetworkFileErrorKind.CONNECTION_LOST

        upper.contains("STATUS_OBJECT_NAME_NOT_FOUND") ||
            upper.contains("STATUS_OBJECT_PATH_NOT_FOUND") ||
            upper.contains("STATUS_NO_SUCH_FILE") ||
            lower.contains("no such file") ||
            lower.contains("no such directory") ||
            lower.contains("not found") ||
            lower.contains("does not exist") -> NetworkFileErrorKind.NOT_FOUND

        upper.contains("STATUS_OBJECT_NAME_INVALID") ||
            upper.contains("STATUS_INVALID_PARAMETER") ||
            lower.contains("invalid name") ||
            lower.contains("invalid argument") ||
            lower.contains("file name too long") ||
            lower.contains("name too long") ||
            lower.contains("illegal character") -> NetworkFileErrorKind.INVALID_NAME

        chain.any { it is UnsupportedOperationException } ||
            lower.contains("not supported") ||
            lower.contains("not implemented") -> NetworkFileErrorKind.UNSUPPORTED

        upper.contains("STATUS_ACCESS_DENIED") ||
            upper.contains("STATUS_CANNOT_DELETE") ||
            upper.contains("STATUS_NETWORK_ACCESS_DENIED") ||
            chainHasSimpleName("AccessDeniedException") ||
            chainHasSimpleName("SecurityException") ||
            lower.contains("permission denied") ||
            lower.contains("access denied") ||
            lower.contains("operation not permitted") ||
            lower.contains("refusing to ") -> NetworkFileErrorKind.PERMISSION_DENIED

        else -> NetworkFileErrorKind.UNKNOWN
    }
    return NetworkFileFailure(kind = kind, detail = detail)
}

private const val MAX_ERROR_CHAIN = 16
