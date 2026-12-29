package io.legado.app.ui.main

import io.legado.app.help.config.MainPageSwipeStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MainPageTransitionTest {
    @Test
    fun storedStylesRoundTripAndUnknownValuesKeepTheOriginalSlide() {
        val styles = MainPageSwipeStyle.entries
        assertEquals(listOf(0, 1, 2, 3, 4), styles.map { it.value })
        styles.forEach { assertEquals(it, MainPageSwipeStyle.fromValue(it.value)) }
        assertEquals(MainPageSwipeStyle.CLASSIC, MainPageSwipeStyle.fromValue(-1))
        assertEquals(MainPageSwipeStyle.CLASSIC, MainPageSwipeStyle.fromValue(99))
    }

    @Test
    fun reversingInsideAPairKeepsTheSamePageOnTopUntilLanding() {
        val transition = MainPageTransition()
        transition.move(2, 0f)
        transition.move(1, .97f)
        assertFalse(transition.fromLeft)
        transition.move(1, .22f)
        transition.move(1, .76f)
        assertFalse(transition.fromLeft)
        transition.move(1, 0f)
        transition.move(1, .12f)
        assertTrue(transition.fromLeft)
        transition.move(1, .04f)
        assertTrue(transition.fromLeft)
        assertEquals(1.04f, transition.position, .00001f)
    }

    @Test
    fun fastSwipesCanCrossAPageWithoutDrawingItsExactRestingFrame() {
        val transition = MainPageTransition()
        transition.move(1, 0f)
        transition.move(1, .92f)
        transition.move(2, .09f)
        assertTrue(transition.fromLeft)
        transition.move(1, .87f)
        assertFalse(transition.fromLeft)
    }

    @Test
    fun stackOnlyRevealsTheIncomingPageAndMirrorsOnRightSwipes() {
        val pose = MainPagePose()
        for (direction in listOf(-1, 1)) {
            val fromLeft = direction > 0
            pose.update(MainPageSwipeStyle.STACK, direction * .5f, fromLeft)
            assertTrue(pose.reveal)
            assertEquals(.969f, pose.scale, .00001f)
            assertEquals(.0375f * direction, .5f * direction + pose.shift, .00001f)
            assertEquals(.1f, pose.shade, .00001f)
            pose.update(MainPageSwipeStyle.STACK, -direction * .5f, fromLeft)
            assertFalse(pose.reveal)
            assertEquals(1f, pose.scale, 0f)
            assertEquals(0f, pose.shift, 0f)
            assertEquals(0f, pose.shade, 0f)
        }
    }

    @Test
    fun floatAndRotationHaveSymmetricMidpointsAndNoResidualTransform() {
        val pose = MainPagePose()
        for (offset in listOf(-.5f, .5f)) {
            pose.update(MainPageSwipeStyle.FLOAT, offset, true)
            assertEquals(.956f, pose.scale, .00001f)
            assertEquals(1f, pose.rounding, .00001f)
            pose.update(MainPageSwipeStyle.ROTATE, offset, true)
            assertEquals(35f * offset, pose.rotation, .00001f)
            assertEquals(0f, pose.rounding, 0f)
            assertEquals(1f, pose.scale, 0f)
        }
        for (style in MainPageSwipeStyle.entries) {
            pose.update(style, .37f, true)
            pose.update(style, 0f, true)
            assertEquals(1f, pose.scale, 0f)
            assertEquals(0f, pose.shift, 0f)
            assertEquals(0f, pose.rounding, 0f)
            assertEquals(0f, pose.rotation, 0f)
            assertEquals(0f, pose.shade, 0f)
            assertFalse(pose.reveal)
        }
    }

    @Test
    fun parallaxCoversEveryVisibleTabCombinationAndHeadersReturnToRest() {
        for (count in 2..5) {
            val margin = (mainWallpaperScale(count) - 1f) / 2
            for (step in 0..100) {
                val offset = mainWallpaperOffset((count - 1) * step / 100f, count)
                assertTrue(abs(offset) <= margin + .00001f)
            }
        }
        assertEquals(.067f, mainPageHeaderShift(.5f), .00001f)
        assertEquals(-.067f, mainPageHeaderShift(-.5f), .00001f)
        for (page in -4..4) assertEquals(0f, mainPageHeaderShift(page.toFloat()), 0f)
    }
}
