package com.zflgm.player.feature.player.ui

import com.zflgm.player.feature.player.state.ItemSwipeDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SwipeToChangeItemDirectionTest {
    @Test
    fun upwardSwipePastThresholdSelectsNextItem() {
        assertEquals(ItemSwipeDirection.NEXT, swipeToChangeItemDirection(verticalDragDistance = -200f, screenHeight = 1000f))
    }

    @Test
    fun downwardSwipePastThresholdSelectsPreviousItem() {
        assertEquals(ItemSwipeDirection.PREVIOUS, swipeToChangeItemDirection(verticalDragDistance = 200f, screenHeight = 1000f))
    }

    @Test
    fun distanceExactlyAtThresholdCountsAsASwipe() {
        assertEquals(ItemSwipeDirection.NEXT, swipeToChangeItemDirection(verticalDragDistance = -150f, screenHeight = 1000f))
        assertEquals(ItemSwipeDirection.PREVIOUS, swipeToChangeItemDirection(verticalDragDistance = 150f, screenHeight = 1000f))
    }

    @Test
    fun shortSwipeKeepsTheCurrentItem() {
        assertNull(swipeToChangeItemDirection(verticalDragDistance = 149f, screenHeight = 1000f))
        assertNull(swipeToChangeItemDirection(verticalDragDistance = -149f, screenHeight = 1000f))
        assertNull(swipeToChangeItemDirection(verticalDragDistance = 0f, screenHeight = 1000f))
    }

    /**
     * A quick flick that stops short of the distance threshold is still a deliberate swipe: the
     * picture used to follow the finger and spring back instead of switching, which is what made the
     * portrait gesture feel broken.
     */
    @Test
    fun quickFlickSwitchesEvenBeforeTheDistanceThreshold() {
        assertEquals(
            ItemSwipeDirection.NEXT,
            swipeToChangeItemDirection(
                verticalDragDistance = -60f,
                screenHeight = 1000f,
                verticalVelocity = -1200f,
            ),
        )
        assertEquals(
            ItemSwipeDirection.PREVIOUS,
            swipeToChangeItemDirection(
                verticalDragDistance = 60f,
                screenHeight = 1000f,
                verticalVelocity = 1200f,
            ),
        )
    }

    @Test
    fun slowShortDragStillKeepsTheCurrentItem() {
        assertNull(
            swipeToChangeItemDirection(
                verticalDragDistance = -60f,
                screenHeight = 1000f,
                verticalVelocity = -300f,
            ),
        )
        assertNull(
            swipeToChangeItemDirection(
                verticalDragDistance = 60f,
                screenHeight = 1000f,
                verticalVelocity = 300f,
            ),
        )
    }

    @Test
    fun slowDragPastTheThresholdStillSwitches() {
        assertEquals(
            ItemSwipeDirection.NEXT,
            swipeToChangeItemDirection(
                verticalDragDistance = -200f,
                screenHeight = 1000f,
                verticalVelocity = 0f,
            ),
        )
    }
}
