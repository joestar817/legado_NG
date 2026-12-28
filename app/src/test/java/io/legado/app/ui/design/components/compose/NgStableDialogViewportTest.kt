package io.legado.app.ui.design.components.compose

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NgStableDialogViewportTest {
    @Test
    fun sourceFilterKeepsTitleAndActionsMovingInOneDirectionWithKeyboard() {
        // 372×640dp 上筛选列表原可用 376dp，键盘占 275dp，首尾各容纳 6 行和 2 行。
        fun positions(ime: Int, from: Int, to: Int): Pair<Float, Float> {
            val space = (376 - ime).dp
            val page = fixedChoiceHeight(space, 52.dp, 6, ime.dp, from.dp, to.dp)
            val top = (space - page) / 2
            return top.value to (top + page).value
        }
        val opening = (0..275).map { positions(it, 0, 275) }
        assertEquals(34f to 342f, opening.first())
        assertEquals(0.5f to 100.5f, opening.last())
        assertTrue(opening.zipWithNext().all { (a, b) -> a.first >= b.first && a.second >= b.second })
        for (ime in 275 downTo 0) {
            val closing = positions(ime, 275, 0)
            assertEquals(opening[ime].first, closing.first, 0.001f)
            assertEquals(opening[ime].second, closing.second, 0.001f)
        }
    }

    @Test
    fun temporaryMeasureConstraintsClampButDoNotReplaceTheInitialPage() {
        val viewport = NgStableDialogViewport()
        assertEquals(520.dp, viewport.resolve(520.dp, 520.dp))
        viewport.capture(460.dp)
        assertEquals(460.dp, viewport.resolve(520.dp, 520.dp))
        // A layout pass caused by scrolling must not recapture the larger bound.
        viewport.capture(520.dp)
        assertEquals(460.dp, viewport.resolve(520.dp, 520.dp))
        // Keyboard or short window temporarily reduces available height.
        assertEquals(240.dp, viewport.resolve(240.dp, 240.dp))
        viewport.capture(240.dp)
        assertEquals(460.dp, viewport.resolve(520.dp, 520.dp))
    }

    @Test
    fun zeroHeightPlacementDoesNotFreezeTheViewport() {
        val viewport = NgStableDialogViewport()
        viewport.capture(0.dp)
        assertFalse(viewport.isInitialized)
        viewport.capture(320.dp)
        assertEquals(320.dp, viewport.resolve(400.dp, 400.dp))
    }
}
