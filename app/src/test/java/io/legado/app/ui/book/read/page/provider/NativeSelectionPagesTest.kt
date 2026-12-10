package io.legado.app.ui.book.read.page.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class NativeSelectionPagesTest {
    @Test
    fun followingPagesRetainAnOffscreenFixedEndpointAndInterveningText() {
        val first = Any()
        val second = Any()
        val third = Any()
        val pages = NativeSelectionPages(first)
        pages.remember(1, second)
        assertEquals(1, pages.moveTo(second))
        pages.remember(1, third)
        assertEquals(1, pages.moveTo(third))
        assertSame(first, pages.page(-2))
        assertSame(second, pages.page(-1))
        assertSame(third, pages.page(0))
        assertEquals(-1, pages.moveTo(second))
        assertSame(first, pages.page(-1))
        assertSame(third, pages.page(1))
    }

    @Test
    fun reverseTurnKeepsTheOldEndpointAndRejectsUnrelatedNavigation() {
        val current = Any()
        val previous = Any()
        val pages = NativeSelectionPages(current)
        pages.remember(-1, previous)
        assertEquals(-1, pages.moveTo(previous))
        assertSame(current, pages.page(1))
        assertNull(pages.moveTo(Any()))
        assertSame(previous, pages.page(0))
    }
}
