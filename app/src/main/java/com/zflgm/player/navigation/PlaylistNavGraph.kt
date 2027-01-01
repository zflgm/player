package com.zflgm.player.navigation

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.zflgm.player.feature.player.PlayerActivity
import com.zflgm.player.feature.player.utils.PlaylistPlaybackContract
import com.zflgm.player.feature.playlist.navigation.PlaylistPickerRoute
import com.zflgm.player.feature.playlist.navigation.navigateToPlaylistDetail
import com.zflgm.player.feature.playlist.navigation.navigateToPlaylistGallery
import com.zflgm.player.feature.playlist.navigation.navigateToPlaylistPicker
import com.zflgm.player.feature.playlist.navigation.playlistDetailEntry
import com.zflgm.player.feature.playlist.navigation.playlistGalleryEntry
import com.zflgm.player.feature.playlist.navigation.playlistListEntry
import com.zflgm.player.feature.playlist.navigation.playlistPickerEntry
import com.zflgm.player.settings.navigation.navigateToSettings

fun EntryProviderScope<NavKey>.playlistNavGraph(
    context: Context,
    backStack: NavBackStack<NavKey>,
) {
    playlistListEntry(
        onPlaylistClick = backStack::navigateToPlaylistDetail,
        onCreatePlaylist = { backStack.navigateToPlaylistPicker() },
        onSettingsClick = backStack::navigateToSettings,
    )

    playlistDetailEntry(
        onNavigateUp = { backStack.removeLastIfNotRoot() },
        onAddMedia = { playlistId, playlistName ->
            backStack.navigateToPlaylistPicker(playlistId = playlistId, playlistName = playlistName)
        },
        onPlayPlaylist = { playlistId, startUri ->
            context.startPlaylistPlayback(
                playlistId = playlistId,
                startUri = startUri,
            )
        },
        onOpenPlaylistGallery = { playlistId, startUri ->
            backStack.navigateToPlaylistGallery(playlistId, startUri)
        },
        onExportPlaylist = { name, content ->
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, name)
                putExtra(Intent.EXTRA_TEXT, content)
            }
            context.startActivity(Intent.createChooser(intent, name))
        },
    )
    playlistGalleryEntry(
        onNavigateUp = { backStack.removeLastIfNotRoot() },
    )
    playlistPickerEntry(
        onNavigateUp = { backStack.removeLastIfNotRoot() },
        onCreated = { playlistId ->
            // Replace the picker so back from the new playlist returns to the list.
            if (backStack.lastOrNull() is PlaylistPickerRoute) {
                backStack.removeLastOrNull()
            }
            backStack.navigateToPlaylistDetail(playlistId)
        },
        onAdded = { backStack.removeLastIfNotRoot() },
    )
}

internal fun Context.startPlaylistPlayback(
    playlistId: Long,
    startUri: Uri,
) {
    startActivity(
        Intent(this, PlayerActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = startUri
            putExtra(PlaylistPlaybackContract.EXTRA_PLAYLIST_ID, playlistId)
        },
    )
}
