package io.legado.app.ui.book.import.local

import org.junit.Assert.assertEquals
import org.junit.Test

class ArchiveDisplayNameTest {
    @Test
    fun shortNamesAndNamesWithoutAnExtensionAreNotRewritten() {
        assertEquals("雨夜.epub", archiveDisplayName("雨夜.epub") { true })
        assertEquals("未命名", archiveDisplayName("未命名") { false })
    }

    @Test
    fun retainsTheFinalExtensionAndDoesNotSplitSurrogatePairs() {
        val name = "甲\uD840\uDC00乙.增订.EPUB"
        assertEquals("甲\uD840\uDC00….EPUB", archiveDisplayName(name) { it.length <= 9 })
    }

    @Test
    fun handlesAnExactFitAndAnInsufficientWidth() {
        val name = "第一卷 修订.txt"
        assertEquals("第一卷….txt", archiveDisplayName(name) { it.length <= 8 })
        assertEquals("….txt", archiveDisplayName(name) { it.length <= 5 })
        assertEquals(name, archiveDisplayName(name) { it.length < 5 })
    }
}
