package com.zflgm.player.feature.network.screens.browse

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.lifecycle.viewModelScope
import coil3.ImageLoader
import com.zflgm.player.core.common.service.system.SystemService
import com.zflgm.player.core.data.repository.MediaRepository
import com.zflgm.player.core.data.repository.NetworkConnectionRepository
import com.zflgm.player.core.data.repository.PlaylistRepository
import com.zflgm.player.core.data.repository.PreferencesRepository
import com.zflgm.player.core.media.network.NetworkClient
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.NetworkVideoPoster
import com.zflgm.player.core.media.network.datasource.NetworkSessions
import com.zflgm.player.core.media.network.image.NetworkImageRepository
import com.zflgm.player.core.media.network.isNetworkImageFile
import com.zflgm.player.core.media.network.isNetworkVideoFile
import com.zflgm.player.core.media.network.sftp.HostKeyMismatch
import com.zflgm.player.core.model.ApplicationPreferences
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import com.zflgm.player.core.model.Video
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.base.MviViewModel
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel

enum class NameValidationError {
    EMPTY,
    INVALID,
    RESERVED,
    TOO_LONG,
    CONFLICT,
}

enum class MoveBlockReason {
    SAME_FOLDER,
    INTO_SELF,
}

/** How to resolve items whose name already exists in the destination folder. */
enum class MoveConflictStrategy {
    /** Rename the incoming item (`name (1).ext`) and keep the existing one. */
    KEEP_BOTH,

    /** Leave both the incoming item and the existing destination item untouched. */
    SKIP,
}

enum class FileOperationType {
    DELETE,
    MOVE,
}

data class FailedOperationItem(
    val name: String,
    val errorKind: NetworkFileErrorKind,
)

/** Modal state for the network file manager. */
sealed interface NetworkBrowseDialog {
    data class Rename(
        val file: NetworkFile,
        val name: String,
        val error: NameValidationError? = null,
        val isSaving: Boolean = false,
        val serverError: String? = null,
    ) : NetworkBrowseDialog

    data class NewFolder(
        val name: String,
        val error: NameValidationError? = null,
        val isSaving: Boolean = false,
        val serverError: String? = null,
    ) : NetworkBrowseDialog

    data class DeleteConfirm(
        val files: List<NetworkFile>,
    ) : NetworkBrowseDialog

    data class MovePicker(
        val items: List<NetworkFile>,
        val sourceDir: String,
        val browsingPath: String,
        val folders: List<NetworkFile> = emptyList(),
        val isLoading: Boolean = true,
        val error: String? = null,
        val blockReason: MoveBlockReason? = null,
        val conflictNames: List<String> = emptyList(),
        val conflictStrategy: MoveConflictStrategy = MoveConflictStrategy.KEEP_BOTH,
    ) : NetworkBrowseDialog

    data class Info(
        val file: NetworkFile,
    ) : NetworkBrowseDialog

    data class OperationReport(
        val type: FileOperationType,
        val succeeded: Int,
        val skipped: Int = 0,
        val failedItems: List<FailedOperationItem>,
    ) : NetworkBrowseDialog
}

sealed interface NetworkBrowseProgress {
    data class Delete(val completed: Int, val total: Int) : NetworkBrowseProgress
    data class Move(val completed: Int, val total: Int) : NetworkBrowseProgress
}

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
    val isSelectionMode: Boolean = false,
    val selectedPaths: Set<String> = emptySet(),
    val browseRoot: String = "",
    val dialog: NetworkBrowseDialog? = null,
    val progress: NetworkBrowseProgress? = null,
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

internal fun normalizedDirPath(path: String): String {
    val trimmed = path.trim()
    return when {
        trimmed.isEmpty() -> ""
        trimmed == "/" -> "/"
        else -> trimmed.trimEnd('/').ifEmpty { "/" }
    }
}

internal fun joinNetworkPath(dir: String, name: String): String = when (val clean = normalizedDirPath(dir)) {
    "" -> name
    "/" -> "/$name"
    else -> "$clean/$name"
}

internal fun isSameOrDescendant(path: String, base: String): Boolean {
    val target = normalizedDirPath(path)
    val root = normalizedDirPath(base)
    // Compare case-insensitively: SMB/NTFS and many NAS shares are case-insensitive, and a
    // case-only difference must not let a folder be moved into itself.
    if (root.isEmpty()) return true
    if (root == "/") return target.startsWith("/")
    return target.equals(root, ignoreCase = true) || target.startsWith("$root/", ignoreCase = true)
}

