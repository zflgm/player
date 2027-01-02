package com.zflgm.player.settings.navigation

import androidx.compose.runtime.SideEffect
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.zflgm.player.settings.screens.about.LibrariesScreen
import com.zflgm.player.settings.screens.about.LibrariesViewModel
import com.zflgm.player.settings.screens.host.SettingsHostScreen
import com.zflgm.player.settings.screens.host.SettingsHostViewModel
import kotlinx.serialization.Serializable
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Serializable
object SettingsRoute : NavKey

@Serializable
object LibrariesRoute : NavKey

fun NavBackStack<NavKey>.navigateToSettings() {
    add(SettingsRoute)
}

fun NavBackStack<NavKey>.navigateToLibraries() {
    add(LibrariesRoute)
}

fun EntryProviderScope<NavKey>.settingsEntry(
    onNavigateUp: () -> Unit,
    onOpenLibraries: () -> Unit,
    canNavigateUp: () -> Boolean = { true },
) {
    entry<SettingsRoute> {
        val output = SettingsHostViewModel.Output(
            navigateUp = onNavigateUp,
            openLibraries = onOpenLibraries,
        )
        val viewModel = koinViewModel<SettingsHostViewModel>(
            parameters = { parametersOf(output) },
        )
        SideEffect { viewModel.output = output }
        SettingsHostScreen(
            viewModel = viewModel,
            canNavigateUp = canNavigateUp,
        )
    }
}

fun EntryProviderScope<NavKey>.librariesEntry(onNavigateUp: () -> Unit) {
    entry<LibrariesRoute> {
        val output = LibrariesViewModel.Output(navigateUp = onNavigateUp)
        val viewModel = koinViewModel<LibrariesViewModel>(
            parameters = { parametersOf(output) },
        )
        SideEffect { viewModel.output = output }
        LibrariesScreen(viewModel = viewModel)
    }
}
