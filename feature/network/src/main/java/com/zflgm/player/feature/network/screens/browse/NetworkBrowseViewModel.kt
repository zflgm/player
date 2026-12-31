package com.zflgm.player.feature.network.screens.browse

import android.net.Uri
import android.widget.Toast
import androidx.core.net.toUri
import androidx.lifecycle.viewModelScope
import com.zflgm.player.core.common.service.system.SystemService
import com.zflgm.player.core.data.repository.MediaRepository
import com.zflgm.player.core.data.repository.NetworkConnectionRepository
import com.zflgm.player.core.data.repository.PlaylistRepository
import com.zflgm.player.core.data.repository.PreferencesRepository
import com.zflgm.player.core.media.network.NetworkClient
import com.zflgm.player.core.media.network.NetworkDirectoryScanner
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.MediaScanEvent
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import com.zflgm.player.core.media.network.isNetworkImageFile
import com.zflgm.player.core.media.network.isNetworkVideoFile
import com.zflgm.player.core.media.network.sftp.HostKeyMismatch
import com.zflgm.player.core.model.ApplicationPreferences
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import com.zflgm.player.core.model.PlaylistType
import com.zflgm.player.core.model.Video
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.base.MviViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel

data class NetworkBrowseUiState(
    val title: String = "",
    val files: List<NetworkFile> = emptyList(),
    val filter: NetworkBrowseFilter = NetworkBrowseFilter.ALL,
    val connection: NetworkConnection? = null,
    val playbackHistory: Map<String, Video> = emptyMap(),
    val recentlyPlayedPath: String? = null,
    val preferences: ApplicationPreferences = ApplicationPreferences(),
    val isLoading: Boolean = true,
    val error: NetworkBrowseError? = null,
    val snapshot: NetworkSnapshotState? = null,
    val isSelectionMode: Boolean = false,
    val selectedPaths: Set<String> = emptySet(),
    val addToPlaylist: BrowseAddToPlaylistState? = null,
)

/** Which media kinds the folder grid should show. Folders stay visible in every filter. */
enum class NetworkBrowseFilter {
    ALL,
    VIDEOS,
    IMAGES,
}

internal fun filterNetworkFiles(files: List<NetworkFile>, filter: NetworkBrowseFilter): List<NetworkFile> =
    when (filter) {
        NetworkBrowseFilter.ALL -> files
        NetworkBrowseFilter.VIDEOS -> files.filter { it.isDirectory || isNetworkVideoFile(it.name) }
        NetworkBrowseFilter.IMAGES -> files.filter { it.isDirectory || isNetworkImageFile(it.name) }
    }

/** Folders first, then natural name order so `clip 2` comes before `clip 10`. */
internal val networkBrowseFileComparator: Comparator<NetworkFile> = Comparator { a, b ->
    if (a.isDirectory != b.isDirectory) {
        if (a.isDirectory) -1 else 1
    } else {
        compareNatural(a.name, b.name)
    }
}

internal fun compareNatural(left: String, right: String): Int {
    var i = 0
    var j = 0
    while (i < left.length && j < right.length) {
        val l = left[i]
        val r = right[j]
        if (l.isDigit() && r.isDigit()) {
            var leftEnd = i
            while (leftEnd < left.length && left[leftEnd].isDigit()) leftEnd++
            var rightEnd = j
            while (rightEnd < right.length && right[rightEnd].isDigit()) rightEnd++
            val leftNumber = left.substring(i, leftEnd).trimStart('0')
            val rightNumber = right.substring(j, rightEnd).trimStart('0')
            val numberCompare = when {
                leftNumber.length != rightNumber.length -> leftNumber.length.compareTo(rightNumber.length)
                else -> leftNumber.compareTo(rightNumber)
            }
            if (numberCompare != 0) return numberCompare
            i = leftEnd
            j = rightEnd
        } else {
            val charCompare = l.lowercaseChar().compareTo(r.lowercaseChar())
            if (charCompare != 0) return charCompare
            i++
            j++
        }
    }
    return (left.length - i).compareTo(right.length - j)
}