/** Parent of [path] inside [root], or null when [path] already is the root. */
internal fun parentOfPath(path: String, root: String): String? {
    val current = normalizedDirPath(path)
    val rootPath = normalizedDirPath(root)
    if (current.equals(rootPath, ignoreCase = true) || current.isEmpty() || current == "/") return null
    val index = current.lastIndexOf('/')
    val parent = when {
        index < 0 -> ""
        index == 0 -> "/"
        else -> current.substring(0, index)
    }
    return parent.takeIf { isSameOrDescendant(it, rootPath) }
}

internal const val MAX_ITEM_NAME_LENGTH = 255

private val WINDOWS_RESERVED_DEVICE_NAMES = buildSet {
    addAll(listOf("CON", "PRN", "AUX", "NUL"))
    for (index in 1..9) {
        add("COM$index")
        add("LPT$index")
    }
}

/**
 * Validates a single file or folder name before sending it to a NAS.
 *
 * The rules are intentionally a cross-platform safe subset: even if the current share is served
 * by Linux/FTP, names that Windows/SMB rejects (`<>:"|?*`, control characters, trailing dots,
 * reserved device names) are refused up front so the same folder stays manageable over SMB.
 * Case-only renames of the current item are allowed; other case-insensitive duplicates are not.
 */
internal fun validateItemName(
    raw: String,
    existingNames: Collection<String>,
    currentName: String? = null,
): NameValidationError? {
    val name = raw.trim()
    if (name.isEmpty()) return NameValidationError.EMPTY
    if (name == "." || name == "..") return NameValidationError.INVALID
    if (name.length > MAX_ITEM_NAME_LENGTH) return NameValidationError.TOO_LONG
    val hasForbiddenChar = name.any { char ->
        char == '/' ||
            char == '\\' ||
            char in "<>:\"|?*" ||
            char.code < 0x20 ||
            char.code == 0x7F
    }
    if (hasForbiddenChar || name.endsWith('.')) return NameValidationError.INVALID
    val baseName = name.substringBefore('.').uppercase(Locale.ROOT)
    if (baseName in WINDOWS_RESERVED_DEVICE_NAMES) return NameValidationError.RESERVED
    val conflictsWithOther = existingNames.any { existing ->
        existing.equals(name, ignoreCase = true) &&
            !(currentName != null && existing.equals(currentName, ignoreCase = true))
    }
    if (conflictsWithOther) return NameValidationError.CONFLICT
    return null
}

/**
 * Returns [originalName] when it is free, otherwise generates `base (n).ext` (or `name (n)` for
 * folders) that does not collide case-insensitively with [existingNames]. The base is shortened
 * when needed so the generated name never exceeds [MAX_ITEM_NAME_LENGTH].
 */
internal fun uniqueConflictName(
    originalName: String,
    existingNames: Collection<String>,
    isDirectory: Boolean,
): String {
    val normalizedExisting = existingNames.mapTo(mutableSetOf()) { it.lowercase(Locale.ROOT) }
    if (originalName.lowercase(Locale.ROOT) !in normalizedExisting) return originalName
    val dot = originalName.lastIndexOf('.')
    val hasExtension = !isDirectory && dot > 0
    val base = if (hasExtension) originalName.substring(0, dot) else originalName
    val extension = if (hasExtension) originalName.substring(dot) else ""
    var index = 1
    while (true) {
        val suffix = " ($index)"
        val maxBaseLength = (MAX_ITEM_NAME_LENGTH - suffix.length - extension.length).coerceAtLeast(1)
        val candidateBase = if (base.length > maxBaseLength) base.take(maxBaseLength) else base
        val candidate = "$candidateBase$suffix$extension"
        if (candidate.lowercase(Locale.ROOT) !in normalizedExisting) return candidate
        index++
    }
}

internal fun moveBlockReason(
    sourceDir: String,
    items: List<NetworkFile>,
    targetDir: String,
): MoveBlockReason? {
    if (items.isEmpty()) return null
    if (items.any { it.isDirectory && isSameOrDescendant(targetDir, it.path) }) {
        return MoveBlockReason.INTO_SELF
    }
    if (normalizedDirPath(sourceDir).equals(normalizedDirPath(targetDir), ignoreCase = true)) {
        return MoveBlockReason.SAME_FOLDER
    }
    return null
}

/** Names of the selected items that already exist in the destination folder (case-insensitive). */
internal fun conflictingMoveNames(
    items: List<NetworkFile>,
    targetNames: Collection<String>,
): List<String> {
    val existing = targetNames.mapTo(mutableSetOf()) { it.lowercase(Locale.ROOT) }
    return items.filter { it.name.lowercase(Locale.ROOT) in existing }.map { it.name }
}

data class NetworkBrowseHostKeyMismatch(
    val trustedFingerprint: String,
    val presentedFingerprint: String,
)

data class NetworkBrowseError(
    val message: String?,
    val hostKeyMismatch: NetworkBrowseHostKeyMismatch? = null,
)

