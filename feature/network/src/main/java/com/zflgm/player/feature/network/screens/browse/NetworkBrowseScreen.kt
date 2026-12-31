package com.zflgm.player.feature.network.screens.browse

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    val visibleFiles = remember(state.files, state.filter) {
        filterNetworkFiles(state.files, state.filter)
    }

    Scaffold(
        topBar = {
            NextTopAppBar(
                title = state.title,
                navigationIcon = {
                    FilledTonalIconButton(onClick = { onAction(NetworkBrowseAction.NavigateUp) }, modifier = Modifier.tvFocusRing()) {
                        Icon(
                            imageVector = NextIcons.ArrowBack,
                            contentDescription = stringResource(R.string.navigate_up),
                        )
                    }
                },
                actions = {
                    if (!state.isLoading && state.error == null) {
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
                                onClick = { onAction(NetworkBrowseAction.TogglePinFolder) },
                                modifier = Modifier.tvFocusRing(),
                            ) {
                                Icon(
                                    NextIcons.PushPin,
                                    contentDescription = stringResource(
                                        if (state.isCurrentPinned) R.string.unpin_folder_from_home else R.string.pin_folder_to_home,
                                    ),
                                    tint = if (state.isCurrentPinned) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        LocalContentColor.current
                                    },
                                )
                            }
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
                    .padding(scaffoldPadding.copy(bottom = 0.dp))
                    .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .background(MaterialTheme.colorScheme.background)

                Column(modifier = containerModifier) {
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
                                    bottom = scaffoldPadding.calculateBottomPadding() + 16.dp,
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
                                        onClick = {
                                            when {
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
            }
        }
    }

    state.snapshot?.let { snapshot ->
        SnapshotPlaylistDialog(
            snapshot = snapshot,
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
        }
        Text(
            text = file.name,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
            color = if (isRecentlyPlayed) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        )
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