/** Building a snapshot playlist from the folder on screen. */
sealed interface NetworkSnapshotState {
    data class Ask(
        val suggestedName: String,
        val recursive: Boolean = true,
        val failed: Boolean = false,
        val emptyResult: Boolean = false,
        /** The folder holds only sub-folders, so scanning them is the only way to find videos. */
        val subfoldersRequired: Boolean = false,
        val targets: List<NetworkPlaylistTarget> = emptyList(),
        val targetId: Long? = null,
    ) : NetworkSnapshotState

    data class Building(val discovered: Int) : NetworkSnapshotState
}

/** An existing network playlist the scanned videos can be added to. */
data class NetworkPlaylistTarget(val id: Long, val name: String, val itemCount: Int)

/** Picker shown after multi-selecting files in the browser: add to an existing list or create a new one. */
data class BrowseAddToPlaylistState(
    val targets: List<NetworkPlaylistTarget> = emptyList(),
    /** Null means a brand-new playlist is being created. */
    val selectedTargetId: Long? = null,
    val newPlaylistName: String = "",
    val nameError: Boolean = false,
    val isSaving: Boolean = false,
)

data class NetworkBrowseHostKeyMismatch(
    val trustedFingerprint: String,
    val presentedFingerprint: String,
)

data class NetworkBrowseError(
    val message: String?,
    val hostKeyMismatch: NetworkBrowseHostKeyMismatch? = null,
)

/**
 * Browses a single folder on a network connection. Each folder is its own navigation destination
 * (like the media picker), so back navigation returns to the already-loaded parent instantly.
 */
