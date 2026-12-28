package com.zflgm.player.core.model

import java.io.Serializable
import java.util.Date

data class Video(
    val id: Long,
    val path: String,
    val parentPath: String = "",
    val duration: Long,
    val uriString: String,
    val nameWithExtension: String,
    val width: Int,
    val height: Int,
    val size: Long,
    val playbackPosition: Long? = null,
    val dateModified: Long = 0,
    val dateAdded: Long = 0,
    val formattedDuration: String = "",
    val formattedFileSize: String = "",
    val format: String? = null,
    val lastPlayedAt: Date? = null,
    val videoStream: VideoStreamInfo? = null,
    val audioStreams: List<AudioStreamInfo> = emptyList(),
    val subtitleStreams: List<SubtitleStreamInfo> = emptyList(),
) : Serializable {

    val displayName: String = nameWithExtension.substringBeforeLast(".")
    val playedPercentage: Float? = playbackPosition?.let { playbackPosition ->
        when {
            duration <= 0 -> null
            playbackPosition < 0 -> 1f
            else -> playbackPosition.toFloat() / duration.toFloat()
        }
    }

    /** Where pressing play should start, or null when the video should play from the beginning. */
    val resumePositionMs: Long?
        get() = resumablePositionMs(playbackPosition, duration)

    companion object {
        val sample = Video(
            id = 8,
            path = "/storage/emulated/0/Download/Avengers Endgame (2019) BluRay x264.mp4",
            parentPath = "/storage/emulated/0/Download",
            uriString = "",
            nameWithExtension = "Avengers Endgame (2019) BluRay x264.mp4",
            duration = 1000,
            width = 1920,
            height = 1080,
            size = 1000,
            formattedDuration = "29.36",
            formattedFileSize = "320KB",
            playbackPosition = 200,
        )
    }
}

/** Within this distance from the end a saved position is treated as "watched to the end". */
const val RESUME_END_MARGIN_MS = 5_000L

/**
 * The position playback should resume from, or null when it should start at zero.
 *
 * A finished video keeps a sentinel negative position (or a position a few milliseconds short of
 * the duration, depending on when it was stored), and resuming there would drop the viewer at the
 * credits every time. Both cases are turned into null here so every caller agrees on what a
 * resumable position is.
 */
fun resumablePositionMs(positionMs: Long?, durationMs: Long?): Long? {
    if (positionMs == null || positionMs <= 0) return null
    if (durationMs != null && durationMs > 0 && positionMs >= durationMs - RESUME_END_MARGIN_MS) return null
    return positionMs
}

fun List<Video>.recentPlayed(): Video? =
    filter { it.lastPlayedAt != null }.sortedByDescending { it.lastPlayedAt?.time }.firstOrNull()

fun Video.isNew(nowMillis: Long = System.currentTimeMillis(), thresholdDays: Int = 7): Boolean {
    if (lastPlayedAt != null || thresholdDays <= 0) return false
    val addedAtMillis = dateAdded * 1000L
    return nowMillis - addedAtMillis in 0..(thresholdDays * 24L * 60L * 60L * 1000L)
}
