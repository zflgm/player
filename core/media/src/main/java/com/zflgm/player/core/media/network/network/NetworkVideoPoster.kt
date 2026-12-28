package com.zflgm.player.core.media.network

import android.net.Uri

/**
 * Addresses the poster (a still frame) of a network video as an image-loadable Uri.
 *
 * The player's image loader can only decode frames from sources it can read directly, so a
 * `smb://`/`ftp://` video first has to be turned into a local JPEG. The app installs a fetcher for
 * this scheme that extracts a frame through the same network stack the player uses and caches it.
 *
 * The original media uri travels untouched in a query parameter, so the request claims no path or
 * authority the media uri already uses and can be rebuilt byte for byte on the other side.
 */
object NetworkVideoPoster {

    private const val SCHEME = "nextplayer-poster"
    private const val HOST = "video"
    private const val URI_PARAM = "uri"

    fun requestUri(mediaUri: String): Uri = Uri.Builder()
        .scheme(SCHEME)
        .authority(HOST)
        .appendQueryParameter(URI_PARAM, mediaUri)
        .build()

    fun isPosterUri(uri: Uri): Boolean = uri.scheme == SCHEME && uri.host == HOST

    fun mediaUriOf(uri: Uri): String? =
        uri.getQueryParameter(URI_PARAM)?.takeIf { it.isNotEmpty() }
}
