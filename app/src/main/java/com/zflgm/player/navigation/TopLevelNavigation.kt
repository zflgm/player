package com.zflgm.player.navigation

import androidx.annotation.StringRes
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.Scene
import com.zflgm.player.core.ui.R
import com.zflgm.player.core.ui.components.tvFocusRing
import com.zflgm.player.core.ui.designsystem.NextIcons
import com.zflgm.player.feature.network.navigation.NetworkRoute
import com.zflgm.player.feature.playlist.navigation.PlaylistDetailRoute
import com.zflgm.player.feature.playlist.navigation.PlaylistListRoute
import com.zflgm.player.feature.playlist.navigation.PlaylistPickerRoute
import com.zflgm.player.feature.videopicker.navigation.MediaPickerRoute
import com.zflgm.player.settings.navigation.SettingsRoute

/**
 * Top-level destinations shown in the bottom bar / nav rail. The first entry is the start (exit)
 * destination — pressing back from any other tab returns here before leaving the app.
 */
enum class TopLevelDestination(
    val route: NavKey,
    val icon: ImageVector,
    @StringRes val labelRes: Int,
) {
    MEDIA(MediaPickerRoute(), NextIcons.Home, R.string.home),
    PLAYLISTS(PlaylistListRoute, NextIcons.Playlist, R.string.playlists),
    NETWORK(NetworkRoute, NextIcons.Network, R.string.network),
    SETTINGS(SettingsRoute, NextIcons.Settings, R.string.settings),
}

@Composable
fun rememberTopLevelNavState(): TopLevelNavState {
    val destinations = TopLevelDestination.entries
    // Each tab keeps its own back stack; rememberNavBackStack persists it across config change and
    // process death.
    val backStacks = destinations.associate { dest ->
        val backStack = rememberNavBackStack(dest.route)
        backStack.ensureRoot(dest.route)
        dest.route to backStack
    }
    val selectedIndex = rememberSaveable { mutableIntStateOf(0) }
    return remember(backStacks, selectedIndex) {
        TopLevelNavState(destinations, backStacks, selectedIndex)
    }
}

/**
 * Holds the per-tab back stacks and the currently selected tab, and flattens them into the single
 * list of entries that [androidx.navigation3.ui.NavDisplay] renders.
 *
 * The start tab's stack is always kept at the base, so a non-start tab is displayed *on top* of it;
 * this makes back navigation from a secondary tab fall through to the start tab.
 */
@Stable
class TopLevelNavState(
    val destinations: List<TopLevelDestination>,
    val backStacks: Map<NavKey, NavBackStack<NavKey>>,
    private val selectedIndexState: MutableIntState,
) {
    var selectedIndex by selectedIndexState
        private set

    private val startRoute: NavKey get() = destinations.first().route

    val topLevelRoute: NavKey get() = destinations[selectedIndex].route

    /** The back stack of the currently selected tab — navigation targets are added here. */
    val currentStack: NavBackStack<NavKey> get() = backStacks.getValue(topLevelRoute)

    /**
     * True while the root page of the selected tab is on top. The bottom bar/rail is shown only
     * then: pages pushed on a tab stack (including settings opened from another tab's gear) cover
     * the whole screen.
     */
    val isAtTopLevel: Boolean get() = currentStack.lastOrNull() == topLevelRoute

    /**
     * Whether the top-level navigation chrome (rail / bottom bar) stays visible. Playlist detail is
     * a child of the playlists tab, not a full-screen page: keeping the chrome in place avoids
     * removing the rail and re-measuring the whole window wider on every entry.
     */
    val keepsTopLevelChrome: Boolean
        get() = isAtTopLevel ||
            currentStack.lastOrNull() is PlaylistDetailRoute ||
            currentStack.lastOrNull() is PlaylistPickerRoute

    private val stacksInUse: List<NavKey>
        get() = if (selectedIndex == 0) listOf(startRoute) else listOf(startRoute, topLevelRoute)

    /**
     * The [androidx.navigation3.runtime.NavEntry.contentKey]s of the top-level destinations. Used to
     * decide whether a rendered scene should show the nav bar/rail. `contentKey` defaults to the
     * route's `toString()`, matching how the entries are created.
     */
    val topLevelContentKeys: Set<Any> = destinations.flatMap { dest ->
        listOf(
            dest.route,
            dest.route.toString(),
            Pair("${dest.route}", "${dest.route::class}"),
        )
    }.toSet()

    fun switchTo(route: NavKey) {
        val index = destinations.indexOfFirst { it.route == route }
        if (index >= 0) selectedIndex = index
    }

    fun goBack() {
        val stack = currentStack
        when {
            stack.size > 1 -> stack.removeLastOrNull()
            selectedIndex != 0 -> selectedIndex = 0
        }
    }

    @Composable
    fun rememberEntries(
        entryProvider: (NavKey) -> NavEntry<NavKey>,
        entryDecorator: NavEntryDecorator<NavKey>,
    ): SnapshotStateList<NavEntry<NavKey>> {
        val decoratedByRoute = LinkedHashMap<NavKey, List<NavEntry<NavKey>>>()
        for (dest in destinations) {
            decoratedByRoute[dest.route] = rememberDecoratedNavEntries(
                backStack = backStacks.getValue(dest.route),
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator(),
                    rememberViewModelStoreNavEntryDecorator(),
                    entryDecorator,
                ),
                entryProvider = entryProvider,
            )
        }
        return stacksInUse.flatMap { decoratedByRoute.getValue(it) }.toMutableStateList()
    }
}

