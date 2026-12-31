package com.zflgm.player.feature.network.screens.gallery

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import com.zflgm.player.core.common.service.system.SystemService
import com.zflgm.player.core.data.repository.NetworkConnectionRepository
import com.zflgm.player.core.data.repository.PlaylistRepository
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import com.zflgm.player.core.media.network.image.NetworkImageRepository
import com.zflgm.player.core.media.network.isNetworkImageFile
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import com.zflgm.player.core.model.PlaylistMediaKind
import com.zflgm.player.core.model.playlistMediaKind
import com.zflgm.player.core.model.playlistUriDisplayName
import com.zflgm.player.core.ui.R
import com.zflgm.player.feature.network.screens.browse.compareNatural
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel

data class NetworkGalleryImage(
    val path: String,
    val name: String,
    val uri: Uri,
)

data class NetworkGalleryUiState(
    val title: String = "",
    val images: List<NetworkGalleryImage> = emptyList(),
    val startIndex: Int = 0,
    val isLoading: Boolean = true,
    val error: String? = null,
    val isDeleting: Boolean = false,
)

/** One-shot results from the reader so the screen can toast after a delete leaves the list. */
sealed interface NetworkGalleryEvent {
    data class ImageDeleted(val name: String) : NetworkGalleryEvent
    data class DeleteFailed(val reason: String?) : NetworkGalleryEvent
}

/** Builds the ordered image set for a folder; folders, videos and other files are skipped. */
internal fun buildGalleryImages(
    connection: NetworkConnection,
    files: List<NetworkFile>,
): List<NetworkGalleryImage> =
    files
        .asSequence()
        .filter { !it.isDirectory && isNetworkImageFile(it.name) }
        .sortedWith { a, b -> compareNatural(a.name, b.name) }
        .map { file ->
            NetworkGalleryImage(
                path = file.path,
                name = file.name,
                uri = NetworkUri.build(connection, file.path),
            )
        }
        .toList()

/** Index of [startPath] in [images], falling back to the first image when it is missing. */
internal fun galleryStartIndex(images: List<NetworkGalleryImage>, startPath: String): Int {
    if (images.isEmpty()) return 0
    return images.indexOfFirst { it.path == startPath }.takeIf { it >= 0 } ?: 0
}

/**
 * Loads one folder's image list for the full-screen viewer. The navigation route carries only the
 * folder and the tapped image path, so a folder with thousands of images never enters the back
 * stack; the list is fetched here through the same pooled [NetworkSessions] client as browsing.
 */