@KoinViewModel
class NetworkBrowseViewModel(
    @InjectedParam private val input: Input,
    @InjectedParam internal var output: Output,
    private val repository: NetworkConnectionRepository,
    private val networkSessions: NetworkSessions,
    private val playlistRepository: PlaylistRepository,
    private val directoryScanner: NetworkDirectoryScanner,
    private val systemService: SystemService,
    mediaRepository: MediaRepository,
    preferencesRepository: PreferencesRepository,
) : MviViewModel<NetworkBrowseUiState, NetworkBrowseAction>() {

    data class Input(val connectionId: Long, val path: String?)
    data class Output(
        val navigateUp: () -> Unit,
        val playVideos: (List<Uri>, Uri) -> Unit,
        val openFolder: (Long, String) -> Unit,
        val openImage: (Long, String, String) -> Unit = { _, _, _ -> },
    )

    private val connectionId = input.connectionId
    private val path = input.path

    private val connection = MutableStateFlow<NetworkConnection?>(null)
    private val networkTargets = MutableStateFlow<List<NetworkPlaylistTarget>>(emptyList())
    private var client: NetworkClient? = null
    private var currentPath: String? = path

    private val stateInternal = MutableStateFlow(NetworkBrowseUiState())
    override val state: StateFlow<NetworkBrowseUiState> = stateInternal.asStateFlow()

    private var snapshotJob: Job? = null

    init {
        viewModelScope.launch {
            combine(connection, mediaRepository.observePlaybackHistory()) { conn, history ->
                val folderPrefix = currentPath?.trimEnd('/').orEmpty()
                if (conn == null) {
                    emptyMap()
                } else {
                    history.mapNotNull { video ->
                        val uri = video.uriString.toUri()
                        if (!NetworkUri.isNetworkUri(uri) || NetworkUri.connectionIdOf(uri) != connectionId) return@mapNotNull null
                        val filePath = NetworkUri.filePathOf(uri, conn.protocol)
                        if (uri != NetworkUri.build(conn, filePath)) return@mapNotNull null
                        if (folderPrefix.isNotEmpty() && !filePath.startsWith("$folderPrefix/")) return@mapNotNull null
                        filePath to video
                    }.toMap()
                }
            }.collect { playbackHistory ->
                stateInternal.update {
                    it.copy(
                        playbackHistory = playbackHistory,
                        recentlyPlayedPath = playbackHistory.maxByOrNull { it.value.lastPlayedAt?.time ?: Long.MIN_VALUE }?.key,
                    )
                }
            }
        }
        viewModelScope.launch {
            preferencesRepository.applicationPreferences.collect { preferences ->
                stateInternal.update { it.copy(preferences = preferences) }
            }
        }
        viewModelScope.launch {
            playlistRepository.observePlaylists()
                .map { playlists ->
                    // Hybrid lists: any locally curated list (or network snapshot) can receive a
                    // folder's videos. M3U lists stay out — they are rewritten from their source.
                    playlists.filter {
                        it.type == PlaylistType.LOCAL || it.type == PlaylistType.NETWORK
                    }
                        .map { NetworkPlaylistTarget(id = it.id, name = it.name, itemCount = it.itemCount) }
                }
                .collect { targets ->
                    networkTargets.value = targets
                    stateInternal.update {
                        val ask = it.snapshot as? NetworkSnapshotState.Ask
                        it.copy(
                            snapshot = ask?.copy(targets = targets),
                            addToPlaylist = it.addToPlaylist?.let { add ->
                                val targetStillExists = add.selectedTargetId == null ||
                                    targets.any { target -> target.id == add.selectedTargetId }
                                add.copy(
                                    targets = targets,
                                    selectedTargetId = add.selectedTargetId.takeIf { targetStillExists },
                                )
                            },
                        )
                    }
                }
        }
        connectAndLoad()
    }

    /** Loads the connection, (re)establishes the client, then lists the current folder. */
    private fun connectAndLoad() {
        stateInternal.update { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            val conn = connection.value ?: repository.getConnection(connectionId)
            if (conn == null) {
                stateInternal.update {
                    it.copy(
                        isLoading = false,
                        error = NetworkBrowseError(systemService.getString(R.string.connection_not_found)),
                    )
                }
                return@launch
            }
            // The pool connects eagerly and throws on failure; map it like the direct connect
            // below so host-key and availability errors keep their friendly forms.
            val activeClient = try {
                client ?: networkSessions.browseClient(conn).also { client = it }
            } catch (error: Throwable) {
                stateInternal.update {
                    it.copy(isLoading = false, error = error.toNetworkBrowseError())
                }
                return@launch
            }
            if (currentPath == null) currentPath = activeClient.rootPath
            connection.value = conn
            if (!activeClient.isConnected()) {
                val connected = activeClient.connect()
                if (connected.isFailure) {
                    stateInternal.update {
                        it.copy(
                            title = title(conn),
                            isLoading = false,
                            error = connected.exceptionOrNull()?.toNetworkBrowseError(),
                        )
                    }
                    return@launch
                }
            }
            loadCurrent()
        }
    }

    private fun loadCurrent() {
        if (client == null) return
        val conn = connection.value ?: return
        val path = currentPath ?: return
        stateInternal.update { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            networkSessions.withClient(conn) { it.listFiles(path) }.fold(
                onSuccess = { files ->
                    val visible = files
                        .filter {
                            it.isDirectory || isNetworkVideoFile(it.name) || isNetworkImageFile(it.name)
                        }
                        .sortedWith(networkBrowseFileComparator)
                    val availablePaths = visible.mapTo(mutableSetOf()) { file -> file.path }
                    stateInternal.update {
                        it.copy(
                            title = title(conn),
                            files = visible,
                            connection = conn,
                            isLoading = false,
                            selectedPaths = it.selectedPaths.filterTo(mutableSetOf()) { path -> path in availablePaths },
                        )
                    }
                },
                onFailure = { e ->
                    stateInternal.update { it.copy(isLoading = false, error = e.toNetworkBrowseError()) }
                },
            )
        }
    }

    /** Root folder shows the connection name; nested folders show the last path segment. */
    private fun title(conn: NetworkConnection): String =
        path?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotEmpty() } ?: conn.name

    override fun onAction(action: NetworkBrowseAction) {
        when (action) {
            is NetworkBrowseAction.NavigateUp -> output.navigateUp()
            is NetworkBrowseAction.OpenFolder -> output.openFolder(connectionId, action.file.path)

            is NetworkBrowseAction.Retry -> retry()
            is NetworkBrowseAction.PlayVideo -> playVideo(action.file)
            is NetworkBrowseAction.PlayAll ->
                stateInternal.value.files.firstOrNull { !it.isDirectory && isNetworkVideoFile(it.name) }
                    ?.let(::playVideo)
            is NetworkBrowseAction.SetFilter -> stateInternal.update { it.copy(filter = action.filter) }
            is NetworkBrowseAction.OpenImage -> openImage(action.file)

            is NetworkBrowseAction.ToggleSelectionMode -> toggleSelectionMode()
            is NetworkBrowseAction.ToggleFileSelection -> toggleFileSelection(action.file)
            is NetworkBrowseAction.SelectAllFiles -> selectAllFiles()
            is NetworkBrowseAction.ClearSelection -> stateInternal.update { it.copy(selectedPaths = emptySet()) }
            is NetworkBrowseAction.ExitSelectionMode -> exitSelectionMode()
            is NetworkBrowseAction.ShowAddToPlaylist -> showAddToPlaylist()
            is NetworkBrowseAction.DismissAddToPlaylist -> dismissAddToPlaylist()
            is NetworkBrowseAction.SelectAddTarget -> selectAddTarget(action.playlistId)
            is NetworkBrowseAction.UpdateNewPlaylistName -> updateNewPlaylistName(action.name)
            is NetworkBrowseAction.ConfirmAddToPlaylist -> confirmAddToPlaylist()
            is NetworkBrowseAction.ShowSnapshotDialog -> showSnapshotDialog()
            is NetworkBrowseAction.DismissSnapshotDialog -> dismissSnapshotDialog()
            is NetworkBrowseAction.ToggleSubfolders -> toggleSubfolders()
            is NetworkBrowseAction.SelectSnapshotTarget -> selectSnapshotTarget(action.playlistId)
            is NetworkBrowseAction.CreateSnapshot -> createSnapshot(action.name, action.recursive)
        }
    }

    private fun showSnapshotDialog() {
        if (stateInternal.value.snapshot != null) return
        val conn = connection.value ?: return
        val foldersOnly = stateInternal.value.files.isNotEmpty() &&
            stateInternal.value.files.none { file ->
                !file.isDirectory && (isNetworkVideoFile(file.name) || isNetworkImageFile(file.name))
            }
        stateInternal.update {
            it.copy(
                snapshot = NetworkSnapshotState.Ask(
                    suggestedName = title(conn),
                    subfoldersRequired = foldersOnly,
                    targets = networkTargets.value,
                ),
            )
        }
    }

    private fun dismissSnapshotDialog() {
        snapshotJob?.cancel()
        snapshotJob = null
        stateInternal.update { it.copy(snapshot = null) }
    }

    private fun updateAsk(update: (NetworkSnapshotState.Ask) -> NetworkSnapshotState.Ask) {
        stateInternal.update {
            val ask = it.snapshot as? NetworkSnapshotState.Ask ?: return@update it
            it.copy(snapshot = update(ask))
        }
    }

    private fun toggleSubfolders() {
        updateAsk { if (it.subfoldersRequired) it else it.copy(recursive = !it.recursive) }
    }

    private fun selectSnapshotTarget(playlistId: Long?) {
        updateAsk { it.copy(targetId = playlistId) }
    }

    /**
     * Creates the playlist row first, then streams discovered files into it in batches: a ten
     * thousand file folder must show progress instead of freezing, and leaving mid-scan discards
     * the half-built list. Adding to an existing playlist never deletes anything.
     */
    private fun createSnapshot(name: String, recursive: Boolean) {
        if (snapshotJob?.isActive == true) return
        val conn = connection.value ?: return
        val client = client ?: return
        val folderPath = currentPath ?: return
        val ask = stateInternal.value.snapshot as? NetworkSnapshotState.Ask
        val targetId = ask?.targetId
        val createdNew = targetId == null
        stateInternal.update { it.copy(snapshot = NetworkSnapshotState.Building(discovered = 0)) }
        snapshotJob = viewModelScope.launch {
            val source = NetworkUri.snapshotSource(conn, folderPath, recursive)
            val playlistId = targetId ?: playlistRepository.createNetworkSnapshot(name, source)
            if (targetId != null) playlistRepository.addNetworkSource(playlistId, source)
            // Snapshots append through their scan entry point; curated lists take plain items.
            val targetIsSnapshot = targetId != null &&
                playlistRepository.getPlaylist(playlistId)?.type == PlaylistType.NETWORK
            var discovered = 0
            var added = 0
            var failure: Throwable? = null
            val unreadableFolders = mutableListOf<String>()
            val batch = mutableListOf<String>()
            suspend fun flushBatch() {
                if (batch.isEmpty()) return
                val uris = batch.toList()
                batch.clear()
                added += if (targetIsSnapshot || targetId == null) {
                    playlistRepository.appendNetworkSnapshotItems(
                        playlistId = playlistId,
                        videoUris = uris,
                    )
                } else {
                    playlistRepository.addVideos(playlistId, uris)
                }
            }
            try {
                directoryScanner.scanMedia(client, folderPath, recursive)
                    .collect { event ->
                        when (event) {
                            is MediaScanEvent.Media -> {
                                batch += NetworkUri.build(conn, event.file.path).toString()
                                discovered++
                                if (batch.size >= SNAPSHOT_BATCH_SIZE) {
                                    flushBatch()
                                    stateInternal.update { it.copy(snapshot = NetworkSnapshotState.Building(discovered)) }
                                }
                            }

                            is MediaScanEvent.FolderUnreadable -> unreadableFolders += event.path
                        }
                    }
                flushBatch()
            } catch (cancellation: CancellationException) {
                if (createdNew) withContext(NonCancellable) { playlistRepository.delete(playlistId) }
                throw cancellation
            } catch (error: Throwable) {
                failure = error
                if (createdNew) withContext(NonCancellable) { playlistRepository.delete(playlistId) }
            }
            // A folder with nothing in it is not worth an empty playlist, nor a silent no-op.
            // Unreadable folders are not "empty" — say so instead of claiming the scan was clean.
            val emptyResult = failure == null && discovered == 0 && unreadableFolders.isEmpty()
            if (emptyResult && createdNew) playlistRepository.delete(playlistId)
            val reopened = ask ?: NetworkSnapshotState.Ask(suggestedName = folderPath)
            stateInternal.update {
                it.copy(
                    snapshot = if (failure == null && discovered > 0) {
                        null
                    } else {
                        reopened.copy(
                            recursive = recursive,
                            failed = failure != null || unreadableFolders.isNotEmpty(),
                            emptyResult = emptyResult,
                            targets = networkTargets.value,
                        )
                    },
                )
            }
            val messageRes = when {
                failure != null -> return@launch
                emptyResult -> R.string.snapshot_scan_empty
                createdNew -> R.string.snapshot_created
                added == 0 -> R.string.snapshot_refresh_unchanged
                else -> R.string.snapshot_items_added
            }
            systemService.showToast(
                systemService.getString(messageRes).format(if (createdNew) discovered else added),
                Toast.LENGTH_SHORT,
            )
            if (unreadableFolders.isNotEmpty()) {
                systemService.showToast(
                    systemService.getString(R.string.snapshot_scan_partial).format(unreadableFolders.size),
                    Toast.LENGTH_LONG,
                )
            }
        }
    }

    private fun toggleSelectionMode() {
        stateInternal.update {
            if (it.isSelectionMode) {
                it.copy(isSelectionMode = false, selectedPaths = emptySet())
            } else {
                it.copy(isSelectionMode = true)
            }
        }
    }

    private fun exitSelectionMode() {
        stateInternal.update { it.copy(isSelectionMode = false, selectedPaths = emptySet()) }
    }

    private fun toggleFileSelection(file: NetworkFile) {
        val state = stateInternal.value
        if (!state.isSelectionMode || file.isDirectory || state.files.none { it.path == file.path }) return
        stateInternal.update {
            val updated = if (file.path in it.selectedPaths) {
                it.selectedPaths - file.path
            } else {
                it.selectedPaths + file.path
            }
            it.copy(selectedPaths = updated)
        }
    }

    private fun selectAllFiles() {
        val state = stateInternal.value
        if (!state.isSelectionMode) return
        val visiblePaths = filterNetworkFiles(state.files, state.filter)
            .filterNot { it.isDirectory }
            .mapTo(mutableSetOf()) { it.path }
        stateInternal.update {
            if (visiblePaths.isNotEmpty() && it.selectedPaths.containsAll(visiblePaths)) {
                it.copy(selectedPaths = it.selectedPaths - visiblePaths)
            } else {
                it.copy(selectedPaths = it.selectedPaths + visiblePaths)
            }
        }
    }

    private fun showAddToPlaylist() {
        if (stateInternal.value.selectedPaths.isEmpty()) return
        stateInternal.update {
            it.copy(addToPlaylist = BrowseAddToPlaylistState(targets = networkTargets.value))
        }
    }

    private fun dismissAddToPlaylist() {
        if (stateInternal.value.addToPlaylist?.isSaving == true) return
        stateInternal.update { it.copy(addToPlaylist = null) }
    }

    private fun selectAddTarget(playlistId: Long?) {
        stateInternal.update {
            val add = it.addToPlaylist ?: return@update it
            if (add.isSaving) return@update it
            it.copy(addToPlaylist = add.copy(selectedTargetId = playlistId, nameError = false))
        }
    }

    private fun updateNewPlaylistName(name: String) {
        stateInternal.update {
            val add = it.addToPlaylist ?: return@update it
            if (add.isSaving) return@update it
            it.copy(addToPlaylist = add.copy(newPlaylistName = name, nameError = false))
        }
    }

    private fun confirmAddToPlaylist() {
        val state = stateInternal.value
        val add = state.addToPlaylist ?: return
        if (add.isSaving) return
        val conn = connection.value ?: return
        val selectedFiles = state.files.filter { !it.isDirectory && it.path in state.selectedPaths }
        if (selectedFiles.isEmpty()) return
        val uris = selectedFiles.map { file -> NetworkUri.build(conn, file.path).toString() }
        val name = add.newPlaylistName.trim()
        if (add.selectedTargetId == null && name.isEmpty()) {
            stateInternal.update {
                it.copy(addToPlaylist = it.addToPlaylist?.copy(nameError = true))
            }
            return
        }
        val targetId = add.selectedTargetId
        stateInternal.update {
            it.copy(addToPlaylist = it.addToPlaylist?.copy(isSaving = true, nameError = false))
        }
        viewModelScope.launch {
            val result = runCatching {
                if (targetId == null) {
                    playlistRepository.create(name, uris) to uris.size
                } else {
                    targetId to playlistRepository.addVideos(targetId, uris)
                }
            }
            result.fold(
                onSuccess = { (_, added) ->
                    stateInternal.update {
                        it.copy(addToPlaylist = null, isSelectionMode = false, selectedPaths = emptySet())
                    }
                    val message = when {
                        targetId == null -> systemService.getString(R.string.snapshot_created).format(added)
                        added == 0 -> systemService.getString(R.string.already_in_playlist)
                        else -> systemService.getString(R.string.snapshot_items_added).format(added)
                    }
                    systemService.showToast(message, Toast.LENGTH_SHORT)
                },
                onFailure = {
                    stateInternal.update {
                        it.copy(addToPlaylist = it.addToPlaylist?.copy(isSaving = false))
                    }
                    systemService.showToast(
                        systemService.getString(R.string.browse_add_failed),
                        Toast.LENGTH_SHORT,
                    )
                },
            )
        }
    }

    private fun retry() {
        if (currentPath == null || client?.isConnected() != true) connectAndLoad() else loadCurrent()
    }

    private fun playVideo(file: NetworkFile) {
        val conn = connection.value ?: return
        val videos = stateInternal.value.files.filter { !it.isDirectory && isNetworkVideoFile(it.name) }
        if (file !in videos) return
        output.playVideos(videos.map { NetworkUri.build(conn, it.path) }, NetworkUri.build(conn, file.path))
    }

    private fun openImage(file: NetworkFile) {
        val folderPath = currentPath ?: return
        if (file.isDirectory || !isNetworkImageFile(file.name)) return
        if (file !in stateInternal.value.files) return
        output.openImage(connectionId, folderPath, file.path)
    }

    override fun onCleared() {
        // The pooled client stays connected for the other screens (and playback) sharing it;
        // the pool evicts it under LRU pressure or when the player service shuts down.
    }
}

