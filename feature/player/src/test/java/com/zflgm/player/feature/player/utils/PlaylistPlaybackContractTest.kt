package com.zflgm.player.feature.player.utils

import androidx.media3.common.C
import com.zflgm.player.core.model.Playlist
import com.zflgm.player.core.model.PlaylistItem
import com.zflgm.player.core.model.PlaylistItemRecord
import com.zflgm.player.core.model.Video
import com.zflgm.player.core.model.PlaylistRecord
import com.zflgm.player.core.model.PlaylistType
import com.zflgm.player.feature.player.extensions.positionMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class PlaylistPlaybackContractTest {

    @Test
    fun queueKeepsDatabaseOrderAndSelectsRequestedUri() {
        val queue = playlistRecord().toMediaQueue("https://example.com/two")

        assertEquals(
            listOf("https://example.com/one", "https://example.com/two"),
            queue?.mediaItems?.map { it.mediaId },
        )
        assertEquals(1, queue?.startIndex)
    }

    @Test
    fun queueAddsParsedTitleAndArtworkMetadata() {
        val queue = playlistRecord().toMediaQueue("https://example.com/one")

        val item = queue?.mediaItems?.first()
        assertEquals("One", item?.mediaMetadata?.title)
        assertEquals(
            "https://example.com/one.png",
            item?.mediaMetadata?.artworkUri?.toString(),
        )
    }

    @Test
    fun missingSelectedEntryReturnsNullForSingleItemFallback() {
        assertNull(playlistRecord().toMediaQueue("https://example.com/missing"))
    }

    /**
     * The rows store no title, and only the playing item used to get one, so the rest of the queue came in
     * unnamed and the portrait swipe had nothing to show. A name is now read off the URI - except where the URI
     * ends in a MediaStore row id, which is a number rather than a name.
     */
    @Test
    fun queueNamesEveryItemWhereTheUriCarriesAName() {
        val record = PlaylistRecord(
            id = 3,
            name = "List",
            type = PlaylistType.LOCAL,
            source = null,
            items = listOf(
                PlaylistItemRecord(
                    position = 0,
                    uri = "smb://192.0.2.1/Media/%E6%97%A5%E6%9C%AC%E8%AA%9E.mkv?cid=3",
                ),
                PlaylistItemRecord(
                    position = 1,
                    uri = "content://media/external/video/1234",
                ),
            ),
            lastRefreshedAt = null,
        )

        val queue = record.toMediaQueue(selectedUri = "smb://192.0.2.1/Media/%E6%97%A5%E6%9C%AC%E8%AA%9E.mkv?cid=3")

        assertEquals("日本語", queue?.mediaItems?.first()?.mediaMetadata?.title)
        assertNull(queue?.mediaItems?.last()?.mediaMetadata?.title)
    }

    @Test
    fun enrichedQueueUsesLibraryTitleForRowsWithoutTheirOwn() {
        val uri = "content://media/external/video/9"
        val playlist = Playlist(
            id = 3,
            name = "Local list",
            type = PlaylistType.LOCAL,
            source = null,
            items = listOf(
                PlaylistItem(
                    position = 0,
                    uri = uri,
                    title = null,
                    tvgLogo = null,
                    duration = 0,
                    groupTitle = null,
                    video = Video(
                        id = 9,
                        path = "/storage/Movies/Trip.mp4",
                        duration = 1000,
                        uriString = uri,
                        nameWithExtension = "Trip.mp4",
                        width = 1920,
                        height = 1080,
                        size = 100,
                    ),
                ),
            ),
            lastRefreshedAt = null,
        )

        val queue = playlist.toMediaQueue(selectedUri = uri)

        assertEquals("Trip", queue?.mediaItems?.single()?.mediaMetadata?.title)
    }

    @Test
    fun enrichedQueueCarriesEachItemsSavedPosition() {
        val first = "content://media/external/video/1"
        val second = "content://media/external/video/2"
        val playlist = playlistOf(
            playlistVideoItem(position = 0, uri = first, playbackPosition = 30_000, duration = 100_000),
            playlistVideoItem(position = 1, uri = second, playbackPosition = 55_000, duration = 100_000),
        )

        val queue = playlist.toMediaQueue(selectedUri = first)

        assertEquals(30_000L, queue?.startPositionMs)
        assertEquals(30_000L, queue?.mediaItems?.first()?.mediaMetadata?.positionMs)
        assertEquals(55_000L, queue?.mediaItems?.last()?.mediaMetadata?.positionMs)
    }

    @Test
    fun queueStartingOnAnUnwatchedItemLeavesStartToThePlayer() {
        val first = "content://media/external/video/1"
        val second = "content://media/external/video/2"
        val playlist = playlistOf(
            playlistVideoItem(position = 0, uri = first, playbackPosition = 30_000, duration = 100_000),
            playlistVideoItem(position = 1, uri = second, playbackPosition = null, duration = 100_000),
        )

        val queue = playlist.toMediaQueue(selectedUri = second)

        assertEquals(C.TIME_UNSET, queue?.startPositionMs)
        assertEquals(30_000L, queue?.mediaItems?.first()?.mediaMetadata?.positionMs)
        assertNull(queue?.mediaItems?.last()?.mediaMetadata?.positionMs)
    }

    /**
     * A video watched to its end stores either the negative sentinel or its last few milliseconds;
     * both mean "play again from the beginning" rather than "resume at the credits".
     */
    @Test
    fun finishedPositionsAreNotResumed() {
        val finished = "content://media/external/video/1"
        val cleared = "content://media/external/video/2"

        val nearEnd = playlistOf(
            playlistVideoItem(position = 0, uri = finished, playbackPosition = 98_000, duration = 100_000),
        ).toMediaQueue(selectedUri = finished)
        val sentinel = playlistOf(
            playlistVideoItem(position = 0, uri = cleared, playbackPosition = C.TIME_UNSET, duration = 100_000),
        ).toMediaQueue(selectedUri = cleared)

        assertEquals(C.TIME_UNSET, nearEnd?.startPositionMs)
        assertNull(nearEnd?.mediaItems?.single()?.mediaMetadata?.positionMs)
        assertEquals(C.TIME_UNSET, sentinel?.startPositionMs)
        assertNull(sentinel?.mediaItems?.single()?.mediaMetadata?.positionMs)
    }

    private fun playlistOf(vararg items: PlaylistItem) = Playlist(
        id = 4,
        name = "Local",
        type = PlaylistType.LOCAL,
        source = null,
        items = items.toList(),
        lastRefreshedAt = null,
    )

    private fun playlistVideoItem(
        position: Int,
        uri: String,
        playbackPosition: Long?,
        duration: Long,
    ) = PlaylistItem(
        position = position,
        uri = uri,
        title = null,
        tvgLogo = null,
        duration = 0,
        groupTitle = null,
        video = Video(
            id = position.toLong(),
            path = uri,
            duration = duration,
            uriString = uri,
            nameWithExtension = "video$position.mp4",
            width = 0,
            height = 0,
            size = 0,
            playbackPosition = playbackPosition,
        ),
    )

    private fun playlistRecord() = PlaylistRecord(
        id = 7,
        name = "Channels",
        type = PlaylistType.M3U_URL,
        source = "https://example.com/list.m3u",
        items = listOf(
            PlaylistItemRecord(
                position = 0,
                uri = "https://example.com/one",
                title = "One",
                tvgLogo = "https://example.com/one.png",
            ),
            PlaylistItemRecord(
                position = 1,
                uri = "https://example.com/two",
                title = "Two",
            ),
        ),
        lastRefreshedAt = 123,
    )
}
