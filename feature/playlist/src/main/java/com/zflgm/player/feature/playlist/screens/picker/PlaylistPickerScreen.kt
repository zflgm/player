package com.zflgm.player.feature.playlist.screens.picker

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.NetworkVideoPoster
import com.zflgm.player.core.media.network.isNetworkVideoFile
import com.zflgm.player.core.model.NetworkConnection
import com.zflgm.player.core.model.PlaylistMediaKind
import com.zflgm.player.core.model.Video
import com.zflgm.player.core.model.playlistMediaKind
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.components.LocalNavigationBottomPadding
import com.zflgm.player.core.ui.components.NextTopAppBar
import com.zflgm.player.core.ui.components.tvFocusRing
import com.zflgm.player.core.ui.designsystem.NextIcons

@Composable
fun PlaylistPickerScreen(
    viewModel: PlaylistPickerViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    PlaylistPickerScreenContent(
        state = state,
        onAction = viewModel::onAction,
    )
}

@Composable
internal fun PlaylistPickerScreenContent(
    state: PlaylistPickerUiState,
    onAction: (PlaylistPickerUiAction) -> Unit = {},
) {
    val isCreate = state.playlistId == null
    val navigationBottomPadding = LocalNavigationBottomPadding.current
    val title = if (isCreate) {
        stringResource(R.string.picker_create_title)
    } else {
        stringResource(R.string.picker_add_title, state.playlistName.ifBlank { stringResource(R.string.playlists) })
    }

    BackHandler(enabled = state.browse != null && !state.isSaving) {
        onAction(PlaylistPickerUiAction.OnBrowseUp)
    }

    Scaffold(
        topBar = {
            NextTopAppBar(
                title = {
                    Text(
                        text = title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Bold,
                    )
                },
                navigationIcon = {
                    FilledTonalIconButton(
                        onClick = {
                            if (state.browse != null) {
                                onAction(PlaylistPickerUiAction.OnBrowseUp)
                            } else {
                                onAction(PlaylistPickerUiAction.OnNavigateUp)
                            }
                        },
                        enabled = !state.isSaving,
                        modifier = Modifier.tvFocusRing(),
                    ) {
                        Icon(
                            imageVector = NextIcons.ArrowBack,
                            contentDescription = stringResource(R.string.navigate_up),
                        )
                    }
                },
            )
        },
        bottomBar = {
            PickerBottomBar(
                state = state,
                navigationBottomPadding = navigationBottomPadding,
                onAction = onAction,
            )
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) { scaffoldPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(scaffoldPadding),
        ) {
            PickerTabSwitcher(
                state = state,
                onAction = onAction,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 8.dp),
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, bottom = 10.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.background),
            ) {
                when (state.tab) {
                    PickerTab.LOCAL -> LocalVideoGrid(state, onAction)
                    PickerTab.NETWORK -> NetworkFolderPicker(state, onAction)
                }
            }
        }
    }
}

