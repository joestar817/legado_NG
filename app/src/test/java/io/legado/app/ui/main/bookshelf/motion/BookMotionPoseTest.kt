package io.legado.app.ui.main.bookshelf.motion

import io.legado.app.help.config.BookshelfOpenAnimation
import io.legado.app.help.config.BookshelfOpenStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookMotionPoseTest {
    @Test
    fun halfSpeedIsTheDefaultAndBothDirectionsUseTheSameRate() {
        val defaults = BookshelfOpenAnimation()
        assertEquals(50, defaults.speed)
        assertEquals(880L, defaults.durationMs(true))
        assertEquals(660L, defaults.durationMs(false))
        assertEquals(1200L, defaults.copy(style = BookshelfOpenStyle.LEAVES).durationMs(true))
        assertEquals(480L, defaults.copy(style = BookshelfOpenStyle.PUSH).durationMs(true))
        for (style in BookshelfOpenStyle.entries) {
            assertEquals(style, BookshelfOpenStyle.fromValue(style.value))
            val fast = defaults.copy(style = style, speed = 100)
            val slow = fast.copy(speed = 25)
            assertEquals(4 * fast.durationMs(true), slow.durationMs(true))
            assertEquals(4 * fast.durationMs(false), slow.durationMs(false))
        }
    }

    @Test
    fun speedStepsIncludeBothEndsAndSnapToNearestFivePercent() {
        assertEquals(25, BookshelfOpenAnimation.normalizeSpeed(-1))
        assertEquals(100, BookshelfOpenAnimation.normalizeSpeed(101))
        assertEquals(50, BookshelfOpenAnimation.normalizeSpeed(52))
        assertEquals(55, BookshelfOpenAnimation.normalizeSpeed(53))
        for (value in 25..100 step 5) assertEquals(value, BookshelfOpenAnimation.normalizeSpeed(value))
        assertEquals(BookshelfOpenStyle.SPINE, BookshelfOpenStyle.fromValue(-1))
    }

    @Test
    fun beginsAtTappedCoverAndEndsOnTheFullReaderRegardlessOfAspectRatio() {
        for (style in BookshelfOpenStyle.entries) {
            for ((w, h) in listOf(693f to 1542f, 720f to 1280f, 1080f to 1080f, 1542f to 693f)) {
                for (left in listOf(12f, w - 174f)) {
                    val pose = BookMotionPose(style)
                    fun at(t: Float) = pose.update(t, w, h, left, 45f, 162f, 216f)
                    at(0f)
                    assertEquals(left, pose.hinge, .001f)
                    assertEquals(153f, pose.centerY, .001f)
                    assertEquals(162f, pose.width, .001f)
                    assertEquals(216f, pose.height, .001f)
                    var turn = 0f
                    for (i in 0..100) {
                        at(i / 100f)
                        assertTrue(pose.turn >= turn)
                        assertTrue(pose.pageScale > 0f && pose.pageScale <= 1.001f)
                        assertTrue(pose.edgeHeight.isFinite() && pose.edgeX.isFinite())
                        turn = pose.turn
                    }
                    assertEquals(1f, pose.pageScale, .001f)
                    assertEquals(w / 2, pose.hinge + pose.width / 2, .01f)
                    assertEquals(h / 2, pose.centerY, .01f)
                    if (style != BookshelfOpenStyle.PUSH) assertEquals(-pose.width, pose.edgeX, .01f)
                }
            }
        }
    }
}