/**
 * Browses and manages a folder on a network connection. Playlist writing lives exclusively in the
 * playlist feature; this screen only touches playlists to keep their rows consistent after NAS
 * files are deleted, renamed or moved.
 */
@KoinViewModel
class NetworkBrowseViewModel(
    @InjectedParam private val input: Input,
    @InjectedParam internal var output: Output,
    private val repository: NetworkConnectionRepository,
    private val networkSessions: NetworkSessions,
    private val playlistRepository: PlaylistRepository,
    private val systemService: SystemService,
    mediaRepository: MediaRepository,
    preferencesRepository: PreferencesRepository,
    private val context: Context,
    private val imageRepository: NetworkImageRepository,
    private val imageLoader: ImageLoader,
) : MviViewModel<NetworkBrowseUiState, NetworkBrowseAction>() {

    data class Input(val connectionId: Long, val path: String?)
    data class Output(
        val navigateUp: () -> Unit,
        val playVideos: (List<Uri>, Uri) -> Unit,
        val openFolder: (Long, String) -> Unit,
        val openImage: (Long, String, String) -> Unit = { _, _, _ -> },
    )

    private val connectionId = input.connectionId
    private val initialPath = input.path

    private val connection = MutableStateFlow<NetworkConnection?>(null)
    private var client: NetworkClient? = null
    private var currentPath: String? = initialPath
    private var browseRoot: String = ""

    private val stateInternal = MutableStateFlow(NetworkBrowseUiState())
    override val state: StateFlow<NetworkBrowseUiState> = stateInternal.asStateFlow()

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
            val activeClient = try {
                client ?: networkSessions.browseClient(conn).also { client = it }
            } catch (error: Throwable) {
                stateInternal.update {
                    it.copy(isLoading = false, error = error.toNetworkBrowseError())
                }
                return@launch
            }
            browseRoot = activeClient.rootPath
            stateInternal.update { it.copy(browseRoot = browseRoot) }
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
        stateInternal.update { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            applyRefresh(conn, fetchVisibleFiles(conn))
        }
    }

    private suspend fun fetchVisibleFiles(conn: NetworkConnection): Result<List<NetworkFile>> {
        val path = currentPath ?: return Result.success(emptyList())
        return networkSessions.withClient(conn) { it.listFiles(path) }.map { files ->
            files
                .filter { it.isDirectory || isNetworkVideoFile(it.name) || isNetworkImageFile(it.name) }
                .sortedWith(networkBrowseFileComparator)
        }
    }

    private fun applyRefresh(conn: NetworkConnection, result: Result<List<NetworkFile>>) {
        result.fold(
            onSuccess = { files ->
                val availablePaths = files.mapTo(mutableSetOf()) { it.path }
                stateInternal.update {
                    it.copy(
                        title = title(conn),
                        files = files,
                        connection = conn,
                        browseRoot = browseRoot,
                        isLoading = false,
                        error = null,
                        selectedPaths = it.selectedPaths.filterTo(mutableSetOf()) { path -> path in availablePaths },
                    )
                }
            },
            onFailure = { e ->
                stateInternal.update { it.copy(isLoading = false, error = e.toNetworkBrowseError()) }
            },
        )
    }

    /** Root folder shows the connection name; nested folders show the last path segment. */
    private fun title(conn: NetworkConnection): String =
        initialPath?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotEmpty() } ?: conn.name

    override fun onAction(action: NetworkBrowseAction) {
        if (stateInternal.value.progress != null) return
        when (action) {
            is NetworkBrowseAction.NavigateUp -> output.navigateUp()
            is NetworkBrowseAction.OpenFolder -> output.openFolder(connectionId, action.file.path)
            is NetworkBrowseAction.Retry -> retry()
            is NetworkBrowseAction.PlayVideo -> playVideo(action.file)
            is NetworkBrowseAction.OpenImage -> openImage(action.file)
            is NetworkBrowseAction.SetFilter -> setFilter(action.filter)

            is NetworkBrowseAction.ToggleSelectionMode -> toggleSelectionMode()
            is NetworkBrowseAction.ToggleFileSelection -> toggleFileSelection(action.file)
            is NetworkBrowseAction.LongPressFile -> longPressFile(action.file)
            is NetworkBrowseAction.DragSelect -> dragSelect(
                baseSelection = action.baseSelection,
                rangePaths = action.rangePaths,
                select = action.select,
            )
            is NetworkBrowseAction.SelectAllFiles -> selectAllFiles()
            is NetworkBrowseAction.ClearSelection -> stateInternal.update { it.copy(selectedPaths = emptySet()) }
            is NetworkBrowseAction.ExitSelectionMode -> exitSelectionMode()

            is NetworkBrowseAction.ShowNewFolder -> showNewFolder()
            is NetworkBrowseAction.ShowRename -> showRename()
            is NetworkBrowseAction.ShowDeleteConfirm -> showDeleteConfirm()
            is NetworkBrowseAction.ShowMovePicker -> showMovePicker()
            is NetworkBrowseAction.OpenMoveFolder -> openMoveFolder(action.folder)
            is NetworkBrowseAction.MoveToParent -> moveToParent()
            is NetworkBrowseAction.SetMoveConflictStrategy -> setMoveConflictStrategy(action.strategy)
            is NetworkBrowseAction.ShowInfo -> showInfo(action.file)

            is NetworkBrowseAction.UpdateDialogName -> updateDialogName(action.name)
            is NetworkBrowseAction.DismissDialog -> dismissDialog()
            is NetworkBrowseAction.ConfirmRename -> confirmRename()
            is NetworkBrowseAction.ConfirmNewFolder -> confirmNewFolder()
            is NetworkBrowseAction.ConfirmDelete -> confirmDelete()
            is NetworkBrowseAction.ConfirmMove -> confirmMove()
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

    private fun setFilter(filter: NetworkBrowseFilter) {
        stateInternal.update { state ->
            val selected = if (!state.isSelectionMode) {
                state.selectedPaths
            } else {
                val visiblePaths = filterNetworkFiles(state.files, filter).mapTo(mutableSetOf()) { it.path }
                state.selectedPaths.filterTo(mutableSetOf()) { it in visiblePaths }
            }
            state.copy(filter = filter, selectedPaths = selected)
        }
    }

    private fun toggleSelectionMode() {
        if (stateInternal.value.dialog != null) return
        stateInternal.update { state ->
            if (state.isSelectionMode) {
                state.copy(isSelectionMode = false, selectedPaths = emptySet())
            } else {
                state.copy(isSelectionMode = true, selectedPaths = emptySet())
            }
        }
    }

    private fun toggleFileSelection(file: NetworkFile) {
        val state = stateInternal.value
        if (!state.isSelectionMode) return
        if (state.files.none { it.path == file.path }) return
        stateInternal.update {
            val updated = it.selectedPaths.toMutableSet()
            if (!updated.add(file.path)) updated.remove(file.path)
            it.copy(selectedPaths = updated)
        }
    }

    private fun longPressFile(file: NetworkFile) {
        val state = stateInternal.value
        if (state.dialog != null) return
        if (state.files.none { it.path == file.path }) return
        stateInternal.update {
            if (it.isSelectionMode) {
                it.copy(selectedPaths = it.selectedPaths + file.path)
            } else {
                it.copy(isSelectionMode = true, selectedPaths = setOf(file.path))
            }
        }
    }

    /**
     * Applies one drag gesture step relative to the selection snapshot taken at finger down.
     * Unknown paths are ignored so a concurrent refresh cannot leave stale selections behind.
     */
    private fun dragSelect(
        baseSelection: Set<String>,
        rangePaths: List<String>,
        select: Boolean,
    ) {
        val state = stateInternal.value
        if (!state.isSelectionMode || state.dialog != null) return
        val availablePaths = state.files.mapTo(mutableSetOf()) { it.path }
        val validBase = baseSelection.filterTo(mutableSetOf()) { it in availablePaths }
        val validRange = rangePaths.filter { it in availablePaths }
        stateInternal.update {
            if (!it.isSelectionMode) {
                it
            } else {
                val selected = applyDragSelection(validBase, validRange, select)
                it.copy(selectedPaths = selected)
            }
        }
    }

    private fun selectAllFiles() {
        val state = stateInternal.value
        if (!state.isSelectionMode) return
        val visiblePaths = filterNetworkFiles(state.files, state.filter).mapTo(mutableSetOf()) { it.path }
        stateInternal.update {
            if (visiblePaths.isNotEmpty() && it.selectedPaths.containsAll(visiblePaths)) {
                it.copy(selectedPaths = it.selectedPaths - visiblePaths)
            } else {
                it.copy(selectedPaths = it.selectedPaths + visiblePaths)
            }
        }
    }

    private fun exitSelectionMode() {
        if (stateInternal.value.progress != null) return
        stateInternal.update { it.copy(isSelectionMode = false, selectedPaths = emptySet()) }
    }

    private fun selectedFiles(state: NetworkBrowseUiState = stateInternal.value): List<NetworkFile> =
        state.files.filter { it.path in state.selectedPaths }

    private fun showNewFolder() {
        if (stateInternal.value.dialog != null) return
        stateInternal.update { it.copy(dialog = NetworkBrowseDialog.NewFolder(name = "")) }
    }

    private fun showRename() {
        val state = stateInternal.value
        val files = selectedFiles(state)
        if (files.size != 1) return
        stateInternal.update {
            it.copy(dialog = NetworkBrowseDialog.Rename(file = files.single(), name = files.single().name))
        }
    }

    private fun showDeleteConfirm() {
        val state = stateInternal.value
        val files = selectedFiles(state)
        if (files.isEmpty()) return
        stateInternal.update { it.copy(dialog = NetworkBrowseDialog.DeleteConfirm(files)) }
    }

    private fun showInfo(file: NetworkFile) {
        if (stateInternal.value.dialog != null) return
        if (stateInternal.value.files.none { it.path == file.path }) return
        stateInternal.update { it.copy(dialog = NetworkBrowseDialog.Info(file)) }
    }

    private fun showMovePicker() {
        val state = stateInternal.value
        val conn = connection.value ?: return
        val files = selectedFiles(state)
        if (files.isEmpty()) return
        val sourceDir = currentPath ?: return
        stateInternal.update {
            it.copy(
                dialog = NetworkBrowseDialog.MovePicker(
                    items = files,
                    sourceDir = sourceDir,
                    browsingPath = sourceDir,
                    isLoading = true,
                ),
            )
        }
        loadMoveFolder(conn, files, sourceDir, sourceDir)
    }

    private fun openMoveFolder(folder: NetworkFile) {
        val dialog = stateInternal.value.dialog as? NetworkBrowseDialog.MovePicker ?: return
        if (dialog.isLoading) return
        val conn = connection.value ?: return
        stateInternal.update {
            it.copy(
                dialog = dialog.copy(
                    browsingPath = folder.path,
                    folders = emptyList(),
                    isLoading = true,
                    error = null,
                    blockReason = null,
                    conflictNames = emptyList(),
                ),
            )
        }
        loadMoveFolder(conn, dialog.items, dialog.sourceDir, folder.path)
    }

    private fun moveToParent() {
        val dialog = stateInternal.value.dialog as? NetworkBrowseDialog.MovePicker ?: return
        if (dialog.isLoading) return
        val parent = parentOfPath(dialog.browsingPath, browseRoot) ?: return
        val conn = connection.value ?: return
        stateInternal.update {
            it.copy(
                dialog = dialog.copy(
                    browsingPath = parent,
                    folders = emptyList(),
                    isLoading = true,
                    error = null,
                    blockReason = null,
                    conflictNames = emptyList(),
                ),
            )
        }
        loadMoveFolder(conn, dialog.items, dialog.sourceDir, parent)
    }

    private fun setMoveConflictStrategy(strategy: MoveConflictStrategy) {
        stateInternal.update { state ->
            val dialog = state.dialog as? NetworkBrowseDialog.MovePicker ?: return@update state
            if (dialog.isLoading) {
                state
            } else {
                state.copy(dialog = dialog.copy(conflictStrategy = strategy))
            }
        }
    }

    private fun loadMoveFolder(
        conn: NetworkConnection,
        items: List<NetworkFile>,
        sourceDir: String,
        targetPath: String,
    ) {
        viewModelScope.launch {
            val result = networkSessions.withClient(conn) { it.listFiles(targetPath) }
            stateInternal.update { state ->
                val dialog = state.dialog as? NetworkBrowseDialog.MovePicker ?: return@update state
                if (dialog.items != items || dialog.browsingPath != targetPath) return@update state
                result.fold(
                    onSuccess = { entries ->
                        val folders = entries.filter { it.isDirectory }.sortedWith(networkBrowseFileComparator)
                        val blockReason = moveBlockReason(
                            sourceDir = sourceDir,
                            items = items,
                            targetDir = targetPath,
                        )
                        val conflicts = if (blockReason == null) {
                            conflictingMoveNames(items, entries.map { it.name })
                        } else {
                            emptyList()
                        }
                        state.copy(
                            dialog = dialog.copy(
                                folders = folders,
                                isLoading = false,
                                error = null,
                                blockReason = blockReason,
                                conflictNames = conflicts,
                            ),
                        )
                    },
                    onFailure = { error ->
                        state.copy(
                            dialog = dialog.copy(
                                folders = emptyList(),
                                isLoading = false,
                                error = error.toUserMessage(),
                                blockReason = null,
                                conflictNames = emptyList(),
                            ),
                        )
                    },
                )
            }
        }
    }

    private fun updateDialogName(name: String) {
        stateInternal.update { state ->
            when (val dialog = state.dialog) {
                is NetworkBrowseDialog.Rename -> if (!dialog.isSaving) {
                    state.copy(dialog = dialog.copy(name = name, error = null, serverError = null))
                } else {
                    state
                }

                is NetworkBrowseDialog.NewFolder -> if (!dialog.isSaving) {
                    state.copy(dialog = dialog.copy(name = name, error = null, serverError = null))
                } else {
                    state
                }

                else -> state
            }
        }
    }

    private fun dismissDialog() {
        val dialog = stateInternal.value.dialog ?: return
        val saving = (dialog as? NetworkBrowseDialog.Rename)?.isSaving == true ||
            (dialog as? NetworkBrowseDialog.NewFolder)?.isSaving == true
        if (saving) return
        stateInternal.update { it.copy(dialog = null) }
    }

    private fun confirmRename() {
        val state = stateInternal.value
        val dialog = state.dialog as? NetworkBrowseDialog.Rename ?: return
        if (dialog.isSaving) return
        val conn = connection.value ?: return
        val newName = dialog.name.trim()
        if (newName == dialog.file.name) {
            stateInternal.update { it.copy(dialog = null) }
            return
        }
        val validation = validateItemName(newName, state.files.map { it.name }, currentName = dialog.file.name)
        if (validation != null) {
            stateInternal.update { it.copy(dialog = dialog.copy(error = validation)) }
            return
        }
        val newPath = joinNetworkPath(currentPath.orEmpty(), newName)
        stateInternal.update { it.copy(dialog = dialog.copy(isSaving = true, error = null, serverError = null)) }
        viewModelScope.launch {
            val result = runOperation {
                networkSessions.withClient(conn) {
                    it.renamePath(dialog.file.path, newPath, dialog.file.isDirectory)
                }.getOrThrow()
            }
            result.fold(
                onSuccess = {
                    runOperation { syncAfterMove(conn, dialog.file.path, newPath, dialog.file.isDirectory) }
                    applyRefresh(conn, fetchVisibleFiles(conn))
                    stateInternal.update {
                        it.copy(dialog = null, isSelectionMode = false, selectedPaths = emptySet())
                    }
                    toast(R.string.browse_rename_success, newName)
                },
                onFailure = { error ->
                    val failure = classifyNetworkFileError(error)
                    val isConflict = failure.kind == NetworkFileErrorKind.ALREADY_EXISTS
                    stateInternal.update {
                        val current = it.dialog as? NetworkBrowseDialog.Rename
                        if (current != null && current.file == dialog.file) {
                            it.copy(
                                dialog = current.copy(
                                    isSaving = false,
                                    error = if (isConflict) NameValidationError.CONFLICT else current.error,
                                    serverError = if (isConflict) null else failure.toUserMessage(),
                                ),
                            )
                        } else {
                            it
                        }
                    }
                },
            )
        }
    }

    private fun confirmNewFolder() {
        val state = stateInternal.value
        val dialog = state.dialog as? NetworkBrowseDialog.NewFolder ?: return
        if (dialog.isSaving) return
        val conn = connection.value ?: return
        val name = dialog.name.trim()
        val validation = validateItemName(name, state.files.map { it.name })
        if (validation != null) {
            stateInternal.update { it.copy(dialog = dialog.copy(error = validation)) }
            return
        }
        val newPath = joinNetworkPath(currentPath.orEmpty(), name)
        stateInternal.update { it.copy(dialog = dialog.copy(isSaving = true, error = null, serverError = null)) }
        viewModelScope.launch {
            val result = runOperation {
                networkSessions.withClient(conn) { it.createDirectory(newPath) }.getOrThrow()
            }
            result.fold(
                onSuccess = {
                    applyRefresh(conn, fetchVisibleFiles(conn))
                    stateInternal.update { it.copy(dialog = null) }
                    toast(R.string.browse_create_folder_success, name)
                },
                onFailure = { error ->
                    val failure = classifyNetworkFileError(error)
                    val isConflict = failure.kind == NetworkFileErrorKind.ALREADY_EXISTS
                    stateInternal.update {
                        val current = it.dialog as? NetworkBrowseDialog.NewFolder
                        if (current != null) {
                            it.copy(
                                dialog = current.copy(
                                    isSaving = false,
                                    error = if (isConflict) NameValidationError.CONFLICT else current.error,
                                    serverError = if (isConflict) null else failure.toUserMessage(),
                                ),
                            )
                        } else {
                            it
                        }
                    }
                },
            )
        }
    }

    private fun confirmDelete() {
        val state = stateInternal.value
        val dialog = state.dialog as? NetworkBrowseDialog.DeleteConfirm ?: return
        val conn = connection.value ?: return
        val targets = dialog.files.sortedWith(networkBrowseFileComparator)
        if (targets.isEmpty()) return
        stateInternal.update {
            it.copy(
                dialog = null,
                progress = NetworkBrowseProgress.Delete(completed = 0, total = targets.size),
            )
        }
        viewModelScope.launch {
            var succeeded = 0
            val failedItems = mutableListOf<FailedOperationItem>()
            targets.forEachIndexed { index, file ->
                val result = runOperation {
                    networkSessions.withClient(conn) { it.deletePath(file.path, file.isDirectory) }.getOrThrow()
                }
                if (result.isSuccess) {
                    succeeded++
                    runOperation { syncAfterDelete(conn, file) }
                } else {
                    val error = result.exceptionOrNull()
                    if (error != null) {
                        failedItems += FailedOperationItem(
                            name = file.name,
                            errorKind = classifyNetworkFileError(error).kind,
                        )
                    }
                }
                stateInternal.update {
                    it.copy(progress = NetworkBrowseProgress.Delete(completed = index + 1, total = targets.size))
                }
            }
            val refreshed = fetchVisibleFiles(conn)
            stateInternal.update {
                it.copy(
                    progress = null,
                    isSelectionMode = false,
                    selectedPaths = emptySet(),
                    dialog = if (failedItems.isEmpty()) {
                        null
                    } else {
                        NetworkBrowseDialog.OperationReport(
                            type = FileOperationType.DELETE,
                            succeeded = succeeded,
                            failedItems = failedItems,
                        )
                    },
                )
            }
            applyRefresh(conn, refreshed)
            if (failedItems.isEmpty()) {
                toast(R.string.browse_delete_success, succeeded)
            }
        }
    }

    private fun confirmMove() {
        val state = stateInternal.value
        val dialog = state.dialog as? NetworkBrowseDialog.MovePicker ?: return
        if (dialog.isLoading || dialog.blockReason != null) return
        val conn = connection.value ?: return
        val items = dialog.items.sortedWith(networkBrowseFileComparator)
        val targetDir = dialog.browsingPath
        val strategy = dialog.conflictStrategy
        if (items.isEmpty()) return
        stateInternal.update {
            it.copy(
                dialog = null,
                progress = NetworkBrowseProgress.Move(completed = 0, total = items.size),
            )
        }
        viewModelScope.launch {
            val listing = runOperation { networkSessions.withClient(conn) { it.listFiles(targetDir) }.getOrThrow() }
            val existing = listing.getOrNull()
            if (existing == null) {
                stateInternal.update { it.copy(progress = null) }
                val error = listing.exceptionOrNull()
                val message = if (error != null) {
                    error.toUserMessage()
                } else {
                    systemService.getString(R.string.browse_error_unknown)
                }
                systemService.showToast(
                    systemService.getString(R.string.browse_move_failed).format(message),
                    Toast.LENGTH_SHORT,
                )
                return@launch
            }
            val existingNames = existing.mapTo(mutableSetOf()) { it.name }
            val existingNamesLower = existing.mapTo(mutableSetOf()) { it.name.lowercase(Locale.ROOT) }
            var succeeded = 0
            var skipped = 0
            val failedItems = mutableListOf<FailedOperationItem>()
            items.forEachIndexed { index, file ->
                val hasConflict = file.name.lowercase(Locale.ROOT) in existingNamesLower
                if (hasConflict && strategy == MoveConflictStrategy.SKIP) {
                    skipped++
                } else {
                    val destinationName = if (hasConflict) {
                        uniqueConflictName(file.name, existingNames, file.isDirectory)
                    } else {
                        file.name
                    }
                    val destination = joinNetworkPath(targetDir, destinationName)
                    val result = runOperation {
                        networkSessions.withClient(conn) {
                            it.renamePath(file.path, destination, file.isDirectory)
                        }.getOrThrow()
                    }
                    if (result.isSuccess) {
                        succeeded++
                        existingNames += destinationName
                        existingNamesLower += destinationName.lowercase(Locale.ROOT)
                        runOperation { syncAfterMove(conn, file.path, destination, file.isDirectory) }
                    } else {
                        val error = result.exceptionOrNull()
                        if (error != null) {
                            failedItems += FailedOperationItem(
                                name = file.name,
                                errorKind = classifyNetworkFileError(error).kind,
                            )
                        }
                    }
                }
                stateInternal.update {
                    it.copy(progress = NetworkBrowseProgress.Move(completed = index + 1, total = items.size))
                }
            }
            val refreshed = fetchVisibleFiles(conn)
            stateInternal.update {
                it.copy(
                    progress = null,
                    isSelectionMode = false,
                    selectedPaths = emptySet(),
                    dialog = if (failedItems.isEmpty()) {
                        null
                    } else {
                        NetworkBrowseDialog.OperationReport(
                            type = FileOperationType.MOVE,
                            succeeded = succeeded,
                            skipped = skipped,
                            failedItems = failedItems,
                        )
                    },
                )
            }
            applyRefresh(conn, refreshed)
            when {
                failedItems.isNotEmpty() -> Unit
                skipped > 0 -> toast(R.string.browse_move_success_skipped, succeeded, skipped)
                else -> toast(R.string.browse_move_success, succeeded)
            }
        }
    }

    private suspend fun <T> runOperation(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            Result.failure(error)
        }

    /** Keeps playlists and image caches consistent after a NAS file/folder deletion. */
    private suspend fun syncAfterDelete(conn: NetworkConnection, file: NetworkFile) {
        val uri = NetworkUri.build(conn, file.path)
        if (file.isDirectory) {
            runCatching { playlistRepository.removeItemsUnderUriBase(uri.toString().substringBefore('?')) }
            imageRepository.invalidate(uri)
            imageLoader.memoryCache?.clear()
            imageLoader.diskCache?.clear()
        } else {
            runCatching { playlistRepository.removeVideoEverywhere(uri.toString()) }
            imageRepository.invalidate(uri)
            imageLoader.memoryCache?.clear()
            imageLoader.diskCache?.remove(uri.toString())
            imageLoader.diskCache?.remove(NetworkVideoPoster.requestUri(uri.toString()).toString())
        }
    }

    /** Rewrites playlist URIs/sources and drops stale thumbnails after a rename or move. */
    private suspend fun syncAfterMove(
        conn: NetworkConnection,
        oldPath: String,
        newPath: String,
        isDirectory: Boolean,
    ) {
        val oldUri = NetworkUri.build(conn, oldPath)
        val newUri = NetworkUri.build(conn, newPath)
        val oldBase = oldUri.toString().substringBefore('?')
        val newBase = newUri.toString().substringBefore('?')
        runCatching { playlistRepository.rewriteUriBase(oldBase, newBase) }
        imageRepository.invalidate(oldUri)
        imageRepository.invalidate(newUri)
        imageLoader.memoryCache?.clear()
        if (isDirectory) {
            imageLoader.diskCache?.clear()
        } else {
            imageLoader.diskCache?.remove(oldUri.toString())
            imageLoader.diskCache?.remove(NetworkVideoPoster.requestUri(oldUri.toString()).toString())
        }
    }

    private fun Throwable.toUserMessage(): String =
        classifyNetworkFileError(this).toUserMessage()

    private fun NetworkFileFailure.toUserMessage(): String = when (kind) {
        NetworkFileErrorKind.UNKNOWN -> detail?.takeIf { it.isNotBlank() }
            ?: systemService.getString(R.string.browse_error_unknown)

        else -> systemService.getString(kind.messageRes)
    }

    private fun Throwable.toNetworkBrowseError(): NetworkBrowseError {
        val mismatch = generateSequence(this) { it.cause }
            .filterIsInstance<HostKeyMismatch>()
            .firstOrNull()
        return NetworkBrowseError(
            message = toUserMessage(),
            hostKeyMismatch = mismatch?.let {
                NetworkBrowseHostKeyMismatch(
                    trustedFingerprint = it.expectedFingerprint,
                    presentedFingerprint = it.presentedFingerprint,
                )
            },
        )
    }

    private fun toast(@StringRes messageRes: Int, vararg args: Any) {
        val text = systemService.getString(messageRes).let { template ->
            if (args.isEmpty()) template else template.format(*args)
        }
        systemService.showToast(text, Toast.LENGTH_SHORT)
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
    data class SetFilter(val filter: NetworkBrowseFilter) : NetworkBrowseAction
    data class OpenImage(val file: NetworkFile) : NetworkBrowseAction

    data object ToggleSelectionMode : NetworkBrowseAction
    data class ToggleFileSelection(val file: NetworkFile) : NetworkBrowseAction
    data class LongPressFile(val file: NetworkFile) : NetworkBrowseAction
    data class DragSelect(
        val baseSelection: Set<String>,
        val rangePaths: List<String>,
        val select: Boolean,
    ) : NetworkBrowseAction

    data object SelectAllFiles : NetworkBrowseAction
    data object ClearSelection : NetworkBrowseAction
    data object ExitSelectionMode : NetworkBrowseAction

    data object ShowNewFolder : NetworkBrowseAction
    data object ShowRename : NetworkBrowseAction
    data object ShowDeleteConfirm : NetworkBrowseAction
    data object ShowMovePicker : NetworkBrowseAction
    data class OpenMoveFolder(val folder: NetworkFile) : NetworkBrowseAction
    data object MoveToParent : NetworkBrowseAction
    data class SetMoveConflictStrategy(val strategy: MoveConflictStrategy) : NetworkBrowseAction
    data class ShowInfo(val file: NetworkFile) : NetworkBrowseAction

    data class UpdateDialogName(val name: String) : NetworkBrowseAction
    data object DismissDialog : NetworkBrowseAction
    data object ConfirmRename : NetworkBrowseAction
    data object ConfirmNewFolder : NetworkBrowseAction
    data object ConfirmDelete : NetworkBrowseAction
    data object ConfirmMove : NetworkBrowseAction
}
