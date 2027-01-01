package com.zflgm.player.feature.playlist.navigation

import android.net.Uri
import androidx.compose.runtime.SideEffect
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.zflgm.player.feature.playlist.screens.detail.PlaylistDetailScreen
import com.zflgm.player.feature.playlist.screens.detail.PlaylistDetailViewModel
import com.zflgm.player.feature.playlist.screens.gallery.PlaylistGalleryScreen
import com.zflgm.player.feature.playlist.screens.gallery.PlaylistGalleryViewModel
import com.zflgm.player.feature.playlist.screens.list.PlaylistListScreen
import com.zflgm.player.feature.playlist.screens.list.PlaylistListViewModel
import com.zflgm.player.feature.playlist.screens.picker.PlaylistPickerScreen
import com.zflgm.player.feature.playlist.screens.picker.PlaylistPickerViewModel
import kotlinx.serialization.Serializable
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Serializable
data object PlaylistListRoute : NavKey

@Serializable
data class PlaylistDetailRoute(val playlistId: Long) : NavKey

/**
 * Unified media-first picker. With `playlistId == null` it creates a new playlist from the picked
 * items; otherwise it appends to the existing playlist. Both flows share one screen so creating
 * and adding never diverge again.
 */
@Serializable
data class PlaylistPickerRoute(
    val playlistId: Long? = null,
    val playlistName: String? = null,
) : NavKey

/** Full-screen viewer for the image rows of a playlist/collection, without scanning a folder. */
@Serializable
data class PlaylistGalleryRoute(
    val playlistId: Long,
    val startUri: String,
) : NavKey

fun NavBackStack<NavKey>.navigateToPlaylistDetail(playlistId: Long) {
    add(PlaylistDetailRoute(playlistId))
}

fun NavBackStack<NavKey>.navigateToPlaylistPicker(
    playlistId: Long? = null,
    playlistName: String? = null,
) {
    add(PlaylistPickerRoute(playlistId = playlistId, playlistName = playlistName))
}

fun NavBackStack<NavKey>.navigateToPlaylistGallery(
    playlistId: Long,
    startUri: String,
) {
    add(PlaylistGalleryRoute(playlistId, startUri))
}

fun EntryProviderScope<NavKey>.playlistListEntry(
    onPlaylistClick: (Long) -> Unit,
    onCreatePlaylist: () -> Unit,
    onSettingsClick: () -> Unit,
) {
    entry<PlaylistListRoute> {
        val output = PlaylistListViewModel.Output(
            openPlaylist = onPlaylistClick,
            openCreatePicker = onCreatePlaylist,
            openSettings = onSettingsClick,
        )
        val viewModel = koinViewModel<PlaylistListViewModel>(
            parameters = { parametersOf(output) },
        )
        SideEffect { viewModel.output = output }
        PlaylistListScreen(viewModel = viewModel)
    }
}

fun EntryProviderScope<NavKey>.playlistDetailEntry(
    onNavigateUp: () -> Unit,
    onAddMedia: (playlistId: Long, playlistName: String) -> Unit,
    onPlayPlaylist: (playlistId: Long, startUri: Uri) -> Unit,
    onOpenPlaylistGallery: (playlistId: Long, startUri: String) -> Unit = { _, _ -> },
    onExportPlaylist: (name: String, m3u: String) -> Unit,
) {
    entry<PlaylistDetailRoute> { route ->
        val output = PlaylistDetailViewModel.Output(
            navigateUp = onNavigateUp,
            openAddPicker = onAddMedia,
            playPlaylist = onPlayPlaylist,
            openPlaylistGallery = onOpenPlaylistGallery,
            exportPlaylist = onExportPlaylist,
        )
        val viewModel = koinViewModel<PlaylistDetailViewModel>(
            parameters = {
                parametersOf(
                    PlaylistDetailViewModel.Input(playlistId = route.playlistId),
                    output,
                )
            },
        )
        SideEffect { viewModel.output = output }
        PlaylistDetailScreen(viewModel = viewModel)
    }
}

fun EntryProviderScope<NavKey>.playlistPickerEntry(
    onNavigateUp: () -> Unit,
    onCreated: (playlistId: Long) -> Unit,
    onAdded: () -> Unit,
) {
    entry<PlaylistPickerRoute> { route ->
        val output = PlaylistPickerViewModel.Output(
            navigateUp = onNavigateUp,
            onCreated = onCreated,
            onAdded = onAdded,
        )
        val viewModel = koinViewModel<PlaylistPickerViewModel>(
            parameters = {
                parametersOf(
                    PlaylistPickerViewModel.Input(
                        playlistId = route.playlistId,
                        playlistName = route.playlistName,
                    ),
                    output,
                )
            },
        )
        SideEffect { viewModel.output = output }
        PlaylistPickerScreen(viewModel = viewModel)
    }
}

fun EntryProviderScope<NavKey>.playlistGalleryEntry(
    onNavigateUp: () -> Unit,
) {
    entry<PlaylistGalleryRoute> { key ->
        val output = PlaylistGalleryViewModel.Output(
            navigateUp = onNavigateUp,
        )
        val viewModel = koinViewModel<PlaylistGalleryViewModel>(
            parameters = {
                parametersOf(
                    PlaylistGalleryViewModel.Input(
                        playlistId = key.playlistId,
                        startUri = key.startUri,
                    ),
                    output,
                )
            },
        )
        SideEffect { viewModel.output = output }
        PlaylistGalleryScreen(viewModel = viewModel)
    }
}
