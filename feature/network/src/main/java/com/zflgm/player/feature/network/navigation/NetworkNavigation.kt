package com.zflgm.player.feature.network.navigation

import android.net.Uri
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.SideEffect
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.metadata
import androidx.navigation3.ui.NavDisplay
import com.zflgm.player.feature.network.screens.addconnection.AddConnectionScreen
import com.zflgm.player.feature.network.screens.addconnection.AddConnectionViewModel
import com.zflgm.player.feature.network.screens.browse.NetworkBrowseScreen
import com.zflgm.player.feature.network.screens.browse.NetworkBrowseViewModel
import com.zflgm.player.feature.network.screens.gallery.NetworkGalleryScreen
import com.zflgm.player.feature.network.screens.gallery.NetworkGalleryViewModel
import com.zflgm.player.feature.network.screens.list.NetworkScreen
import com.zflgm.player.feature.network.screens.list.NetworkViewModel
import kotlinx.serialization.Serializable
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Serializable
object NetworkRoute : NavKey

@Serializable
data class AddConnectionRoute(val connectionId: Long? = null, val prefillHost: String? = null) : NavKey

@Serializable
data class NetworkBrowseRoute(val connectionId: Long, val path: String? = null) : NavKey

@Serializable
data class NetworkGalleryRoute(
    val connectionId: Long,
    val folderPath: String,
    val startPath: String,
) : NavKey

/** Full-screen viewer for the image rows of a playlist/collection, without scanning a folder. */
@Serializable
data class PlaylistGalleryRoute(
    val playlistId: Long,
    val startUri: String,
) : NavKey

fun NavBackStack<NavKey>.navigateToAddConnection(connectionId: Long? = null, prefillHost: String? = null) {
    add(AddConnectionRoute(connectionId, prefillHost))
}

fun NavBackStack<NavKey>.navigateToNetworkBrowse(connectionId: Long, path: String? = null) {
    add(NetworkBrowseRoute(connectionId, path))
}

fun NavBackStack<NavKey>.navigateToNetworkGallery(
    connectionId: Long,
    folderPath: String,
    startPath: String,
) {
    add(NetworkGalleryRoute(connectionId, folderPath, startPath))
}

fun NavBackStack<NavKey>.navigateToPlaylistGallery(
    playlistId: Long,
    startUri: String,
) {
    add(PlaylistGalleryRoute(playlistId, startUri))
}

fun EntryProviderScope<NavKey>.networkEntry(
    onAddConnection: () -> Unit,
    onEditConnection: (connectionId: Long) -> Unit,
    onOpenConnection: (connectionId: Long) -> Unit,
    onSettingsClick: () -> Unit,
    onOpenStream: (Uri) -> Unit,
    onConnectToDiscoveredHost: (host: String) -> Unit,
) {
    entry<NetworkRoute> {
        val output = NetworkViewModel.Output(
            addConnection = onAddConnection,
            editConnection = onEditConnection,
            openConnection = onOpenConnection,
            openSettings = onSettingsClick,
            openStream = onOpenStream,
            connectToDiscoveredHost = onConnectToDiscoveredHost,
        )
        val viewModel = koinViewModel<NetworkViewModel>(
            parameters = { parametersOf(output) },
        )
        SideEffect { viewModel.output = output }
        NetworkScreen(viewModel = viewModel)
    }
}

fun EntryProviderScope<NavKey>.addConnectionEntry(
    onNavigateUp: () -> Unit,
) {
    entry<AddConnectionRoute>(
        metadata = metadata {
            put(NavDisplay.TransitionKey) {
                slideInVertically { it } togetherWith scaleOut(targetScale = 0.95f)
            }
            put(NavDisplay.PopTransitionKey) {
                scaleIn(initialScale = 0.95f) togetherWith slideOutVertically { it }
            }
            put(NavDisplay.PredictivePopTransitionKey) {
                scaleIn(initialScale = 0.95f) togetherWith slideOutVertically { it }
            }
        },
    ) { key ->
        val output = AddConnectionViewModel.Output(
            navigateUp = onNavigateUp,
        )
        val viewModel = koinViewModel<AddConnectionViewModel>(
            parameters = {
                parametersOf(
                    AddConnectionViewModel.Input(connectionId = key.connectionId, prefillHost = key.prefillHost),
                    output,
                )
            },
        )
        SideEffect { viewModel.output = output }
        AddConnectionScreen(viewModel = viewModel)
    }
}

fun EntryProviderScope<NavKey>.networkBrowseEntry(
    onNavigateUp: () -> Unit,
    onPlayVideos: (uris: List<Uri>, startUri: Uri) -> Unit,
    onNavigateToFolder: (connectionId: Long, path: String) -> Unit,
    onOpenImage: (connectionId: Long, folderPath: String, startPath: String) -> Unit,
) {
    entry<NetworkBrowseRoute> { key ->
        val output = NetworkBrowseViewModel.Output(
            navigateUp = onNavigateUp,
            playVideos = onPlayVideos,
            openFolder = onNavigateToFolder,
            openImage = onOpenImage,
        )
        val viewModel = koinViewModel<NetworkBrowseViewModel>(
            parameters = {
                parametersOf(
                    NetworkBrowseViewModel.Input(connectionId = key.connectionId, path = key.path),
                    output,
                )
            },
        )
        SideEffect { viewModel.output = output }
        NetworkBrowseScreen(viewModel = viewModel)
    }
}

fun EntryProviderScope<NavKey>.networkGalleryEntry(
    onNavigateUp: () -> Unit,
) {
    entry<NetworkGalleryRoute> { key ->
        val output = NetworkGalleryViewModel.Output(
            navigateUp = onNavigateUp,
        )
        val viewModel = koinViewModel<NetworkGalleryViewModel>(
            parameters = {
                parametersOf(
                    NetworkGalleryViewModel.Input(
                        connectionId = key.connectionId,
                        folderPath = key.folderPath,
                        startPath = key.startPath,
                    ),
                    output,
                )
            },
        )
        SideEffect { viewModel.output = output }
        NetworkGalleryScreen(viewModel = viewModel)
    }
}

fun EntryProviderScope<NavKey>.playlistGalleryEntry(
    onNavigateUp: () -> Unit,
) {
    entry<PlaylistGalleryRoute> { key ->
        val output = NetworkGalleryViewModel.Output(
            navigateUp = onNavigateUp,
        )
        val viewModel = koinViewModel<NetworkGalleryViewModel>(
            parameters = {
                parametersOf(
                    NetworkGalleryViewModel.Input(
                        playlistId = key.playlistId,
                        startUri = key.startUri,
                    ),
                    output,
                )
            },
        )
        SideEffect { viewModel.output = output }
        NetworkGalleryScreen(viewModel = viewModel)
    }
}