fun TopLevelNavState.isNavigationBetweenTopLevelDestinations(initialState: Scene<NavKey>, targetState: Scene<NavKey>): Boolean =
    topLevelContentKeys.run { contains(initialState.entries.lastOrNull()?.contentKey) && contains(targetState.entries.lastOrNull()?.contentKey) }

private fun Scene<NavKey>.isPlaylistDetailScene(): Boolean =
    entries.any { entry ->
        val key = entry.contentKey
        key is PlaylistDetailRoute ||
            key is PlaylistPickerRoute ||
            key.toString().contains("PlaylistDetailRoute") ||
            key.toString().contains("PlaylistPickerRoute")
    }

internal fun TopLevelNavState.navigationTransition(
    initialState: Scene<NavKey>,
    targetState: Scene<NavKey>,
    forward: Boolean = true,
): ContentTransform {
    // Playlist detail lives inside the tab's fixed content pane. Animating it while its first grid
    // frame composes (20 covers, Coil requests) freezes the motion halfway and reads as a stutter;
    // swapping it immediately keeps the rail and bottom bar still and the page snaps in.
    if (initialState.isPlaylistDetailScene() || targetState.isPlaylistDetailScene()) {
        return EnterTransition.None togetherWith ExitTransition.None
    }
    if (isNavigationBetweenTopLevelDestinations(initialState, targetState)) {
        return fadeIn(tween(180, easing = FastOutSlowInEasing)) togetherWith
            fadeOut(tween(140, easing = FastOutLinearInEasing))
    }

    // Secondary pages: keep the transition on the destination only (a gentle fade + tiny scale)
    // instead of sliding two full-screen 3048×2032 scenes. A hard cut felt abrupt; the old
    // full-width slide moved both scenes every frame and dropped frames.
    val enter = if (forward) {
        fadeIn(
            animationSpec = tween(
                durationMillis = 220,
                delayMillis = 16,
                easing = LinearOutSlowInEasing,
            ),
            initialAlpha = 0.30f,
        ) + scaleIn(
            animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
            initialScale = 0.96f,
        )
    } else {
        fadeIn(
            animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
            initialAlpha = 0f,
        )
    }
    val exit = if (forward) {
        fadeOut(
            animationSpec = tween(durationMillis = 120, easing = LinearOutSlowInEasing),
            targetAlpha = 0.75f,
        )
    } else {
        fadeOut(
            animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
            targetAlpha = 0f,
        )
    }
    return enter togetherWith exit
}

@Composable
fun NextNavigationBar(
    state: TopLevelNavState,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .navigationBarsPadding()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        state.destinations.forEach { destination ->
            TopLevelNavItem(
                destination = destination,
                isSelected = destination.route == state.topLevelRoute,
                onClick = { state.switchTo(destination.route) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("top_level_tab_${destination.name}"),
            )
        }
    }
}

@Composable
fun NextNavigationRail(state: TopLevelNavState, modifier: Modifier = Modifier) {
    val primaryDestinations = state.destinations.filterNot { it == TopLevelDestination.SETTINGS }
    val settingsDestination = state.destinations.firstOrNull { it == TopLevelDestination.SETTINGS }

    Surface(
        modifier = modifier
            .fillMaxHeight()
            .width(224.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start),
                )
                .padding(horizontal = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 8.dp, top = 20.dp, bottom = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.tertiary,
                                ),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = NextIcons.Play,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
            }
            Text(
                text = stringResource(R.string.sidebar_library_section),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                modifier = Modifier.padding(start = 12.dp, bottom = 8.dp),
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                primaryDestinations.forEach { destination ->
                    SidebarNavItem(
                        destination = destination,
                        isSelected = destination.route == state.topLevelRoute,
                        onClick = { state.switchTo(destination.route) },
                        modifier = Modifier.testTag("top_level_tab_${destination.name}"),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
            )
            settingsDestination?.let { destination ->
                SidebarNavItem(
                    destination = destination,
                    isSelected = destination.route == state.topLevelRoute,
                    onClick = { state.switchTo(destination.route) },
                    modifier = Modifier.testTag("top_level_tab_${destination.name}"),
                )
            }
            // 额外底部冗余：避免侧栏「设置」贴着平板底部手势条被吞掉。
            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun SidebarNavItem(
    destination: TopLevelDestination,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    val contentColor = if (isSelected) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val iconColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        contentColor
    }
    Surface(
        onClick = onClick,
        shape = shape,
        color = if (isSelected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        } else {
            Color.Transparent
        },
        contentColor = contentColor,
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .tvFocusRing(shape = shape)
            .semantics { role = Role.Tab },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = destination.icon,
                contentDescription = stringResource(destination.labelRes),
                tint = iconColor,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = stringResource(destination.labelRes),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun TopLevelNavItem(
    destination: TopLevelDestination,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val contentColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = modifier
            .tvFocusRing(shape = RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .selectable(
                selected = isSelected,
                onClick = onClick,
                role = Role.Tab,
                indication = null,
                interactionSource = null,
            )
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(
            imageVector = destination.icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(24.dp),
        )
        Text(
            text = stringResource(destination.labelRes),
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            maxLines = 1,
        )
    }
}
