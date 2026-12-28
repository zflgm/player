package com.zflgm.player.feature.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.zflgm.player.core.ui.theme.PlayerTheme
import com.zflgm.player.feature.player.state.ItemDragState
import com.zflgm.player.feature.player.state.ItemSwipeDirection
import com.zflgm.player.feature.player.state.ItemSwipeDirection.NEXT
import com.zflgm.player.feature.player.state.ItemSwipeDirection.PREVIOUS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-port")
class ItemDragBackdropTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** The backdrop layer fills the frame it is handed so its clip is measured in frame coordinates. */
    @Test
    fun panelFillsTheSpaceItIsGiven() {
        setContent(direction = NEXT, title = "Episode Seven", mediaId = null)

        val space = composeRule.onNodeWithTag(TEST_SPACE_TAG).fetchSemanticsNode().boundsInRoot
        val panel = composeRule.onNodeWithTag(ITEM_DRAG_BACKDROP_TEST_TAG).fetchSemanticsNode().boundsInRoot

        assertTrue("the panel was given no space", space.width > 0f && space.height > 0f)
        assertEquals("left", space.left, panel.left, 0f)
        assertEquals("top", space.top, panel.top, 0f)
        assertEquals("width", space.width, panel.width, 0f)
        assertEquals("height", space.height, panel.height, 0f)
    }

    /** With a neighbour poster the uncovered strip shows that picture, not a worded placeholder. */
    @Test
    fun neighbourPosterReplacesTheWordedPanel() {
        setContent(direction = NEXT, title = "Episode Seven", mediaId = "item-next")

        composeRule.onNodeWithText("item-next").assertIsDisplayed()
        composeRule.onNodeWithText("Next").assertDoesNotExist()
        composeRule.onNodeWithText("Episode Seven").assertDoesNotExist()
    }

    /** A drag towards the next item reveals the bottom strip of its still frame and nothing over the picture. */
    @Test
    fun upwardsDragRevealsTheNextPosterOnlyInTheUncoveredBand() {
        val image = capturePoster(direction = NEXT, drag = -0.001f, pictureTopFraction = 0.3f, pictureBottomFraction = 0.7f)

        assertTrue(
            "the next poster was not painted in the band below the picture",
            isPosterRed(image.getPixel(EDGE_SAMPLE_X, (image.height * 0.85f).toInt())),
        )
        assertTrue(
            "the next poster painted over the picture",
            !isPosterRed(image.getPixel(EDGE_SAMPLE_X, (image.height * 0.5f).toInt())),
        )
    }

    /** A drag towards the previous item reveals the top strip of its poster and nothing over the picture. */
    @Test
    fun downwardsDragRevealsThePreviousPosterOnlyInTheUncoveredBand() {
        val image = capturePoster(direction = PREVIOUS, drag = 0.001f, pictureTopFraction = 0.3f, pictureBottomFraction = 0.7f)

        assertTrue(
            "the previous poster was not painted in the band above the picture",
            isPosterRed(image.getPixel(EDGE_SAMPLE_X, (image.height * 0.15f).toInt())),
        )
        assertTrue(
            "the previous poster painted over the picture",
            !isPosterRed(image.getPixel(EDGE_SAMPLE_X, (image.height * 0.5f).toInt())),
        )
    }

    /** Deeper into the swipe the revealed strip grows: by 45% of the frame the midpoint is poster. */
    @Test
    fun deeperDragRevealsThePosterPastTheMiddleOfTheFrame() {
        val deep = capturePoster(direction = NEXT, drag = -0.45f, pictureTopFraction = 0.3f, pictureBottomFraction = 0.7f)

        // At -0.45 of the frame the picture's bottom edge sits at 0.25 of the frame, so the
        // midpoint of the screen is inside the band now.
        assertTrue(isPosterRed(deep.getPixel(EDGE_SAMPLE_X, (deep.height * 0.5f).toInt())))
    }

    /** Without a neighbour there is no frame to show, so the drag falls back to a short edge hint. */
    @Test
    fun draggingPastTheLastItemSaysSo() {
        setContent(direction = null, title = null, mediaId = null, drag = -1f)

        composeRule.onNodeWithText("Already the last video").assertIsDisplayed()
        composeRule.onNodeWithText("Next").assertDoesNotExist()
    }

    @Test
    fun draggingPastTheFirstItemSaysSo() {
        setContent(direction = null, title = null, mediaId = null, drag = 1f)

        composeRule.onNodeWithText("Already the first video").assertIsDisplayed()
        composeRule.onNodeWithText("Previous").assertDoesNotExist()
    }

    /** If the neighbour is known but its poster cannot be shown, the name and direction still say what happens. */
    @Test
    fun fallbackPanelStillNamesTheNeighbourWithoutAPoster() {
        setContent(direction = NEXT, title = "Episode Seven", mediaId = null)

        composeRule.onNodeWithText("Next").assertIsDisplayed()
        composeRule.onNodeWithText("Episode Seven").assertIsDisplayed()
    }

    @Test
    fun fallbackDirectionIsShownWithoutAName() {
        setContent(direction = NEXT, title = null, mediaId = null)

        composeRule.onNodeWithText("Next").assertIsDisplayed()
    }

    /** The hint is anchored to the side the picture is vacating, clear of the frame still in place. */
    @Test
    fun hintIsPrintedBelowThePictureLeavingUpwards() {
        setContent(direction = null, title = null, mediaId = null, drag = -1f)

        val space = composeRule.onNodeWithTag(TEST_SPACE_TAG).fetchSemanticsNode().boundsInRoot
        val hint = composeRule.onNodeWithText("Already the last video").fetchSemanticsNode().boundsInRoot

        assertTrue(
            "the hint sat at ${hint.top} in a space of height ${space.height}",
            hint.top > space.top + space.height / 2f,
        )
    }

    @Test
    fun hintIsPrintedAboveThePictureLeavingDownwards() {
        setContent(direction = null, title = null, mediaId = null, drag = 1f)

        val space = composeRule.onNodeWithTag(TEST_SPACE_TAG).fetchSemanticsNode().boundsInRoot
        val hint = composeRule.onNodeWithText("Already the first video").fetchSemanticsNode().boundsInRoot

        assertTrue(
            "the hint sat at ${hint.bottom} in a space of height ${space.height}",
            hint.bottom < space.top + space.height / 2f,
        )
    }

    /** The frame the phone reports: 1080x2340 with a 16:9 picture centred in it. */
    @Test
    fun upwardDragPaintsFromThePicturesNewBottomEdgeToTheFrame() {
        val band = backdropBand(
            frameWidth = 1080f,
            frameHeight = 2340f,
            pictureTop = 866f,
            pictureBottom = 1474f,
            offset = -500f,
            direction = NEXT,
        )

        assertNotNull(band)
        assertEquals("left", 0f, band!!.left, 0f)
        assertEquals("top", 974f, band.top, 0f)
        assertEquals("right", 1080f, band.right, 0f)
        assertEquals("bottom", 2340f, band.bottom, 0f)
    }

    @Test
    fun downwardDragPaintsFromTheFrameToThePicturesNewTopEdge() {
        val band = backdropBand(
            frameWidth = 1080f,
            frameHeight = 2340f,
            pictureTop = 866f,
            pictureBottom = 1474f,
            offset = 500f,
            direction = PREVIOUS,
        )

        assertNotNull(band)
        assertEquals("top", 0f, band!!.top, 0f)
        assertEquals("bottom", 1366f, band.bottom, 0f)
    }

    /** A swipe towards an end of the list names no neighbour, but the picture has still let go of a side. */
    @Test
    fun anUnnamedDragStillPaintsTheSideTheFingerCameFrom() {
        val upwards = backdropBand(
            frameWidth = 1080f,
            frameHeight = 2340f,
            pictureTop = 0f,
            pictureBottom = 2340f,
            offset = -300f,
            direction = null,
        )
        val downwards = backdropBand(
            frameWidth = 1080f,
            frameHeight = 2340f,
            pictureTop = 0f,
            pictureBottom = 2340f,
            offset = 300f,
            direction = null,
        )

        assertEquals("top", 2040f, upwards!!.top, 0f)
        assertEquals("bottom", 2340f, upwards.bottom, 0f)
        assertEquals("top", 0f, downwards!!.top, 0f)
        assertEquals("bottom", 300f, downwards.bottom, 0f)
    }

    /** A full height picture that has not moved has uncovered nothing, so there is no band to paint. */
    @Test
    fun nothingIsPaintedWhereThePictureHasNotLeft() {
        assertNull(
            backdropBand(
                frameWidth = 1080f,
                frameHeight = 2340f,
                pictureTop = 0f,
                pictureBottom = 2340f,
                offset = 0f,
                direction = NEXT,
            ),
        )
    }

    /** Past the edge of the frame the band stops at that edge, rather than growing over the picture. */
    @Test
    fun aPictureDraggedOffTheFrameLeavesTheFrameItIsIn() {
        val band = backdropBand(
            frameWidth = 1080f,
            frameHeight = 2340f,
            pictureTop = 866f,
            pictureBottom = 1474f,
            offset = -2340f,
            direction = NEXT,
        )

        assertEquals("top", 0f, band!!.top, 0f)
        assertEquals("bottom", 2340f, band.bottom, 0f)
    }

    /** However far the finger goes, the band stays behind the picture and never catches up with it. */
    @Test
    fun theBandNeverReachesThePictureThatIsTravelling() {
        listOf(-10f, -200f, -900f, -2340f).forEach { offset ->
            val band = backdropBand(
                frameWidth = 1080f,
                frameHeight = 2340f,
                pictureTop = 866f,
                pictureBottom = 1474f,
                offset = offset,
                direction = NEXT,
            )
            val pictureTop = (866f + offset).coerceAtLeast(0f)
            val pictureBottom = (1474f + offset).coerceAtMost(2340f)
            if (band != null && pictureBottom > pictureTop) {
                assertTrue(
                    "a drag of $offset painted from ${band.top} over a picture at $pictureTop..$pictureBottom",
                    band.top >= pictureBottom,
                )
            }
        }
    }

    /**
     * Sets the backdrop over a picture that has moved by [drag] of the frame height, with a solid
     * red painted poster so clipping can be checked per pixel.
     */
    private fun capturePoster(
        direction: ItemSwipeDirection,
        drag: Float,
        pictureTopFraction: Float = 0f,
        pictureBottomFraction: Float = 1f,
    ): android.graphics.Bitmap {
        composeRule.setContent {
            val density = LocalDensity.current
            PlayerTheme(darkTheme = true, dynamicColor = false) {
                BoxWithConstraints(modifier = Modifier.fillMaxSize().background(Color.Blue).testTag(TEST_SPACE_TAG)) {
                    val frameHeight = with(density) { maxHeight.toPx() }
                    ItemDragBackdrop(
                        state = draggedState(
                            direction = direction,
                            title = null,
                            mediaId = "item-next",
                            drag = drag * frameHeight,
                            screenHeight = frameHeight,
                        ),
                        pictureTop = frameHeight * pictureTopFraction,
                        pictureBottom = frameHeight * pictureBottomFraction,
                        posterContent = { mediaId ->
                            Box(Modifier.fillMaxSize().background(Color.Red)) {
                                Text(mediaId)
                            }
                        },
                    )
                }
            }
        }
        return composeRule.onNodeWithTag(ITEM_DRAG_BACKDROP_TEST_TAG).captureToImage().asAndroidBitmap()
    }

    private fun setContent(
        direction: ItemSwipeDirection?,
        title: String?,
        mediaId: String?,
        drag: Float = -1f,
    ) {
        composeRule.setContent {
            PlayerTheme(darkTheme = true, dynamicColor = false) {
                Box(modifier = Modifier.fillMaxSize().testTag(TEST_SPACE_TAG)) {
                    ItemDragBackdrop(
                        state = draggedState(direction, title, mediaId, drag),
                        pictureTop = 0f,
                        pictureBottom = 0f,
                        posterContent = { id ->
                            Box(Modifier.fillMaxSize().background(Color.Red)) {
                                Text(id)
                            }
                        },
                    )
                }
            }
        }
    }

    private fun draggedState(
        direction: ItemSwipeDirection?,
        title: String?,
        mediaId: String?,
        drag: Float = -1f,
        screenHeight: Float = 1f,
    ): ItemDragState = ItemDragState(CoroutineScope(Dispatchers.Unconfined)).apply {
        onDragStart()
        // The band is where the drag has got to; tests move the finger just past the edge or deeper.
        onDrag(
            dragAmount = drag,
            screenHeight = screenHeight,
            direction = direction,
            title = title,
            mediaId = mediaId,
        )
    }

    private fun isPosterRed(pixel: Int): Boolean =
        android.graphics.Color.alpha(pixel) > 128 &&
            android.graphics.Color.red(pixel) > 200 &&
            android.graphics.Color.green(pixel) < 80 &&
            android.graphics.Color.blue(pixel) < 80

    private companion object {
        const val TEST_SPACE_TAG = "item_drag_backdrop_test_space"

        /** Clear of the centred text at any width the tests are run at. */
        const val EDGE_SAMPLE_X = 8
    }
}
