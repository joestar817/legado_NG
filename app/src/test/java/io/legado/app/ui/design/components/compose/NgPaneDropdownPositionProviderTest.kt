package io.legado.app.ui.design.components.compose

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class NgPaneDropdownPositionProviderTest {
    private val anchor = IntRect(660, 18, 702, 60)
    private val window = IntSize(720, 360)

    private fun position(
        height: Int,
        bounds: IntRect = anchor,
        pane: IntSize? = null,
        direction: LayoutDirection = LayoutDirection.Ltr,
    ): IntOffset = NgPaneDropdownPositionProvider(pane, 0, 4, 48) {}.calculatePosition(
        bounds, window, direction, IntSize(160, height)
    )

    @Test
    fun shortWindowCentersTheMenuEvenWhenAnchoredNearTheTopOrBottom() {
        for (direction in LayoutDirection.entries) {
            for (top in listOf(18, 180, 300)) {
                val bounds = IntRect(660, top, 702, top + 42)
                assertEquals(IntOffset(542, 15), position(331, bounds, direction = direction))
                assertEquals(IntOffset(542, 24), position(312, bounds, direction = direction))
            }
        }
    }

    @Test
    fun exactMarginsAndFullHeightKeepTheTopInBounds() {
        assertEquals(48, position(264).y)
        assertEquals(48, position(265).y)
        assertEquals(0, position(360).y)
        assertEquals(0, position(370).y)
    }

    @Test
    fun regularMenuPrefersBelowThenAboveAndKeepsTheOffset() {
        assertEquals(64, position(100).y)
        assertEquals(204, position(100, IntRect(660, 300, 702, 342)).y)
        assertEquals(106, position(155, IntRect(660, 180, 702, 222)).y)
    }

    @Test
    fun paneUsesItsOwnAvailableHeight() {
        assertEquals(IntOffset(68, 20), position(
            height = 241,
            bounds = IntRect(186, 18, 228, 60),
            pane = IntSize(240, 280),
        ))
    }
}
