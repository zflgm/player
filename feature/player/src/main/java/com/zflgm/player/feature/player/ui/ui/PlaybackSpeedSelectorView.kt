package com.zflgm.player.feature.player.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.zflgm.player.core.common.extensions.round
import com.zflgm.player.core.model.PLAYBACK_SPEED_PRESETS
import com.zflgm.player.core.ui.R
import com.zflgm.player.feature.player.state.rememberPlaybackParametersState
import kotlin.math.abs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

private val SPEED_ITEM_HEIGHT = 52.dp
private val SPEED_WHEEL_HEIGHT = 240.dp
private val SPEED_WHEEL_VERTICAL_PADDING = 94.dp

@OptIn(UnstableApi::class)
@Composable
fun BoxScope.PlaybackSpeedSelectorView(
    modifier: Modifier = Modifier,
    show: Boolean,
    player: Player,
) {
    val playbackParametersState = rememberPlaybackParametersState(player)
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val selectedIndex = nearestSpeedIndex(playbackParametersState.speed.round(2))
    val centeredIndex by remember(listState) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val visibleItems = layoutInfo.visibleItemsInfo
            if (visibleItems.isEmpty()) {
                null
            } else {
                val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
                visibleItems.minByOrNull { item ->
                    abs((item.offset + item.size / 2) - viewportCenter)
                }?.index
            }
        }
    }

    LaunchedEffect(show) {
        if (show) {
            listState.scrollToItem(nearestSpeedIndex(playbackParametersState.speed.round(2)))
        }
    }
    LaunchedEffect(show, listState) {
        if (!show) return@LaunchedEffect
        var hasScrolled = false
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                if (scrolling) {
                    hasScrolled = true
                } else if (hasScrolled) {
                    hasScrolled = false
                    val speed = centeredIndex
                        ?.let { PLAYBACK_SPEED_PRESETS.getOrNull(it) }
                        ?: return@collect
                    if (speed != playbackParametersState.speed.round(2)) {
                        playbackParametersState.setPlaybackSpeed(speed)
                    }
                }
            }
    }

    OverlayView(
        modifier = modifier,
        show = show,
        title = stringResource(R.string.select_playback_speed),
        panelWidthFraction = 0.28f,
    ) {
        val highlightedIndex = centeredIndex ?: selectedIndex
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .height(SPEED_WHEEL_HEIGHT),
            state = listState,
            contentPadding = PaddingValues(vertical = SPEED_WHEEL_VERTICAL_PADDING),
            horizontalAlignment = Alignment.CenterHorizontally,
            flingBehavior = rememberSnapFlingBehavior(lazyListState = listState),
        ) {
            itemsIndexed(
                items = PLAYBACK_SPEED_PRESETS,
                key = { _, speed -> speed },
            ) { index, speed ->
                val selected = index == highlightedIndex
                val distance = abs(index - highlightedIndex)
                val rowAlpha = when {
                    selected -> 1f
                    distance == 1 -> 0.62f
                    distance == 2 -> 0.38f
                    else -> 0.22f
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(SPEED_ITEM_HEIGHT)
                        .clickable {
                            playbackParametersState.setPlaybackSpeed(speed)
                            coroutineScope.launch { listState.animateScrollToItem(index) }
                        }
                        .padding(horizontal = 28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (selected) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                } else {
                                    androidx.compose.ui.graphics.Color.Transparent
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${speed}×",
                            modifier = Modifier.alpha(rowAlpha),
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontSize = if (selected) 28.sp else 21.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            ),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

internal fun nearestSpeedIndex(speed: Float): Int {
    var bestIndex = 0
    var bestDistance = Float.MAX_VALUE
    PLAYBACK_SPEED_PRESETS.forEachIndexed { index, preset ->
        val distance = abs(preset - speed)
        if (distance < bestDistance) {
            bestIndex = index
            bestDistance = distance
        }
    }
    return bestIndex
}
