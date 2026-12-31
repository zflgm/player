package com.zflgm.player.feature.playlist.screens.picker

import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.viewModelScope
import com.zflgm.player.core.common.service.system.SystemService
import com.zflgm.player.core.data.repository.MediaRepository
import com.zflgm.player.core.data.repository.NetworkConnectionRepository
import com.zflgm.player.core.data.repository.PlaylistRepository
import com.zflgm.player.core.domain.ObservePlaylistUseCase
import com.zflgm.player.core.media.network.MediaScanEvent
import com.zflgm.player.core.media.network.NetworkClient
import com.zflgm.player.core.media.network.NetworkDirectoryScanner
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import com.zflgm.player.core.media.network.isNetworkImageFile
import com.zflgm.player.core.media.network.isNetworkVideoFile
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import com.zflgm.player.core.model.Video
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.base.ActionState
import com.zflgm.player.core.ui.base.MviViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel

@KoinViewModel
class PlaylistPickerViewModel(
    observePlaylist: ObservePlaylistUseCase,
    private val playlistRepository: PlaylistRepository,
    private val mediaRepository: MediaRepository,
    private val networkConnectionRepository: NetworkConnectionRepository,
    private val networkSessions: NetworkSessions,
    private val directoryScanner: NetworkDirectoryScanner,
    private val systemService: SystemService,
    @InjectedParam private val input: Input,
    @InjectedParam internal var output: Output,
) : MviViewModel<PlaylistPickerUiState, PlaylistPickerUiAction>() {

    data class Input(
        val playlistId: Long? = null,
        val playlistName: String? = null,
    )

    data class Output(
        val navigateUp: () -> Unit,
        val onCreated: (playlistId: Long) -> Unit = {},
        val onAdded: () -> Unit = {},
    )

    private val stateInternal = MutableStateFlow(
        PlaylistPickerUiState(
            playlistId = input.playlistId,
            playlistName = input.playlistName.orEmpty(),
        ),
    )
    override val state: StateFlow<PlaylistPickerUiState> = stateInternal.asStateFlow()

    private var browseClient: NetworkClient? = null
    private var browseJob: Job? = null
    private var folderCheckJob: Job? = null
    private val folderCompleteCache = mutableMapOf<String, Boolean>()

    init {
        if (input.playlistId != null) {
            viewModelScope.launch {
                observePlaylist(input.playlistId).collect { playlist ->
                    stateInternal.update { state ->
                        val existing = playlist?.items?.mapTo(mutableSetOf()) { it.uri }.orEmpty()
                        state.copy(
                            existingUris = existing,
                            selection = state.selection.filterNotTo(linkedSetOf()) { it in existing },
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            mediaRepository.observeVideos().collect { videos ->
                stateInternal.update {
                    it.copy(localVideos = videos.sortedBy { video -> video.displayName.lowercase() })
                }
            }
        }
        viewModelScope.launch {
            networkConnectionRepository.getConnections().collect { connections ->
                stateInternal.update { it.copy(connections = connections) }
            }
        }
    }

    override fun onAction(action: PlaylistPickerUiAction) {
        when (action) {
            is PlaylistPickerUiAction.OnNavigateUp -> {
                if (!state.value.isSaving) {
                    closeBrowseClient()
                    output.navigateUp()
                }
            }
            is PlaylistPickerUiAction.OnTabChange -> stateInternal.update {
                it.copy(tab = action.tab)
            }
            is PlaylistPickerUiAction.OnToggleLocalVideo -> toggleLocalVideo(action.uri)
            is PlaylistPickerUiAction.OnClearSelection -> stateInternal.update { state ->
                state.copy(selection = linkedSetOf(), pendingFolders = emptyList())
            }
            is PlaylistPickerUiAction.OnOpenConnection -> openConnection(action.connection)
            is PlaylistPickerUiAction.OnOpenFolder -> openFolder(action.folder)
            is PlaylistPickerUiAction.OnBrowseUp -> browseUp()
            is PlaylistPickerUiAction.OnToggleRecursive -> stateInternal.update { state ->
                state.copy(
                    browse = state.browse?.copy(recursive = !state.browse.recursive),
                )
            }
            is PlaylistPickerUiAction.OnToggleNetworkFile -> toggleNetworkFile(action.uri)
            is PlaylistPickerUiAction.OnAddCurrentFolder -> addCurrentFolder()
            is PlaylistPickerUiAction.OnConfirm -> confirm()
        }
    }

    private fun toggleLocalVideo(uri: String) {
        stateInternal.update { state ->
            if (uri in state.existingUris) return@update state
            state.copy(selection = state.selection.toggled(uri))
        }
    }

    private fun toggleNetworkFile(uri: String) {
        stateInternal.update { state ->
            if (uri in state.existingUris) return@update state
            state.copy(selection = state.selection.toggled(uri))
        }
    }

    private fun openConnection(connection: NetworkConnection) {
        closeBrowseClient()
        browseJob?.cancel()
        folderCheckJob?.cancel()
        stateInternal.update {
            it.copy(
                playlistName = if (it.playlistId == null) connection.name else it.playlistName,
                browse = PickerBrowseState(
                    connectionId = connection.id,
                    connectionName = connection.name,
                    pathStack = listOf(""),
                    isLoading = true,
                ),
            )
        }
        browseJob = viewModelScope.launch {
            try {
                val client = networkSessions.browseClient(connection)
                browseClient = client
                loadBrowse(client)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                stateInternal.update { state ->
                    state.copy(browse = state.browse?.copy(isLoading = false, error = error.message))
                }
            }
        }
    }

    private fun openFolder(folder: NetworkFile) {
        val browse = state.value.browse ?: return
        val client = browseClient ?: return
        browseJob?.cancel()
        folderCheckJob?.cancel()
        val folderName = folder.name.trim().ifBlank {
            folder.path.trimEnd('/').substringAfterLast('/')
        }
        stateInternal.update {
            it.copy(
                playlistName = if (it.playlistId == null) folderName else it.playlistName,
                browse = browse.copy(
                    pathStack = browse.pathStack + folder.path,
                    folders = emptyList(),
                    files = emptyList(),
                    isLoading = true,
                    error = null,
                ),
            )
        }
        browseJob = viewModelScope.launch { loadBrowse(client) }
    }

    private fun browseUp() {
        val browse = state.value.browse ?: return
        if (browse.pathStack.size <= 1) {
            closeBrowseClient()
            browseJob?.cancel()
            folderCheckJob?.cancel()
            stateInternal.update {
                it.copy(
                    playlistName = if (it.playlistId == null && it.selection.isEmpty()) {
                        ""
                    } else {
                        it.playlistName
                    },
                    browse = null,
                )
            }
            return
        }
        val client = browseClient ?: return
        browseJob?.cancel()
        folderCheckJob?.cancel()
        val nextPathStack = browse.pathStack.dropLast(1)
        val previousFolderName = nextPathStack.lastOrNull().orEmpty()
            .trimEnd('/')
            .substringAfterLast('/')
            .ifBlank { browse.connectionName }
        stateInternal.update {
            it.copy(
                playlistName = if (it.playlistId == null) previousFolderName else it.playlistName,
                browse = browse.copy(
                    pathStack = nextPathStack,
                    folders = emptyList(),
                    files = emptyList(),
                    isLoading = true,
                    error = null,
                ),
            )
        }
        browseJob = viewModelScope.launch { loadBrowse(client) }
    }

    private suspend fun loadBrowse(client: NetworkClient) {
        val browse = state.value.browse ?: return
        val connection = state.value.connections.firstOrNull { it.id == browse.connectionId } ?: return
        val path = browse.pathStack.lastOrNull() ?: return
        client.listFiles(path).fold(
            onSuccess = { files ->
                val folders = files.filter { it.isDirectory }
                    .sortedBy { it.name.lowercase() }
                val mediaFiles = files.filter { file ->
                    !file.isDirectory &&
                        (isNetworkVideoFile(file.name) || isNetworkImageFile(file.name))
                }
                    .sortedBy { it.name.lowercase() }
                    .map { file ->
                        PickerNetworkFile(
                            file = file,
                            uri = NetworkUri.build(connection, file.path).toString(),
                            isImage = isNetworkImageFile(file.name),
                        )
                    }
                stateInternal.update { state ->
                    val current = state.browse ?: return@update state
                    val completed = current.knownCompleteFolders.toMutableSet()
                    // A folder with no subfolders whose every media file is already in the
                    // playlist is complete too; remember it for this picker session so going back
                    // up to its parent can show the same "Already added" badge.
                    if (folders.isEmpty() && mediaFiles.isNotEmpty() &&
                        mediaFiles.all { it.uri in state.existingUris }
                    ) {
                        completed += path
                        folderCompleteCache["${connection.id}:$path"] = true
                    }
                    val addedFolders = folders
                        .filter { folder ->
                            val key = "${connection.id}:${folder.path}"
                            folder.path in completed || folderCompleteCache[key] == true
                        }
                        .mapTo(mutableSetOf()) { it.path }
                    state.copy(
                        browse = current.copy(
                            folders = folders,
                            files = mediaFiles,
                            alreadyAddedFolders = addedFolders,
                            knownCompleteFolders = completed,
                            isLoading = false,
                            error = null,
                        ),
                    )
                }
                startFolderChecks(client, connection, path, folders, state.value.existingUris)
            },
            onFailure = { error ->
                stateInternal.update { state ->
                    state.copy(
                        browse = state.browse?.copy(isLoading = false, error = error.message),
                    )
                }
            },
        )
    }

    /** Scans the folder being browsed and merges everything into the cross-source selection. */
    private fun addCurrentFolder() {
        val browse = state.value.browse ?: return
        val client = browseClient ?: return
        val connection = state.value.connections.firstOrNull { it.id == browse.connectionId } ?: return
        val folderPath = browse.pathStack.lastOrNull() ?: return
        if (browse.isAddingFolder || state.value.isSaving) return
        val recursive = browse.recursive
        viewModelScope.launch {
            stateInternal.update { state ->
                state.copy(browse = state.browse?.copy(isAddingFolder = true, error = null))
            }
            try {
                val uris = mutableListOf<String>()
                var unreadable = 0
                directoryScanner.scanMedia(client, folderPath, recursive = recursive).collect { event ->
                    when (event) {
                        is MediaScanEvent.Media ->
                            uris += NetworkUri.build(connection, event.file.path).toString()

                        is MediaScanEvent.FolderUnreadable -> unreadable++
                    }
                }
                val newUris = uris.distinct().filterNot { it in state.value.existingUris }
                if (uris.isEmpty()) {
                    toast(systemService.getString(R.string.picker_folder_empty))
                } else {
                    val source = NetworkUri.snapshotSource(connection, folderPath, recursive)
                    stateInternal.update { state ->
                        val selection = linkedSetOf<String>().apply {
                            addAll(state.selection)
                            addAll(newUris)
                        }
                        // The source is only remembered if every scanned item is still selected at
                        // confirm time, so a later refresh can never resurrect a removed item.
                        val batches = if (newUris.isEmpty()) {
                            state.pendingFolders
                        } else {
                            state.pendingFolders + PickerFolderBatch(uris = newUris, source = source)
                        }
                        state.copy(
                            selection = selection,
                            pendingFolders = batches,
                            browse = state.browse?.copy(
                                knownCompleteFolders = state.browse.knownCompleteFolders + folderPath,
                                alreadyAddedFolders = state.browse.alreadyAddedFolders + folderPath,
                            ),
                        )
                    }
                    if (newUris.isEmpty()) {
                        // All scanned items are already in this playlist, so the folder as a whole
                        // is linked too; remember it so parent folders show "Already added".
                        folderCompleteCache["${connection.id}:$folderPath"] = true
                        state.value.playlistId?.let { playlistId ->
                            playlistRepository.addNetworkSource(playlistId, source)
                        }
                        toast(systemService.getString(R.string.already_in_playlist))
                    } else {
                        toast(systemService.getString(R.string.picker_folder_added).format(newUris.size))
                    }
                }
                if (unreadable > 0) {
                    toast(systemService.getString(R.string.snapshot_scan_partial).format(unreadable))
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                stateInternal.update { state ->
                    state.copy(browse = state.browse?.copy(error = error.message))
                }
            } finally {
                stateInternal.update { state ->
                    state.copy(browse = state.browse?.copy(isAddingFolder = false))
                }
            }
        }
    }

    private fun confirm() {
        val state = state.value
        if (state.isSaving || state.actionState.isRunning) return
        val uris = state.selection.filterNot { it in state.existingUris }
        if (state.playlistId == null) {
            val name = state.playlistName.trim().ifEmpty {
                systemService.getString(R.string.picker_default_name)
            }
            if (uris.isEmpty()) {
                toast(systemService.getString(R.string.picker_nothing_selected))
                return
            }
            viewModelScope.launch {
                stateInternal.update { it.copy(isSaving = true) }
                try {
                    val playlistId = playlistRepository.create(name, uris)
                    attachSnapshotSources(playlistId, state.pendingFolders, uris)
                    closeBrowseClient()
                    output.onCreated(playlistId)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Throwable) {
                    toast(systemService.getString(R.string.picker_create_failed))
                } finally {
                    stateInternal.update { it.copy(isSaving = false) }
                }
            }
        } else {
            val playlistId = state.playlistId
            if (uris.isEmpty()) {
                toast(systemService.getString(R.string.already_in_playlist))
                return
            }
            viewModelScope.launch {
                stateInternal.update { it.copy(isSaving = true) }
                try {
                    val added = playlistRepository.addVideos(playlistId, uris)
                    attachSnapshotSources(playlistId, state.pendingFolders, uris)
                    closeBrowseClient()
                    val message = when {
                        added == 0 -> systemService.getString(R.string.already_in_playlist)
                        added < uris.size -> systemService.getString(R.string.add_items_with_duplicates)
                            .format(added, uris.size - added)
                        else -> systemService.getString(R.string.add_items_succeeded).format(added)
                    }
                    toast(message)
                    output.onAdded()
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Throwable) {
                    toast(systemService.getString(R.string.playlist_update_failed))
                } finally {
                    stateInternal.update { it.copy(isSaving = false) }
                }
            }
        }
    }

    private suspend fun attachSnapshotSources(
        playlistId: Long,
        batches: List<PickerFolderBatch>,
        selectedUris: Collection<String>,
    ) {
        val selected = selectedUris.toSet()
        batches.asReversed()
            .distinctBy { it.source }
            .filter { batch -> batch.uris.isNotEmpty() && batch.uris.all { it in selected } }
            .forEach { batch ->
                playlistRepository.addNetworkSource(playlistId, batch.source)
            }
    }

    /**
     * A folder card is marked "Already added" only when every media file under it is already in
     * the playlist (recursive check, stopping at the first missing item). Folders with no
     * playlist items underneath are skipped without touching the network. Results are cached for
     * this picker session.
     */
    private fun startFolderChecks(
        client: NetworkClient,
        connection: NetworkConnection,
        listingPath: String,
        folders: List<NetworkFile>,
        existingUris: Set<String>,
    ) {
        folderCheckJob?.cancel()
        val pending = folders.filter { folder ->
            "${connection.id}:${folder.path}" !in folderCompleteCache
        }
        if (pending.isEmpty()) return
        val existing = existingUris.toSet()
        folderCheckJob = viewModelScope.launch {
            for (folder in pending) {
                val key = "${connection.id}:${folder.path}"
                val hasPlaylistItem = existing.any { uri ->
                    uriIsInsideFolder(uri, connection.id, folder.path)
                }
                val complete = hasPlaylistItem &&
                    checkFolderComplete(client, connection, folder.path, existing)
                folderCompleteCache[key] = complete
                if (complete) {
                    stateInternal.update { state ->
                        val browse = state.browse ?: return@update state
                        if (browse.pathStack.lastOrNull().orEmpty() != listingPath) {
                            return@update state
                        }
                        state.copy(
                            browse = browse.copy(
                                alreadyAddedFolders = browse.alreadyAddedFolders + folder.path,
                            ),
                        )
                    }
                }
            }
        }
    }

    private suspend fun checkFolderComplete(
        client: NetworkClient,
        connection: NetworkConnection,
        folderPath: String,
        existingUris: Set<String>,
    ): Boolean {
        var hasMedia = false
        return try {
            val missing = directoryScanner.scanMedia(client, folderPath, recursive = true)
                .firstOrNull { event ->
                    when (event) {
                        is MediaScanEvent.Media -> {
                            hasMedia = true
                            NetworkUri.build(connection, event.file.path).toString() !in existingUris
                        }

                        is MediaScanEvent.FolderUnreadable -> true
                        else -> false
                    }
                }
            hasMedia && missing == null
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            false
        }
    }

    private fun uriIsInsideFolder(uriString: String, connectionId: Long, folderPath: String): Boolean {
        val uri = Uri.parse(uriString) ?: return false
        if (NetworkUri.connectionIdOf(uri) != connectionId) return false
        val folderSegments = folderPath.split('/').filter(String::isNotEmpty)
        val fileSegments = uri.pathSegments.filter(String::isNotEmpty)
        return fileSegments.size > folderSegments.size &&
            fileSegments.subList(0, folderSegments.size) == folderSegments
    }

    private fun closeBrowseClient() {
        browseClient = null
        // Pooled clients keep their connection; the pool owns the lifetime.
    }

    private fun toast(message: String) {
        systemService.showToast(message, Toast.LENGTH_SHORT)
    }

    override fun onCleared() {
        browseJob?.cancel()
        folderCheckJob?.cancel()
        closeBrowseClient()
    }
}

private fun <T> Set<T>.toggled(value: T): Set<T> =
    if (value in this) this - value else this + value

enum class PickerTab { LOCAL, NETWORK }

data class PickerNetworkFile(
    val file: NetworkFile,
    val uri: String,
    val isImage: Boolean,
)

data class PickerFolderBatch(
    val uris: List<String>,
    val source: String,
)

data class PickerBrowseState(
    val connectionId: Long,
    val connectionName: String,
    val pathStack: List<String> = listOf(""),
    val folders: List<NetworkFile> = emptyList(),
    val files: List<PickerNetworkFile> = emptyList(),
    val recursive: Boolean = true,
    val isLoading: Boolean = false,
    val error: String? = null,
    val isAddingFolder: Boolean = false,
    /** Folder paths in the current listing that are fully present in the playlist. */
    val alreadyAddedFolders: Set<String> = emptySet(),
    /** Folder paths seen complete in this picker session (used when navigating back up). */
    val knownCompleteFolders: Set<String> = emptySet(),
)

data class PlaylistPickerUiState(
    val playlistId: Long? = null,
    val playlistName: String = "",
    val tab: PickerTab = PickerTab.LOCAL,
    val existingUris: Set<String> = emptySet(),
    val selection: Set<String> = linkedSetOf(),
    val localVideos: List<Video> = emptyList(),
    val connections: List<NetworkConnection> = emptyList(),
    val browse: PickerBrowseState? = null,
    val pendingFolders: List<PickerFolderBatch> = emptyList(),
    val isSaving: Boolean = false,
    val actionState: ActionState = ActionState.Idle,
)

sealed interface PlaylistPickerUiAction {
    data object OnNavigateUp : PlaylistPickerUiAction
    data class OnTabChange(val tab: PickerTab) : PlaylistPickerUiAction
    data class OnToggleLocalVideo(val uri: String) : PlaylistPickerUiAction
    data object OnClearSelection : PlaylistPickerUiAction
    data class OnOpenConnection(val connection: NetworkConnection) : PlaylistPickerUiAction
    data class OnOpenFolder(val folder: NetworkFile) : PlaylistPickerUiAction
    data object OnBrowseUp : PlaylistPickerUiAction
    data object OnToggleRecursive : PlaylistPickerUiAction
    data class OnToggleNetworkFile(val uri: String) : PlaylistPickerUiAction
    data object OnAddCurrentFolder : PlaylistPickerUiAction
    data object OnConfirm : PlaylistPickerUiAction
}
