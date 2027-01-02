package com.zflgm.player.core.database.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.zflgm.player.core.database.entities.PlaylistEntity
import com.zflgm.player.core.database.entities.PlaylistItemEntity
import com.zflgm.player.core.database.entities.PlaylistSourceEntity
import com.zflgm.player.core.database.entities.PlaylistSummaryEntity
import com.zflgm.player.core.database.entities.PlaylistWithItems
import kotlinx.coroutines.flow.Flow

@Dao
interface PlaylistDao {

    @Query(
        """
        SELECT playlist.id, playlist.name, playlist.type, playlist.last_refreshed_at,
            COUNT(playlist_item.uri) AS item_count
        FROM playlist
        LEFT JOIN playlist_item ON playlist.id = playlist_item.playlist_id
        GROUP BY playlist.id
        ORDER BY playlist.sort_order, playlist.created_at, playlist.id
        """,
    )
    fun observeSummaries(): Flow<List<PlaylistSummaryEntity>>

    @Transaction
    @Query("SELECT * FROM playlist WHERE id = :playlistId")
    fun observePlaylist(playlistId: Long): Flow<PlaylistWithItems?>

    @Transaction
    @Query("SELECT * FROM playlist WHERE id = :playlistId")
    suspend fun getPlaylist(playlistId: Long): PlaylistWithItems?

    @Query("SELECT * FROM playlist WHERE id = :playlistId")
    suspend fun getPlaylistEntity(playlistId: Long): PlaylistEntity?

    @Query("SELECT * FROM playlist_item WHERE playlist_id = :playlistId ORDER BY position")
    suspend fun getItems(playlistId: Long): List<PlaylistItemEntity>

    /** The order rows were first added, which `position` no longer remembers once the list is sorted. */
    @Query("SELECT uri FROM playlist_item WHERE playlist_id = :playlistId ORDER BY rowid")
    suspend fun getInsertionOrderUris(playlistId: Long): List<String>

    @Query("SELECT * FROM playlist_item")
    suspend fun getAllItems(): List<PlaylistItemEntity>

    /** Above every existing row, so a playlist with gaps in its positions cannot collide. */
    @Query("SELECT COALESCE(MAX(position) + 1, 0) FROM playlist_item WHERE playlist_id = :playlistId")
    suspend fun nextItemPosition(playlistId: Long): Int

    /** Above every existing playlist, so a newly created one lands at the end of the list. */
    @Query("SELECT COALESCE(MAX(sort_order) + 1, 0) FROM playlist")
    suspend fun nextPlaylistSortOrder(): Int

    @Query("UPDATE playlist SET sort_order = :sortOrder WHERE id = :playlistId")
    suspend fun setPlaylistSortOrder(playlistId: Long, sortOrder: Int)

    @Insert
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertItems(items: List<PlaylistItemEntity>): List<Long>

    @Query("UPDATE playlist SET name = :name WHERE id = :playlistId")
    suspend fun renamePlaylist(playlistId: Long, name: String)

    @Query("UPDATE playlist SET item_sort = :sort WHERE id = :playlistId")
    suspend fun setItemSort(playlistId: Long, sort: String)

