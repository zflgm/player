package com.zflgm.player.feature.network.screens.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import com.zflgm.player.core.ui.extensions.copy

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
    val hasVideos = state.files.any { !it.isDirectory && isNetworkVideoFile(it.name) }
    val canSnapshot = state.files.any {
        it.isDirectory || isNetworkVideoFile(it.name) || isNetworkImageFile(it.name)
    }
    val hasMedia = state.files.any { !it.isDirectory }
    val visibleFiles = remember(state.files, state.filter) {
        filterNetworkFiles(state.files, state.filter)
    }
    val visibleMediaPaths = remember(visibleFiles) { visibleFiles.filterNot { it.isDirectory }.map { it.path } }
    val allVisibleSelected = visibleMediaPaths.isNotEmpty() && visibleMediaPaths.all { it in state.selectedPaths }

    BackHandler(enabled = state.isSelectionMode) {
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
                        if (hasMedia) {
                            FilledTonalIconButton(
                                onClick = { onAction(NetworkBrowseAction.SelectAllFiles) },
                                modifier = Modifier.tvFocusRing(),
                            ) {
                                Icon(
                                    imageVector = if (allVisibleSelected) NextIcons.DeselectAll else NextIcons.SelectAll,
                                    contentDescription = stringResource(
                                        if (allVisibleSelected) R.string.deselect_all else R.string.select_all,
                                    ),
                                )
                            }
                        }
                    } else if (!state.isLoading && state.error == null) {
                        if (hasVideos) {
                            FilledTonalIconButton(
                                onClick = { onAction(NetworkBrowseAction.PlayAll) },
                                modifier = Modifier.tvFocusRing(),
                            ) {
                                Icon(NextIcons.Play, contentDescription = stringResource(R.string.play_all))
                            }
                        }
                        if (canSnapshot) {
                            FilledTonalIconButton(
                                onClick = { onAction(NetworkBrowseAction.ShowSnapshotDialog) },
                                modifier = Modifier.tvFocusRing(),
                            ) {
                                Icon(
                                    NextIcons.PlaylistAdd,
                                    contentDescription = stringResource(R.string.create_playlist_from_folder),
                                )
                            }
                        }
                        if (hasMedia) {
                            FilledTonalIconButton(
                                onClick = { onAction(NetworkBrowseAction.ToggleSelectionMode) },
                                modifier = Modifier.tvFocusRing(),
                            ) {
                                Icon(
                                    imageVector = NextIcons.CheckBox,
                                    contentDescription = stringResource(R.string.browse_select_items),
                                )
                            }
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
                val selectedCount = state.selectedPaths.size
                val selectedVideoCount = state.files.count {
                    !it.isDirectory && it.path in state.selectedPaths && isNetworkVideoFile(it.name)
                }
                val containerModifier = Modifier
                    .fillMaxSize()
                    .padding(scaffoldPadding.copy(bottom = 0.dp))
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
                                columns = GridCells.Adaptive(minSize = 128.dp),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .tvListFocus(),
                                contentPadding = PaddingValues(
                                    start = 10.dp,
                                    end = 10.dp,
                                    top = 8.dp,
                                    bottom = scaffoldPadding.calculateBottomPadding() + if (selectedCount > 0) 96.dp else 16.dp,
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
                                                state.isSelectionMode && !file.isDirectory ->
                                                    onAction(NetworkBrowseAction.ToggleFileSelection(file))

                                                file.isDirectory -> onAction(NetworkBrowseAction.OpenFolder(file))
                                                isNetworkImageFile(file.name) -> onAction(NetworkBrowseAction.OpenImage(file))
                                                else -> onAction(NetworkBrowseAction.PlayVideo(file))
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                if (state.addToPlaylist == null && state.isSelectionMode && selectedCount > 0) {
                    BrowseSelectionBar(
                        selectedCount = selectedCount,
                        videoCount = selectedVideoCount,
                        imageCount = selectedCount - selectedVideoCount,
                        onAdd = { onAction(NetworkBrowseAction.ShowAddToPlaylist) },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = scaffoldPadding.calculateBottomPadding() + 18.dp),
                    )
                }
                }
            }
        }
    }

    state.snapshot?.let { snapshot ->
        SnapshotPlaylistDialog(
            snapshot = snapshot,
            onAction = onAction,
        )
    }

    state.addToPlaylist?.let { add ->
        val selectedCount = state.selectedPaths.size
        val selectedVideos = state.files.count {
            !it.isDirectory && it.path in state.selectedPaths && isNetworkVideoFile(it.name)
        }
        BrowseAddToPlaylistSheet(
            add = add,
            selectedCount = selectedCount,
            videoCount = selectedVideos,
            imageCount = selectedCount - selectedVideos,
            onAction = onAction,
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

@Composable
private fun NetworkMediaGridItem(
    file: NetworkFile,
    connection: NetworkConnection?,
    isRecentlyPlayed: Boolean,
    playedPercentage: Float?,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val thumbnailShape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .clip(thumbnailShape)
            .clickable(onClick = onClick),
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
            if (selectionMode && !file.isDirectory) {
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
    selectedCount: Int,
    videoCount: Int,
    imageCount: Int,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 22.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = stringResource(R.string.picker_selected_summary, selectedCount),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.picker_selected_breakdown, videoCount, imageCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onClick = onAdd, shape = RoundedCornerShape(22.dp)) {
                Text(stringResource(R.string.add_to_playlist))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowseAddToPlaylistSheet(
    add: BrowseAddToPlaylistState,
    selectedCount: Int,
    videoCount: Int,
    imageCount: Int,
    onAction: (NetworkBrowseAction) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = { onAction(NetworkBrowseAction.DismissAddToPlaylist) },
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !add.isSaving),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.add_to_playlist),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = stringResource(R.string.browse_add_subtitle, selectedCount) +
                    " · " + stringResource(R.string.picker_selected_breakdown, videoCount, imageCount),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            BrowsePlaylistTargetRow(
                selected = add.selectedTargetId == null,
                title = stringResource(R.string.create_new_playlist),
                subtitle = null,
                enabled = !add.isSaving,
                onClick = { onAction(NetworkBrowseAction.SelectAddTarget(null)) },
            )
            if (add.selectedTargetId == null) {
                NextOutlinedTextField(
                    value = add.newPlaylistName,
                    onValueChange = { onAction(NetworkBrowseAction.UpdateNewPlaylistName(it)) },
                    label = { Text(stringResource(R.string.playlist_name)) },
                    placeholder = { Text(stringResource(R.string.picker_name_hint)) },
                    enabled = !add.isSaving,
                    isError = add.nameError,
                    supportingText = {
                        if (add.nameError) {
                            Text(stringResource(R.string.picker_name_required))
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (add.targets.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.browse_existing_playlists),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(add.targets, key = { target -> target.id }) { target ->
                        BrowsePlaylistTargetRow(
                            selected = add.selectedTargetId == target.id,
                            title = target.name,
                            subtitle = pluralStringResource(
                                R.plurals.playlist_video_count,
                                target.itemCount,
                                target.itemCount,
                            ),
                            enabled = !add.isSaving,
                            onClick = { onAction(NetworkBrowseAction.SelectAddTarget(target.id)) },
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    enabled = !add.isSaving,
                    onClick = { onAction(NetworkBrowseAction.DismissAddToPlaylist) },
                ) {
                    Text(stringResource(R.string.cancel))
                }
                Spacer(Modifier.size(8.dp))
                Button(
                    enabled = !add.isSaving,
                    onClick = { onAction(NetworkBrowseAction.ConfirmAddToPlaylist) },
                ) {
                    if (add.isSaving) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.size(8.dp))
                    }
                    val label = if (add.selectedTargetId == null) {
                        stringResource(R.string.picker_create_confirm, selectedCount)
                    } else {
                        val targetName = add.targets.firstOrNull { it.id == add.selectedTargetId }?.name.orEmpty()
                        stringResource(R.string.picker_add_confirm, targetName, selectedCount)
                    }
                    Text(label)
                }
            }
        }
    }
}

@Composable
private fun BrowsePlaylistTargetRow(
    selected: Boolean,
    title: String,
    subtitle: String?,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Column(
            modifier = Modifier.padding(start = 8.dp).weight(1f),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SnapshotPlaylistDialog(
    snapshot: NetworkSnapshotState,
    onAction: (NetworkBrowseAction) -> Unit,
) {
    val ask = snapshot as? NetworkSnapshotState.Ask
    val seedName = ask?.suggestedName.orEmpty()
    var name by rememberSaveable(seedName) { mutableStateOf(seedName) }
    val isBuilding = snapshot is NetworkSnapshotState.Building
    val targetId = ask?.targetId

    NextDialog(
        onDismissRequest = { onAction(NetworkBrowseAction.DismissSnapshotDialog) },
        title = { Text(stringResource(R.string.create_playlist_from_folder)) },
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isBuilding) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LinearProgressIndicator()
                        Text(
                            text = stringResource(
                                R.string.scanning_folder_videos,
                                (snapshot as NetworkSnapshotState.Building).discovered,
                            ),
                        )
                    }
                } else {
                    SnapshotTargetRow(
                        selected = targetId == null,
                        title = stringResource(R.string.create_new_playlist),
                        onClick = { onAction(NetworkBrowseAction.SelectSnapshotTarget(null)) },
                    )
                    if (!ask?.targets.isNullOrEmpty()) {
                        LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                            items(ask?.targets.orEmpty(), key = NetworkPlaylistTarget::id) { target ->
                                SnapshotTargetRow(
                                    selected = targetId == target.id,
                                    title = target.name,
                                    supporting = pluralStringResource(
                                        R.plurals.playlist_video_count,
                                        target.itemCount,
                                        target.itemCount,
                                    ),
                                    onClick = { onAction(NetworkBrowseAction.SelectSnapshotTarget(target.id)) },
                                )
                            }
                        }
                    }
                    if (targetId == null) {
                        NextOutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.playlist_name)) },
                            singleLine = true,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.include_subfolders),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Switch(
                            checked = ask?.recursive == true,
                            onCheckedChange = { onAction(NetworkBrowseAction.ToggleSubfolders) },
                            enabled = ask?.subfoldersRequired != true,
                        )
                    }
                    if (ask?.subfoldersRequired == true) {
                        Text(
                            text = stringResource(R.string.subfolders_required_hint),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (ask?.failed == true) {
                        DialogMessage(stringResource(R.string.snapshot_scan_failed))
                    }
                    if (ask?.emptyResult == true) {
                        DialogMessage(stringResource(R.string.snapshot_scan_empty))
                    }
                }
            }
        },
        confirmButton = {
            if (isBuilding) {
                TextButton(onClick = { onAction(NetworkBrowseAction.DismissSnapshotDialog) }) {
                    Text(stringResource(R.string.cancel))
                }
            } else {
                TextButton(
                    onClick = {
                        onAction(
                            NetworkBrowseAction.CreateSnapshot(
                                name = name.trim(),
                                recursive = ask?.recursive == true,
                            ),
                        )
                    },
                    enabled = targetId != null || name.isNotBlank(),
                ) {
                    Text(stringResource(if (targetId == null) R.string.create else R.string.add))
                }
            }
        },
        dismissButton = {
            if (!isBuilding) {
                TextButton(onClick = { onAction(NetworkBrowseAction.DismissSnapshotDialog) }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        },
    )
}

@Composable
private fun SnapshotTargetRow(
    selected: Boolean,
    title: String,
    onClick: () -> Unit,
    supporting: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            if (supporting != null) {
                Text(
                    text = supporting,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DialogMessage(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
    )
}