@Composable
private fun PickerTabSwitcher(
    state: PlaylistPickerUiState,
    onAction: (PlaylistPickerUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val localSelected = state.localVideos.count { it.uriString in state.selection }
    val networkSelected = state.selection.size - localSelected
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PickerTabButton(
                selected = state.tab == PickerTab.LOCAL,
                icon = NextIcons.Video,
                label = stringResource(R.string.picker_tab_local),
                count = localSelected,
                onClick = { onAction(PlaylistPickerUiAction.OnTabChange(PickerTab.LOCAL)) },
                modifier = Modifier.weight(1f),
            )
            PickerTabButton(
                selected = state.tab == PickerTab.NETWORK,
                icon = NextIcons.Folder,
                label = stringResource(R.string.picker_tab_network),
                count = networkSelected,
                onClick = { onAction(PlaylistPickerUiAction.OnTabChange(PickerTab.NETWORK)) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PickerTabButton(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val content = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = container,
        contentColor = content,
        modifier = modifier
            .height(46.dp)
            .tvFocusRing(shape = RoundedCornerShape(12.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
            if (count > 0) {
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = CircleShape,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                ) {
                    Text(
                        text = count.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalVideoGrid(
    state: PlaylistPickerUiState,
    onAction: (PlaylistPickerUiAction) -> Unit,
) {
    if (state.localVideos.isEmpty()) {
        EmptyState(
            icon = NextIcons.Video,
            message = stringResource(R.string.picker_local_empty),
            actionLabel = stringResource(R.string.picker_go_network),
            onAction = { onAction(PlaylistPickerUiAction.OnTabChange(PickerTab.NETWORK)) },
        )
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 184.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        gridItems(state.localVideos, key = { it.uriString }) { video ->
            PickerMediaCard(
                model = video.uriString,
                title = video.displayName,
                subtitle = video.formattedDuration.ifBlank { null },
                isImage = false,
                selected = video.uriString in state.selection,
                alreadyAdded = video.uriString in state.existingUris,
                onClick = { onAction(PlaylistPickerUiAction.OnToggleLocalVideo(video.uriString)) },
            )
        }
    }
}

@Composable
private fun NetworkFolderPicker(
    state: PlaylistPickerUiState,
    onAction: (PlaylistPickerUiAction) -> Unit,
) {
    val browse = state.browse
    if (browse == null) {
        NetworkConnectionList(state, onAction)
        return
    }
    Column(modifier = Modifier.fillMaxSize()) {
        PickerPathBar(browse = browse, onAction = onAction)
        when {
            browse.isLoading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            browse.error != null -> {
                val connection = state.connections.firstOrNull { it.id == browse.connectionId }
                EmptyState(
                    icon = NextIcons.FolderOff,
                    message = browse.error.orEmpty(),
                    actionLabel = if (connection != null) stringResource(R.string.retry) else null,
                    onAction = { connection?.let { onAction(PlaylistPickerUiAction.OnOpenConnection(it)) } },
                )
            }

            else -> {
                if (browse.folders.isEmpty() && browse.files.isEmpty()) {
                    EmptyState(
                        icon = NextIcons.FolderOff,
                        message = stringResource(R.string.picker_folder_empty),
                    )
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 184.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        gridItems(browse.folders, key = { "dir:${it.path}" }) { folder ->
                            PickerFolderCard(
                                name = folder.name,
                                alreadyAdded = folder.path in browse.alreadyAddedFolders,
                                onClick = { onAction(PlaylistPickerUiAction.OnOpenFolder(folder)) },
                            )
                        }
                        gridItems(browse.files, key = { "file:${it.file.path}" }) { file ->
                            val isNetworkVideo = remember(file.uri, file.isImage) {
                                if (file.isImage) {
                                    false
                                } else {
                                    val uri = Uri.parse(file.uri)
                                    NetworkUri.isNetworkUri(uri) && isNetworkVideoFile(uri.lastPathSegment.orEmpty())
                                }
                            }
                            PickerMediaCard(
                                model = if (isNetworkVideo) NetworkVideoPoster.requestUri(file.uri) else file.uri,
                                title = file.file.name,
                                subtitle = null,
                                isImage = file.isImage,
                                selected = file.uri in state.selection,
                                alreadyAdded = file.uri in state.existingUris,
                                onClick = { onAction(PlaylistPickerUiAction.OnToggleNetworkFile(file.uri)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerPathBar(
    browse: PickerBrowseState,
    onAction: (PlaylistPickerUiAction) -> Unit,
) {
    val folderPath = browse.pathStack.lastOrNull().orEmpty().trimEnd('/')
    val segments = remember(folderPath) {
        folderPath.split('/').filter(String::isNotBlank)
    }
    val atRoot = segments.isEmpty()
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = NextIcons.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = browse.connectionName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (atRoot) FontWeight.Bold else FontWeight.Medium,
                    color = if (atRoot) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                )
                segments.forEachIndexed { index, segment ->
                    Text(
                        text = "  ›  ",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                    )
                    val isLast = index == segments.lastIndex
                    Text(
                        text = segment,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (isLast) FontWeight.Bold else FontWeight.Normal,
                        color = if (isLast) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                onClick = { onAction(PlaylistPickerUiAction.OnToggleRecursive) },
                shape = RoundedCornerShape(50),
                color = if (browse.recursive) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                contentColor = if (browse.recursive) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(50)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (browse.recursive) {
                        Icon(
                            imageVector = NextIcons.Check,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = stringResource(R.string.picker_recursive_short),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun NetworkConnectionList(
    state: PlaylistPickerUiState,
    onAction: (PlaylistPickerUiAction) -> Unit,
) {
    if (state.connections.isEmpty()) {
        EmptyState(
            icon = NextIcons.Network,
            message = stringResource(R.string.picker_network_empty),
        )
        return
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = stringResource(R.string.picker_network_connections),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 6.dp),
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(state.connections, key = { it.id }) { connection ->
                ConnectionRow(
                    connection = connection,
                    onClick = { onAction(PlaylistPickerUiAction.OnOpenConnection(connection)) },
                )
            }
        }
    }
}

@Composable
private fun ConnectionRow(
    connection: NetworkConnection,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusRing(shape = RoundedCornerShape(16.dp)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = NextIcons.Storage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = connection.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = connection.host,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = NextIcons.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PickerFolderCard(
    name: String,
    alreadyAdded: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        onClick = onClick,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusRing(shape = shape)
            .alpha(if (alreadyAdded) 0.55f else 1f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = NextIcons.Folder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                )
                if (alreadyAdded) {
                    Text(
                        text = stringResource(R.string.already_added),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (!alreadyAdded) {
                Icon(
                    imageVector = NextIcons.ArrowForward,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun PickerMediaCard(
    model: Any,
    title: String,
    subtitle: String?,
    isImage: Boolean,
    selected: Boolean,
    alreadyAdded: Boolean,
    onClick: () -> Unit,
) {
    val coverShape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .tvFocusRing(shape = coverShape)
            .clickable(enabled = !alreadyAdded, onClick = onClick)
            .alpha(if (alreadyAdded) 0.55f else 1f),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 10f)
                .clip(coverShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .then(
                    if (selected) {
                        Modifier.border(2.dp, MaterialTheme.colorScheme.primary, coverShape)
                    } else {
                        Modifier
                    },
                ),
        ) {
            Icon(
                imageVector = if (isImage) NextIcons.Image else NextIcons.Video,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxSize(0.42f),
            )
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (alreadyAdded) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.62f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = stringResource(R.string.already_added),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            Color.Black.copy(alpha = 0.38f)
                        },
                    )
                    .then(
                        if (selected) {
                            Modifier
                        } else {
                            Modifier.border(1.5.dp, Color.White.copy(alpha = 0.9f), CircleShape)
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        imageVector = NextIcons.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        Text(
            text = title,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleSmall,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun EmptyState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    message: String,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.size(56.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (actionLabel != null) {
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun PickerBottomBar(
    state: PlaylistPickerUiState,
    navigationBottomPadding: androidx.compose.ui.unit.Dp,
    onAction: (PlaylistPickerUiAction) -> Unit,
) {
    val isCreate = state.playlistId == null
    val selected = state.selection
    val browse = state.browse
    val inNetworkFolder = state.tab == PickerTab.NETWORK && browse != null
    val breakdown = remember(selected) {
        var images = 0
        var videos = 0
        selected.forEach { uri ->
            if (playlistMediaKind(uri) == PlaylistMediaKind.IMAGE) images++ else videos++
        }
        videos to images
    }
    val createName = state.playlistName.trim().ifBlank {
        stringResource(R.string.picker_default_name)
    }
    val confirmEnabled = !state.isSaving && selected.isNotEmpty()
    val folderActionEnabled = inNetworkFolder && browse != null &&
        !browse.isLoading && !browse.isAddingFolder && browse.error == null && !state.isSaving
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 20.dp,
                    end = 20.dp,
                    top = 8.dp,
                    bottom = navigationBottomPadding + 10.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (selected.isEmpty()) {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                },
            ) {
                Text(
                    text = stringResource(R.string.picker_selected_summary, selected.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected.isEmpty()) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            if (selected.isNotEmpty()) {
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(
                        R.string.picker_selected_breakdown,
                        breakdown.first,
                        breakdown.second,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.weight(1f))
            if (selected.isNotEmpty()) {
                TextButton(
                    onClick = { onAction(PlaylistPickerUiAction.OnClearSelection) },
                    enabled = !state.isSaving,
                ) {
                    Text(stringResource(R.string.picker_clear_selection))
                }
                Spacer(Modifier.width(4.dp))
            }
            if (inNetworkFolder && browse != null) {
                OutlinedButton(
                    onClick = { onAction(PlaylistPickerUiAction.OnAddCurrentFolder) },
                    enabled = folderActionEnabled,
                    modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(22.dp)),
                ) {
                    if (browse.isAddingFolder) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(
                            imageVector = NextIcons.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(stringResource(R.string.picker_add_this_folder))
                }
                Spacer(Modifier.width(10.dp))
            }
            Button(
                onClick = { onAction(PlaylistPickerUiAction.OnConfirm) },
                enabled = confirmEnabled,
                modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(22.dp)),
            ) {
                if (state.isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                } else {
                    Icon(
                        imageVector = if (isCreate) NextIcons.Add else NextIcons.PlaylistAdd,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = if (isCreate) {
                        stringResource(R.string.picker_create_named, createName, selected.size)
                    } else {
                        stringResource(
                            R.string.picker_add_confirm,
                            state.playlistName.ifBlank { stringResource(R.string.playlists) },
                            selected.size,
                        )
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 280.dp),
                )
            }
        }
    }
}
