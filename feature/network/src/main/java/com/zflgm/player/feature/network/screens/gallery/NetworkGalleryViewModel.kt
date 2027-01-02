package com.zflgm.player.feature.network.screens.gallery

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zflgm.player.core.common.service.system.SystemService
import com.zflgm.player.core.data.repository.NetworkConnectionRepository
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import com.zflgm.player.core.media.network.image.NetworkImageRepository
import com.zflgm.player.core.media.network.isNetworkImageFile
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.gallery.GalleryImageItem
import com.zflgm.player.core.ui.gallery.GalleryReaderUiState
import com.zflgm.player.feature.network.screens.browse.compareNatural
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel

/** Builds the ordered image set for a folder; folders, videos and other files are skipped. */
internal fun buildGalleryImages(
    connection: NetworkConnection,
    files: List<NetworkFile>,
): List<GalleryImageItem> =
    files
        .asSequence()
        .filter { !it.isDirectory && isNetworkImageFile(it.name) }
        .sortedWith { a, b -> compareNatural(a.name, b.name) }
        .map { file ->
            GalleryImageItem(
                path = file.path,
                name = file.name,
                uri = NetworkUri.build(connection, file.path),
            )
        }
        .toList()

/** Index of [startPath] in [images], falling back to the first image when it is missing. */
internal fun galleryStartIndex(images: List<GalleryImageItem>, startPath: String): Int {
    if (images.isEmpty()) return 0
    return images.indexOfFirst { it.path == startPath }.takeIf { it >= 0 } ?: 0
}

/**
 * Read-only image preview for the network file manager. It deliberately has no playlist or delete
 * dependency: NAS management (including deletion) lives in the browse screen's selection mode.
 */
@KoinViewModel
class NetworkGalleryViewModel(
    @InjectedParam private val input: Input,
    @InjectedParam internal var output: Output,
    private val repository: NetworkConnectionRepository,
    private val networkSessions: NetworkSessions,
    private val imageRepository: NetworkImageRepository,
    private val systemService: SystemService,
) : ViewModel() {

    data class Input(
        val connectionId: Long,
        val folderPath: String = "",
        val startPath: String = "",
    )

    data class Output(
        val navigateUp: () -> Unit,
    )

    private val stateInternal = MutableStateFlow(
        GalleryReaderUiState(
            title = input.folderPath.trimEnd('/').substringAfterLast('/'),
            canDelete = false,
        ),
    )
    val state: StateFlow<GalleryReaderUiState> = stateInternal.asStateFlow()

    init {
        load()
    }

    /** Existing local thumbnail for an instant reader placeholder; never triggers a network fetch. */
    fun cachedThumbnailFile(uri: Uri): File? = imageRepository.cachedThumbnail(uri)

    fun onAction(action: NetworkGalleryAction) {
        when (action) {
            NetworkGalleryAction.NavigateUp -> output.navigateUp()
            NetworkGalleryAction.Retry -> load()
        }
    }

    private fun load() {
        stateInternal.value = stateInternal.value.copy(isLoading = true, error = null)
        viewModelScope.launch {
            try {
                val connection = repository.getConnection(input.connectionId)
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
                stateInternal.value = GalleryReaderUiState(
                    title = input.folderPath.trimEnd('/').substringAfterLast('/').ifEmpty { connection.name },
                    images = images,
                    startIndex = galleryStartIndex(images, input.startPath),
                    isLoading = false,
                    canDelete = false,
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
}

sealed interface NetworkGalleryAction {
    data object NavigateUp : NetworkGalleryAction
    data object Retry : NetworkGalleryAction
}
