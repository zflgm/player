package com.zflgm.player.core.data.repository

import com.zflgm.player.core.model.M3UPlaylist
import com.zflgm.player.core.model.M3UPlaylistItem
import com.zflgm.player.core.model.PlaylistItemSortMode
import com.zflgm.player.core.model.PlaylistRecord
import com.zflgm.player.core.model.PlaylistSnapshotDiff
import com.zflgm.player.core.model.PlaylistSummary
import com.zflgm.player.core.model.PlaylistType
import kotlinx.coroutines.flow.Flow

interface PlaylistRepository {

    fun observePlaylists(): Flow<List<PlaylistSummary>>

    fun observePlaylist(playlistId: Long): Flow<PlaylistRecord?>

    suspend fun getPlaylist(playlistId: Long): PlaylistRecord?

    suspend fun create(name: String, videoUris: List<String> = emptyList()): Long

    suspend fun createM3U(
        type: PlaylistType,
        source: String,
        playlist: M3UPlaylist,
    ): Long

    suspend fun replaceM3UItems(playlistId: Long, items: List<M3UPlaylistItem>)

    /** Creates an empty network snapshot of [source]; items stream in afterwards. */
    suspend fun createNetworkSnapshot(name: String, source: String): Long

    suspend fun appendNetworkSnapshotItems(playlistId: Long, videoUris: List<String>): Int

    suspend fun refreshNetworkSnapshot(
        playlistId: Long,
        discoveredUris: List<String>,
        sources: List<String> = emptyList(),
    ): PlaylistSnapshotDiff

    suspend fun rename(playlistId: Long, name: String)

    suspend fun delete(playlistId: Long)

    suspend fun addVideos(playlistId: Long, videoUris: List<String>): Int

    suspend fun removeVideo(playlistId: Long, videoUri: String)

    suspend fun removeVideos(playlistId: Long, videoUris: List<String>)

    /**
     * Drops [videoUri] from every playlist. A deleted file has to go everywhere at once: leaving the row
     * behind means a playlist entry that fails to play and can only be cleared by refreshing.
     */
    suspend fun removeVideoEverywhere(videoUri: String)

    /** Drops every item whose URI is [uriBase] or lives below it (folder deletion on the NAS). */
    suspend fun removeItemsUnderUriBase(uriBase: String) {}

    /** Rewrites playlist rows and linked folder sources after a rename/move on the NAS. */
    suspend fun rewriteUriBase(oldBase: String, newBase: String) {}

    /** Rewrites `position`; allowed for local playlists and network snapshots, not for linked M3U lists. */
    suspend fun replaceOrder(playlistId: Long, orderedUris: List<String>)

    /** Puts the rows back into the order they were first added. */
    suspend fun restoreInsertionOrder(playlistId: Long)

    /** Rewrites the display order of the playlists themselves. */
    suspend fun replacePlaylistOrder(orderedIds: List<Long>)

    /** Remembers which ordering this playlist's rows are kept in, for the sort menu and for re-applying it. */
    suspend fun setItemSort(playlistId: Long, sort: PlaylistItemSortMode)

    /** Remembers that a network folder feeds this playlist, so refresh can re-scan it. */
    suspend fun addNetworkSource(playlistId: Long, source: String)

    /** The network folders linked to this playlist, oldest first. */
    suspend fun getNetworkSources(playlistId: Long): List<String>

    /** Records that every linked folder was just re-scanned. */
    suspend fun markNetworkSourcesRefreshed(playlistId: Long, refreshedAt: Long)

    suspend fun markVideoPlayed(playlistId: Long, videoUri: String)

    suspend fun countFilePlaylistsBySource(source: String): Int
}
