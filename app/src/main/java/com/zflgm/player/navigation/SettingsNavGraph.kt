package com.zflgm.player.navigation

import android.content.Context
import androidx.core.net.toUri
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.zflgm.player.feature.more.navigation.historyEntry
import com.zflgm.player.feature.more.navigation.trashEntry
import com.zflgm.player.feature.videopicker.navigation.vaultEntry
import com.zflgm.player.settings.navigation.librariesEntry
import com.zflgm.player.settings.navigation.navigateToLibraries
import com.zflgm.player.settings.navigation.settingsEntry

/**
 * [currentStack] is resolved when a callback fires instead of being captured at registration time:
 * the settings entry can be created before the user ever switches to its tab, and the gear opens
 * settings on whichever tab stack is currently selected.
 */
fun EntryProviderScope<NavKey>.settingsNavGraph(
    context: Context,
    currentStack: () -> NavBackStack<NavKey>,
) {
    settingsEntry(
        onNavigateUp = { currentStack().removeLastIfNotRoot() },
        canNavigateUp = { currentStack().size > 1 },
        onOpenLibraries = { currentStack().navigateToLibraries() },
    )
    librariesEntry(
        onNavigateUp = { currentStack().removeLastIfNotRoot() },
    )
    historyEntry(
        onNavigateUp = { currentStack().removeLastIfNotRoot() },
        onPlayVideo = { context.startPlayback(it.toUri()) },
    )
    trashEntry(
        onNavigateUp = { currentStack().removeLastIfNotRoot() },
        onPlayVideo = { context.startPlayback(it.toUri()) },
    )
    vaultEntry(
        onNavigateUp = { currentStack().removeLastIfNotRoot() },
        // Vault files are served through FileProvider, so read access must be granted at
        // playback time for both PlayerActivity and the (separate) PlayerService component.
        onPlayVideo = { uri -> context.startPlayback(uri, grantReadPermission = true) },
        onPlayVideos = { uris -> context.startPlayback(uris, grantReadPermission = true) },
    )
}
