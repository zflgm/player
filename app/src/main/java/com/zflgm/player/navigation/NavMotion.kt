package com.zflgm.player.navigation

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import com.zflgm.player.feature.playlist.navigation.PlaylistDetailRoute
import com.zflgm.player.feature.playlist.navigation.PlaylistPickerRoute

/** Route-level motion categories for the top-level NavDisplay. */
internal enum class NavMotion {
    TAB_SWITCH,
    DRILL_DOWN,
    INSTANT,
}

internal object NavMotionTokens {
    const val TAB_ENTER_MILLIS = 160
    const val TAB_EXIT_MILLIS = 120
    const val DRILL_ENTER_MILLIS = 200
    const val DRILL_EXIT_MILLIS = 140
}

/**
 * Navigation3 wraps every route in a default content key of
 * `Pair(route.toString(), route::class.toString())`. Match the exact route class strings instead of
 * searching serialized route text, so motion decisions depend on explicit route types only.
 */
private val INSTANT_ROUTE_CLASS_KEYS = setOf(
    PlaylistDetailRoute::class.toString(),
    PlaylistPickerRoute::class.toString(),
)

internal fun Any?.routeMotionCategory(): NavMotion = when {
    this is PlaylistDetailRoute || this is PlaylistPickerRoute -> NavMotion.INSTANT
    this is Pair<*, *> && second in INSTANT_ROUTE_CLASS_KEYS -> NavMotion.INSTANT
    else -> NavMotion.DRILL_DOWN
}

internal fun resolveNavMotion(
    initialContentKeys: List<Any?>,
    targetContentKeys: List<Any?>,
    betweenTopLevelDestinations: Boolean,
): NavMotion {
    val hasInstantRoute = initialContentKeys.any { it.routeMotionCategory() == NavMotion.INSTANT } ||
        targetContentKeys.any { it.routeMotionCategory() == NavMotion.INSTANT }
    if (hasInstantRoute) return NavMotion.INSTANT
    return if (betweenTopLevelDestinations) NavMotion.TAB_SWITCH else NavMotion.DRILL_DOWN
}

internal fun navMotionTransform(motion: NavMotion): ContentTransform = when (motion) {
    NavMotion.INSTANT -> EnterTransition.None togetherWith ExitTransition.None

    NavMotion.TAB_SWITCH -> fadeIn(
        animationSpec = tween(
            durationMillis = NavMotionTokens.TAB_ENTER_MILLIS,
            easing = FastOutSlowInEasing,
        ),
        initialAlpha = 0f,
    ) togetherWith fadeOut(
        animationSpec = tween(
            durationMillis = NavMotionTokens.TAB_EXIT_MILLIS,
            easing = FastOutSlowInEasing,
        ),
        targetAlpha = 0f,
    )

    NavMotion.DRILL_DOWN -> fadeIn(
        animationSpec = tween(
            durationMillis = NavMotionTokens.DRILL_ENTER_MILLIS,
            easing = FastOutSlowInEasing,
        ),
        initialAlpha = 0f,
    ) togetherWith fadeOut(
        animationSpec = tween(
            durationMillis = NavMotionTokens.DRILL_EXIT_MILLIS,
            easing = FastOutSlowInEasing,
        ),
        targetAlpha = 0f,
    )
}
