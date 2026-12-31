package com.zflgm.player.feature.playlist.screens.detail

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.zflgm.player.core.common.extensions.isTelevision
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.NetworkVideoPoster
import com.zflgm.player.core.media.network.isNetworkVideoFile
import com.zflgm.player.core.model.Playlist
import com.zflgm.player.core.model.PlaylistItem
import com.zflgm.player.core.model.PlaylistItemSortMode
import com.zflgm.player.core.model.PlaylistType
import com.zflgm.player.core.model.isImage
import com.zflgm.player.core.model.isVideo
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.base.DataState
import com.zflgm.player.core.ui.components.LocalNavigationBottomPadding
import com.zflgm.player.core.ui.components.NextDialog
import com.zflgm.player.core.ui.components.NextOutlinedTextField
import com.zflgm.player.core.ui.components.NextTopAppBar
import com.zflgm.player.core.ui.components.rememberTvListFocusRequester
import com.zflgm.player.core.ui.components.tvFocusRing
import com.zflgm.player.core.ui.components.tvListFocus
import com.zflgm.player.core.ui.designsystem.NextIcons
import com.zflgm.player.core.ui.extensions.copy
import java.text.DateFormat
import java.util.Date
import sh.calvin.reorderable.DragGestureDetector
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

@Composable
fun PlaylistDetailScreen(
    viewModel: PlaylistDetailViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    PlaylistDetailScreenContent(
        state = state,
        onAction = viewModel::onAction,
    )
}

