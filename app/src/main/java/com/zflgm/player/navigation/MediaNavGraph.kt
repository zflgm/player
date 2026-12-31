package com.zflgm.player.navigation

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.feature.player.PlayerActivity
import com.zflgm.player.feature.player.utils.PlayerApi
import com.zflgm.player.feature.videopicker.navigation.mediaPickerEntry
import com.zflgm.player.feature.videopicker.navigation.navigateToMediaPickerScreen
import com.zflgm.player.feature.videopicker.navigation.navigateToSearch
import com.zflgm.player.feature.videopicker.navigation.navigateToVault
import com.zflgm.player.feature.videopicker.navigation.searchEntry
import com.zflgm.player.settings.navigation.navigateToSettings

fun EntryProviderScope<NavKey>.mediaNavGraph(
    context: Context,
    backStack: NavBackStack<NavKey>,
    onOpenNetworkFolder: (connectionId: Long, path: String) -> Unit = { _, _ -> },
) {
    mediaPickerEntry(
        onNavigateUp = { backStack.removeLastIfNotRoot() },
        onPlayVideo = { uri -> context.startPlayback(uri) },
        onPlayVideos = { uris -> context.startPlayback(uris) },
        onFolderClick = backStack::navigateToMediaPickerScreen,
        onSettingsClick = backStack::navigateToSettings,
        onSearchClick = backStack::navigateToSearch,
        onVaultClick = backStack::navigateToVault,
        onOpenNetworkFolder = onOpenNetworkFolder,
    )

    searchEntry(
        onNavigateUp = { backStack.removeLastIfNotRoot() },
        onPlayVideo = { uri -> context.startPlayback(uri) },
        onFolderClick = backStack::navigateToMediaPickerScreen,
    )

}

internal fun Context.startPlayback(uri: Uri, grantReadPermission: Boolean = false) {
    startPlayback(uri = uri, playlist = null, grantReadPermission = grantReadPermission)
}

internal fun Context.startPlayback(
    uris: List<Uri>,
    startUri: Uri? = null,
    grantReadPermission: Boolean = false,
) {
    val uri = startUri?.takeIf(uris::contains) ?: uris.firstOrNull() ?: return
    startPlayback(uri = uri, playlist = uris, grantReadPermission = grantReadPermission)
}

private fun Context.startPlayback(uri: Uri, playlist: List<Uri>?, grantReadPermission: Boolean) {
    // Credentials in ad-hoc network URIs must never reach an Intent: intents are parceled and
    // show up in bugreports, logcat and the recents snapshot.
    val safeUri = NetworkUri.sanitizeForTransport(uri)
    val safePlaylist = playlist?.map(NetworkUri::sanitizeForTransport)
    if (grantReadPermission) {
        (safePlaylist ?: listOf(safeUri)).forEach {
            grantUriPermission(packageName, it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    val intent = Intent(this, PlayerActivity::class.java).apply {
        action = Intent.ACTION_VIEW
        data = safeUri
        safePlaylist?.let { putParcelableArrayListExtra(PlayerApi.API_PLAYLIST, ArrayList(it)) }
        if (grantReadPermission) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    startActivity(intent)
}
