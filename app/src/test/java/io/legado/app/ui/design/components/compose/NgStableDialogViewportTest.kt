package io.legado.app.ui.design.components.compose

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NgStableDialogViewportTest {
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
