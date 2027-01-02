package com.zflgm.player.navigation

import androidx.compose.runtime.mutableIntStateOf
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.zflgm.player.feature.playlist.navigation.PlaylistDetailRoute
import com.zflgm.player.feature.playlist.navigation.PlaylistPickerRoute
import com.zflgm.player.settings.navigation.SettingsRoute
import org.junit.Assert.assertEquals
import org.junit.Test

class TopLevelNavigationTest {

    @Test
    fun topLevelDestinationsAreInOrder() {
        assertEquals(
            listOf(
                TopLevelDestination.MEDIA,
                TopLevelDestination.PLAYLISTS,
                TopLevelDestination.NETWORK,
                TopLevelDestination.SETTINGS,
            ),
            TopLevelDestination.entries,
        )
    }

    @Test
    fun switchingTabsPreservesPlaylistDetailStack() {
        val stacks = TopLevelDestination.entries.associate { destination ->
            destination.route to NavBackStack<NavKey>(destination.route)
        }
        val state = TopLevelNavState(
            destinations = TopLevelDestination.entries,
            backStacks = stacks,
            selectedIndexState = mutableIntStateOf(0),
        )
        val playlistStack = stacks.getValue(TopLevelDestination.PLAYLISTS.route)

        state.switchTo(TopLevelDestination.PLAYLISTS.route)
        playlistStack += PlaylistDetailRoute(7)
        state.switchTo(TopLevelDestination.MEDIA.route)
        state.switchTo(TopLevelDestination.PLAYLISTS.route)

        assertEquals(
            listOf(TopLevelDestination.PLAYLISTS.route, PlaylistDetailRoute(7)),
            state.currentStack,
        )
    }

    @Test
    fun isAtTopLevelTracksSelectedTabRoot() {
        val stacks = TopLevelDestination.entries.associate { destination ->
            destination.route to NavBackStack<NavKey>(destination.route)
        }
        val state = TopLevelNavState(
            destinations = TopLevelDestination.entries,
            backStacks = stacks,
            selectedIndexState = mutableIntStateOf(0),
        )
        val mediaStack = stacks.getValue(TopLevelDestination.MEDIA.route)
        val playlistStack = stacks.getValue(TopLevelDestination.PLAYLISTS.route)

        assert(state.isAtTopLevel)

        // Gear pressed on home: settings is pushed on the media stack, the bar hides.
        mediaStack += SettingsRoute
        assert(!state.isAtTopLevel)

        state.switchTo(TopLevelDestination.SETTINGS.route)
        assert(state.isAtTopLevel)

        playlistStack += PlaylistDetailRoute(7)
        state.switchTo(TopLevelDestination.PLAYLISTS.route)
        assert(!state.isAtTopLevel)

        playlistStack.removeLastOrNull()
        assert(state.isAtTopLevel)
    }

    @Test
    fun playlistDetailKeepsNavigationChromeButSettingsDoesNot() {
        val stacks = TopLevelDestination.entries.associate { destination ->
            destination.route to NavBackStack<NavKey>(destination.route)
        }
        val state = TopLevelNavState(
            destinations = TopLevelDestination.entries,
            backStacks = stacks,
            selectedIndexState = mutableIntStateOf(0),
        )
        val mediaStack = stacks.getValue(TopLevelDestination.MEDIA.route)
        val playlistStack = stacks.getValue(TopLevelDestination.PLAYLISTS.route)

        state.switchTo(TopLevelDestination.PLAYLISTS.route)
        assert(state.keepsTopLevelChrome)

        playlistStack += PlaylistDetailRoute(7)
        assert(!state.isAtTopLevel)
        assert(state.keepsTopLevelChrome)

        state.switchTo(TopLevelDestination.MEDIA.route)
        assert(state.keepsTopLevelChrome)
        mediaStack += SettingsRoute
        assert(!state.isAtTopLevel)
        assert(!state.keepsTopLevelChrome)

        playlistStack.removeLastOrNull()
        state.switchTo(TopLevelDestination.PLAYLISTS.route)
        assert(state.keepsTopLevelChrome)
    }

