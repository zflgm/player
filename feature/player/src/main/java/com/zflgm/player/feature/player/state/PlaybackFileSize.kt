package com.zflgm.player.feature.player.state

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.datasource.NetworkOperationPriority
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Resolves the current video's file size only while the controls (and therefore the size line)
 * are visible, so ordinary playback does not issue an extra SMB stat for every item it opens.
 */
@Composable
internal fun rememberPlaybackFileSize(
    mediaId: String?,
    networkSessions: NetworkSessions?,
    enabled: Boolean,
): String? {
    val context = LocalContext.current
    var sizeBytes by remember(mediaId) { mutableStateOf<Long?>(null) }
    var failed by remember(mediaId) { mutableStateOf(false) }

    LaunchedEffect(mediaId, networkSessions, enabled) {
        if (!enabled || mediaId.isNullOrBlank() || sizeBytes != null || failed) return@LaunchedEffect
        val size = resolvePlaybackFileSize(context, mediaId, networkSessions)
        if (size != null && size > 0L) {
            sizeBytes = size
        } else {
            failed = true
        }
    }

    return if (enabled) {
        sizeBytes?.let { Formatter.formatShortFileSize(context, it) }
    } else {
        null
    }
}

private suspend fun resolvePlaybackFileSize(
    context: Context,
    mediaId: String,
    networkSessions: NetworkSessions?,
): Long? {
    val uri = runCatching { Uri.parse(mediaId) }.getOrNull() ?: return null
    return try {
        when {
            NetworkUri.isNetworkUri(uri) -> networkFileSize(uri, networkSessions)
            uri.scheme == ContentResolver.SCHEME_CONTENT -> contentFileSize(context, uri)
            uri.scheme == ContentResolver.SCHEME_FILE -> uri.path?.let { File(it).length() }
            else -> null
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        null
    }
}

private suspend fun networkFileSize(uri: Uri, sessions: NetworkSessions?): Long? {
    val manager = sessions ?: return null
    return withTimeoutOrNull(FILE_SIZE_TIMEOUT_MS) {
        val target = manager.target(uri, NetworkOperationPriority.BACKGROUND)
        manager.withOperation(target.hostKey, NetworkOperationPriority.BACKGROUND) {
            withContext(Dispatchers.IO) { target.client.fileSize(target.filePath) }
        }
    }
}

private suspend fun contentFileSize(context: Context, uri: Uri): Long? = withContext(Dispatchers.IO) {
    context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.SIZE),
        null,
        null,
        null,
    )?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        val column = cursor.getColumnIndex(OpenableColumns.SIZE)
        if (column < 0 || cursor.isNull(column)) null else cursor.getLong(column)
    }
}

private const val FILE_SIZE_TIMEOUT_MS = 2500L
