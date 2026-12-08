package com.zflgm.player.feature.player.utils

import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.zflgm.player.core.model.Playlist
import com.zflgm.player.core.model.PlaylistRecord
import com.zflgm.player.core.model.playlistUriDisplayName

object PlaylistPlaybackContract {
    const val EXTRA_PLAYLIST_ID =
        "com.zflgm.player.extra.PLAYLIST_ID"
}

internal data class PlaylistMediaQueue(
    val mediaItems: List<MediaItem>,
    val startIndex: Int,
)

internal fun Playlist.toMediaQueue(
    selectedUri: String,
): PlaylistMediaQueue? {
    val startIndex = items.indexOfFirst { it.uri == selectedUri }
        .takeIf { it >= 0 }
        ?: return null

    return PlaylistMediaQueue(
        mediaItems = items.map { item ->
            MediaItem.Builder()
                .setUri(item.uri)
                .setMediaId(item.uri)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(
                            item.title?.takeIf(String::isNotBlank)
                                ?: item.video?.displayName
                                ?: playlistUriDisplayName(item.uri),
                        )
                        .setArtworkUri(
                            item.tvgLogo?.takeIf(String::isNotBlank)?.toUri(),
                        )
                        .build(),
                )
                .build()
        },
        startIndex = startIndex,
    )
}

internal fun PlaylistRecord.toMediaQueue(
    selectedUri: String,
): PlaylistMediaQueue? {
    val startIndex = items.indexOfFirst { it.uri == selectedUri }
        .takeIf { it >= 0 }
        ?: return null

    return PlaylistMediaQueue(
        mediaItems = items.map { item ->
            MediaItem.Builder()
                .setUri(item.uri)
                .setMediaId(item.uri)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        // Local and network rows store no title, and only the playing item used to get one, so
                        // every other item in the queue came in unnamed.
                        .setTitle(
                            item.title?.takeIf(String::isNotBlank) ?: playlistUriDisplayName(item.uri),
                        )
                        .setArtworkUri(
                            item.tvgLogo
                                ?.takeIf(String::isNotBlank)
                                ?.toUri(),
                        )
                        .build(),
                )
                .build()
        },
        startIndex = startIndex,
    )
}
