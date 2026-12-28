package com.zflgm.player.feature.player.ui

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NeighbourPosterPrefetchTest {

    private fun playlistPlayer(currentIndex: Int): Player = object : SimpleBasePlayer(Looper.getMainLooper()) {
        private val state = State.Builder()
            .setAvailableCommands(
                Player.Commands.Builder()
                    .addAll(
                        Player.COMMAND_GET_TIMELINE,
                        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    )
                    .build(),
            )
            .setPlaylist(
                listOf("item0", "item1", "item2").mapIndexed { index, mediaId ->
                    MediaItemData.Builder(index)
                        .setMediaItem(MediaItem.Builder().setMediaId(mediaId).build())
                        .setDurationUs(60_000_000)
                        .build()
                },
            )
            .setCurrentMediaItemIndex(currentIndex)
            .setPlaybackState(Player.STATE_READY)
            .build()

        override fun getState(): State = state
    }

    @Test
    fun middleItemWarmsBothNeighboursNextFirst() {
        val player = playlistPlayer(currentIndex = 1)
        try {
            assertEquals(listOf("item2", "item0"), neighbourMediaIds(player))
        } finally {
            player.release()
        }
    }

    @Test
    fun firstItemOnlyWarmsTheNextOne() {
        val player = playlistPlayer(currentIndex = 0)
        try {
            assertEquals(listOf("item1"), neighbourMediaIds(player))
        } finally {
            player.release()
        }
    }

    @Test
    fun lastItemOnlyWarmsThePreviousOne() {
        val player = playlistPlayer(currentIndex = 2)
        try {
            assertEquals(listOf("item1"), neighbourMediaIds(player))
        } finally {
            player.release()
        }
    }

    @Test
    fun emptyPlaylistWarmsNothing() {
        val player = object : SimpleBasePlayer(Looper.getMainLooper()) {
            override fun getState(): State = State.Builder().build()
        }
        try {
            assertTrue(neighbourMediaIds(player).isEmpty())
        } finally {
            player.release()
        }
    }
}
