package com.zflgm.player.core.model

enum class PlaylistMediaKind {
    VIDEO,
    IMAGE,
}

private val PLAYLIST_IMAGE_EXTENSIONS = setOf(
    "jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heic", "heif",
)

/** Classifies a playlist row by its URI suffix; rows without a known image extension stay videos. */
fun playlistMediaKind(uri: String): PlaylistMediaKind {
    val fileName = uri.substringBefore('?').substringAfterLast('/')
    val extension = fileName.substringAfterLast('.', "").lowercase()
    return if (extension in PLAYLIST_IMAGE_EXTENSIONS) PlaylistMediaKind.IMAGE else PlaylistMediaKind.VIDEO
}

val PlaylistItem.mediaKind: PlaylistMediaKind
    get() = playlistMediaKind(uri)

val PlaylistItem.isImage: Boolean
    get() = mediaKind == PlaylistMediaKind.IMAGE

val PlaylistItem.isVideo: Boolean
    get() = mediaKind == PlaylistMediaKind.VIDEO
