package com.zflgm.player.feature.playlist.screens.gallery

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import com.zflgm.player.core.common.service.system.SystemService
import com.zflgm.player.core.data.repository.PlaylistRepository
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import com.zflgm.player.core.media.network.image.NetworkImageRepository
import com.zflgm.player.core.model.PlaylistMediaKind
import com.zflgm.player.core.model.playlistMediaKind
import com.zflgm.player.core.model.playlistUriDisplayName
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.gallery.GalleryImageItem
import com.zflgm.player.core.ui.gallery.GalleryReaderUiState
import java.io.File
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

/** One-shot results from the playlist reader so the screen can toast after a delete. */
sealed interface PlaylistGalleryEvent {
    data class ImageDeleted(val name: String) : PlaylistGalleryEvent
    data class DeleteFailed(val reason: String?) : PlaylistGalleryEvent
}

/**
 * Image reader for a playlist. Unlike the network preview this keeps the "light management"
 * delete action: deleting here removes the NAS original and drops it from the playlist.
 */
@KoinViewModel
class PlaylistGalleryViewModel(
    @InjectedParam private val input: Input,
    @InjectedParam internal var output: Output,
    private val context: Context,
    private val playlistRepository: PlaylistRepository,
    private val networkSessions: NetworkSessions,
    private val imageRepository: NetworkImageRepository,
    private val imageLoader: ImageLoader,
    private val systemService: SystemService,
) : ViewModel() {

    data class Input(
        val playlistId: Long,
        val startUri: String,
    )

    data class Output(
        val navigateUp: () -> Unit,
    )

    private val stateInternal = MutableStateFlow(
        GalleryReaderUiState(isLoading = true, canDelete = true),
    )
    val state: StateFlow<GalleryReaderUiState> = stateInternal.asStateFlow()

    private val eventsInternal = MutableSharedFlow<PlaylistGalleryEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<PlaylistGalleryEvent> = eventsInternal.asSharedFlow()

    init {
        load()
    }

    /** Existing local thumbnail for an instant reader placeholder; never triggers a network fetch. */
    fun cachedThumbnailFile(uri: Uri): File? = imageRepository.cachedThumbnail(uri)

    fun onAction(action: PlaylistGalleryAction) {
        when (action) {
            PlaylistGalleryAction.NavigateUp -> output.navigateUp()
            PlaylistGalleryAction.Retry -> load()
            is PlaylistGalleryAction.Delete -> deleteImage(action.image)
        }
    }

    private fun load() {
        stateInternal.value = stateInternal.value.copy(isLoading = true, error = null)
        viewModelScope.launch {
            try {
                val playlist = playlistRepository.getPlaylist(input.playlistId)
                if (playlist == null) {
                    stateInternal.value = stateInternal.value.copy(
                        isLoading = false,
                        error = systemService.getString(R.string.connection_not_found),
                    )
                    return@launch
                }
                val images = playlist.items
                    .asSequence()
                    .filter { playlistMediaKind(it.uri) == PlaylistMediaKind.IMAGE }
                    .map { item ->
                        GalleryImageItem(
                            path = item.uri,
                            name = playlistUriDisplayName(item.uri)
                                ?: item.uri.substringBefore('?').substringAfterLast('/'),
                            uri = Uri.parse(item.uri),
                        )
                    }
                    .toList()
                val startIndex = images.indexOfFirst { it.path == input.startUri }.takeIf { it >= 0 } ?: 0
                stateInternal.value = GalleryReaderUiState(
                    title = playlist.name,
                    images = images,
                    startIndex = startIndex,
                    isLoading = false,
                    canDelete = true,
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

    /**
     * Permanently deletes the remote original, drops it from every playlist that still holds it and
     * evicts its local preview cache. The reader removes the row on success and shows whatever
     * image moved into its place (or the previous one when the last image was deleted).
     */
    private fun deleteImage(image: GalleryImageItem) {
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
                eventsInternal.tryEmit(PlaylistGalleryEvent.ImageDeleted(image.name))
            } else {
                stateInternal.value = stateInternal.value.copy(isDeleting = false)
                val error = result.exceptionOrNull()
                if (error is CancellationException) throw error
                val reason = error?.message?.takeIf { it.isNotBlank() }
                eventsInternal.tryEmit(PlaylistGalleryEvent.DeleteFailed(reason))
            }
        }
    }

    private suspend fun deleteImageFile(image: GalleryImageItem) {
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
        current: GalleryReaderUiState,
        deleted: GalleryImageItem,
    ): GalleryReaderUiState {
        val removedIndex = current.images.indexOfFirst { it.uri == deleted.uri }
        val remaining = current.images.filterNot { it.uri == deleted.uri }
        val nextIndex = if (removedIndex >= 0) {
            removedIndex.coerceAtMost((remaining.size - 1).coerceAtLeast(0))
        } else {
            normalizeReaderIndex(current.startIndex, remaining.size)
        }
        return current.copy(
            images = remaining,
            startIndex = nextIndex,
            isDeleting = false,
        )
    }
}

private fun normalizeReaderIndex(index: Int, size: Int): Int =
    if (size <= 0) 0 else index.coerceIn(0, size - 1)

sealed interface PlaylistGalleryAction {
    data object NavigateUp : PlaylistGalleryAction
    data object Retry : PlaylistGalleryAction
    data class Delete(val image: GalleryImageItem) : PlaylistGalleryAction
}
