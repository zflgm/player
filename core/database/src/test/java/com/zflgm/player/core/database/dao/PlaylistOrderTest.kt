package com.zflgm.player.core.database.dao

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistOrderTest {

    @Test
    fun fullOrderIsAppliedAsRequested() {
        val current = listOf("a", "b", "c")

        assertEquals(
            listOf("c", "a", "b"),
            mergePlaylistOrder(current, listOf("c", "a", "b")),
        )
    }

    @Test
    fun hiddenRowsAreKeptAfterTheRequestedOrder() {
        val current = listOf("visible-1", "missing-1", "visible-2", "missing-2")

        assertEquals(
            listOf("visible-2", "visible-1", "missing-1", "missing-2"),
            mergePlaylistOrder(current, listOf("visible-2", "visible-1")),
        )
    }

    @Test
    fun emptyVisibleOrderKeepsEveryStoredRow() {
        val current = listOf("missing-1", "missing-2")

        assertEquals(current, mergePlaylistOrder(current, emptyList()))
    }

    @Test
    fun duplicatesAndUnknownUrisAreFilteredInsteadOfFailingTheSort() {
        assertEquals(
            listOf("a", "b"),
            mergePlaylistOrder(listOf("a", "b"), listOf("a", "a", "ghost")),
        )
    }
}