    @Test
    fun motionCategoriesUseExplicitRouteTypesInsteadOfSerializedText() {
        val detailKey = Pair(
            PlaylistDetailRoute(7).toString(),
            PlaylistDetailRoute::class.toString(),
        )
        val pickerKey = Pair(
            PlaylistPickerRoute(playlistId = 7).toString(),
            PlaylistPickerRoute::class.toString(),
        )
        val settingsKey = Pair(SettingsRoute.toString(), SettingsRoute::class.toString())

        assertEquals(NavMotion.INSTANT, PlaylistDetailRoute(7).routeMotionCategory())
        assertEquals(NavMotion.INSTANT, PlaylistPickerRoute(playlistId = 7).routeMotionCategory())
        assertEquals(NavMotion.INSTANT, detailKey.routeMotionCategory())
        assertEquals(NavMotion.INSTANT, pickerKey.routeMotionCategory())
        assertEquals(NavMotion.DRILL_DOWN, SettingsRoute.routeMotionCategory())
        assertEquals(NavMotion.DRILL_DOWN, settingsKey.routeMotionCategory())

        assertEquals(
            NavMotion.TAB_SWITCH,
            resolveNavMotion(
                initialContentKeys = listOf(settingsKey),
                targetContentKeys = listOf(TopLevelDestination.MEDIA.route),
                betweenTopLevelDestinations = true,
            ),
        )
        assertEquals(
            NavMotion.DRILL_DOWN,
            resolveNavMotion(
                initialContentKeys = listOf(settingsKey),
                targetContentKeys = listOf(Pair("SettingsLibraries", "SettingsLibraries")),
                betweenTopLevelDestinations = false,
            ),
        )
        assertEquals(
            NavMotion.INSTANT,
            resolveNavMotion(
                initialContentKeys = listOf(settingsKey),
                targetContentKeys = listOf(pickerKey),
                betweenTopLevelDestinations = false,
            ),
        )
        assertEquals(
            NavMotion.INSTANT,
            resolveNavMotion(
                initialContentKeys = listOf(detailKey),
                targetContentKeys = listOf(TopLevelDestination.PLAYLISTS.route),
                betweenTopLevelDestinations = true,
            ),
        )
    }

    @Test
    fun motionTokensMatchUnifiedTransitionSpec() {
        assertEquals(160, NavMotionTokens.TAB_ENTER_MILLIS)
        assertEquals(120, NavMotionTokens.TAB_EXIT_MILLIS)
        assertEquals(200, NavMotionTokens.DRILL_ENTER_MILLIS)
        assertEquals(140, NavMotionTokens.DRILL_EXIT_MILLIS)
    }

    @Test
    fun settingsCategorySwitchingStaysOnSingleRouteAndKeepsTopLevelChrome() {
        val stacks = TopLevelDestination.entries.associate { destination ->
            destination.route to NavBackStack<NavKey>(destination.route)
        }
        val state = TopLevelNavState(
            destinations = TopLevelDestination.entries,
            backStacks = stacks,
            selectedIndexState = mutableIntStateOf(0),
        )
        state.switchTo(TopLevelDestination.SETTINGS.route)
        val settingsStack = stacks.getValue(TopLevelDestination.SETTINGS.route)

        assertEquals(listOf(SettingsRoute), settingsStack)
        assert(state.isAtTopLevel)
        assert(state.keepsTopLevelChrome)
    }

    @Test
    fun topLevelContentKeysContainsDestinations() {
        val stacks = TopLevelDestination.entries.associate { destination ->
            destination.route to NavBackStack<NavKey>(destination.route)
        }
        val state = TopLevelNavState(
            destinations = TopLevelDestination.entries,
            backStacks = stacks,
            selectedIndexState = mutableIntStateOf(0),
        )
        for (dest in TopLevelDestination.entries) {
            assert(state.topLevelContentKeys.contains(dest.route))
            assert(state.topLevelContentKeys.contains(Pair("${dest.route}", "${dest.route::class}")))
        }
    }
}
