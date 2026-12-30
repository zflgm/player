package com.zflgm.player.core.media.network

/** What kind of media a file on a network location holds. */
enum class NetworkMediaKind {
    VIDEO,
    IMAGE,
    OTHER,
}

/** Image file extensions surfaced while browsing network locations. */
val networkImageExtensions = setOf(
    "jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heic", "heif",
)

fun isNetworkImageFile(name: String): Boolean = extensionOf(name) in networkImageExtensions

fun networkMediaKind(name: String): NetworkMediaKind = when {
    isNetworkVideoFile(name) -> NetworkMediaKind.VIDEO
    isNetworkImageFile(name) -> NetworkMediaKind.IMAGE
    else -> NetworkMediaKind.OTHER
}

fun isSupportedNetworkMediaFile(name: String): Boolean = networkMediaKind(name) != NetworkMediaKind.OTHER

fun networkImageMimeType(name: String): String = when (extensionOf(name)) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    "bmp" -> "image/bmp"
    "avif" -> "image/avif"
    "heic", "heif" -> "image/heif"
    else -> "image/*"
}

private fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase()
