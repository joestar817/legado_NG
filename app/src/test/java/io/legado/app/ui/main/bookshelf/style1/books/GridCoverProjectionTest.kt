package io.legado.app.ui.main.bookshelf.style1.books

import io.legado.app.help.config.BookshelfCoverOptions
import io.legado.app.help.config.BookshelfScrollEffect
import io.legado.app.help.config.BookshelfLayoutMode
import io.legado.app.help.config.BookshelfLayoutProfile
import io.legado.app.help.config.BookshelfLayoutProfilePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GridCoverProjectionTest {
    @Test
    fun unifiedControlsAreGridOnlyAndUseIndependentPreferenceKeys() {
        val grid = BookshelfLayoutProfile.default(BookshelfLayoutMode.GRID)
        assertTrue(grid.cover.enabled)
        assertFalse(grid.cover.showTitle)
        assertFalse(grid.cover.lighting)
        assertEquals(10, grid.cover.spineWidth)
        assertEquals(0, grid.cover.angleDegrees)
        assertEquals(BookshelfScrollEffect.OFF, grid.cover.scrollEffect)
        val keys = BookshelfLayoutProfilePreferences.keys
        for (key in listOf("cover_3d", "spine_title", "spine_width", "cover_lighting", "cover_angle", "cover_scroll_effect")) {
            assertTrue("bookshelf_layout_grid_$key" in keys)
        }
        assertFalse("bookshelf_layout_grid_cover_style" in keys)
        for (mode in BookshelfLayoutMode.entries) {
            assertEquals(mode == BookshelfLayoutMode.GRID, grid.normalized(mode).cover.enabled)
        }
    }

    @Test
    fun disablingEffectsKeepsDraftAndBoundsBothSliders() {
        val saved = BookshelfCoverOptions(
            enabled = false, showTitle = true, spineWidth = 13, lighting = true, angleDegrees = 9,
            scrollEffect = BookshelfScrollEffect.TURN,
        )
        assertEquals(saved, saved.normalized())
        assertEquals(saved.copy(spineWidth = 6, angleDegrees = 16), saved.copy(spineWidth = 0, angleDegrees = 29).normalized())
        assertEquals(saved.copy(spineWidth = 22, angleDegrees = 0), saved.copy(spineWidth = 28, angleDegrees = -1).normalized())
    }

    @Test
    fun neutralAngleKeepsThicknessAndLightingDoesNotAffectGeometry() {
        val defaults = BookshelfCoverOptions()
        for (column in listOf(-1f, 0f, 1f)) {
            val p = GridCoverProjection(defaults, column)
            assertEquals(.10f, p.rest.hinge, .0001f)
            assertEquals(.033f, p.rest.leftInset, .0001f)
            assertEquals(.024f, p.rest.rightInset, .0001f)
            for (angle in BookshelfCoverOptions.ANGLE_RANGE) {
                val options = defaults.copy(angleDegrees = angle)
                val matte = GridCoverProjection(options, column)
                val glossy = GridCoverProjection(options.copy(lighting = true), column)
                assertEquals(matte.rest.hinge, glossy.rest.hinge, 0f)
                assertEquals(matte.scale(1f, 215f, 8f), glossy.scale(1f, 215f, 8f), 0f)
            }
        }
    }

    @Test
    fun scalingFollowsAngleAndEightDegreesMatchesPreviousShowcase() {
        fun scale(degrees: Int, row: Float) =
            GridCoverProjection(BookshelfCoverOptions(angleDegrees = degrees), 0f).scale(row, 215f, 8f)
        assertEquals(1f, scale(0, 0f), 0f)
        assertEquals(1f, scale(0, 1f), 0f)
        assertEquals(1.012f, scale(4, 0f), .0001f)
        assertEquals(1.024f, scale(8, 0f), .0001f)
        assertEquals(.96f, scale(8, 1f), .0001f)
        assertEquals(.92f, scale(16, 1f), .0001f)
    }

    @Test
    fun allAnglesAndWidthsKeepTheSpineVisibleAndTheCoverInsideTheCell() {
        for (angle in BookshelfCoverOptions.ANGLE_RANGE) for (percent in BookshelfCoverOptions.WIDTH_RANGE) {
            val options = BookshelfCoverOptions(spineWidth = percent, angleDegrees = angle)
            for (n in 2..6) for (i in 0 until n) {
                val column = gridCoverColumn(i, n)
                val p = GridCoverProjection(options, column)
                assertTrue(p.rest.hinge in .01f..0.5f)
                assertTrue(p.rest.leftInset in 0f..0.5f)
                assertTrue(p.rest.rightInset in 0f..0.5f)
                for (width in listOf(32f, 161f, 540f, 1024f)) for (row in listOf(-1f, 0f, 1f)) {
                    val height = width * 4f / 3f
                    val scale = p.scale(row, height, 8f)
                    val y = p.offsetY(width, height, scale, 8f, 0f)
                    assertTrue(y + height * scale <= height + 8.01f)
                    val pressed = p.offsetY(width, height, scale, 8f, 1f)
                    assertTrue(pressed >= -8f && pressed <= y + .001f)
                }
            }
        }
    }

    @Test
    fun motionIdsAreStableAndOffKeepsTheStaticProjection() {
        assertEquals(BookshelfScrollEffect.OFF, BookshelfScrollEffect.fromValue(0))
        assertEquals(BookshelfScrollEffect.TURN, BookshelfScrollEffect.fromValue(1))
        assertEquals(BookshelfScrollEffect.FOCUS, BookshelfScrollEffect.fromValue(2))
        assertEquals(BookshelfScrollEffect.OFF, BookshelfScrollEffect.fromValue(91))
        val column = GridCoverProjection(BookshelfCoverOptions(angleDegrees = 8), 1f)
        val active = GridCoverPose()
        assertSame(column.rest, column.pose(.98f, 1f, 0f, active))
        assertEquals(.924f, column.scale(1f, 215f, 8f), .0001f)
    }

    @Test
    fun turningNarrowsTheActualBookAndRetracesTheSamePositions() {
        val options = BookshelfCoverOptions(scrollEffect = BookshelfScrollEffect.TURN)
        val column = GridCoverProjection(options, 0f)
        val frame = GridCoverPose()
        fun at(visible: Float) = column.pose(
            position = 1f + (.5f - visible) * .2f,
            fold = gridCoverFold(1000f - visible * 200f, 200f, 0f, 1000f),
            fast = 0f,
            out = frame,
        )
        assertSame(frame, at(.25f))
        assertEquals(1f, frame.hinge, 0f)
        assertEquals(.392f, frame.widthFraction, .002f)
        val halfWidth = at(.575f).widthFraction
        val halfSpine = frame.hinge
        assertTrue(halfWidth in .70f..0.87f)
        assertTrue(halfSpine in .35f..0.48f)
        assertSame(column.rest, at(.90f))
        assertSame(column.rest, at(1f))
        assertSame(column.rest, column.pose(.04f, 0f, 0f, frame))
        assertEquals(halfWidth, at(.575f).widthFraction, 0f)
        assertEquals(halfSpine, frame.hinge, 0f)
        assertEquals(1f, at(.12f).hinge, 0f)
    }

    @Test
    fun onlyClippedCoversTurnAndBothEdgesUseTheSameSpine() {
        val projection = GridCoverProjection(BookshelfCoverOptions(scrollEffect = BookshelfScrollEffect.TURN), 0f)
        val frame = GridCoverPose()
        // 实机三列截图中，倒数第二排完整露出，最下排只露出 60px。
        fun at(top: Float) = projection.pose(
            (top + 107.5f - 274f) / (1413f - 274f), gridCoverFold(top, 215f, 274f, 1413f), 0f, frame,
        )
        assertSame(projection.rest, at(1093f))
        assertSame(projection.rest, at(312f))
        val lower = at(1353f).hinge
        assertTrue(lower > .95f)
        assertEquals(lower, at(119f).hinge, .0001f)
        for (h in listOf(32f, 96f, 215f, 480f)) {
            for (fraction in listOf(.1f, .25f, .4f, .575f, .8f, .90f, 1f)) {
                val upper = gridCoverFold((fraction - 1f) * h, h, 0f, 1000f)
                val bottom = gridCoverFold(1000f - fraction * h, h, 0f, 1000f)
                assertEquals(upper, bottom, .0001f)
                when {
                    fraction <= .25f -> assertEquals(1f, upper, .0001f)
                    fraction == .575f -> assertEquals(.5f, upper, .0001f)
                    fraction >= .90f -> assertEquals(0f, upper, .0001f)
                }
            }
        }
        assertEquals(0f, gridCoverFold(0f, 0f, 0f, 1000f), 0f)
    }

    @Test
    fun focusPeaksNearTheCenterAndFlingReducesBothEffects() {
        val options = BookshelfCoverOptions(scrollEffect = BookshelfScrollEffect.FOCUS)
        val focus = GridCoverProjection(options, 0f)
        val turn = GridCoverProjection(options.copy(scrollEffect = BookshelfScrollEffect.TURN), 0f)
        val frame = GridCoverPose()
        assertEquals(1.057f, focus.pose(.47f, 1f, 0f, frame).zoom, .0001f)
        assertEquals(0f, frame.tilt, 0f)
        assertEquals(.87f, focus.pose(.04f, 1f, 0f, frame).zoom, .0001f)
        assertTrue(frame.tilt < 0f)
        assertEquals(.87f, focus.pose(.90f, 1f, 0f, frame).zoom, .0001f)
        assertTrue(frame.tilt > 0f)
        assertEquals(0f, gridCoverFling(4, 1000, .016f), 0f)
        val fast = gridCoverFling(-80, 1000, .016f)
        assertEquals(1f, fast, 0f)
        assertEquals(fast, gridCoverFling(160, 2000, .016f), 0f)
        assertTrue(focus.pose(.90f, 1f, fast, frame).zoom > .87f)
        assertTrue(turn.pose(.90f, 1f, fast, frame).hinge < .5f)
    }

    @Test
    fun movingCoversRespectTheCellAtBothSliderLimits() {
        for (effect in BookshelfScrollEffect.entries) for (angle in listOf(0, 16)) {
            for (percent in listOf(6, 10, 22)) for (n in 2..6) for (i in 0 until n) {
                val config = BookshelfCoverOptions(spineWidth = percent, angleDegrees = angle, scrollEffect = effect)
                val column = GridCoverProjection(config, gridCoverColumn(i, n))
                val frame = GridCoverPose()
                for (step in -5..105) {
                    val position = step / 100f
                    val fold = gridCoverFold(position * 3200f - 360f, 720f, 0f, 3200f)
                    val pose = column.pose(position, fold, 0f, frame)
                    assertTrue(pose.hinge > 0f && pose.hinge <= 1f)
                    assertTrue(pose.widthFraction > 0f && pose.widthFraction <= 1f)
                    assertTrue(pose.leftInset in 0f..0.5f && pose.rightInset in 0f..0.5f)
                    assertTrue(kotlin.math.abs(pose.tilt) < 1f)
                    val scale = column.scale(0f, 720f, 8f, pose)
                    val origin = column.offsetY(540f * pose.widthFraction, 720f, scale, 8f, 1f)
                    assertTrue(origin >= -8f && origin + 720f * scale <= 728.01f)
                    assertTrue(540f * scale * pose.widthFraction <= 556.01f)
                }
            }
        }
    }

    @Test
    fun highlightRestsInsideEveryCover() {
        for (row in listOf(-1f, 0f, 1f)) for (col in listOf(-1f, 0f, 1f)) {
            val rest = gridCoverLightCenter(col, row, 0f, 0f)
            assertTrue(rest in .15f..0.75f)
            assertEquals(rest + .47f, gridCoverLightCenter(col, row, .47f, 0f), .0001f)
        }
    }
}
