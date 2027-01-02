package com.zflgm.player.feature.playlist.screens.detail

import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.core.net.toUri
import androidx.lifecycle.viewModelScope
import com.zflgm.player.core.common.service.system.SystemService
import com.zflgm.player.core.data.playlist.M3UParser
import com.zflgm.player.core.data.repository.NetworkConnectionRepository
import com.zflgm.player.core.data.repository.PlaylistRepository
import com.zflgm.player.core.domain.ObservePlaylistUseCase
import com.zflgm.player.core.media.network.NetworkClientFactory
import com.zflgm.player.core.media.network.NetworkDirectoryScanner
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.MediaScanEvent
import com.zflgm.player.core.model.M3UPlaylist
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import com.zflgm.player.core.model.Playlist
import com.zflgm.player.core.model.PlaylistItem
import com.zflgm.player.core.model.PlaylistItemSortMode
import com.zflgm.player.core.model.PlaylistMediaKind
import com.zflgm.player.core.model.PlaylistType
import com.zflgm.player.core.model.playlistMediaKind
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.base.ActionState
import com.zflgm.player.core.ui.base.DataState
import com.zflgm.player.core.ui.base.MviViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel

@KoinViewModel
class PlaylistDetailViewModel(
    observePlaylist: ObservePlaylistUseCase,
    private val playlistRepository: PlaylistRepository,
    private val m3uParser: M3UParser,
    private val networkConnectionRepository: NetworkConnectionRepository,
    private val clientFactory: NetworkClientFactory,
    private val networkSessions: com.zflgm.player.core.media.network.datasource.NetworkSessions,
    private val directoryScanner: NetworkDirectoryScanner,
    private val systemService: SystemService,
    @InjectedParam private val input: Input,
    @InjectedParam internal var output: Output,
) : MviViewModel<PlaylistDetailUiState, PlaylistDetailUiAction>() {

    data class Input(
        val playlistId: Long,
    )

    data class Output(
        val navigateUp: () -> Unit,
        val openAddPicker: (playlistId: Long, playlistName: String) -> Unit = { _, _ -> },
        val playPlaylist: (playlistId: Long, startUri: Uri) -> Unit,
        val openPlaylistGallery: (playlistId: Long, startUri: String) -> Unit = { _, _ -> },
        val exportPlaylist: (name: String, m3u: String) -> Unit = { _, _ -> },
    )

    private val stateInternal = MutableStateFlow(PlaylistDetailUiState())
    override val state: StateFlow<PlaylistDetailUiState> = stateInternal.asStateFlow()

    private var refreshJob: Job? = null

    // Rows were just added under an automatic order; the next emission re-applies it, because the
    // repository only knows the order it was told, not the one the mode implies.
    private var reapplyOrderOnNextEmission = false

    init {
        viewModelScope.launch {
            observePlaylist(input.playlistId).collect { playlist ->
                stateInternal.update { currentState ->
                    currentState.copy(
                        playlistDataState = DataState.Success(playlist),
                        canRefresh = playlist.canRefresh(),
                        selectedGroup = currentState.selectedGroup
                            ?.takeIf { group -> playlist?.items?.any { it.groupTitle == group } == true },
                    )
                }
                if (reapplyOrderOnNextEmission && playlist != null) {
                    reapplyOrderOnNextEmission = false
                    reapplyAutomaticOrder(playlist)
                }
            }
        }
        viewModelScope.launch {
            playlistRepository.observePlaylists().collect { playlists ->
                stateInternal.update {
                    it.copy(
                        copyTargets = playlists.filter { p ->
                            p.id != input.playlistId &&
                                (p.type == PlaylistType.LOCAL || p.type == PlaylistType.NETWORK)
                        },
                    )
                }
            }
        }
    }

    override fun onAction(action: PlaylistDetailUiAction) {
        when (action) {
            is PlaylistDetailUiAction.OnNavigateUpClick -> output.navigateUp()
            is PlaylistDetailUiAction.OnSearchClick -> stateInternal.update {
                it.copy(isSearching = true)
            }
            is PlaylistDetailUiAction.OnSearchQueryChange -> stateInternal.update {
                it.copy(searchQuery = action.query)
            }
            is PlaylistDetailUiAction.OnCloseSearchClick -> stateInternal.update {
                it.copy(isSearching = false, searchQuery = "")
            }
            is PlaylistDetailUiAction.OnPlay -> play(action.startUri)
            is PlaylistDetailUiAction.Refresh -> refresh()
            is PlaylistDetailUiAction.SortBy -> sortBy(action.sort)
            is PlaylistDetailUiAction.UseCustomOrder -> useCustomOrder()
            is PlaylistDetailUiAction.ShowRemoveDialogFor -> stateInternal.update {
                it.copy(showRemoveDialogFor = action.item)
            }
            is PlaylistDetailUiAction.DismissRemoveDialog -> stateInternal.update {
                it.copy(showRemoveDialogFor = null)
            }
            is PlaylistDetailUiAction.RemoveVideo -> removeVideo(action.videoUri)
            is PlaylistDetailUiAction.ReplaceOrder -> replaceOrder(action.orderedUris)
            is PlaylistDetailUiAction.OnOpenAddPicker -> {
                output.openAddPicker(
                    input.playlistId,
                    currentPlaylist()?.name.orEmpty(),
                )
            }
            is PlaylistDetailUiAction.OnToggleManageMode -> toggleManageMode()
            is PlaylistDetailUiAction.OnToggleReorderMode -> toggleReorderMode()
            is PlaylistDetailUiAction.OnToggleSelectedItem -> toggleSelectedItem(action.uri)
            is PlaylistDetailUiAction.OnDeleteSelected -> deleteSelected()
            is PlaylistDetailUiAction.OnCopySelectedTo -> copySelectedTo(action.playlistId)
            is PlaylistDetailUiAction.ExportM3U -> exportM3U()
            is PlaylistDetailUiAction.OnSelectGroup -> selectGroup(action.group)
            is PlaylistDetailUiAction.OnUndo -> undo()
        }
    }

    private fun play(startUri: Uri) {
        if (playlistMediaKind(startUri.toString()) == PlaylistMediaKind.IMAGE) {
            output.openPlaylistGallery(input.playlistId, startUri.toString())
            return
        }
        markVideoPlayed(startUri.toString())
        output.playPlaylist(input.playlistId, startUri)
    }

    /**
     * Keeps an automatically ordered list in its order after rows arrive: "name A-Z" would
     * otherwise end with a stray new episode at the bottom.
     */
    private suspend fun reapplyAutomaticOrder(playlist: Playlist) {
        if (!playlist.itemSort.isAutomatic) return
        val sort = playlist.itemSort.toPlaylistSortOrNull() ?: return
        // Appended rows already sit at the end in insertion order.
        if (sort == PlaylistSort.INSERTION_ORDER) return
        playlistRepository.replaceOrder(
            input.playlistId,
            playlistUrisForSort(playlist.items, sort),
        )
    }

    private fun sortBy(sort: PlaylistSort) {
        val playlist = currentPlaylist() ?: return
        if (!playlist.isOrderEditable) return
        val previous = playlist.items.map { it.uri }
        if (sort == PlaylistSort.INSERTION_ORDER) {
            // Only the rows know how they were added: the list on screen is already read back by position.
            updatePlaylist(
                block = {
                    playlistRepository.restoreInsertionOrder(input.playlistId)
                    playlistRepository.setItemSort(input.playlistId, sort.toItemSortMode())
                },
                onSuccess = { stateInternal.update { it.copy(undo = PlaylistUndo.Reordered(previous)) } },
            )
            return
        }
        val orderedUris = playlistUrisForSort(playlist.items, sort)
        updatePlaylist(
            block = {
                playlistRepository.replaceOrder(input.playlistId, orderedUris)
                playlistRepository.setItemSort(input.playlistId, sort.toItemSortMode())
            },
            onSuccess = { stateInternal.update { it.copy(undo = PlaylistUndo.Reordered(previous)) } },
        )
    }

    private fun refresh() {
        val playlist = currentPlaylist() ?: return
        if (!playlist.canRefresh() || refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            stateInternal.update { it.copy(isRefreshing = true) }
            try {
                when (playlist.type) {
                    PlaylistType.NETWORK -> refreshSnapshot(playlist)
                    PlaylistType.LOCAL -> refreshNetworkFolders(playlist)
                    else -> {
                        val parsed = parseLinkedSource(playlist).getOrThrow()
                        playlistRepository.replaceM3UItems(input.playlistId, parsed.items)
                        showToast(systemService.getString(R.string.playlist_refresh_succeeded))
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                showToast(
                    error.message?.takeIf(String::isNotBlank)
                        ?: systemService.getString(R.string.playlist_refresh_failed),
                )
            } finally {
                stateInternal.update { it.copy(isRefreshing = false) }
            }
        }
    }

    /** Re-scans every linked snapshot folder, then reconciles: untouched rows keep their progress. */
    private suspend fun refreshSnapshot(playlist: Playlist) {
        val sources = (
            listOfNotNull(playlist.source) + playlistRepository.getNetworkSources(input.playlistId)
        ).distinct()
        if (sources.isEmpty()) throw IllegalStateException(systemService.getString(R.string.snapshot_source_missing))

        // A snapshot can span folders on the same connection; connect once per connection.
        val sourcesByConnection = sources.mapNotNull { value ->
            val source = runCatching { value.toUri() }.getOrNull() ?: return@mapNotNull null
            val connectionId = NetworkUri.connectionIdOf(source) ?: return@mapNotNull null
            connectionId to source
        }.groupBy({ it.first }, { it.second })
        if (sourcesByConnection.isEmpty()) throw IllegalStateException(systemService.getString(R.string.snapshot_connection_missing))

        val discovered = mutableListOf<String>()
        val unreadableFolders = mutableListOf<String>()
        val failedSources = mutableListOf<String>()
        var scannedConnections = 0
        for ((connectionId, connectionSources) in sourcesByConnection) {
            val connection = networkConnectionRepository.getConnection(connectionId)
            if (connection == null) {
                failedSources += connectionSources.map(Uri::toString)
                continue
            }
            val client = clientFactory.create(connection)
            try {
                client.connect().getOrThrow()
                for (source in connectionSources) {
                    val rootPath = NetworkUri.filePathOf(source, connection.protocol)
                    directoryScanner
                        .scanMedia(client, rootPath, NetworkUri.isRecursiveSnapshot(source))
                        .collect { event ->
                            when (event) {
                                is MediaScanEvent.Media ->
                                    discovered += NetworkUri.build(connection, event.file.path).toString()

                                is MediaScanEvent.FolderUnreadable ->
                                    unreadableFolders += NetworkUri.build(connection, event.path).toString()
                            }
                        }
                }
                scannedConnections++
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                // One unreachable connection must not delete rows from its folder.
                failedSources += connectionSources.map(Uri::toString)
            } finally {
                runCatching { client.disconnect() }
            }
        }

        if (scannedConnections == 0) {
            throw IllegalStateException(
                if (sourcesByConnection.size == 1) {
                    systemService.getString(R.string.snapshot_connection_gone)
                } else {
                    systemService.getString(R.string.snapshot_scan_all_failed)
                },
            )
        }

        // Rows inside folders that could not be listed stay: an unreadable folder says nothing
        // about the files in it, and reconciling against a partial scan would delete them.
        val preserved = playlist.items
            .map { it.uri }
            .filter { uri ->
                unreadableFolders.any { folder -> uri.isUnderFolderUri(folder) } ||
                    failedSources.any { source -> uri.isUnderFolderUri(source) }
            }
        val diff = playlistRepository.refreshNetworkSnapshot(
            input.playlistId,
            discovered + preserved,
            sources,
        )
        if (diff.added > 0) reapplyOrderOnNextEmission = true
        val unreadableCount = unreadableFolders.size + failedSources.size
        if (unreadableCount > 0) {
            showToast(
                systemService.getString(R.string.snapshot_scan_partial).format(unreadableCount),
            )
        }
        showToast(
            if (diff.added == 0 && diff.removed == 0) {
                systemService.getString(R.string.snapshot_refresh_unchanged)
            } else {
                systemService.getString(R.string.snapshot_refresh_result)
                    .format(diff.added, diff.removed)
            },
        )
    }

    /**
     * Re-scans the network folders feeding a hand-built playlist and appends whatever appeared on
     * the server since. Nothing is removed: an emptied folder says nothing about files the user
     * put there on purpose. Playlists built before folders were recorded fall back to the folders
     * their network items live in.
     */
    private suspend fun refreshNetworkFolders(playlist: Playlist) {
        val folders = (
            playlistRepository.getNetworkSources(playlist.id) +
                playlist.items.mapNotNull { item ->
                    NetworkUri.parentFolderSourceOf(Uri.parse(item.uri))
                }
            )
            .distinct()
            .take(MAX_REFRESH_FOLDERS)
        if (folders.isEmpty()) {
            showToast(systemService.getString(R.string.snapshot_refresh_unchanged))
            return
        }
        var added = 0
        var unreadable = 0
        for (source in folders) {
            val sourceUri = Uri.parse(source)
            val connectionId = NetworkUri.connectionIdOf(sourceUri) ?: continue
            val connection = networkConnectionRepository.getConnection(connectionId) ?: continue
            val client = clientFactory.create(connection)
            try {
                client.connect().getOrThrow()
                val discovered = mutableListOf<String>()
                directoryScanner
                    .scanMedia(
                        client = client,
                        rootPath = NetworkUri.filePathOf(sourceUri, connection.protocol),
                        recursive = NetworkUri.isRecursiveSnapshot(sourceUri),
                    )
                    .collect { event ->
                        when (event) {
                            is MediaScanEvent.Media ->
                                discovered += NetworkUri.build(connection, event.file.path).toString()

                            is MediaScanEvent.FolderUnreadable -> unreadable++
                        }
                    }
                if (discovered.isNotEmpty()) {
                    added += playlistRepository.addVideos(playlist.id, discovered)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                // One unreachable share must not hide the results of the folders that did answer.
                unreadable++
            } finally {
                runCatching { client.disconnect() }
            }
        }
        playlistRepository.markNetworkSourcesRefreshed(playlist.id, System.currentTimeMillis())
        if (added > 0) reapplyOrderOnNextEmission = true
        if (unreadable > 0) {
            showToast(systemService.getString(R.string.snapshot_scan_partial).format(unreadable))
        }
        showToast(
            if (added == 0) {
                systemService.getString(R.string.snapshot_refresh_unchanged)
            } else {
                systemService.getString(R.string.refresh_added_result).format(added)
            },
        )
    }

    private suspend fun parseLinkedSource(playlist: Playlist): Result<M3UPlaylist> {
        val source = playlist.source
            ?: return Result.failure(
                IllegalStateException(systemService.getString(R.string.linked_source_missing)),
            )
        return when (playlist.type) {
            PlaylistType.M3U_URL -> m3uParser.parseUrl(source)
            PlaylistType.M3U_FILE -> m3uParser.parseUri(source.toUri())
            PlaylistType.NETWORK -> Result.failure(
                IllegalStateException(systemService.getString(R.string.snapshot_not_parsed)),
            )
            PlaylistType.LOCAL -> Result.failure(
                IllegalStateException(systemService.getString(R.string.local_playlist_no_source)),
            )
        }
    }

    private fun selectGroup(group: String?) {
        stateInternal.update {
            it.copy(selectedGroup = group, selectedUris = emptySet())
        }
    }

    private fun toggleManageMode() {
        stateInternal.update {
            it.copy(isManaging = !it.isManaging, isReordering = false, selectedUris = emptySet())
        }
    }

    private fun toggleReorderMode() {
        stateInternal.update {
            it.copy(isReordering = !it.isReordering, isManaging = false, selectedUris = emptySet())
        }
    }

    private fun toggleSelectedItem(uri: String) {
        stateInternal.update { state ->
            val selected = if (uri in state.selectedUris) state.selectedUris - uri else state.selectedUris + uri
            state.copy(selectedUris = selected)
        }
    }

    private fun deleteSelected() {
        val uris = state.value.selectedUris.toList()
        if (uris.isEmpty()) return
        val ordered = currentPlaylist()?.items?.map { it.uri }.orEmpty()
        updatePlaylist(
            block = { playlistRepository.removeVideos(input.playlistId, uris) },
            onSuccess = {
                stateInternal.update {
                    it.copy(
                        selectedUris = emptySet(),
                        isManaging = false,
                        undo = PlaylistUndo.Removed(ordered, uris),
                    )
                }
            },
        )
    }

    private fun undo() {
        val pending = state.value.undo ?: return
        updatePlaylist(
            clearUndo = false,
            block = {
                when (pending) {
                    is PlaylistUndo.Removed -> {
                        playlistRepository.addVideos(input.playlistId, pending.removedUris)
                        playlistRepository.replaceOrder(input.playlistId, pending.orderedUris)
                    }

                    is PlaylistUndo.Reordered -> {
                        playlistRepository.replaceOrder(input.playlistId, pending.previousOrder)
                    }
                }
            },
            onSuccess = {
                stateInternal.update { it.copy(undo = null) }
            },
        )
    }

    private fun copySelectedTo(targetId: Long) {
        if (targetId == input.playlistId) return
        val uris = state.value.selectedUris.toList()
        if (uris.isEmpty()) return
        updatePlaylist(
            block = { playlistRepository.addVideos(targetId, uris) },
            onSuccess = {
                stateInternal.update { it.copy(selectedUris = emptySet(), isManaging = false) }
            },
        )
    }

    private fun removeVideo(videoUri: String) {
        updatePlaylist(
            block = { playlistRepository.removeVideo(input.playlistId, videoUri) },
            onSuccess = {
                stateInternal.update { it.copy(showRemoveDialogFor = null) }
            },
        )
    }

    private fun replaceOrder(orderedUris: List<String>) {
        val previous = currentPlaylist()?.items?.map { it.uri }.orEmpty()
        updatePlaylist(
            block = {
                playlistRepository.replaceOrder(input.playlistId, orderedUris)
                // Reordering by hand is what "custom" means from now on.
                playlistRepository.setItemSort(input.playlistId, PlaylistItemSortMode.CUSTOM)
            },
            onSuccess = {
                if (previous.isNotEmpty() && previous != orderedUris) {
                    stateInternal.update { it.copy(undo = PlaylistUndo.Reordered(previous)) }
                }
            },
        )
    }

    private fun useCustomOrder() {
        updatePlaylist(
            block = { playlistRepository.setItemSort(input.playlistId, PlaylistItemSortMode.CUSTOM) },
        )
    }

    private fun exportM3U() {
        val playlist = currentPlaylist() ?: return
        val lines = buildList {
            add("#EXTM3U")
            add("#PLAYLIST:${playlist.name}")
            playlist.items.forEach { item ->
                item.duration.takeIf { it > 0 }?.let { add("#EXTINF:$it,${item.title.orEmpty().replace('\n', ' ').replace('\r', ' ')}") }
                item.tvgLogo?.takeIf(String::isNotBlank)?.let { add("#EXTIMG:$it") }
                add(item.uri)
            }
        }
        output.exportPlaylist(playlist.name, lines.joinToString("\n"))
    }

    private fun markVideoPlayed(videoUri: String) {
        viewModelScope.launch {
            try {
                playlistRepository.markVideoPlayed(input.playlistId, videoUri)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                // Playback should still start if saving the resume item fails.
            }
        }
    }

    private fun updatePlaylist(
        block: suspend () -> Unit,
        onSuccess: () -> Unit = {},
        clearUndo: Boolean = true,
    ) {
        if (state.value.updateActionState.isRunning) return
        viewModelScope.launch {
            stateInternal.update {
                it.copy(
                    updateActionState = ActionState.Running,
                    undo = if (clearUndo) null else it.undo,
                )
            }
            try {
                block()
                onSuccess()
                stateInternal.update { it.copy(updateActionState = ActionState.Success) }
            } catch (cancellation: CancellationException) {
                stateInternal.update { it.copy(updateActionState = ActionState.Idle) }
                throw cancellation
            } catch (error: Throwable) {
                Log.e(TAG, "Failed to update playlist ${input.playlistId}", error)
                val message = systemService.getString(R.string.playlist_update_failed)
                stateInternal.update {
                    it.copy(updateActionState = ActionState.Failed(Error(message, error)))
                }
                showToast(message)
            }
        }
    }

    private fun Playlist?.canRefresh(): Boolean =
        this != null && (
            type != PlaylistType.LOCAL ||
                items.any { item -> NetworkUri.isNetworkUri(Uri.parse(item.uri)) }
            )

    private fun currentPlaylist(): Playlist? =
        (state.value.playlistDataState as? DataState.Success)?.value

    /** Whether this uri lives inside the folder [folderUri] (both NetworkUri strings). */
    private fun String.isUnderFolderUri(folderUri: String): Boolean {
        val base = folderUri.substringBefore('?').trimEnd('/')
        val path = substringBefore('?')
        return path == base || path.startsWith("$base/")
    }

    private fun showToast(message: String) {
        systemService.showToast(message, Toast.LENGTH_SHORT)
    }

    private companion object {
        const val TAG = "PlaylistDetail"
    }
}

data class PlaylistDetailUiState(
    val playlistDataState: DataState<Playlist?> = DataState.Loading,
    val updateActionState: ActionState = ActionState.Idle,
    val isRefreshing: Boolean = false,
    val isSearching: Boolean = false,
    val searchQuery: String = "",
    val showRemoveDialogFor: PlaylistItem? = null,
    val isManaging: Boolean = false,
    val isReordering: Boolean = false,
    val selectedUris: Set<String> = emptySet(),
    val selectedGroup: String? = null,
    val undo: PlaylistUndo? = null,
    val copyTargets: List<com.zflgm.player.core.model.PlaylistSummary> = emptyList(),
    /** True when a refresh has something to re-scan: a linked source, or network items. */
    val canRefresh: Boolean = false,
)

sealed interface PlaylistUndo {
    data class Removed(val orderedUris: List<String>, val removedUris: List<String>) : PlaylistUndo
    data class Reordered(val previousOrder: List<String>) : PlaylistUndo
}

sealed interface PlaylistDetailUiAction {
    data object OnNavigateUpClick : PlaylistDetailUiAction
    data object OnSearchClick : PlaylistDetailUiAction
    data class OnSearchQueryChange(val query: String) : PlaylistDetailUiAction
    data object OnCloseSearchClick : PlaylistDetailUiAction
    data class OnPlay(val startUri: Uri) : PlaylistDetailUiAction
    data object Refresh : PlaylistDetailUiAction
    data class SortBy(val sort: PlaylistSort) : PlaylistDetailUiAction
    data object UseCustomOrder : PlaylistDetailUiAction
    data class ShowRemoveDialogFor(val item: PlaylistItem) : PlaylistDetailUiAction
    data object DismissRemoveDialog : PlaylistDetailUiAction
    data class RemoveVideo(val videoUri: String) : PlaylistDetailUiAction
    data class ReplaceOrder(val orderedUris: List<String>) : PlaylistDetailUiAction
    data object OnOpenAddPicker : PlaylistDetailUiAction
    data object OnToggleManageMode : PlaylistDetailUiAction
    data object OnToggleReorderMode : PlaylistDetailUiAction
    data class OnToggleSelectedItem(val uri: String) : PlaylistDetailUiAction
    data object OnDeleteSelected : PlaylistDetailUiAction
    data class OnCopySelectedTo(val playlistId: Long) : PlaylistDetailUiAction
    data object ExportM3U : PlaylistDetailUiAction
    data class OnSelectGroup(val group: String?) : PlaylistDetailUiAction
    data object OnUndo : PlaylistDetailUiAction
}

/** Enough for any realistic playlist; guards against scanning a whole server by accident. */
private const val MAX_REFRESH_FOLDERS = 32
