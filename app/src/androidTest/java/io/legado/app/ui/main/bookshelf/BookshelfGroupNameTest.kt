package io.legado.app.ui.main.bookshelf

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// #152 需要在 Android 9 或更低版本回归，桌面 JVM 也能解析旧的 IsHan 写法。
class BookshelfGroupNameTest {
    @Test
    fun acceptsHanIncludingSupplementaryCharactersAndAsciiLettersAndDigits() {
        for (name in listOf("待读", "小說aZ09", "𠀀", "ABC", "123")) {
            assertTrue(name, isValidBookshelfGroupName(name))
        }
    }

    @Test
    fun rejectsEmptyNamesAndUnsupportedCharacters() {
        for (name in listOf("", " ", "a b", "a_b", "小说📚", "あ", "１２")) {
            assertFalse(name, isValidBookshelfGroupName(name))
        }
    }

    @Test
    fun retainsTheExistingLengthLimit() {
        assertTrue(isValidBookshelfGroupName("书".repeat(20)))
        assertFalse(isValidBookshelfGroupName("书".repeat(21)))
    }
}
