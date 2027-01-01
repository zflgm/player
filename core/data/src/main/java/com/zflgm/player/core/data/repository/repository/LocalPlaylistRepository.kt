package com.zflgm.player.core.data.repository

import com.zflgm.player.core.database.dao.PlaylistDao
import com.zflgm.player.core.database.entities.PlaylistEntity
import com.zflgm.player.core.database.entities.PlaylistSourceEntity
import com.zflgm.player.core.database.entities.PlaylistItemEntity
import com.zflgm.player.core.database.entities.PlaylistSummaryEntity
import com.zflgm.player.core.database.entities.PlaylistWithItems
import com.zflgm.player.core.model.M3UPlaylist
import com.zflgm.player.core.model.M3UPlaylistItem
import com.zflgm.player.core.model.PlaylistItemRecord
import com.zflgm.player.core.model.PlaylistItemSortMode
import com.zflgm.player.core.model.PlaylistRecord
import com.zflgm.player.core.model.PlaylistSnapshotDiff
import com.zflgm.player.core.model.PlaylistSummary
import com.zflgm.player.core.model.PlaylistType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Single

@Single
class LocalPlaylistRepository(
    private val playlistDao: PlaylistDao,
) : PlaylistRepository {

    override fun observePlaylists(): Flow<List<PlaylistSummary>> =
        playlistDao.observeSummaries().map { summaries ->
            summaries.map(PlaylistSummaryEntity::toModel)
        }

    override fun observePlaylist(playlistId: Long): Flow<PlaylistRecord?> =
        playlistDao.observePlaylist(playlistId).map { it?.toModel() }

    override suspend fun getPlaylist(playlistId: Long): PlaylistRecord? =
        playlistDao.getPlaylist(playlistId)?.toModel()

    override suspend fun create(name: String, videoUris: List<String>): Long =
        playlistDao.createPlaylist(
            name = name.validatedName(),
            uris = videoUris.distinct(),
        )

    override suspend fun createM3U(
        type: PlaylistType,
        source: String,
        playlist: M3UPlaylist,
    ): Long {
        require(type == PlaylistType.M3U_URL || type == PlaylistType.M3U_FILE)
        val refreshedAt = System.currentTimeMillis()
        return playlistDao.createM3UPlaylist(
            playlist = PlaylistEntity(
                name = playlist.playlistName.validatedName(),
                type = type.name,
                source = source,
                lastRefreshedAt = refreshedAt,
            ),
            items = playlist.items.toEntities(),
        )
    }

    override suspend fun replaceM3UItems(
        playlistId: Long,
        items: List<M3UPlaylistItem>,
    ) {
        playlistDao.replaceM3UItems(
            playlistId = playlistId,
            items = items.toEntities(playlistId),
            refreshedAt = System.currentTimeMillis(),
        )
    }

    override suspend fun createNetworkSnapshot(name: String, source: String): Long =
        playlistDao.createSnapshotPlaylist(
            name = name.validatedName(),
            source = source,
        )

    override suspend fun appendNetworkSnapshotItems(playlistId: Long, videoUris: List<String>): Int =
        playlistDao.appendSnapshotItems(playlistId, videoUris.distinct())

    override suspend fun refreshNetworkSnapshot(
        playlistId: Long,
        discoveredUris: List<String>,
        sources: List<String>,
    ): PlaylistSnapshotDiff {
        val diff = playlistDao.applySnapshot(
            playlistId = playlistId,
            discoveredUris = discoveredUris.distinct(),
            sources = sources.distinct(),
            refreshedAt = System.currentTimeMillis(),
        )
        return PlaylistSnapshotDiff(added = diff.added, removed = diff.removed)
    }

    override suspend fun rename(playlistId: Long, name: String) {
        playlistDao.renamePlaylist(playlistId, name.validatedName())
    }

    override suspend fun delete(playlistId: Long) {
        playlistDao.deletePlaylist(playlistId)
    }

    override suspend fun addVideos(playlistId: Long, videoUris: List<String>): Int {
        playlistDao.requireEditablePlaylist(playlistId)
        return playlistDao.addItems(playlistId, videoUris.distinct())
    }

    override suspend fun removeVideo(playlistId: Long, videoUri: String) {
        playlistDao.requireEditablePlaylist(playlistId)
        playlistDao.removeItem(playlistId, videoUri)
    }

    override suspend fun removeVideos(playlistId: Long, videoUris: List<String>) {
        playlistDao.requireEditablePlaylist(playlistId)
        playlistDao.removeItems(playlistId, videoUris)
    }

    override suspend fun removeVideoEverywhere(videoUri: String) {
        playlistDao.deleteItemEverywhere(videoUri)
    }

    override suspend fun removeItemsUnderUriBase(uriBase: String) {
        playlistDao.deleteItemsUnderUriBase(uriBase)
    }

    override suspend fun rewriteUriBase(oldBase: String, newBase: String) {
        playlistDao.rewriteUriBase(oldBase, newBase)
    }

    override suspend fun replaceOrder(playlistId: Long, orderedUris: List<String>) {
        playlistDao.requireReorderablePlaylist(playlistId)
        playlistDao.replaceOrder(playlistId, orderedUris)
    }

    override suspend fun restoreInsertionOrder(playlistId: Long) {
        playlistDao.requireReorderablePlaylist(playlistId)
        playlistDao.restoreInsertionOrder(playlistId)
    }

    override suspend fun replacePlaylistOrder(orderedIds: List<Long>) {
        playlistDao.replacePlaylistOrder(orderedIds)
    }

    override suspend fun setItemSort(playlistId: Long, sort: PlaylistItemSortMode) {
        playlistDao.setItemSort(playlistId, sort.name)
    }

    override suspend fun addNetworkSource(playlistId: Long, source: String) {
        playlistDao.insertSources(listOf(PlaylistSourceEntity(playlistId = playlistId, source = source)))
    }

    override suspend fun getNetworkSources(playlistId: Long): List<String> =
        playlistDao.getSources(playlistId)

    override suspend fun markNetworkSourcesRefreshed(playlistId: Long, refreshedAt: Long) {
        playlistDao.markSourcesRefreshed(playlistId, refreshedAt)
    }

    override suspend fun markVideoPlayed(playlistId: Long, videoUri: String) {
        playlistDao.markItemPlayed(
            playlistId = playlistId,
            uri = videoUri,
            playedAt = System.currentTimeMillis(),
        )
    }

    override suspend fun countFilePlaylistsBySource(source: String): Int =
        playlistDao.countPlaylistsByTypeAndSource(PlaylistType.M3U_FILE.name, source)
}

