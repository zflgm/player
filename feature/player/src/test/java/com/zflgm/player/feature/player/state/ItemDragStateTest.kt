package com.zflgm.player.feature.player.state

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemDragStateTest {

    @Test
    fun dragUpwardsSlidesThePictureOffTheTop() {
        assertEquals(-1000f, slideOutTarget(offset = -300f, screenHeight = 1000f), 0f)
    }

    @Test
    fun dragDownwardsSlidesThePictureOffTheBottom() {
        assertEquals(1000f, slideOutTarget(offset = 300f, screenHeight = 1000f), 0f)
    }

    /** A release that has not moved the picture yet still has to land somewhere, and it goes down. */
    @Test
    fun unmovedPictureSlidesOffTheBottom() {
        assertEquals(1000f, slideOutTarget(offset = 0f, screenHeight = 1000f), 0f)
    }

    /** The panel the picture uncovers carries the way it is going, the item waiting there and its poster. */
    @Test
    fun dragUncoversThePanelWithItsDirectionNameAndPoster() = runTest {
        val state = ItemDragState(scope = this)

        state.onDragStart()
        state.onDrag(
            dragAmount = -10f,
            screenHeight = 1000f,
            direction = ItemSwipeDirection.NEXT,
            title = "Second video",
            mediaId = "item-2",
        )

        assertTrue(state.backdropVisible)
        assertEquals(ItemSwipeDirection.NEXT, state.backdropDirection)
        assertEquals("Second video", state.backdropTitle)
        assertEquals("item-2", state.backdropMediaId)
    }

    @Test
    fun aNewDragClearsThePanelTheLastOneLeft() = runTest {
        val state = ItemDragState(scope = this)
        state.onDrag(
            dragAmount = -10f,
            screenHeight = 1000f,
            direction = ItemSwipeDirection.NEXT,
            title = "Second video",
            mediaId = "item-2",
        )

        state.onDragStart()

        assertFalse(state.backdropVisible)
        assertNull(state.backdropDirection)
        assertNull(state.backdropTitle)
        assertNull(state.backdropMediaId)
    }

    /** Heading past an end of the list the panel is still there, with nothing to promise on it. */
    @Test
    fun panelStaysBlankWhereTheListOfItemsEnds() = runTest {
        val state = ItemDragState(scope = this)

        state.onDrag(
            dragAmount = -10f,
            screenHeight = 1000f,
            direction = null,
            title = null,
            mediaId = null,
        )

        assertTrue(state.backdropVisible)
        assertNull(state.backdropDirection)
        assertNull(state.backdropTitle)
        assertNull(state.backdropMediaId)
    }

    /**
     * The picture answers the finger where it is, not one animation later: a drag event is a write, and events
     * arrive faster than frames.
     */
    @Test
    fun everyDragPixelMovesThePictureImmediately() = runTest {
        val state = ItemDragState(scope = this)
        state.onDragStart()

        state.onDrag(
            dragAmount = -40f,
            screenHeight = 1000f,
            direction = ItemSwipeDirection.NEXT,
            title = null,
            mediaId = "item-2",
        )
        state.onDrag(
            dragAmount = -10f,
            screenHeight = 1000f,
            direction = ItemSwipeDirection.NEXT,
            title = null,
            mediaId = "item-2",
        )

        assertEquals(-50f, state.offset, 0f)
    }

    @Test
    fun aDragLongerThanTheScreenStopsAtItsEdge() = runTest {
        val state = ItemDragState(scope = this)
        state.onDragStart()

        state.onDrag(
            dragAmount = -5000f,
            screenHeight = 1000f,
            direction = ItemSwipeDirection.NEXT,
            title = null,
            mediaId = "item-2",
        )

        assertEquals(-1000f, state.offset, 0f)
    }

    /** Throwing a second swipe while the first picture is still gliding back: the finger owns it from pixel one. */
    @Test
    fun aNewDragTakesThePictureBackFromAGlide() {
        val state = ItemDragState(scope = glideScope())
        state.onDrag(
            dragAmount = -100f,
            screenHeight = 1000f,
            direction = ItemSwipeDirection.NEXT,
            title = null,
            mediaId = "item-2",
        )

        state.onDragEnd(changingItem = false, screenHeight = 1000f)
        state.onDragStart()
        state.onDrag(
            dragAmount = 30f,
            screenHeight = 1000f,
            direction = ItemSwipeDirection.PREVIOUS,
            title = null,
            mediaId = "item-0",
        )

        assertEquals(30f, state.offset, 0f)
    }

    /**
     * A committed swipe hands the incoming poster over to the surface: it is remembered the moment
     * the swipe commits, before the slide has ended, so the gap after the slide never falls back
     * to the shutter.
     */
    @Test
    fun committedSwipeKeepsTheIncomingPosterUntilTheFirstFrame() {
        val state = ItemDragState(scope = glideScope())
        state.onDrag(
            dragAmount = -100f,
            screenHeight = 1000f,
            direction = ItemSwipeDirection.NEXT,
            title = "Second video",
            mediaId = "item-2",
        )

        state.onDragEnd(changingItem = true, screenHeight = 1000f)
        assertEquals("item-2", state.pendingPosterMediaId)

        state.clearPendingPosterUnless("item-2")
        assertEquals("item-2", state.pendingPosterMediaId)

        state.clearPendingPosterUnless("item-3")
        assertNull(state.pendingPosterMediaId)
    }

    @Test
    fun firstFrameClearsTheHeldPoster() {
        val state = ItemDragState(scope = glideScope())
        state.onDrag(
            dragAmount = -100f,
            screenHeight = 1000f,
            direction = ItemSwipeDirection.NEXT,
            title = null,
            mediaId = "item-2",
        )
        state.onDragEnd(changingItem = true, screenHeight = 1000f)

        state.clearPendingPoster()

        assertNull(state.pendingPosterMediaId)
    }

    /** A short swipe springs back, so there is no new item and no poster to hold. */
    @Test
    fun cancelledSwipeLeavesNoHeldPoster() {
        val state = ItemDragState(scope = glideScope())
        state.onDrag(
            dragAmount = -100f,
            screenHeight = 1000f,
            direction = ItemSwipeDirection.NEXT,
            title = null,
            mediaId = "item-2",
        )

        state.onDragEnd(changingItem = false, screenHeight = 1000f)

        assertNull(state.pendingPosterMediaId)
    }

    /** A scope that can run an animation on the JVM: the release glide waits on a frame clock of its own. */
    private fun glideScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + BroadcastFrameClock())
}