@KoinViewModel
class NetworkGalleryViewModel(
    @InjectedParam private val input: Input,
    @InjectedParam internal var output: Output,
    private val context: Context,
    private val repository: NetworkConnectionRepository,
    private val playlistRepository: PlaylistRepository,
    private val networkSessions: NetworkSessions,
    private val imageRepository: NetworkImageRepository,
    private val imageLoader: ImageLoader,
    private val systemService: SystemService,
) : ViewModel() {

    data class Input(
        val connectionId: Long? = null,
        val folderPath: String = "",
        val startPath: String = "",
        val playlistId: Long? = null,
        val startUri: String? = null,
    )

    data class Output(
        val navigateUp: () -> Unit,
    )

    private val stateInternal = MutableStateFlow(
        NetworkGalleryUiState(
            title = if (input.playlistId != null) "" else input.folderPath.trimEnd('/').substringAfterLast('/'),
        ),
    )
    val state: StateFlow<NetworkGalleryUiState> = stateInternal.asStateFlow()

    private val eventsInternal = MutableSharedFlow<NetworkGalleryEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<NetworkGalleryEvent> = eventsInternal.asSharedFlow()

    init {
        load()
    }

    fun onAction(action: NetworkGalleryAction) {
        when (action) {
            NetworkGalleryAction.NavigateUp -> output.navigateUp()
            NetworkGalleryAction.Retry -> load()
            is NetworkGalleryAction.Delete -> deleteImage(action.image)
        }
    }

    private fun load() {
        stateInternal.value = stateInternal.value.copy(isLoading = true, error = null)
        viewModelScope.launch {
            try {
                val playlistId = input.playlistId
                if (playlistId != null) {
                    loadPlaylistGallery(playlistId)
                    return@launch
                }
                val connectionId = input.connectionId
                val connection = connectionId?.let { repository.getConnection(it) }
                if (connection == null) {
                    stateInternal.value = stateInternal.value.copy(
                        isLoading = false,
                        error = systemService.getString(R.string.connection_not_found),
                    )
                    return@launch
                }
                val files = networkSessions.withClient(connection) { client ->
                    client.listFiles(input.folderPath)
                }.getOrThrow()
                val images = buildGalleryImages(connection, files)
                stateInternal.value = NetworkGalleryUiState(
                    title = input.folderPath.trimEnd('/').substringAfterLast('/').ifEmpty { connection.name },
                    images = images,
                    startIndex = galleryStartIndex(images, input.startPath),
                    isLoading = false,
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                stateInternal.value = stateInternal.value.copy(
                    isLoading = false,
                    error = error.message,
                )
            }
        }
    }

    private suspend fun loadPlaylistGallery(playlistId: Long) {
        val playlist = playlistRepository.getPlaylist(playlistId)
        if (playlist == null) {
            stateInternal.value = stateInternal.value.copy(
                isLoading = false,
                error = systemService.getString(R.string.connection_not_found),
            )
            return
        }
        val images = playlist.items
            .asSequence()
            .filter { playlistMediaKind(it.uri) == PlaylistMediaKind.IMAGE }
            .map { item ->
                NetworkGalleryImage(
                    path = item.uri,
                    name = playlistUriDisplayName(item.uri)
                        ?: item.uri.substringBefore('?').substringAfterLast('/'),
                    uri = Uri.parse(item.uri),
                )
            }
            .toList()
        val startIndex = images.indexOfFirst { it.path == input.startUri }.takeIf { it >= 0 } ?: 0
        stateInternal.value = NetworkGalleryUiState(
            title = playlist.name,
            images = images,
            startIndex = startIndex,
            isLoading = false,
        )
    }

    /**
     * Permanently deletes the remote original, drops it from every playlist that still holds it and
     * evicts its local preview cache. The reader removes the row on success and immediately shows
     * whatever image moved into its place (or the previous one when the last image was deleted).
     */
    private fun deleteImage(image: NetworkGalleryImage) {
        if (stateInternal.value.isDeleting) return
        stateInternal.value = stateInternal.value.copy(isDeleting = true)
        viewModelScope.launch {
            val result = runCatching { deleteImageFile(image) }
            if (result.isSuccess) {
                imageRepository.invalidate(image.uri)
                imageLoader.memoryCache?.clear()
                imageLoader.diskCache?.remove(image.uri.toString())
                runCatching { playlistRepository.removeVideoEverywhere(image.uri.toString()) }
                stateInternal.value = removeImageFromState(stateInternal.value, image)
                eventsInternal.tryEmit(NetworkGalleryEvent.ImageDeleted(image.name))
            } else {
                stateInternal.value = stateInternal.value.copy(isDeleting = false)
                val error = result.exceptionOrNull()
                if (error is CancellationException) throw error
                val reason = error?.message?.takeIf { it.isNotBlank() }
                eventsInternal.tryEmit(NetworkGalleryEvent.DeleteFailed(reason))
            }
        }
    }

    private suspend fun deleteImageFile(image: NetworkGalleryImage) {
        if (NetworkUri.isNetworkUri(image.uri)) {
            networkSessions.delete(image.uri).getOrThrow()
            return
        }
        withContext(Dispatchers.IO) {
            val deleted = runCatching { context.contentResolver.delete(image.uri, null, null) }
                .getOrElse { throw it }
            check(deleted > 0)
        }
    }

    private fun removeImageFromState(
        current: NetworkGalleryUiState,
        deleted: NetworkGalleryImage,
    ): NetworkGalleryUiState {
        val removedIndex = current.images.indexOfFirst { it.uri == deleted.uri }
        val remaining = current.images.filterNot { it.uri == deleted.uri }
        val nextIndex = if (removedIndex >= 0) {
            removedIndex.coerceAtMost((remaining.size - 1).coerceAtLeast(0))
        } else {
            normalizeGalleryIndex(current.startIndex, remaining.size)
        }
        return current.copy(
            images = remaining,
            startIndex = nextIndex,
            isDeleting = false,
        )
    }
}

sealed interface NetworkGalleryAction {
    data object NavigateUp : NetworkGalleryAction
    data object Retry : NetworkGalleryAction
    data class Delete(val image: NetworkGalleryImage) : NetworkGalleryAction
}
