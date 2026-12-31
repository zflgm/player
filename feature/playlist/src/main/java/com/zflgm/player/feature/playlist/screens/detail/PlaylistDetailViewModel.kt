package com.zflgm.player.feature.playlist.screens.detail

import android.net.Uri
import android.widget.Toast
import androidx.core.net.toUri
import androidx.lifecycle.viewModelScope
import com.zflgm.player.core.common.service.system.SystemService
import com.zflgm.player.core.data.playlist.M3UParser
import com.zflgm.player.core.data.repository.MediaRepository
import com.zflgm.player.core.data.repository.NetworkConnectionRepository
import com.zflgm.player.core.data.repository.PlaylistRepository
import com.zflgm.player.core.domain.ObservePlaylistUseCase
import com.zflgm.player.core.media.network.NetworkClient
import com.zflgm.player.core.media.network.NetworkClientFactory
import com.zflgm.player.core.media.network.NetworkDirectoryScanner
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.MediaScanEvent
import com.zflgm.player.core.media.network.isNetworkImageFile
import com.zflgm.player.core.media.network.isNetworkVideoFile
import com.zflgm.player.core.model.M3UPlaylist
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import com.zflgm.player.core.model.Playlist
import com.zflgm.player.core.model.PlaylistItem
import com.zflgm.player.core.model.PlaylistItemSortMode
import com.zflgm.player.core.model.PlaylistMediaKind
import com.zflgm.player.core.model.PlaylistType
import com.zflgm.player.core.model.playlistMediaKind
import com.zflgm.player.core.model.Video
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
    private val mediaRepository: MediaRepository,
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
    private var addClient: NetworkClient? = null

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
                        existingUris = playlist?.items?.mapTo(mutableSetOf()) { it.uri }.orEmpty(),
                    )
                }
                if (reapplyOrderOnNextEmission && playlist != null) {
                    reapplyOrderOnNextEmission = false
                    reapplyAutomaticOrder(playlist)
                }
            }
        }
        // Add-sheet sources: the local library grouped into folders, and saved connections.
        viewModelScope.launch {
            mediaRepository.observeVideos().collect { videos ->
                stateInternal.update {
                    it.copy(
                        addFolders = videos.groupBy { video -> video.parentPath }
                            .map { (parentPath, folderVideos) ->
                                AddFolderEntry(
                                    name = parentPath.trimEnd('/').substringAfterLast('/').ifBlank { parentPath },
                                    path = parentPath,
                                    videoUris = folderVideos.map { video -> video.uriString },
                                )
                            }
                            .sortedBy { folder -> folder.name.lowercase() },
                        addLocalVideos = videos.sortedBy { video -> video.displayName.lowercase() },
                    )
                }
            }
        }
        viewModelScope.launch {
            networkConnectionRepository.getConnections().collect { connections ->
                stateInternal.update { it.copy(addConnections = connections) }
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
            is PlaylistDetailUiAction.OnShowAddSheet -> {
                // The detail screen no longer renders the old bottom sheet; adding media now goes
                // through the shared media-first picker. The legacy sheet state is kept in sync so
                // existing view-model tests keep covering the old helpers until they are removed.
                stateInternal.update {
                    it.copy(showAddSheet = true, addTab = AddSheetTab.LOCAL, addSelection = emptySet())
                }
                output.openAddPicker(
                    input.playlistId,
                    currentPlaylist()?.name.orEmpty(),
                )
            }
            is PlaylistDetailUiAction.OnDismissAddSheet -> {
                closeAddClient()
                stateInternal.update {
                    it.copy(showAddSheet = false, addSelection = emptySet(), addBrowse = null)
                }
            }
            is PlaylistDetailUiAction.OnAddTabChange -> stateInternal.update {
                it.copy(addTab = action.tab)
            }
            is PlaylistDetailUiAction.OnToggleAddFolder -> toggleAddFolder(action.folder)
            is PlaylistDetailUiAction.OnToggleAddVideo -> toggleAddVideo(action.uri)
            is PlaylistDetailUiAction.OnConfirmAddLocal -> confirmAddLocal()
            is PlaylistDetailUiAction.OnOpenAddConnection -> openAddConnection(action.connection)
            is PlaylistDetailUiAction.OnAddBrowseUp -> addBrowseUp()
            is PlaylistDetailUiAction.OnAddBrowseInto -> addBrowseInto(action.folder)
            is PlaylistDetailUiAction.OnAddCurrentFolder -> addNetworkFolder()
            is PlaylistDetailUiAction.OnToggleAddRecursive -> toggleAddRecursive()
            is PlaylistDetailUiAction.OnToggleAddNetworkFile -> toggleAddNetworkFile(action.file)
            is PlaylistDetailUiAction.OnConfirmAddNetworkFiles -> confirmAddNetworkFiles()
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

    // ----- add sheet: local library -----

    private fun toggleAddFolder(folder: AddFolderEntry) {
        stateInternal.update { state ->
            val selectable = folder.videoUris.filterNot { it in state.existingUris }
            val allSelected = selectable.isNotEmpty() && selectable.all { it in state.addSelection }
            val selection = if (allSelected) {
                state.addSelection - selectable.toSet()
            } else {
                state.addSelection + selectable
            }
            state.copy(addSelection = selection)
        }
    }

    private fun toggleAddVideo(uri: String) {
        stateInternal.update { state ->
            if (uri in state.existingUris) return@update state
            state.copy(
                addSelection = if (uri in state.addSelection) state.addSelection - uri else state.addSelection + uri,
            )
        }
    }

    private fun confirmAddLocal() {
        val uris = state.value.addSelection.filterNot { it in state.value.existingUris }
        if (uris.isEmpty()) {
            showToast(systemService.getString(R.string.already_in_playlist))
            return
        }
        var added = 0
        updatePlaylist(
            block = {
                added = playlistRepository.addVideos(input.playlistId, uris)
                reapplyOrderOnNextEmission = true
            },
            onSuccess = {
                closeAddClient()
                stateInternal.update {
                    it.copy(showAddSheet = false, addSelection = emptySet(), addBrowse = null)
                }
                showAddedItemsToast(added, uris.size)
            },
        )
    }

    /** Report rows actually inserted, not rows requested — duplicates are ignored by the DAO. */
    private fun showAddedItemsToast(added: Int, requested: Int) {
        val message = when {
            added == 0 -> systemService.getString(R.string.already_in_playlist)
            added < requested -> systemService.getString(R.string.add_items_with_duplicates)
                .format(added, requested - added)
            else -> systemService.getString(R.string.add_items_succeeded).format(added)
        }
        showToast(message)
    }

    // ----- add sheet: network folders -----

    private fun openAddConnection(connection: NetworkConnection) {
        closeAddClient()
        stateInternal.update {
            it.copy(
                addBrowse = AddBrowseState(
                    connectionId = connection.id,
                    connectionName = connection.name,
                    pathStack = listOf(""),
                    folders = emptyList(),
                    files = emptyList(),
                    isLoading = true,
                ),
            )
        }
        viewModelScope.launch {
            try {
                addClient = networkSessions.browseClient(connection)
                addBrowseLoad(requireNotNull(addClient))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                stateInternal.update {
                    it.copy(addBrowse = it.addBrowse?.copy(isLoading = false, error = error.message))
                }
            }
        }
    }

    private fun addBrowseInto(folder: NetworkFile) {
        val browse = state.value.addBrowse ?: return
        val client = addClient ?: return
        stateInternal.update {
            it.copy(
                addBrowse = browse.copy(
                    pathStack = browse.pathStack + folder.path,
                    folders = emptyList(),
                    files = emptyList(),
                    selectedFiles = emptySet(),
                    isLoading = true,
                    error = null,
                ),
            )
        }
        viewModelScope.launch { addBrowseLoad(client) }
    }

    private fun addBrowseUp() {
        val browse = state.value.addBrowse ?: return
        if (browse.pathStack.size <= 1) {
            // At the connection root, one level up is the connection list itself.
            closeAddClient()
            stateInternal.update { it.copy(addBrowse = null) }
            return
        }
        val client = addClient ?: return
        stateInternal.update {
            it.copy(
                addBrowse = browse.copy(
                    pathStack = browse.pathStack.dropLast(1),
                    folders = emptyList(),
                    isLoading = true,
                    error = null,
                ),
            )
        }
        viewModelScope.launch { addBrowseLoad(client) }
    }

    private suspend fun addBrowseLoad(client: NetworkClient) {
        val path = state.value.addBrowse?.pathStack?.lastOrNull() ?: return
        client.listFiles(path).fold(
            onSuccess = { files ->
                stateInternal.update {
                    it.copy(
                        addBrowse = it.addBrowse?.copy(
                            folders = files.filter { file -> file.isDirectory }
                                .sortedBy { file -> file.name.lowercase() },
                            files = files.filter { file ->
                                !file.isDirectory &&
                                    (isNetworkVideoFile(file.name) || isNetworkImageFile(file.name))
                            }
                                .sortedBy { file -> file.name.lowercase() },
                            isLoading = false,
                        ),
                    )
                }
            },
            onFailure = { error ->
                stateInternal.update {
                    it.copy(addBrowse = it.addBrowse?.copy(isLoading = false, error = error.message))
                }
            },
        )
    }

    private fun addNetworkFolder() {
        val browse = state.value.addBrowse ?: return
        val client = addClient ?: return
        val connection = state.value.addConnections.firstOrNull { it.id == browse.connectionId } ?: return
        val folderPath = browse.pathStack.lastOrNull() ?: return
        if (state.value.updateActionState.isRunning || state.value.isAddingItems) return
        viewModelScope.launch {
            stateInternal.update { it.copy(isAddingItems = true) }
            try {
                val uris = mutableListOf<String>()
                var unreadable = 0
                directoryScanner
                    .scanMedia(client, folderPath, recursive = state.value.addBrowse?.recursive ?: true)
                    .collect { event ->
                        when (event) {
                            is MediaScanEvent.Media ->
                                uris += NetworkUri.build(connection, event.file.path).toString()

                            is MediaScanEvent.FolderUnreadable -> unreadable++
                        }
                    }
                if (uris.isEmpty()) {
                    showToast(systemService.getString(R.string.snapshot_scan_empty))
                } else {
                    val newUris = uris.filterNot { it in state.value.existingUris }
                    val added = if (newUris.isEmpty()) {
                        0
                    } else {
                        playlistRepository.addVideos(input.playlistId, newUris)
                    }
                    // Remember the folder, otherwise this list has nothing to re-scan later.
                    playlistRepository.addNetworkSource(
                        playlistId = input.playlistId,
                        source = NetworkUri.snapshotSource(
                            connection,
                            folderPath,
                            recursive = state.value.addBrowse?.recursive ?: true,
                        ),
                    )
                    reapplyOrderOnNextEmission = true
                    closeAddClient()
                    stateInternal.update {
                        it.copy(showAddSheet = false, addSelection = emptySet(), addBrowse = null)
                    }
                    showAddedItemsToast(added, newUris.size)
                }
                if (unreadable > 0) {
                    showToast(systemService.getString(R.string.snapshot_scan_partial).format(unreadable))
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                showToast(systemService.getString(R.string.playlist_update_failed))
            } finally {
                stateInternal.update { it.copy(isAddingItems = false) }
            }
        }
    }

    private fun closeAddClient() {
        addClient = null
        // The pooled client stays connected; the pool owns its lifetime.
    }

    private fun toggleAddRecursive() {
        stateInternal.update {
            it.copy(addBrowse = it.addBrowse?.copy(recursive = !it.addBrowse.recursive))
        }
    }

    private fun toggleAddNetworkFile(file: NetworkFile) {
        stateInternal.update { state ->
            val browse = state.addBrowse ?: return@update state
            val selected = if (file.path in browse.selectedFiles) {
                browse.selectedFiles - file.path
            } else {
                browse.selectedFiles + file.path
            }
            state.copy(addBrowse = browse.copy(selectedFiles = selected))
        }
    }

    /** Adds the checked files of the current folder only, without a recursive scan. */
    private fun confirmAddNetworkFiles() {
        val browse = state.value.addBrowse ?: return
        val connection = state.value.addConnections.firstOrNull { it.id == browse.connectionId } ?: return
        if (browse.selectedFiles.isEmpty() || state.value.isAddingItems) return
        val uris = browse.files
            .filter { it.path in browse.selectedFiles }
            .map { NetworkUri.build(connection, it.path).toString() }
            .filterNot { it in state.value.existingUris }
        if (uris.isEmpty()) {
            showToast(systemService.getString(R.string.already_in_playlist))
            return
        }
        viewModelScope.launch {
            stateInternal.update { it.copy(isAddingItems = true) }
            try {
                val added = playlistRepository.addVideos(input.playlistId, uris)
                reapplyOrderOnNextEmission = true
                showAddedItemsToast(added, uris.size)
                closeAddClient()
                stateInternal.update {
                    it.copy(showAddSheet = false, addSelection = emptySet(), addBrowse = null)
                }
            } catch (error: Throwable) {
                showToast(systemService.getString(R.string.playlist_update_failed))
            } finally {
                stateInternal.update { it.copy(isAddingItems = false) }
            }
        }
    }

    /** Whether this uri lives inside the folder [folderUri] (both NetworkUri strings). */
    private fun String.isUnderFolderUri(folderUri: String): Boolean {
        val base = folderUri.substringBefore('?').trimEnd('/')
        val path = substringBefore('?')
        return path == base || path.startsWith("$base/")
    }

    private fun showToast(message: String) {
        systemService.showToast(message, Toast.LENGTH_SHORT)
    }
}

data class PlaylistDetailUiState(
    val playlistDataState: DataState<Playlist?> = DataState.Loading,
    val updateActionState: ActionState = ActionState.Idle,
    val isRefreshing: Boolean = false,
    val isSearching: Boolean = false,
    val searchQuery: String = "",
    val showRemoveDialogFor: PlaylistItem? = null,
    val showAddSheet: Boolean = false,
    val addTab: AddSheetTab = AddSheetTab.LOCAL,
    val addFolders: List<AddFolderEntry> = emptyList(),
    val addLocalVideos: List<Video> = emptyList(),
    val addSelection: Set<String> = emptySet(),
    val addConnections: List<NetworkConnection> = emptyList(),
    val addBrowse: AddBrowseState? = null,
    val isAddingItems: Boolean = false,
    val isManaging: Boolean = false,
    val isReordering: Boolean = false,
    val selectedUris: Set<String> = emptySet(),
    val selectedGroup: String? = null,
    val existingUris: Set<String> = emptySet(),
    val undo: PlaylistUndo? = null,
    val copyTargets: List<com.zflgm.player.core.model.PlaylistSummary> = emptyList(),
    /** True when a refresh has something to re-scan: a linked source, or network items. */
    val canRefresh: Boolean = false,
)

enum class AddSheetTab { LOCAL, NETWORK }

sealed interface PlaylistUndo {
    data class Removed(val orderedUris: List<String>, val removedUris: List<String>) : PlaylistUndo
    data class Reordered(val previousOrder: List<String>) : PlaylistUndo
}

data class AddFolderEntry(
    val name: String,
    val path: String,
    val videoUris: List<String>,
)

data class AddBrowseState(
    val connectionId: Long,
    val connectionName: String,
    /** Stack of client paths, innermost last; the top level is the connection's root. */
    val pathStack: List<String>,
    val folders: List<NetworkFile> = emptyList(),
    val files: List<NetworkFile> = emptyList(),
    val selectedFiles: Set<String> = emptySet(),
    val recursive: Boolean = true,
    val isLoading: Boolean = false,
    val error: String? = null,
)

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
    data object OnShowAddSheet : PlaylistDetailUiAction
    data object OnDismissAddSheet : PlaylistDetailUiAction
    data class OnAddTabChange(val tab: AddSheetTab) : PlaylistDetailUiAction
    data class OnToggleAddFolder(val folder: AddFolderEntry) : PlaylistDetailUiAction
    data class OnToggleAddVideo(val uri: String) : PlaylistDetailUiAction
    data object OnConfirmAddLocal : PlaylistDetailUiAction
    data class OnOpenAddConnection(val connection: NetworkConnection) : PlaylistDetailUiAction
    data object OnAddBrowseUp : PlaylistDetailUiAction
    data class OnAddBrowseInto(val folder: NetworkFile) : PlaylistDetailUiAction
    data object OnAddCurrentFolder : PlaylistDetailUiAction
    data object OnToggleAddRecursive : PlaylistDetailUiAction
    data class OnToggleAddNetworkFile(val file: NetworkFile) : PlaylistDetailUiAction
    data object OnConfirmAddNetworkFiles : PlaylistDetailUiAction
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
