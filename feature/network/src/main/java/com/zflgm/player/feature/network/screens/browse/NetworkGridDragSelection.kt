package com.zflgm.player.feature.network.screens.browse

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.zflgm.player.core.model.NetworkFile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Viewport-space bounds of one visible grid item, used for pointer hit testing. */
internal data class GridItemBounds(
    val index: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

internal fun gridItemBounds(items: List<LazyGridItemInfo>): List<GridItemBounds> =
    items.map { item ->
        GridItemBounds(
            index = item.index,
            left = item.offset.x.toFloat(),
            top = item.offset.y.toFloat(),
            right = (item.offset.x + item.size.width).toFloat(),
            bottom = (item.offset.y + item.size.height).toFloat(),
        )
    }

/**
 * Returns the item containing [pointer], or the closest item when the finger is in a gap or in
 * the padding around the grid. Exact containment wins so touching a tile always targets that tile.
 */
internal fun hitTestGridItem(pointer: Offset, items: List<GridItemBounds>): Int? {
    if (items.isEmpty()) return null
    items.firstOrNull { bounds ->
        pointer.x in bounds.left..bounds.right && pointer.y in bounds.top..bounds.bottom
    }?.let { return it.index }

    return items.minByOrNull { bounds ->
        val dx = when {
            pointer.x < bounds.left -> bounds.left - pointer.x
            pointer.x > bounds.right -> pointer.x - bounds.right
            else -> 0f
        }
        val dy = when {
            pointer.y < bounds.top -> bounds.top - pointer.y
            pointer.y > bounds.bottom -> pointer.y - bounds.bottom
            else -> 0f
        }
        dx * dx + dy * dy
    }?.index
}

/**
 * Applies the range crossed during one drag gesture to the selection snapshot taken when the drag
 * started. Recomputing from the snapshot makes dragging backwards shrink the range again instead
 * of leaving previously touched items stuck in the selection.
 */
internal fun applyDragSelection(
    baseSelection: Set<String>,
    rangePaths: List<String>,
    select: Boolean,
): Set<String> = if (select) {
    baseSelection + rangePaths
} else {
    baseSelection - rangePaths.toSet()
}

/**
 * Decides what the first movement of a touch means in selection mode. Horizontal-dominant swipes
 * are reserved for drag selection, while vertical-dominant swipes are left untouched so the grid
 * can keep scrolling normally. Below the touch slop the gesture is still ambiguous.
 */
internal enum class DragSelectIntent {
    UNDECIDED,
    SELECT,
    SCROLL,
}

internal fun dragSelectIntent(delta: Offset, touchSlop: Float): DragSelectIntent {
    if (delta.getDistance() <= touchSlop) return DragSelectIntent.UNDECIDED
    return if (abs(delta.x) >= abs(delta.y)) {
        DragSelectIntent.SELECT
    } else {
        DragSelectIntent.SCROLL
    }
}

/**
 * Google Photos style drag selection for the file grid. In selection mode a horizontal swipe
 * starting on an item selects every item crossed by the finger (or deselects them when the first
 * item was already selected). A vertical swipe is never consumed, so scrolling the grid keeps
 * working even after every visible item has been selected. Once the gesture is recognized as
 * selection, dragging near the top/bottom edge scrolls the grid while the selection keeps
 * extending. The initial tap is not consumed, so taps still toggle a single item through the
 * item's own click handler.
 */
@Composable
internal fun Modifier.networkDragSelect(
    enabled: Boolean,
    gridState: LazyGridState,
    visibleFiles: List<NetworkFile>,
    selectedPaths: Set<String>,
    onDragSelection: (baseSelection: Set<String>, rangePaths: List<String>, select: Boolean) -> Unit,
): Modifier {
    if (!enabled) return this
    val haptics = LocalHapticFeedback.current
    val currentFiles by rememberUpdatedState(visibleFiles)
    val currentSelected by rememberUpdatedState(selectedPaths)
    val currentOnDragSelection by rememberUpdatedState(onDragSelection)

    return pointerInput(gridState) {
        val scrollThreshold = 72.dp.toPx()
        val maxScrollPerSecond = 1600.dp.toPx()
        coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val startIndex = hitTestGridItem(
                    pointer = down.position,
                    items = gridItemBounds(gridState.layoutInfo.visibleItemsInfo),
                ) ?: return@awaitEachGesture
                val startPath = currentFiles.getOrNull(startIndex)?.path ?: return@awaitEachGesture
                val baseSelection = currentSelected
                val targetSelected = startPath !in baseSelection

                var dragging = false
                var lastPointer = down.position
                var lastAppliedIndex = -1
                var autoScrollSpeed = 0f
                var scrollJob: Job? = null

                fun applySelectionAt(pointer: Offset) {
                    val files = currentFiles
                    if (startIndex !in files.indices || files.isEmpty()) return
                    val currentIndex = hitTestGridItem(
                        pointer = pointer,
                        items = gridItemBounds(gridState.layoutInfo.visibleItemsInfo),
                    )?.coerceIn(0, files.lastIndex) ?: return
                    if (currentIndex == lastAppliedIndex) return
                    lastAppliedIndex = currentIndex
                    val from = min(startIndex, currentIndex)
                    val to = max(startIndex, currentIndex).coerceAtMost(files.lastIndex)
                    if (from > to) return
                    val rangePaths = files.subList(from, to + 1).map { it.path }
                    currentOnDragSelection(baseSelection, rangePaths, targetSelected)
                }

                fun scrollSpeedAt(pointer: Offset): Float {
                    if (pointer.y < scrollThreshold) {
                        val ratio = ((scrollThreshold - pointer.y) / scrollThreshold).coerceIn(0f, 1f)
                        return -ratio * maxScrollPerSecond
                    }
                    val bottomEdge = size.height - scrollThreshold
                    if (pointer.y > bottomEdge) {
                        val ratio = ((pointer.y - bottomEdge) / scrollThreshold).coerceIn(0f, 1f)
                        return ratio * maxScrollPerSecond
                    }
                    return 0f
                }

                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (dragging) change.consume()
                            break
                        }
                        if (!dragging) {
                            val intent = dragSelectIntent(
                                delta = change.position - down.position,
                                touchSlop = viewConfiguration.touchSlop,
                            )
                            if (intent == DragSelectIntent.UNDECIDED) continue
                            if (intent == DragSelectIntent.SCROLL) break
                            dragging = true
                            change.consume()
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            applySelectionAt(change.position)
                            scrollJob = launch {
                                while (isActive) {
                                    delay(AUTO_SCROLL_INTERVAL_MILLIS)
                                    if (autoScrollSpeed != 0f) {
                                        gridState.scrollBy(autoScrollSpeed * AUTO_SCROLL_STEP_SECONDS)
                                        applySelectionAt(lastPointer)
                                    }
                                }
                            }
                        } else {
                            change.consume()
                        }
                        lastPointer = change.position
                        autoScrollSpeed = scrollSpeedAt(lastPointer)
                        applySelectionAt(lastPointer)
                    }
                } finally {
                    scrollJob?.cancel()
                }
            }
        }
    }
}

private const val AUTO_SCROLL_INTERVAL_MILLIS = 16L
private const val AUTO_SCROLL_STEP_SECONDS = 0.016f
