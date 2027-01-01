package com.zflgm.player.feature.network.screens.browse

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetworkGridDragSelectionTest {
    private val bounds = listOf(
        GridItemBounds(index = 0, left = 0f, top = 0f, right = 100f, bottom = 100f),
        GridItemBounds(index = 1, left = 108f, top = 0f, right = 208f, bottom = 100f),
        GridItemBounds(index = 2, left = 0f, top = 110f, right = 100f, bottom = 210f),
        GridItemBounds(index = 3, left = 108f, top = 110f, right = 208f, bottom = 210f),
    )

    @Test
    fun `hit test prefers the item containing the pointer`() {
        assertEquals(0, hitTestGridItem(Offset(50f, 50f), bounds))
        assertEquals(3, hitTestGridItem(Offset(200f, 200f), bounds))
    }

    @Test
    fun `hit test maps gaps and outer padding to the nearest item`() {
        assertEquals(0, hitTestGridItem(Offset(4f, 4f), bounds))
        assertEquals(1, hitTestGridItem(Offset(106f, 50f), bounds))
        assertEquals(2, hitTestGridItem(Offset(20f, 107f), bounds))
        assertEquals(2, hitTestGridItem(Offset(-50f, 250f), bounds))
        assertNull(hitTestGridItem(Offset(10f, 10f), emptyList()))
    }

    @Test
    fun `drag intent keeps vertical swipes for scrolling and horizontal swipes for selection`() {
        val slop = 16f
        assertEquals(DragSelectIntent.UNDECIDED, dragSelectIntent(Offset(6f, 6f), slop))
        assertEquals(DragSelectIntent.SELECT, dragSelectIntent(Offset(30f, 5f), slop))
        assertEquals(DragSelectIntent.SELECT, dragSelectIntent(Offset(-30f, 10f), slop))
        assertEquals(DragSelectIntent.SELECT, dragSelectIntent(Offset(20f, 20f), slop))
        assertEquals(DragSelectIntent.SCROLL, dragSelectIntent(Offset(5f, 30f), slop))
        assertEquals(DragSelectIntent.SCROLL, dragSelectIntent(Offset(10f, -30f), slop))
    }

    @Test
    fun `drag selection applies ranges to a snapshot in both directions`() {
        val base = setOf("a", "b")
        assertEquals(setOf("a", "b", "c", "d"), applyDragSelection(base, listOf("c", "d"), select = true))
        assertEquals(setOf("a"), applyDragSelection(setOf("a", "b", "c"), listOf("b", "c"), select = false))
        assertEquals(base, applyDragSelection(base, emptyList(), select = true))
    }
}
