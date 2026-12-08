package com.zflgm.player.core.model

data class M3UPlaylist(
    val playlistName: String,
    val items: List<M3UPlaylistItem>,
    /** Entries that could not be resolved and were left out of [items]. */
    val skippedEntries: Int = 0,
)

data class M3UPlaylistItem(
    val uri: String,
    val title: String?,
    val tvgLogo: String?,
    val duration: Int = UNKNOWN_DURATION,
    val groupTitle: String?,
) {
    companion object {
        const val UNKNOWN_DURATION = -1
    }
}
