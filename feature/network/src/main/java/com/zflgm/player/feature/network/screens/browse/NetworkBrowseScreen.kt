package com.zflgm.player.feature.network.screens.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.NetworkVideoPoster
import com.zflgm.player.core.media.network.isNetworkImageFile
import com.zflgm.player.core.media.network.isNetworkVideoFile
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.NetworkFile
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.components.NextDialog
import com.zflgm.player.core.ui.components.NextOutlinedTextField
import com.zflgm.player.core.ui.components.NextTopAppBar
import com.zflgm.player.core.ui.components.tvFocusRing
import com.zflgm.player.core.ui.components.tvListFocus
import com.zflgm.player.core.ui.designsystem.NextIcons
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun NetworkBrowseScreen(
    viewModel: NetworkBrowseViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    NetworkBrowseScreenContent(
        state = state,
        onAction = viewModel::onAction,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NetworkBrowseScreenContent(
    state: NetworkBrowseUiState,
    onAction: (NetworkBrowseAction) -> Unit,
) {
    val visibleFiles = remember(state.files, state.filter) {
        filterNetworkFiles(state.files, state.filter)
    }
    val visiblePaths = remember(visibleFiles) { visibleFiles.mapTo(mutableSetOf()) { it.path } }
    val allVisibleSelected = visiblePaths.isNotEmpty() && visiblePaths.all { it in state.selectedPaths }
    val selectedFiles = remember(state.files, state.selectedPaths) {
        state.files.filter { it.path in state.selectedPaths }
    }
    val gridState = rememberLazyGridState()
    val dragSelectModifier = Modifier.networkDragSelect(
        enabled = state.isSelectionMode && state.progress == null,
        gridState = gridState,
        visibleFiles = visibleFiles,
        selectedPaths = state.selectedPaths,
        onDragSelection = { baseSelection, rangePaths, select ->
            onAction(NetworkBrowseAction.DragSelect(baseSelection, rangePaths, select))
        },
    )

    BackHandler(enabled = state.isSelectionMode && state.progress == null) {
        onAction(NetworkBrowseAction.ExitSelectionMode)
    }

    Scaffold(
        topBar = {
            NextTopAppBar(
                title = if (state.isSelectionMode) {
                    stringResource(R.string.browse_selected_count, state.selectedPaths.size)
                } else {
                    state.title
                },
                navigationIcon = {
                    FilledTonalIconButton(
                        onClick = {
                            if (state.isSelectionMode) {
                                onAction(NetworkBrowseAction.ExitSelectionMode)
                            } else {
                                onAction(NetworkBrowseAction.NavigateUp)
                            }
                        },
                        modifier = Modifier.tvFocusRing(),
                    ) {
                        Icon(
                            imageVector = if (state.isSelectionMode) NextIcons.Close else NextIcons.ArrowBack,
                            contentDescription = stringResource(
                                if (state.isSelectionMode) R.string.cancel else R.string.navigate_up,
                            ),
                        )
                    }
                },
                actions = {
                    if (state.isSelectionMode) {
                        if (visibleFiles.isNotEmpty()) {
                            TopBarActionButton(
                                icon = if (allVisibleSelected) NextIcons.DeselectAll else NextIcons.SelectAll,
                                label = stringResource(
                                    if (allVisibleSelected) R.string.deselect_all else R.string.select_all,
                                ),
                                onClick = { onAction(NetworkBrowseAction.SelectAllFiles) },
                            )
                        }
                    } else if (!state.isLoading && state.error == null) {
                        TopBarActionButton(
                            icon = NextIcons.NewFolder,
                            label = stringResource(R.string.browse_new_folder),
                            onClick = { onAction(NetworkBrowseAction.ShowNewFolder) },
                        )
                        if (state.files.isNotEmpty()) {
                            Spacer(Modifier.width(8.dp))
                            TopBarActionButton(
                                icon = NextIcons.CheckBox,
                                label = stringResource(R.string.browse_select_items),
                                onClick = { onAction(NetworkBrowseAction.ToggleSelectionMode) },
                            )
                        }
                    }
                },
            )
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) { scaffoldPadding ->
        when {
            state.isLoading -> {
                Box(Modifier.fillMaxSize().padding(scaffoldPadding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            state.error != null -> {
                val error = state.error
                Column(
                    modifier = Modifier.fillMaxSize().padding(scaffoldPadding).padding(horizontal = 32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(R.string.failed_to_load_folder),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.size(4.dp))
                    Text(
                        text = if (error.hostKeyMismatch != null) {
                            stringResource(R.string.host_key_mismatch)
                        } else {
                            error.message ?: stringResource(R.string.connection_failed)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    error.hostKeyMismatch?.let { mismatch ->
                        Spacer(Modifier.size(4.dp))
                        SelectionContainer {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.ssh_host_key_trusted_fingerprint,
                                        mismatch.trustedFingerprint,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    text = stringResource(
                                        R.string.ssh_host_key_presented_fingerprint,
                                        mismatch.presentedFingerprint,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.size(16.dp))
                    Button(onClick = { onAction(NetworkBrowseAction.Retry) }) { Text(stringResource(R.string.retry)) }
                }
            }

            else -> {
                val containerModifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = scaffoldPadding.calculateStartPadding(LayoutDirection.Ltr),
                        top = scaffoldPadding.calculateTopPadding(),
                        end = scaffoldPadding.calculateEndPadding(LayoutDirection.Ltr),
                    )
                    .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .background(MaterialTheme.colorScheme.background)

                Box(modifier = containerModifier) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (state.files.any { !it.isDirectory }) {
                            NetworkMediaFilterRow(
                                filter = state.filter,
                                onFilterSelected = { onAction(NetworkBrowseAction.SetFilter(it)) },
                            )
                        }
                        if (state.isSelectionMode) {
                            Text(
                                text = stringResource(R.string.browse_drag_select_hint),
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Box(Modifier.fillMaxWidth().weight(1f)) {
                            if (visibleFiles.isEmpty()) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = stringResource(
                                            if (state.files.isEmpty()) R.string.empty_folder else R.string.no_media_match_filter,
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            } else {
                                LazyVerticalGrid(
                                    state = gridState,
                                    columns = GridCells.Adaptive(minSize = 128.dp),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .tvListFocus()
                                        .then(dragSelectModifier),
                                    contentPadding = PaddingValues(
                                        start = 10.dp,
                                        end = 10.dp,
                                        top = 8.dp,
                                        bottom = scaffoldPadding.calculateBottomPadding() +
                                            if (state.isSelectionMode) 104.dp else 16.dp,
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    items(
                                        items = visibleFiles,
                                        key = { file -> file.path },
                                    ) { file ->
                                        val isRecentlyPlayed = state.preferences.markLastPlayedMedia &&
                                            (state.recentlyPlayedPath == file.path ||
                                                (file.isDirectory && state.recentlyPlayedPath?.startsWith("${file.path.trimEnd('/')}/") == true))
                                        NetworkMediaGridItem(
                                            file = file,
                                            connection = state.connection,
                                            isRecentlyPlayed = isRecentlyPlayed,
                                            playedPercentage = state.playbackHistory[file.path]?.playedPercentage
                                                ?.takeIf { state.preferences.showPlayedProgress && isNetworkVideoFile(file.name) },
                                            selectionMode = state.isSelectionMode,
                                            selected = file.path in state.selectedPaths,
                                            onClick = {
                                                when {
                                                    state.isSelectionMode ->
                                                        onAction(NetworkBrowseAction.ToggleFileSelection(file))

                                                    file.isDirectory -> onAction(NetworkBrowseAction.OpenFolder(file))
                                                    isNetworkImageFile(file.name) -> onAction(NetworkBrowseAction.OpenImage(file))
                                                    else -> onAction(NetworkBrowseAction.PlayVideo(file))
                                                }
                                            },
                                            onLongClick = if (state.isSelectionMode) {
                                                null
                                            } else {
                                                { onAction(NetworkBrowseAction.LongPressFile(file)) }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (state.isSelectionMode && selectedFiles.isNotEmpty() && state.progress == null) {
                        BrowseSelectionBar(
                            selectedFiles = selectedFiles,
                            onRename = { onAction(NetworkBrowseAction.ShowRename) },
                            onMove = { onAction(NetworkBrowseAction.ShowMovePicker) },
                            onDelete = { onAction(NetworkBrowseAction.ShowDeleteConfirm) },
                            onInfo = {
                                selectedFiles.singleOrNull()?.let { onAction(NetworkBrowseAction.ShowInfo(it)) }
                            },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 12.dp)
                                .padding(bottom = scaffoldPadding.calculateBottomPadding() + 16.dp),
                        )
                    }
                }
            }
        }
    }

    state.dialog?.let { dialog ->
        when (dialog) {
            is NetworkBrowseDialog.Rename -> NameInputDialog(
                title = stringResource(R.string.browse_rename_title),
                value = dialog.name,
                hint = stringResource(R.string.browse_rename_hint),
                errorText = nameErrorText(dialog.error) ?: dialog.serverError,
                confirmLabel = stringResource(R.string.browse_save),
                isSaving = dialog.isSaving,
                onValueChange = { onAction(NetworkBrowseAction.UpdateDialogName(it)) },
                onDismiss = { onAction(NetworkBrowseAction.DismissDialog) },
                onConfirm = { onAction(NetworkBrowseAction.ConfirmRename) },
            )

            is NetworkBrowseDialog.NewFolder -> NameInputDialog(
                title = stringResource(R.string.browse_new_folder_title),
                value = dialog.name,
                hint = stringResource(R.string.browse_new_folder_hint),
                errorText = nameErrorText(dialog.error) ?: dialog.serverError,
                confirmLabel = stringResource(R.string.browse_create),
                isSaving = dialog.isSaving,
                onValueChange = { onAction(NetworkBrowseAction.UpdateDialogName(it)) },
                onDismiss = { onAction(NetworkBrowseAction.DismissDialog) },
                onConfirm = { onAction(NetworkBrowseAction.ConfirmNewFolder) },
            )

            is NetworkBrowseDialog.DeleteConfirm -> DeleteConfirmDialog(
                files = dialog.files,
                onDismiss = { onAction(NetworkBrowseAction.DismissDialog) },
                onConfirm = { onAction(NetworkBrowseAction.ConfirmDelete) },
            )

            is NetworkBrowseDialog.MovePicker -> MovePickerSheet(
                dialog = dialog,
                rootPath = state.browseRoot,
                onAction = onAction,
            )

            is NetworkBrowseDialog.Info -> InfoDialog(
                file = dialog.file,
                connection = state.connection,
                onDismiss = { onAction(NetworkBrowseAction.DismissDialog) },
            )

            is NetworkBrowseDialog.OperationReport -> OperationReportDialog(
                report = dialog,
                onDismiss = { onAction(NetworkBrowseAction.DismissDialog) },
            )
        }
    }

    state.progress?.let { progress ->
        OperationProgressDialog(progress = progress)
    }
}

@Composable
private fun nameErrorText(error: NameValidationError?): String? = when (error) {
    NameValidationError.EMPTY -> stringResource(R.string.browse_name_required)
    NameValidationError.INVALID -> stringResource(R.string.browse_name_invalid)
    NameValidationError.RESERVED -> stringResource(R.string.browse_name_reserved)
    NameValidationError.TOO_LONG -> stringResource(R.string.browse_name_too_long)
    NameValidationError.CONFLICT -> stringResource(R.string.browse_name_conflict)
    null -> null
}

@Composable
private fun TopBarActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier
            .height(40.dp)
            .tvFocusRing(),
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}

@Composable
private fun NetworkMediaFilterRow(
    filter: NetworkBrowseFilter,
    onFilterSelected: (NetworkBrowseFilter) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = filter == NetworkBrowseFilter.ALL,
            onClick = { onFilterSelected(NetworkBrowseFilter.ALL) },
            label = { Text(stringResource(R.string.all_media)) },
        )
        FilterChip(
            selected = filter == NetworkBrowseFilter.VIDEOS,
            onClick = { onFilterSelected(NetworkBrowseFilter.VIDEOS) },
            label = { Text(stringResource(R.string.videos)) },
        )
        FilterChip(
            selected = filter == NetworkBrowseFilter.IMAGES,
            onClick = { onFilterSelected(NetworkBrowseFilter.IMAGES) },
            label = { Text(stringResource(R.string.images)) },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NetworkMediaGridItem(
    file: NetworkFile,
    connection: NetworkConnection?,
    isRecentlyPlayed: Boolean,
    playedPercentage: Float?,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val thumbnailShape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .clip(thumbnailShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(thumbnailShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            when {
                file.isDirectory -> {
                    Icon(
                        imageVector = NextIcons.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(48.dp),
                    )
                }

                connection != null && isNetworkImageFile(file.name) -> {
                    val uri = remember(connection, file.path) { NetworkUri.build(connection, file.path) }
                    Icon(
                        imageVector = NextIcons.Image,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(36.dp),
                    )
                    AsyncImage(
                        model = uri,
                        contentDescription = file.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                connection != null && isNetworkVideoFile(file.name) -> {
                    val poster = remember(connection, file.path) {
                        NetworkVideoPoster.requestUri(NetworkUri.build(connection, file.path).toString())
                    }
                    Icon(
                        imageVector = NextIcons.Video,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(36.dp),
                    )
                    AsyncImage(
                        model = poster,
                        contentDescription = file.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                else -> {
                    Icon(
                        imageVector = NextIcons.Video,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(40.dp),
                    )
                }
            }
            if (isRecentlyPlayed) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .border(2.dp, MaterialTheme.colorScheme.primary, thumbnailShape),
                )
            }
            if (playedPercentage != null) {
                LinearProgressIndicator(
                    progress = { playedPercentage.coerceIn(0f, 1f) },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp),
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            }
            if (selectionMode) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.24f))
                            .border(2.dp, MaterialTheme.colorScheme.primary, thumbnailShape),
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                Color.Black.copy(alpha = 0.5f)
                            },
                        )
                        .border(1.5.dp, Color.White.copy(alpha = 0.9f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Icon(
                            imageVector = NextIcons.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
        Text(
            text = file.name,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
            color = if (isRecentlyPlayed || (selectionMode && selected)) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

@Composable
private fun BrowseSelectionBar(
    selectedFiles: List<NetworkFile>,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onInfo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val folders = selectedFiles.count { it.isDirectory }
    val videos = selectedFiles.count { !it.isDirectory && isNetworkVideoFile(it.name) }
    val images = selectedFiles.size - folders - videos
    val singleSelected = selectedFiles.size == 1
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.picker_selected_summary, selectedFiles.size),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.browse_selected_kinds, folders, videos, images),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            SelectionActionButton(
                icon = NextIcons.Edit,
                label = stringResource(R.string.browse_rename),
                enabled = singleSelected,
                onClick = onRename,
            )
            SelectionActionButton(
                icon = NextIcons.Move,
                label = stringResource(R.string.browse_move),
                onClick = onMove,
            )
            SelectionActionButton(
                icon = NextIcons.Delete,
                label = stringResource(R.string.delete),
                color = MaterialTheme.colorScheme.error,
                onClick = onDelete,
            )
            SelectionActionButton(
                icon = NextIcons.Info,
                label = stringResource(R.string.browse_info),
                enabled = singleSelected,
                onClick = onInfo,
            )
        }
    }
}

@Composable
private fun SelectionActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = color),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(text = label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

@Composable
private fun NameInputDialog(
    title: String,
    value: String,
    hint: String,
    errorText: String?,
    confirmLabel: String,
    isSaving: Boolean,
    onValueChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    NextDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text(title) },
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NextOutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    placeholder = { Text(hint) },
                    enabled = !isSaving,
                    isError = errorText != null,
                    supportingText = {
                        if (errorText != null) Text(errorText)
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (isSaving) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = !isSaving) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun DeleteConfirmDialog(
    files: List<NetworkFile>,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val folders = files.count { it.isDirectory }
    val videos = files.count { !it.isDirectory && isNetworkVideoFile(it.name) }
    val images = files.size - folders - videos
    val preview = remember(files) {
        files.take(3).joinToString("\n") { it.name } + if (files.size > 3) "\n…" else ""
    }
    NextDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.browse_delete_title, files.size)) },
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.browse_selected_kinds, folders, videos, images),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                if (folders > 0) {
                    Text(
                        text = stringResource(R.string.browse_delete_folders_warning, folders),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Text(
                    text = stringResource(R.string.browse_delete_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(stringResource(R.string.browse_delete_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun moveBlockText(reason: MoveBlockReason?): String? = when (reason) {
    MoveBlockReason.SAME_FOLDER -> stringResource(R.string.browse_move_same_folder)
    MoveBlockReason.INTO_SELF -> stringResource(R.string.browse_move_into_self)
    null -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MovePickerSheet(
    dialog: NetworkBrowseDialog.MovePicker,
    rootPath: String,
    onAction: (NetworkBrowseAction) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val parent = remember(dialog.browsingPath, rootPath) { parentOfPath(dialog.browsingPath, rootPath) }
    val currentLabel = dialog.browsingPath.takeIf { it.isNotBlank() && it != "/" }
        ?: stringResource(R.string.browse_move_root)
    val blockText = moveBlockText(dialog.blockReason)

    ModalBottomSheet(
        onDismissRequest = { onAction(NetworkBrowseAction.DismissDialog) },
        sheetState = sheetState,
        properties = androidx.compose.material3.ModalBottomSheetProperties(shouldDismissOnBackPress = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.browse_move_title),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = stringResource(R.string.browse_move_choose_folder, dialog.items.size),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(
                        text = stringResource(R.string.browse_move_current),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = currentLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            when {
                dialog.isLoading -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(160.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }

                dialog.error != null -> {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.failed_to_load_folder),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = dialog.error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(
                                min = 100.dp,
                                max = if (dialog.blockReason == null && dialog.conflictNames.isNotEmpty()) 220.dp else 340.dp,
                            ),
                    ) {
                        if (parent != null) {
                            item(key = "__parent__") {
                                MoveFolderRow(
                                    icon = NextIcons.ArrowUpward,
                                    title = stringResource(R.string.browse_parent_folder),
                                    onClick = { onAction(NetworkBrowseAction.MoveToParent) },
                                )
                            }
                        }
                        items(dialog.folders, key = { it.path }) { folder ->
                            MoveFolderRow(
                                icon = NextIcons.Folder,
                                title = folder.name,
                                onClick = { onAction(NetworkBrowseAction.OpenMoveFolder(folder)) },
                            )
                        }
                        if (dialog.folders.isEmpty()) {
                            item(key = "__empty__") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(R.string.browse_no_subfolders),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (blockText != null) {
                Text(
                    text = blockText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (dialog.blockReason == null && dialog.conflictNames.isNotEmpty()) {
                MoveConflictSection(
                    conflictNames = dialog.conflictNames,
                    strategy = dialog.conflictStrategy,
                    onStrategySelected = {
                        onAction(NetworkBrowseAction.SetMoveConflictStrategy(it))
                    },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { onAction(NetworkBrowseAction.DismissDialog) }) {
                    Text(stringResource(R.string.cancel))
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { onAction(NetworkBrowseAction.ConfirmMove) },
                    enabled = !dialog.isLoading && dialog.error == null && dialog.blockReason == null,
                ) {
                    Text(stringResource(R.string.browse_move_here))
                }
            }
        }
    }
}

@Composable
private fun MoveConflictSection(
    conflictNames: List<String>,
    strategy: MoveConflictStrategy,
    onStrategySelected: (MoveConflictStrategy) -> Unit,
) {
    val preview = remember(conflictNames) {
        conflictNames.take(3).joinToString("\n") + if (conflictNames.size > 3) "\n…" else ""
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.browse_move_conflicts, conflictNames.size),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = preview,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.browse_move_conflict_strategy),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = strategy == MoveConflictStrategy.KEEP_BOTH,
                    onClick = { onStrategySelected(MoveConflictStrategy.KEEP_BOTH) },
                    label = { Text(stringResource(R.string.browse_move_keep_both)) },
                )
                FilterChip(
                    selected = strategy == MoveConflictStrategy.SKIP,
                    onClick = { onStrategySelected(MoveConflictStrategy.SKIP) },
                    label = { Text(stringResource(R.string.browse_move_skip_conflicts)) },
                )
            }
            Text(
                text = stringResource(
                    if (strategy == MoveConflictStrategy.KEEP_BOTH) {
                        R.string.browse_move_keep_both_desc
                    } else {
                        R.string.browse_move_skip_conflicts_desc
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun OperationReportDialog(
    report: NetworkBrowseDialog.OperationReport,
    onDismiss: () -> Unit,
) {
    val title = stringResource(
        when (report.type) {
            FileOperationType.DELETE -> R.string.browse_delete_report_title
            FileOperationType.MOVE -> R.string.browse_move_report_title
        },
    )
    val summary = stringResource(
        when (report.type) {
            FileOperationType.DELETE -> R.string.browse_delete_partial
            FileOperationType.MOVE -> R.string.browse_move_partial
        },
        report.succeeded,
        report.failedItems.size,
    )
    NextDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                if (report.skipped > 0) {
                    Text(
                        text = stringResource(R.string.browse_report_skipped, report.skipped),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    report.failedItems.forEach { item ->
                        Text(
                            text = stringResource(
                                R.string.browse_operation_failed_item,
                                item.name,
                                stringResource(item.errorKind.messageRes),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.browse_report_close))
            }
        },
    )
}

@Composable
private fun MoveFolderRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun InfoDialog(
    file: NetworkFile,
    connection: NetworkConnection?,
    onDismiss: () -> Unit,
) {
    val typeLabel = when {
        file.isDirectory -> stringResource(R.string.browse_info_type_folder)
        isNetworkVideoFile(file.name) -> stringResource(R.string.browse_info_type_video)
        isNetworkImageFile(file.name) -> stringResource(R.string.browse_info_type_image)
        else -> stringResource(R.string.browse_info_type_file)
    }
    val modified = file.modified?.let { millis ->
        remember(millis) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis)) }
    } ?: stringResource(R.string.browse_info_unknown)
    val location = if (connection != null) {
        NetworkUri.build(connection, file.path).toString()
    } else {
        file.path
    }
    NextDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.browse_info_title)) },
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                InfoRow(stringResource(R.string.browse_info_name), file.name)
                InfoRow(stringResource(R.string.browse_info_type), typeLabel)
                if (!file.isDirectory) {
                    InfoRow(stringResource(R.string.browse_info_size), formatFileSize(file.size))
                }
                InfoRow(stringResource(R.string.browse_info_modified), modified)
                HorizontalDivider()
                Text(
                    text = stringResource(R.string.browse_info_path),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SelectionContainer {
                    Text(
                        text = location,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.browse_info_close)) }
        },
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            modifier = Modifier.width(76.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SelectionContainer(modifier = Modifier.weight(1f)) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun OperationProgressDialog(
    progress: NetworkBrowseProgress,
) {
    val title = when (progress) {
        is NetworkBrowseProgress.Delete -> stringResource(R.string.browse_deleting_title)
        is NetworkBrowseProgress.Move -> stringResource(R.string.browse_moving_title)
    }
    val completed = when (progress) {
        is NetworkBrowseProgress.Delete -> progress.completed
        is NetworkBrowseProgress.Move -> progress.completed
    }
    val total = when (progress) {
        is NetworkBrowseProgress.Delete -> progress.total
        is NetworkBrowseProgress.Move -> progress.total
    }
    NextDialog(
        onDismissRequest = {},
        title = { Text(title) },
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LinearProgressIndicator(
                    progress = { if (total > 0) completed.toFloat() / total else 0f },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.browse_progress_count, completed, total),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {},
        dialogProperties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    )
}

private fun formatFileSize(bytes: Long): String {
    if (bytes < 0) return "—"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024.0 && index < units.lastIndex) {
        value /= 1024.0
        index++
    }
    return if (index == 0) {
        "${bytes} ${units[index]}"
    } else {
        String.format(Locale.US, "%.1f %s", value, units[index])
    }
}