sealed interface NetworkBrowseAction {
    data object NavigateUp : NetworkBrowseAction
    data class OpenFolder(val file: NetworkFile) : NetworkBrowseAction

    data object Retry : NetworkBrowseAction
    data class PlayVideo(val file: NetworkFile) : NetworkBrowseAction
    data object PlayAll : NetworkBrowseAction
    data class SetFilter(val filter: NetworkBrowseFilter) : NetworkBrowseAction
    data class OpenImage(val file: NetworkFile) : NetworkBrowseAction

    data object ToggleSelectionMode : NetworkBrowseAction
    data class ToggleFileSelection(val file: NetworkFile) : NetworkBrowseAction
    data object SelectAllFiles : NetworkBrowseAction
    data object ClearSelection : NetworkBrowseAction
    data object ExitSelectionMode : NetworkBrowseAction
    data object ShowAddToPlaylist : NetworkBrowseAction
    data object DismissAddToPlaylist : NetworkBrowseAction

    /** Null playlistId means create a new playlist from the selected files. */
    data class SelectAddTarget(val playlistId: Long?) : NetworkBrowseAction
    data class UpdateNewPlaylistName(val name: String) : NetworkBrowseAction
    data object ConfirmAddToPlaylist : NetworkBrowseAction

    data object ShowSnapshotDialog : NetworkBrowseAction
    data object DismissSnapshotDialog : NetworkBrowseAction
    data object ToggleSubfolders : NetworkBrowseAction

    /** Null playlistId means the videos go into a playlist that is still to be created. */
    data class SelectSnapshotTarget(val playlistId: Long?) : NetworkBrowseAction
    data class CreateSnapshot(val name: String, val recursive: Boolean) : NetworkBrowseAction
}

/** Rows written per database transaction while a snapshot is being scanned. */
private const val SNAPSHOT_BATCH_SIZE = 500

private fun Throwable.toNetworkBrowseError(): NetworkBrowseError {
    val mismatch = generateSequence(this) { it.cause }
        .filterIsInstance<HostKeyMismatch>()
        .firstOrNull()
    return NetworkBrowseError(
        message = message,
        hostKeyMismatch = mismatch?.let {
            NetworkBrowseHostKeyMismatch(
                trustedFingerprint = it.expectedFingerprint,
                presentedFingerprint = it.presentedFingerprint,
            )
        },
    )
}
