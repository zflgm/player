package com.zflgm.player.feature.player.utils

import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.zflgm.player.core.model.Playlist
import com.zflgm.player.core.model.PlaylistRecord
import com.zflgm.player.core.model.playlistUriDisplayName
import com.zflgm.player.feature.player.extensions.setExtras

object PlaylistPlaybackContract {
    const val EXTRA_PLAYLIST_ID =
        "com.zflgm.player.extra.PLAYLIST_ID"
}

internal data class PlaylistMediaQueue(
    val mediaItems: List<MediaItem>,
    val startIndex: Int,
    /** Where the selected item starts, or [C.TIME_UNSET] when it should start at the beginning. */
    val startPositionMs: Long = C.TIME_UNSET,
)

internal fun Playlist.toMediaQueue(
    selectedUri: String,
): PlaylistMediaQueue? {
    val startIndex = items.indexOfFirst { it.uri == selectedUri }
        .takeIf { it >= 0 }
        ?: return null

    // Each row carries its own resume point so the player picks it up both for the item being opened
    // and for any later swipe or next-button transition into another partly watched item.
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
                        .apply { setExtras(positionMs = item.video?.resumePositionMs) }
                        .build(),
                )
                .build()
        },
        startIndex = startIndex,
        startPositionMs = items[startIndex].video?.resumePositionMs ?: C.TIME_UNSET,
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