    @Query("DELETE FROM playlist WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSources(sources: List<PlaylistSourceEntity>): List<Long>

    @Query("SELECT source FROM playlist_source WHERE playlist_id = :playlistId ORDER BY id")
    suspend fun getSources(playlistId: Long): List<String>

    @Query("UPDATE playlist_source SET last_refreshed_at = :refreshedAt WHERE playlist_id = :playlistId")
    suspend fun markSourcesRefreshed(playlistId: Long, refreshedAt: Long)

    @Query("DELETE FROM playlist_item WHERE playlist_id = :playlistId AND uri = :uri")
    suspend fun deleteItem(playlistId: Long, uri: String)

    @Query("DELETE FROM playlist_item WHERE playlist_id = :playlistId AND uri IN (:uris)")
    suspend fun deleteItemsByUris(playlistId: Long, uris: List<String>)

    @Query("DELETE FROM playlist_item WHERE playlist_id = :playlistId")
    suspend fun deleteItemsForPlaylist(playlistId: Long)

    /**
     * Drops [uri] from every playlist. Used when the file itself is deleted: a row pointing at a file
     * that no longer exists plays as an error, and nothing but a refresh could clear it.
     */
    @Query("DELETE FROM playlist_item WHERE uri = :uri")
    suspend fun deleteItemEverywhere(uri: String)

    /**
     * Drops every playlist row whose URI lives at [pathBase] or below it. Used after deleting a
     * folder so all photos/videos inside it disappear from playlists without rescanning the NAS.
     * [pathBase] is the query-less media URI (e.g. `smb://host/share/Folder`).
     */
    @Query(
        """
        DELETE FROM playlist_item
        WHERE uri = :pathBase
           OR substr(uri, 1, length(:pathBase) + 1) = :pathBase || '/'
           OR substr(uri, 1, length(:pathBase) + 1) = :pathBase || '?'
        """,
    )
    suspend fun deleteItemsUnderUriBase(pathBase: String)

    @Query(
        """
        UPDATE playlist_item
        SET uri = :newBase || substr(uri, length(:oldBase) + 1)
        WHERE uri = :oldBase
           OR substr(uri, 1, length(:oldBase) + 1) = :oldBase || '/'
           OR substr(uri, 1, length(:oldBase) + 1) = :oldBase || '?'
        """,
    )
    suspend fun rewriteItemUriBase(oldBase: String, newBase: String)

    @Query(
        """
        UPDATE playlist
        SET source = :newBase || substr(source, length(:oldBase) + 1)
        WHERE source = :oldBase
           OR substr(source, 1, length(:oldBase) + 1) = :oldBase || '/'
           OR substr(source, 1, length(:oldBase) + 1) = :oldBase || '?'
        """,
    )
    suspend fun rewritePlaylistSourceBase(oldBase: String, newBase: String)

    @Query(
        """
        UPDATE playlist_source
        SET source = :newBase || substr(source, length(:oldBase) + 1)
        WHERE source = :oldBase
           OR substr(source, 1, length(:oldBase) + 1) = :oldBase || '/'
           OR substr(source, 1, length(:oldBase) + 1) = :oldBase || '?'
        """,
    )
    suspend fun rewriteLinkedSourceBase(oldBase: String, newBase: String)

    /** Keeps playlist rows and linked folder sources pointing at a renamed/moved path. */
    @Transaction
    suspend fun rewriteUriBase(oldBase: String, newBase: String) {
        if (oldBase == newBase) return
        rewriteItemUriBase(oldBase, newBase)
        rewritePlaylistSourceBase(oldBase, newBase)
        rewriteLinkedSourceBase(oldBase, newBase)
    }

    @Query(
        """
        UPDATE playlist
        SET last_refreshed_at = :refreshedAt
        WHERE id = :playlistId
        """,
    )
    suspend fun updateLastRefreshedAt(playlistId: Long, refreshedAt: Long)

    @Query("SELECT COUNT(*) FROM playlist WHERE type = :type AND source = :source")
    suspend fun countPlaylistsByTypeAndSource(type: String, source: String): Int

    @Query(
        """
        UPDATE playlist_item
        SET last_played_at = :playedAt
        WHERE playlist_id = :playlistId AND uri = :uri
        """,
    )
    suspend fun updateLastPlayedAt(playlistId: Long, uri: String, playedAt: Long): Int

    @Delete
    suspend fun deleteItems(items: List<PlaylistItemEntity>)

    /**
     * Moves every row to a disjoint negative position before writing the final 0..n-1 order. The
     * unique (playlist_id, position) index would otherwise trip if the stored positions had gaps.
     */
    @Query("UPDATE playlist_item SET position = -position - 1 WHERE playlist_id = :playlistId")
    suspend fun parkPositions(playlistId: Long)

    /** Rewrites `sort_order` for the whole list; the caller owns which ids are included. */
    @Transaction
    suspend fun replacePlaylistOrder(orderedIds: List<Long>) {
        orderedIds.forEachIndexed { index, playlistId ->
            setPlaylistSortOrder(playlistId, index)
        }
    }

    @Update
    suspend fun updateItems(items: List<PlaylistItemEntity>)

    @Transaction
    suspend fun createPlaylist(name: String, uris: List<String>): Long {
        val playlistId = insertPlaylist(PlaylistEntity(name = name, sortOrder = nextPlaylistSortOrder()))
        addItems(playlistId, uris)
        return playlistId
    }

    @Transaction
    suspend fun createM3UPlaylist(
        playlist: PlaylistEntity,
        items: List<PlaylistItemEntity>,
    ): Long {
        val playlistId = insertPlaylist(playlist.copy(sortOrder = nextPlaylistSortOrder()))
        insertItems(items.map { it.copy(playlistId = playlistId) })
        return playlistId
    }

    @Transaction
    suspend fun replaceM3UItems(
        playlistId: Long,
        items: List<PlaylistItemEntity>,
        refreshedAt: Long,
    ) {
        require(getPlaylistEntity(playlistId)?.type in LINKED_PLAYLIST_TYPES) {
            "Only linked playlists can be refreshed"
        }
        val playedAtByUri = getItems(playlistId).associate { it.uri to it.lastPlayedAt }
        deleteItemsForPlaylist(playlistId)
        insertItems(
            items.map { item ->
                item.copy(
                    playlistId = playlistId,
                    lastPlayedAt = playedAtByUri[item.uri],
                )
            },
        )
        updateLastRefreshedAt(playlistId, refreshedAt)
    }

    @Transaction
    suspend fun createSnapshotPlaylist(name: String, source: String): Long = insertPlaylist(
        PlaylistEntity(
            name = name,
            type = SNAPSHOT_PLAYLIST_TYPE,
            source = source,
            lastRefreshedAt = System.currentTimeMillis(),
            sortOrder = nextPlaylistSortOrder(),
        ),
    )

    /**
     * Reconciles a snapshot with a freshly scanned folder: vanished files leave, newly appeared
     * files join at the end, and everything still present keeps its row — and therefore its
     * playback position. Rows added by hand from outside the mirrored folder are kept: they are
     * not part of the scan and a refresh must not eat them.
     */
    @Transaction
    suspend fun applySnapshot(
        playlistId: Long,
        discoveredUris: List<String>,
        sources: List<String>,
        refreshedAt: Long,
    ): SnapshotDiff {
        val playlist = getPlaylistEntity(playlistId)
        require(playlist?.type == SNAPSHOT_PLAYLIST_TYPE) {
            "Only network snapshots can be re-scanned"
        }
        val currentItems = getItems(playlistId)
        val discovered = discoveredUris.distinct()
        val stillThere = discovered.toSet()
        val sourceUris = (listOfNotNull(playlist.source) + sources).distinct()
        val gone = currentItems.filter { item ->
            item.uri !in stillThere && sourceUris.any { source -> isUnderFolder(item.uri, source) }
        }
        if (gone.isNotEmpty()) {
            deleteItems(gone)
            normalizePositions(playlistId)
        }
        val keptUris = currentItems.mapTo(mutableSetOf()) { it.uri }
        val added = addItems(playlistId, discovered.filterNot { it in keptUris })
        updateLastRefreshedAt(playlistId, refreshedAt)
        return SnapshotDiff(added = added, removed = gone.size)
    }

    /** Appends one scanned batch; positions stay contiguous and duplicates are ignored. */
    @Transaction
    suspend fun appendSnapshotItems(playlistId: Long, uris: List<String>): Int {
        require(getPlaylistEntity(playlistId)?.type == SNAPSHOT_PLAYLIST_TYPE) {
            "Only network snapshots are built by scanning"
        }
        return addItems(playlistId, uris)
    }

    /** Item counts a snapshot refresh applied. */
    data class SnapshotDiff(val added: Int, val removed: Int)

    suspend fun requireEditablePlaylist(playlistId: Long) {
        require(normalizedPlaylistType(getPlaylistEntity(playlistId)) in REORDERABLE_PLAYLIST_TYPES) {
            "Only local and network playlists can be edited"
        }
    }

    /** Sort order lives in `position`, which snapshots and local lists both own; M3U rows are rewritten by refresh. */
    suspend fun requireReorderablePlaylist(playlistId: Long) {
        require(normalizedPlaylistType(getPlaylistEntity(playlistId)) in REORDERABLE_PLAYLIST_TYPES) {
            "Only local and network playlists can be reordered"
        }
    }

    /**
     * Matches the read-side model mapping: a legacy/unknown stored type falls back to LOCAL, while
     * linked M3U lists stay non-editable.
     */
    private fun normalizedPlaylistType(entity: PlaylistEntity?): String? {
        val type = entity?.type ?: return null
        return if (type in KNOWN_PLAYLIST_TYPES) type else LOCAL_PLAYLIST_TYPE
    }

    /** Appends below the highest position; rows already in the playlist are ignored. */
    @Transaction
    suspend fun addItems(playlistId: Long, uris: List<String>): Int {
        var nextPosition = nextItemPosition(playlistId)
        val newItems = uris.distinct().map { uri ->
            PlaylistItemEntity(
                playlistId = playlistId,
                uri = uri,
                position = nextPosition++,
            )
        }
        return insertItems(newItems).count { it != -1L }
    }

    @Transaction
    suspend fun removeItems(playlistId: Long, uris: List<String>) {
        if (uris.isEmpty()) return
        deleteItemsByUris(playlistId, uris)
        normalizePositions(playlistId)
    }

    @Transaction
    suspend fun removeItem(playlistId: Long, uri: String) {
        deleteItem(playlistId, uri)
        normalizePositions(playlistId)
    }

    @Transaction
    suspend fun markItemPlayed(playlistId: Long, uri: String, playedAt: Long) {
        require(updateLastPlayedAt(playlistId, uri, playedAt) == 1) {
            "Last played URI must belong to the playlist"
        }
    }

    @Transaction
    suspend fun replaceOrder(playlistId: Long, orderedUris: List<String>) {
        val currentItems = getItems(playlistId)
        val currentUris = currentItems.map { it.uri }
        val effectiveOrder = mergePlaylistOrder(currentUris, orderedUris)
        if (effectiveOrder == currentUris) return

        parkPositions(playlistId)
        val itemsByUri = currentItems.associateBy { it.uri }
        updateItems(
            effectiveOrder.mapIndexed { position, uri ->
                itemsByUri.getValue(uri).copy(position = position)
            },
        )
    }

    @Transaction
    suspend fun restoreInsertionOrder(playlistId: Long) {
        replaceOrder(playlistId, getInsertionOrderUris(playlistId))
    }

    /**
     * Drops library rows whose files disappeared from the media store. Only `content://` rows are
     * candidates: network and stream URIs live outside the library and must never be eaten here.
     */
    @Transaction
    suspend fun removeMissingLocalItems(existingUris: Set<String>) {
        val localPlaylistIds = getLocalPlaylistIds().toSet()
        val missingItems = getAllItems().filter {
            it.playlistId in localPlaylistIds &&
                it.uri.startsWith("content://") &&
                it.uri !in existingUris
        }
        if (missingItems.isEmpty()) return

        deleteItems(missingItems)
        missingItems.map { it.playlistId }.distinct().forEach { playlistId ->
            normalizePositions(playlistId)
        }
    }

    private suspend fun normalizePositions(playlistId: Long) {
        val items = getItems(playlistId)
        if (items.withIndex().all { (index, item) -> item.position == index }) return

        parkPositions(playlistId)
        updateItems(items.mapIndexed { position, item -> item.copy(position = position) })
    }

    /** Whether [itemUri] lives inside the folder [source] mirrors (both are NetworkUri strings). */
    private fun isUnderFolder(itemUri: String, source: String): Boolean {
        val base = source.substringBefore('?').trimEnd('/')
        val path = itemUri.substringBefore('?')
        return path == base || path.startsWith("$base/")
    }

    @Query("SELECT id FROM playlist WHERE type = 'LOCAL'")
    suspend fun getLocalPlaylistIds(): List<Long>

    companion object {
        private const val LOCAL_PLAYLIST_TYPE = "LOCAL"
        private const val SNAPSHOT_PLAYLIST_TYPE = "NETWORK"
        private val LINKED_PLAYLIST_TYPES = setOf("M3U_URL", "M3U_FILE")
        private val REORDERABLE_PLAYLIST_TYPES = setOf(LOCAL_PLAYLIST_TYPE, SNAPSHOT_PLAYLIST_TYPE)
        private val KNOWN_PLAYLIST_TYPES = REORDERABLE_PLAYLIST_TYPES + LINKED_PLAYLIST_TYPES
    }
}
