package io.legado.app.ui.config

import org.junit.Assert.assertEquals
import org.junit.Test

class MainPageSwipePreviewTest {
    @Test
    fun fastSystemAnimationsDoNotShortenTheSample() {
        for (scale in listOf(.25f, .5f, 1f)) {
            assertEquals(1150f, swipePreviewDurationMillis(scale) * scale, 1f)
        }
    }

    @Test
    fun disabledAndSlowerSystemAnimationsAreRespected() {
        assertEquals(0, swipePreviewDurationMillis(0f))
        assertEquals(2300f, swipePreviewDurationMillis(2f) * 2f, 1f)
    }
}
