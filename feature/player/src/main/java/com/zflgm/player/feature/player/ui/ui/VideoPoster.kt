package com.zflgm.player.feature.player.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import coil3.compose.AsyncImage
import com.zflgm.player.core.media.network.NetworkUri
import com.zflgm.player.core.media.network.NetworkVideoPoster

const val VIDEO_POSTER_TEST_TAG = "video_poster"

/**
 * What Coil is asked to load for a video's still frame: local files are read straight through the
 * video thumbnail decoder, while network videos go through the poster request scheme so the app's
 * fetcher can extract a frame through the player's own network stack and cache it.
 */
internal fun posterModelFor(mediaId: String): Any {
    val uri = Uri.parse(mediaId)
    return if (NetworkUri.isNetworkUri(uri)) NetworkVideoPoster.requestUri(mediaId) else mediaId
}

/**
 * A video's still frame laid out the way the surface lays the video out: fitted on black, so the
 * picture sits at the same place and size as the frame that will replace it.
 */
@Composable
fun VideoPoster(
    model: Any,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
) {
    Box(modifier.background(Color.Black)) {
        AsyncImage(
            model = model,
            contentDescription = null,
            contentScale = contentScale,
            alignment = Alignment.Center,
            modifier = Modifier.fillMaxSize().testTag(VIDEO_POSTER_TEST_TAG),
        )
    }
}