@Composable
internal fun PlaylistDetailScreenContent(
    state: PlaylistDetailUiState,
    onAction: (PlaylistDetailUiAction) -> Unit = {},
) {
    val isTv = LocalContext.current.isTelevision
    val navigationBottomPadding = LocalNavigationBottomPadding.current
    val playlist = (state.playlistDataState as? DataState.Success)?.value
    val playlistItems = playlist?.items.orEmpty()
    val videoUris = remember(playlistItems) {
        playlistItems.filter { it.isVideo }.map { it.uri.toUri() }
    }
    val groups = remember(playlistItems) {
        playlistItems
            .mapNotNull { it.groupTitle?.takeIf(String::isNotBlank) }
            .distinct()
            .sorted()
    }
    val playbackStartUri = playlist?.lastPlayedItem
        ?.uri
        ?.toUri()
        ?: videoUris.firstOrNull()
    var sortMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var groupMenuExpanded by rememberSaveable { mutableStateOf(false) }
    val searchFocusRequester = remember { FocusRequester() }
    val contentFocusRequester = rememberTvListFocusRequester()
    val keyboardController = LocalSoftwareKeyboardController.current
    val exitSearch: () -> Unit = {
        onAction(PlaylistDetailUiAction.OnCloseSearchClick)
        keyboardController?.hide()
    }

    LaunchedEffect(state.isSearching) {
        if (state.isSearching) searchFocusRequester.requestFocus()
    }
    BackHandler(enabled = state.isSearching, onBack = exitSearch)

    Scaffold(
        topBar = {
            NextTopAppBar(
                title = {
                    if (state.isSearching) {
                        NextOutlinedTextField(
                            value = state.searchQuery,
                            onValueChange = {
                                onAction(PlaylistDetailUiAction.OnSearchQueryChange(it))
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(searchFocusRequester)
                                .tvFocusRing(shape = CircleShape),
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.search_playlist),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingIcon = {
                                IconButton(onClick = exitSearch) {
                                    Icon(
                                        imageVector = NextIcons.Close,
                                        contentDescription = stringResource(R.string.close_search),
                                    )
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = { keyboardController?.hide() },
                            ),
                            shape = CircleShape,
                            colors = OutlinedTextFieldDefaults.colors(
                                unfocusedBorderColor = Color.Transparent,
                                focusedBorderColor = Color.Transparent,
                                errorBorderColor = Color.Transparent,
                                disabledBorderColor = Color.Transparent,
                            ),
                        )
                    } else {
                        Text(
                            text = playlist?.name.orEmpty(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
                navigationIcon = {
                    FilledTonalIconButton(
                        onClick = {
                            onAction(PlaylistDetailUiAction.OnNavigateUpClick)
                        },
                        modifier = Modifier.tvFocusRing(),
                    ) {
                        Icon(
                            imageVector = NextIcons.ArrowBack,
                            contentDescription = stringResource(R.string.navigate_up),
                        )
                    }
                },
                actions = {
                    if (!state.isSearching) {
                        if (groups.size > 1 && playlist != null) {
                            Box {
                                IconButton(
                                    onClick = { groupMenuExpanded = true },
                                    modifier = Modifier.tvFocusRing(),
                                ) {
                                    Icon(
                                        imageVector = NextIcons.Style,
                                        contentDescription = stringResource(R.string.filter_by_group),
                                    )
                                }
                                DropdownMenu(
                                    expanded = groupMenuExpanded,
                                    onDismissRequest = { groupMenuExpanded = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.all_groups)) },
                                        onClick = {
                                            groupMenuExpanded = false
                                            onAction(PlaylistDetailUiAction.OnSelectGroup(null))
                                        },
                                    )
                                    groups.forEach { group ->
                                        DropdownMenuItem(
                                            text = { Text(group) },
                                            onClick = {
                                                groupMenuExpanded = false
                                                onAction(PlaylistDetailUiAction.OnSelectGroup(group))
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        if (playlist != null && playlist.isOrderEditable && playlist.items.size > 1) {
                            val hasDuration = playlist.items.hasSortableDuration()
                            Box {
                                IconButton(
                                    onClick = { sortMenuExpanded = true },
                                    enabled = !state.updateActionState.isRunning,
                                    modifier = Modifier.tvFocusRing(),
                                ) {
                                    Icon(
                                        imageVector = NextIcons.Sort,
                                        contentDescription = stringResource(R.string.sort_playlist),
                                    )
                                }
                                DropdownMenu(
                                    expanded = sortMenuExpanded,
                                    onDismissRequest = { sortMenuExpanded = false },
                                ) {
                                    // The menu is a state picker, not a set of fire-and-forget
                                    // actions: it says which ordering the list is kept in.
                                    val currentSort = playlist.itemSort
                                    PlaylistSort.entries
                                        .filter { it.showsFor(hasDuration) }
                                        .forEach { sort ->
                                            DropdownMenuItem(
                                                text = { Text(stringResource(sort.labelRes)) },
                                                leadingIcon = {
                                                    if (sort.toItemSortMode() == currentSort) {
                                                        Icon(
                                                            imageVector = NextIcons.Check,
                                                            contentDescription = null,
                                                        )
                                                    } else {
                                                        Spacer(Modifier.size(24.dp))
                                                    }
                                                },
                                                onClick = {
                                                    sortMenuExpanded = false
                                                    onAction(PlaylistDetailUiAction.SortBy(sort))
                                                },
                                            )
                                        }
                                    DropdownMenuItem(
                                        text = {
                                            Text(stringResource(R.string.sort_custom_order))
                                        },
                                        leadingIcon = {
                                            if (currentSort == PlaylistItemSortMode.CUSTOM) {
                                                Icon(
                                                    imageVector = NextIcons.Check,
                                                    contentDescription = null,
                                                )
                                            } else {
                                                Spacer(Modifier.size(24.dp))
                                            }
                                        },
                                        onClick = {
                                            sortMenuExpanded = false
                                            onAction(PlaylistDetailUiAction.UseCustomOrder)
                                        },
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = {
                                onAction(PlaylistDetailUiAction.OnSearchClick)
                            },
                            enabled = playlist != null,
                            modifier = Modifier.tvFocusRing(),
                        ) {
                            Icon(
                                imageVector = NextIcons.Search,
                                contentDescription = stringResource(R.string.search),
                            )
                        }
                        // Secondary actions live in one place; the bar keeps the things people
                        // reach for (search and the item sort menu).
                        var moreExpanded by rememberSaveable { mutableStateOf(false) }
                        Box {
                            IconButton(
                                onClick = { moreExpanded = true },
                                modifier = Modifier.tvFocusRing(),
                            ) {
                                Icon(
                                    imageVector = NextIcons.MoreVert,
                                    contentDescription = stringResource(R.string.more),
                                )
                            }
                            DropdownMenu(
                                expanded = moreExpanded,
                                onDismissRequest = { moreExpanded = false },
                            ) {
                        if (playlist != null && playlist.isOrderEditable) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.reorder_playlist)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = NextIcons.Reorder,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    moreExpanded = false
                                    onAction(PlaylistDetailUiAction.OnToggleReorderMode)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.playlist_manage)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = NextIcons.DeleteSweep,
                                        contentDescription = null,
                                    )
                                },
                                onClick = {
                                    moreExpanded = false
                                    onAction(PlaylistDetailUiAction.OnToggleManageMode)
                                },
                            )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.playlist_export)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = NextIcons.FileOpen,
                                                contentDescription = null,
                                            )
                                        },
                                        onClick = {
                                            moreExpanded = false
                                            onAction(PlaylistDetailUiAction.ExportM3U)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.add_to_playlist)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = NextIcons.PlaylistAdd,
                                                contentDescription = null,
                                            )
                                        },
                                        enabled = !state.updateActionState.isRunning,
                                        onClick = {
                                            moreExpanded = false
                                            onAction(PlaylistDetailUiAction.OnShowAddSheet)
                                        },
                                    )
                                }
                                if (state.canRefresh) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.refresh_playlist)) },
                                        leadingIcon = {
                                            if (state.isRefreshing) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(24.dp),
                                                    strokeWidth = 2.dp,
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = NextIcons.Update,
                                                    contentDescription = null,
                                                )
                                            }
                                        },
                                        enabled = !state.isRefreshing,
                                        onClick = {
                                            moreExpanded = false
                                            onAction(PlaylistDetailUiAction.Refresh)
                                        },
                                    )
                                }
                            }
                        }
                        FilledTonalButton(
                            onClick = { onAction(PlaylistDetailUiAction.OnShowAddSheet) },
                            enabled = playlist != null && !state.updateActionState.isRunning,
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .tvFocusRing(shape = RoundedCornerShape(20.dp)),
                        ) {
                            Icon(
                                imageVector = NextIcons.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.size(6.dp))
                            Text(stringResource(R.string.add))
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            if (!state.isSearching && playbackStartUri != null) {
                ExtendedFloatingActionButton(
                    onClick = {
                        onAction(
                            PlaylistDetailUiAction.OnPlay(playbackStartUri),
                        )
                    },
                    icon = {
                        Icon(
                            imageVector = NextIcons.Play,
                            contentDescription = stringResource(R.string.play),
                        )
                    },
                    text = {
                        Text(
                            text = stringResource(
                                if (playlist?.lastPlayedItem != null) {
                                    R.string.continue_playback
                                } else {
                                    R.string.play_all
                                },
                            ),
                        )
                    },
                    modifier = Modifier
                        .padding(bottom = navigationBottomPadding)
                        .tvFocusRing(shape = MaterialTheme.shapes.large)
                        .focusProperties { if (isTv) up = contentFocusRequester },
                    shape = MaterialTheme.shapes.large,
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) { scaffoldPadding ->
        val containerModifier = Modifier
            .fillMaxSize()
            .padding(scaffoldPadding.copy(bottom = 0.dp))
            .background(MaterialTheme.colorScheme.background)

        when (state.playlistDataState) {
            DataState.Loading ->
                Box(containerModifier, contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }

            is DataState.Error -> PlaylistUnavailable(containerModifier)

            is DataState.Success -> {
                if (playlist == null) {
                    PlaylistUnavailable(containerModifier)
                } else {
                    val content: @Composable (Modifier) -> Unit = { modifier ->
                        PlaylistDetailContent(
                            playlist = playlist,
                            contentFocusRequester = contentFocusRequester,
                            isTv = isTv,
                            searchQuery = state.searchQuery,
                            isManaging = state.isManaging,
                            isReordering = state.isReordering,
                            selectedUris = state.selectedUris,
                            copyTargets = state.copyTargets,
                            selectedGroup = state.selectedGroup,
                            undoAvailable = state.undo != null,
                            showPlayFab = !state.isSearching && playbackStartUri != null,
                            actionsEnabled = !state.updateActionState.isRunning,
                            scaffoldPadding = scaffoldPadding,
                            navigationBottomPadding = navigationBottomPadding,
                            onAction = onAction,
                            modifier = modifier,
                        )
                    }
                    if (playlist.type == PlaylistType.LOCAL) {
                        content(containerModifier)
                    } else {
                        PullToRefreshBox(
                            isRefreshing = state.isRefreshing,
                            onRefresh = { onAction(PlaylistDetailUiAction.Refresh) },
                            modifier = containerModifier,
                        ) {
                            content(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
    }

    state.showRemoveDialogFor?.let { item ->
        RemoveVideoDialog(
            item = item,
            onConfirm = {
                onAction(PlaylistDetailUiAction.RemoveVideo(item.uri))
            },
            onDismissRequest = {
                onAction(PlaylistDetailUiAction.DismissRemoveDialog)
            },
        )
    }
}

@Composable
private fun PlaylistDetailContent(
    playlist: Playlist,
    contentFocusRequester: FocusRequester,
    isTv: Boolean,
    searchQuery: String,
    isManaging: Boolean,
    isReordering: Boolean,
    selectedUris: Set<String>,
    copyTargets: List<com.zflgm.player.core.model.PlaylistSummary>,
    selectedGroup: String?,
    undoAvailable: Boolean,
    showPlayFab: Boolean,
    actionsEnabled: Boolean,
    scaffoldPadding: PaddingValues,
    navigationBottomPadding: Dp,
    onAction: (PlaylistDetailUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    var displayedItems by remember { mutableStateOf(playlist.items) }
    var isDragging by remember { mutableStateOf(false) }
    var mediaFilter by rememberSaveable { mutableStateOf(PlaylistMediaFilter.ALL) }
    val gridState = rememberLazyGridState()
    val hapticFeedback = LocalHapticFeedback.current
    val hasVideos = remember(displayedItems) { displayedItems.any { it.isVideo } }
    val hasImages = remember(displayedItems) { displayedItems.any { it.isImage } }
    LaunchedEffect(hasVideos, hasImages) {
        if (mediaFilter == PlaylistMediaFilter.VIDEO && !hasVideos) mediaFilter = PlaylistMediaFilter.ALL
        if (mediaFilter == PlaylistMediaFilter.IMAGE && !hasImages) mediaFilter = PlaylistMediaFilter.ALL
    }
    val visibleItems = remember(displayedItems, searchQuery, selectedGroup, mediaFilter) {
        val query = searchQuery.trim()
        displayedItems
            .filter { item ->
                when (mediaFilter) {
                    PlaylistMediaFilter.ALL -> true
                    PlaylistMediaFilter.VIDEO -> item.isVideo
                    PlaylistMediaFilter.IMAGE -> item.isImage
                }
            }
            .filter { item -> selectedGroup == null || item.groupTitle == selectedGroup }
            .filter { item ->
                query.isEmpty() ||
                    item.displayTitle.contains(query, ignoreCase = true) ||
                    item.supportingText.contains(query, ignoreCase = true)
            }
    }

    // Dragging rewrites the stored order, so it is only offered when the visible rows *are* the
    // whole list and this list owns its order. Keeping it behind an explicit mode avoids adding a
    // long-press drag handler to every card for normal browsing.
    val canReorder = !isTv &&
        playlist.isOrderEditable &&
        searchQuery.isBlank() &&
        visibleItems.size > 1 &&
        !isManaging &&
        selectedGroup == null &&
        mediaFilter == PlaylistMediaFilter.ALL
    val dragEnabled = isReordering && canReorder

    LaunchedEffect(playlist.items) {
        if (!isDragging) displayedItems = playlist.items
    }

    val reorderState = rememberReorderableLazyGridState(gridState) { from, to ->
        displayedItems = displayedItems.toMutableList().apply {
            add(to.index, removeAt(from.index))
        }
        hapticFeedback.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
    }

    Column(modifier = modifier) {
        if (playlist.type != PlaylistType.LOCAL) {
            playlist.lastRefreshedAt?.let { refreshedAt ->
                Text(
                    text = stringResource(
                        R.string.last_refreshed,
                        DateFormat.getDateTimeInstance().format(Date(refreshedAt)),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        var copyMenuExpanded by rememberSaveable { mutableStateOf(false) }
        if (undoAvailable) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.changes_applied),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onAction(PlaylistDetailUiAction.OnUndo) }) {
                    Text(stringResource(R.string.undo))
                }
            }
        }
        if (isReordering) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.reorder_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onAction(PlaylistDetailUiAction.OnToggleReorderMode) }) {
                    Text(stringResource(R.string.done))
                }
            }
        }
        if (isManaging) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.selected_items_count, selectedUris.size),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Box {
                    TextButton(
                        onClick = { copyMenuExpanded = true },
                        enabled = selectedUris.isNotEmpty(),
                    ) {
                        Text(stringResource(R.string.playlist_copy_to))
                    }
                    DropdownMenu(
                        expanded = copyMenuExpanded,
                        onDismissRequest = { copyMenuExpanded = false },
                    ) {
                        copyTargets.forEach { target ->
                            DropdownMenuItem(
                                text = { Text(target.name) },
                                onClick = {
                                    copyMenuExpanded = false
                                    onAction(PlaylistDetailUiAction.OnCopySelectedTo(target.id))
                                },
                            )
                        }
                    }
                }
                TextButton(
                    onClick = { onAction(PlaylistDetailUiAction.OnDeleteSelected) },
                    enabled = selectedUris.isNotEmpty(),
                ) {
                    Text(stringResource(R.string.playlist_delete_selected))
                }
                TextButton(onClick = { onAction(PlaylistDetailUiAction.OnToggleManageMode) }) {
                    Text(stringResource(R.string.done))
                }
            }
        }
        if (hasVideos && hasImages) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlaylistMediaFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = mediaFilter == filter,
                        onClick = { mediaFilter = filter },
                        label = {
                            Text(
                                stringResource(
                                    when (filter) {
                                        PlaylistMediaFilter.ALL -> R.string.playlist_filter_all
                                        PlaylistMediaFilter.VIDEO -> R.string.playlist_filter_videos
                                        PlaylistMediaFilter.IMAGE -> R.string.playlist_filter_images
                                    },
                                ),
                            )
                        },
                    )
                }
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            if (displayedItems.isEmpty()) {
                PlaylistEmptyState(
                    modifier = Modifier.fillMaxSize(),
                    showAddButton = playlist?.isOrderEditable == true,
                    onAddClick = { onAction(PlaylistDetailUiAction.OnShowAddSheet) },
                )
            } else if (visibleItems.isEmpty()) {
                PlaylistSearchEmptyState(Modifier.fillMaxSize())
            } else {
                LazyVerticalGrid(
                    modifier = Modifier
                        .fillMaxSize()
                        .tvListFocus(contentFocusRequester),
                    columns = GridCells.Adaptive(minSize = 200.dp),
                    state = gridState,
                    contentPadding = PaddingValues(
                        start = 10.dp,
                        top = 10.dp,
                        end = 10.dp,
                        bottom = scaffoldPadding.calculateBottomPadding() +
                            navigationBottomPadding +
                            if (showPlayFab) 96.dp else 16.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(
                        items = visibleItems,
                        key = { _, item -> item.uri },
                        contentType = { _, _ -> "playlist_media_card" },
                    ) { _, item ->
                        val cardContent: @Composable (Modifier) -> Unit = { cardModifier ->
                            PlaylistVideoCard(
                                item = item,
                                isTv = isTv,
                                isEditable = playlist.isOrderEditable,
                                actionsEnabled = actionsEnabled,
                                modifier = cardModifier,
                                selected = item.uri in selectedUris,
                                onClick = {
                                    when {
                                        isReordering -> Unit
                                        isManaging ->
                                            onAction(
                                                PlaylistDetailUiAction.OnToggleSelectedItem(item.uri),
                                            )

                                        else -> onAction(
                                            PlaylistDetailUiAction.OnPlay(item.uri.toUri()),
                                        )
                                    }
                                },
                                onRemove = {
                                    onAction(PlaylistDetailUiAction.ShowRemoveDialogFor(item))
                                },
                            )
                        }
                        if (dragEnabled) {
                            ReorderableItem(
                                state = reorderState,
                                key = item.uri,
                            ) {
                                cardContent(
                                    Modifier.draggableHandle(
                                        enabled = actionsEnabled,
                                        dragGestureDetector = DragGestureDetector.LongPress,
                                        onDragStarted = {
                                            isDragging = true
                                            hapticFeedback.performHapticFeedback(
                                                HapticFeedbackType.GestureThresholdActivate,
                                            )
                                        },
                                        onDragStopped = {
                                            isDragging = false
                                            onAction(
                                                PlaylistDetailUiAction.ReplaceOrder(
                                                    displayedItems.map { it.uri },
                                                ),
                                            )
                                            hapticFeedback.performHapticFeedback(
                                                HapticFeedbackType.GestureEnd,
                                            )
                                        },
                                    ),
                                )
                            }
                        } else {
                            cardContent(Modifier)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoveVideoDialog(
    item: PlaylistItem,
    onConfirm: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    NextDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(R.string.remove_video)) },
        content = {
            Text(
                stringResource(
                    R.string.remove_video_confirmation,
                    item.displayTitle,
                ),
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.tvFocusRing(),
            ) {
                Text(stringResource(R.string.remove))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismissRequest,
                modifier = Modifier.tvFocusRing(),
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun PlaylistVideoCard(
    item: PlaylistItem,
    selected: Boolean = false,
    isTv: Boolean,
    isEditable: Boolean,
    actionsEnabled: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val cardFocusRequester = remember { FocusRequester() }
    val overflowFocusRequester = remember { FocusRequester() }
    val coverShape = RoundedCornerShape(12.dp)
    val coverColor = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
    val mediaUri = item.video?.uriString ?: item.uri
    val isImage = item.isImage
    val isNetworkVideo = remember(mediaUri, isImage) {
        if (isImage) {
            false
        } else {
            val uri = mediaUri.toUri()
            NetworkUri.isNetworkUri(uri) && isNetworkVideoFile(uri.lastPathSegment.orEmpty())
        }
    }
    val coverModel = remember(item.tvgLogo, item.uri, mediaUri, isNetworkVideo, isImage) {
        item.tvgLogo ?: when {
            isImage -> item.uri
            isNetworkVideo -> NetworkVideoPoster.requestUri(mediaUri)
            else -> mediaUri
        }
    }
    val focusModifier = if (isTv) {
        Modifier
            .focusRequester(cardFocusRequester)
            .focusProperties { right = overflowFocusRequester }
    } else {
        Modifier
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(focusModifier)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 10f)
                .clip(coverShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .then(if (selected) Modifier.border(2.dp, coverColor, coverShape) else Modifier),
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
                model = coverModel,
                contentDescription = null,
                contentScale = if (isImage || item.video != null || isNetworkVideo) {
                    ContentScale.Crop
                } else {
                    ContentScale.Fit
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = NextIcons.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (isEditable) {
                Box(modifier = Modifier.align(Alignment.TopEnd)) {
                    Box(
                        modifier = Modifier
                            .padding(4.dp)
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f))
                            .clickable(enabled = actionsEnabled) { menuExpanded = true }
                            .then(
                                if (isTv) {
                                    Modifier
                                        .focusRequester(overflowFocusRequester)
                                        .focusProperties { left = cardFocusRequester }
                                        .tvFocusRing()
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = NextIcons.MoreVert,
                            contentDescription = stringResource(R.string.playlist_actions),
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    if (menuExpanded) {
                        DropdownMenu(
                            expanded = true,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.remove)) },
                                leadingIcon = {
                                    Icon(NextIcons.Delete, contentDescription = null)
                                },
                                onClick = {
                                    menuExpanded = false
                                    onRemove()
                                },
                            )
                        }
                    }
                }
            }
        }
        Text(
            text = item.displayTitle,
            maxLines = 2,
            style = MaterialTheme.typography.titleSmall,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp),
        )
        Text(
            text = item.supportingText,
            maxLines = 1,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        )
    }
}

@Composable
private fun PlaylistEmptyState(
    modifier: Modifier = Modifier,
    showAddButton: Boolean = false,
    onAddClick: () -> Unit = {},
) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.empty_playlist_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.size(8.dp))
        Text(
            text = stringResource(R.string.empty_playlist_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (showAddButton) {
            Spacer(Modifier.size(16.dp))
            Button(
                onClick = onAddClick,
                modifier = Modifier.tvFocusRing(),
            ) {
                Icon(
                    imageVector = NextIcons.PlaylistAdd,
                    contentDescription = null,
                )
                Spacer(Modifier.size(8.dp))
                Text(text = stringResource(R.string.add_media_to_playlist))
            }
        }
    }
}

@Composable
private fun PlaylistSearchEmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = NextIcons.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.size(16.dp))
        Text(
            text = stringResource(R.string.no_matching_videos),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PlaylistUnavailable(modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.playlist_unavailable),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private enum class PlaylistMediaFilter { ALL, VIDEO, IMAGE }
