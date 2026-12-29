package io.legado.app.ui.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainPageSwipeMotionTest {
    @Test
    fun slowHorizontalDragsCommitAtTheSameDistanceOnPagesAndGroups() {
        for (density in listOf(1f, 2f, 3f)) {
            for (step in listOf(-1, 1)) {
                assertEquals(0, pageSwipeDirection(-47f * step * density, 0f, 0f, density))
                assertEquals(step, pageSwipeDirection(-48f * step * density, 0f, 0f, density))
            }
        }
        assertEquals(1, pageSwipeDirection(-360f, 0f, -783f, 3f))
        assertEquals(1, pageSwipeDirection(-590f, 0f, -825f, 3f))
    }

    @Test
    fun horizontalFlingsKeepThePagersShortDistanceThreshold() {
        assertEquals(0, pageSwipeDirection(-75f, 0f, -2400f, 3f))
        assertEquals(1, pageSwipeDirection(-76f, 0f, -2400f, 3f))
        assertEquals(-1, pageSwipeDirection(90f, 0f, 2400f, 3f))
        assertEquals(0, pageSwipeDirection(-110f, 0f, -1200f, 3f))
    }

    @Test
    fun draggingBackOrScrollingDiagonallyDoesNotForceAnAdvance() {
        assertEquals(0, pageSwipeDirection(-360f, 0f, 2100f, 3f))
        assertEquals(0, pageSwipeDirection(360f, 0f, -2400f, 3f))
        assertEquals(0, pageSwipeDirection(190f, 140f, 1500f, 3f))
        assertEquals(0, pageSwipeDirection(0f, 140f, 0f, 3f))
    }

    @Test
    fun aSecondSwipeInTheSameDirectionLeavesTheCommittedGroupPair() {
        for (direction in listOf(-1, 1)) {
            assertFalse(shouldRegrabBookshelfSwipe(direction, direction, settlingToTarget = true))
            assertTrue(shouldRegrabBookshelfSwipe(-direction, direction, settlingToTarget = true))
        }
    }

    @Test
    fun aReturningPairCanBeGrabbedAgainTowardItsNeighbor() {
        for (direction in listOf(-1, 1)) {
            assertTrue(shouldRegrabBookshelfSwipe(direction, direction, settlingToTarget = false))
            assertFalse(shouldRegrabBookshelfSwipe(-direction, direction, settlingToTarget = false))
            assertFalse(shouldRegrabBookshelfSwipe(null, direction, settlingToTarget = false))
        }
    }

    @Test
    fun noRemainingMovementEndsImmediately() {
        assertEquals(0, pageSwipeReleaseDuration(1080, 0f, 2500f))
        assertEquals(0, pageSwipeSettleDuration(0f, 600))
    }

    @Test
    fun stationaryReleaseUsesTheRemainingPageFraction() {
        assertEquals(150, pageSwipeReleaseDuration(1080, 540f, 0f))
        assertEquals(175, pageSwipeReleaseDuration(1080, 810f, 0f))
    }

    @Test
    fun fasterReleaseSettlesSoonerWithTheSameTimingInBothDirections() {
        assertEquals(205, pageSwipeReleaseDuration(1080, 540f, 5000f))
        assertEquals(144, pageSwipeReleaseDuration(1080, -540f, -15000f))
        assertEquals(144, pageSwipeReleaseDuration(1080, 540f, 15000f))
    }

    @Test
    fun slowReleaseAndShortReturnsHaveDistanceBasedCaps() {
        assertEquals(205, pageSwipeReleaseDuration(1080, 540f, 1000f))
        assertEquals(113, pageSwipeSettleDuration(0.1f, 600))
        assertEquals(320, pageSwipeSettleDuration(1f, 600))
    }

    @Test
    fun evenFastReleasesGiveLongMovesEnoughAnimationTime() {
        assertEquals(135, pageSwipeSettleDuration(0.5f, 20))
        assertEquals(200, pageSwipeSettleDuration(1f, 20))
    }
}
