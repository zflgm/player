package com.zflgm.player.core.media.network.clients

/**
 * Normalizes an absolute or relative remote path used by FTP/SFTP/WebDAV mutations and rejects
 * `.`/`..` segments. Paths coming from listings are expected to be clean, so this is a defensive
 * guard at the protocol boundary before a rename or delete is sent to the server.
 */
internal fun normalizeRemotePath(path: String): String {
    val raw = path.trim().replace('\\', '/')
    val absolute = raw.startsWith('/')
    val segments = raw.split('/').filter { it.isNotEmpty() }
    require(segments.none { it == "." || it == ".." }) { "Unsafe remote path: $path" }
    return if (absolute) {
        "/" + segments.joinToString("/")
    } else {
        segments.joinToString("/")
    }
}

/** Same guard for paths relative to a share/WebDAV base; an empty result means the root itself. */
internal fun normalizeRelativeRemotePath(path: String): String {
    val segments = path.trim().replace('\\', '/').split('/').filter { it.isNotEmpty() }
    require(segments.none { it == "." || it == ".." }) { "Unsafe remote path: $path" }
    return segments.joinToString("/")
}