private fun String.validatedName(): String =
    trim().also { require(it.isNotEmpty()) { "Playlist name cannot be blank" } }

private fun PlaylistSummaryEntity.toModel() = PlaylistSummary(
    id = id,
    name = name,
    type = PlaylistType.entries.firstOrNull { it.name == type } ?: PlaylistType.LOCAL,
    itemCount = itemCount,
    lastRefreshedAt = lastRefreshedAt,
)

private fun PlaylistWithItems.toModel() = PlaylistRecord(
    id = playlist.id,
    name = playlist.name,
    type = PlaylistType.entries.firstOrNull { it.name == playlist.type } ?: PlaylistType.LOCAL,
    source = playlist.source,
    items = items.sortedBy { it.position }.map { item ->
        PlaylistItemRecord(
            position = item.position,
            uri = item.uri,
            title = item.title,
            tvgLogo = item.tvgLogo,
            duration = item.duration,
            groupTitle = item.groupTitle,
            lastPlayedAt = item.lastPlayedAt,
        )
    },
    lastRefreshedAt = playlist.lastRefreshedAt,
    itemSort = playlist.itemSort
        ?.let { stored -> PlaylistItemSortMode.entries.firstOrNull { it.name == stored } }
        ?: PlaylistItemSortMode.CUSTOM,
)

private fun List<M3UPlaylistItem>.toEntities(playlistId: Long = 0): List<PlaylistItemEntity> =
    mapIndexed { position, item ->
        PlaylistItemEntity(
            playlistId = playlistId,
            uri = item.uri,
            position = position,
            title = item.title,
            tvgLogo = item.tvgLogo,
            duration = item.duration,
            groupTitle = item.groupTitle,
        )
    }
