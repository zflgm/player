package com.zflgm.player.feature.playlist.navigation

import android.net.Uri
import androidx.compose.runtime.SideEffect
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.zflgm.player.feature.playlist.screens.detail.PlaylistDetailScreen
import com.zflgm.player.feature.playlist.screens.detail.PlaylistDetailViewModel
import com.zflgm.player.feature.playlist.screens.list.PlaylistListScreen
import com.zflgm.player.feature.playlist.screens.list.PlaylistListViewModel
import kotlinx.serialization.Serializable
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Serializable
data object PlaylistListRoute : NavKey

@Serializable
data class PlaylistDetailRoute(val playlistId: Long) : NavKey

fun NavBackStack<NavKey>.navigateToPlaylistDetail(playlistId: Long) {
    add(PlaylistDetailRoute(playlistId))
}

fun EntryProviderScope<NavKey>.playlistListEntry(
    onPlaylistClick: (Long) -> Unit,
    onSettingsClick: () -> Unit,
) {
    entry<PlaylistListRoute> {
        val output = PlaylistListViewModel.Output(openPlaylist = onPlaylistClick, openSettings = onSettingsClick)
        val viewModel = koinViewModel<PlaylistListViewModel>(
            parameters = { parametersOf(output) },
        )
        SideEffect { viewModel.output = output }
        PlaylistListScreen(viewModel = viewModel)
    }
}

fun EntryProviderScope<NavKey>.playlistDetailEntry(
    onNavigateUp: () -> Unit,
    onPlayPlaylist: (playlistId: Long, startUri: Uri) -> Unit,
    onOpenPlaylistGallery: (playlistId: Long, startUri: String) -> Unit = { _, _ -> },
    onExportPlaylist: (name: String, m3u: String) -> Unit,
) {
    entry<PlaylistDetailRoute> { route ->
        val output = PlaylistDetailViewModel.Output(
            navigateUp = onNavigateUp,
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
