package com.zflgm.player.feature.player.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import com.zflgm.player.core.media.network.NetworkUri
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope

/**
 * A network video needs its first frame pulled over the network before it can be shown, so its
 * prefetch waits a moment after the switch: the new item's own startup still gets the whole link.
 */
private const val NETWORK_POSTER_PREFETCH_DELAY_MS = 1_200L

/**
 * The items on either side of the current one, nearest first. The poster of each is decoded (or
 * generated) into the image cache ahead of a portrait drag, so the frame under the finger is
 * already there when the gesture begins instead of a black or coloured band.
 */
internal fun neighbourMediaIds(player: Player): List<String> {
    if (player.mediaItemCount <= 0) return emptyList()
    if (player.currentMediaItemIndex == C.INDEX_UNSET) return emptyList()
    val ids = ArrayList<String>(2)
    val next = player.nextMediaItemIndex
    if (next != C.INDEX_UNSET && next < player.mediaItemCount) {
        ids += player.getMediaItemAt(next).mediaId
    }
    val previous = player.previousMediaItemIndex
    if (previous != C.INDEX_UNSET && previous < player.mediaItemCount) {
        ids += player.getMediaItemAt(previous).mediaId
    }
    return ids
}

/**
 * Warms the poster cache for the items next to the one playing. Next comes first because the
 * upward swipe is the common one; the previous item follows once that request has settled.
 */
@Composable
internal fun PrefetchNeighbourPosters(player: Player) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.roundToPx() }
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.roundToPx() }

    var neighbours by remember(player) { mutableStateOf(emptyList<String>()) }
    DisposableEffect(player) {
        fun refresh() {
            neighbours = neighbourMediaIds(player)
        }
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = refresh()

            override fun onTimelineChanged(timeline: Timeline, reason: Int) = refresh()
        }
        player.addListener(listener)
        refresh()
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(neighbours, screenWidthPx, screenHeightPx) {
        // The previous network item is not worth a prefix read while the current one is still
        // starting: its poster is generated when a downward drag asks for it instead.
        val ids = neighbours.filterIndexed { index, mediaId ->
            index == 0 || !NetworkUri.isNetworkUri(Uri.parse(mediaId))
        }
        if (ids.isEmpty()) return@LaunchedEffect
        val imageLoader = SingletonImageLoader.get(context)
        coroutineScope {
            launch {
                ids.forEach { mediaId ->
                    // A cancelled prefetch (the item changed again) must stop before the next one.
                    if (NetworkUri.isNetworkUri(Uri.parse(mediaId))) {
                        delay(NETWORK_POSTER_PREFETCH_DELAY_MS)
                    }
                    val request = ImageRequest.Builder(context)
                        .data(posterModelFor(mediaId))
                        .size(screenWidthPx, screenHeightPx)
                        .build()
                    try {
                        imageLoader.execute(request)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Throwable) {
                        // A poster that cannot be produced only means the drag shows black; the
                        // video itself is unaffected.
                    }
                }
            }
        }
    }
}
