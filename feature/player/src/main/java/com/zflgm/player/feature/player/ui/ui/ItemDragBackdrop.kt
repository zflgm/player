package com.zflgm.player.feature.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zflgm.player.core.ui.R as coreUiR
import com.zflgm.player.feature.player.state.ItemDragState
import com.zflgm.player.feature.player.state.ItemSwipeDirection

/** The panel is measured by geometry in tests, so it carries a tag: it has no text of its own to search for. */
const val ITEM_DRAG_BACKDROP_TEST_TAG = "item_drag_backdrop"

/** How far from the edge the worded fallback prints, so it clears the system bars and the picture that is leaving. */
private val PANEL_EDGE_INSET = 96.dp

/**
 * Where a portrait swipe may paint, in the frame it draws into: the band on the side the picture is leaving,
 * stopped short of the picture's own edge so the travelling frame stays visible.
 *
 * [pictureTop] and [pictureBottom] are where the surface was laid out, before a swipe moved it; [offset] is that
 * move. A null [direction] - a swipe towards an end of the list - still has a side it came from, which is the one
 * the sign of [offset] says. Null where there is no band to paint.
 */
internal fun backdropBand(
    frameWidth: Float,
    frameHeight: Float,
    pictureTop: Float,
    pictureBottom: Float,
    offset: Float,
    direction: ItemSwipeDirection?,
): Rect? {
    val top = (pictureTop + offset).coerceIn(0f, frameHeight)
    val bottom = (pictureBottom + offset).coerceIn(0f, frameHeight)
    val downwards = direction == ItemSwipeDirection.PREVIOUS || (direction == null && offset > 0f)
    val band = if (downwards) {
        Rect(Offset.Zero, Size(frameWidth, top))
    } else {
        Rect(Offset(0f, bottom), Size(frameWidth, frameHeight - bottom))
    }
    return band.takeIf { it.width > 0f && it.height > 0f }
}

/**
 * What a portrait swipe uncovers around the picture.
 *
 * The neighbour's own still frame sits behind the screen, and the picture leaving slides off to
 * show the part of it that lies in the gap: the same full-frame, fitted layout the video itself
 * will use, clipped to [backdropBand] so it never paints over the frame that is still travelling.
 * As the drag grows the revealed slice grows with it, and by the end of a committed swipe the
 * poster fills the whole screen - the same image the surface keeps showing until its first frame
 * arrives. A bare label panel is only left as the fallback for a swipe that has no neighbour
 * picture to show (end of the list, or a frame that could not be decoded).
 *
 * [state] holds the direction, the item waiting there and its poster; read while drawing, so the
 * band keeps up with the drag. It has no pointer input, so the gesture box keeps receiving the
 * drag. [posterContent] is the still-frame composable, replaceable in tests.
 */
@Composable
fun ItemDragBackdrop(
    state: ItemDragState,
    pictureTop: Float,
    pictureBottom: Float,
    modifier: Modifier = Modifier,
    posterContent: @Composable (String) -> Unit = { mediaId ->
        VideoPoster(
            model = posterModelFor(mediaId),
            modifier = Modifier.fillMaxSize(),
        )
    },
) {
    val direction = state.backdropDirection
    val mediaId = state.backdropMediaId
    val title = state.backdropTitle
    val hasPoster = direction != null && !mediaId.isNullOrEmpty()
    // At an end of the list the state names no direction, but the side the finger came from still
    // decides where the hint prints; the sign of the drag is that side.
    val shownDirection = direction ?: when {
        state.offset < 0f -> ItemSwipeDirection.NEXT
        state.offset > 0f -> ItemSwipeDirection.PREVIOUS
        else -> null
    }
    val alignment = when (shownDirection) {
        ItemSwipeDirection.NEXT -> Alignment.BottomCenter
        ItemSwipeDirection.PREVIOUS -> Alignment.TopCenter
        null -> Alignment.Center
    }
    val edgePadding = when (shownDirection) {
        ItemSwipeDirection.NEXT -> PaddingValues(bottom = PANEL_EDGE_INSET)
        ItemSwipeDirection.PREVIOUS -> PaddingValues(top = PANEL_EDGE_INSET)
        null -> PaddingValues()
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithContent {
                val band = backdropBand(
                    frameWidth = size.width,
                    frameHeight = size.height,
                    pictureTop = pictureTop,
                    pictureBottom = pictureBottom,
                    offset = state.offset,
                    direction = direction,
                )
                if (band != null) {
                    clipRect(
                        left = band.left,
                        top = band.top,
                        right = band.right,
                        bottom = band.bottom,
                    ) {
                        this@drawWithContent.drawContent()
                    }
                }
            }
            .testTag(ITEM_DRAG_BACKDROP_TEST_TAG),
        contentAlignment = alignment,
    ) {
        if (hasPoster) {
            posterContent(mediaId!!)
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .padding(horizontal = 24.dp)
                    .padding(edgePadding),
            ) {
                if (direction != null) {
                    Text(
                        text = stringResource(
                            if (direction == ItemSwipeDirection.NEXT) {
                                coreUiR.string.next_item
                            } else {
                                coreUiR.string.previous_item
                            },
                        ),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )
                } else if (shownDirection != null) {
                    Text(
                        text = stringResource(
                            if (shownDirection == ItemSwipeDirection.NEXT) {
                                coreUiR.string.last_item_hint
                            } else {
                                coreUiR.string.first_item_hint
                            },
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )
                }
                if (!title.isNullOrEmpty()) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
