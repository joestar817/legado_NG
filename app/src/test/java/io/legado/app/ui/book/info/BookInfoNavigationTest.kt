package io.legado.app.ui.book.info

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookInfoNavigationTest {
    private fun visit(id: String) = BookInfoVisit(
        bookUrl = "https://one.test/$id",
        name = id,
        author = "作者",
        origin = "https://one.test",
        originName = "书源一",
        type = 8,
    )

    private val a = visit("A")
    private val b = visit("B")
    private val c = visit("C")

    @Test
    fun returnsToEachDetailBeforeYieldingToTheOriginalActivity() {
        val nav = BookInfoNavigation()
        assertNull(nav.back())
        nav.updateCurrent(a)
        assertNull(nav.back())
        assertTrue(nav.open(a, b))
        assertTrue(nav.open(b, c))
        assertEquals(b, nav.back())
        assertEquals(a, nav.back())
        assertNull(nav.back())
        assertEquals(a, nav.current)
    }

    @Test
    fun repeatedOrQueuedTapsCannotCreateAnotherVisitDuringLoading() {
        val nav = BookInfoNavigation(listOf(a))
        assertFalse(nav.open(a, a.copy(name = "书名已更新")))
        assertFalse(nav.open(a, b.copy(bookUrl = "")))
        assertTrue(nav.open(a, b))
        assertFalse(nav.open(a, b))
        assertFalse(nav.open(a, c))
        assertFalse(nav.open(b, b))
        assertEquals(a, nav.back())
        assertNull(nav.back())
        assertTrue(nav.open(a, b))
    }

    @Test
    fun expandedResultWithSameNameAndAuthorUsesItsOwnUrl() {
        val nav = BookInfoNavigation(listOf(a))
        val alternate = b.copy(bookUrl = "https://one.test/B2")
        assertTrue(nav.open(a, alternate))
        assertFalse(nav.open(a, alternate))
        assertEquals(alternate, nav.current)
        assertTrue(nav.open(alternate, b))
        assertEquals(b, nav.current)
        assertEquals(alternate, nav.back())
        assertEquals(a, nav.back())
    }

    @Test
    fun revisitingAFromBPreservesTheFirstVisit() {
        val nav = BookInfoNavigation(listOf(a))
        val first = a.copy(otherWorksOffset = 352, expandedWorks = listOf("B"))
        assertTrue(nav.open(first, b))
        assertTrue(nav.open(b, a))
        assertEquals(a, nav.current)
        assertEquals(b, nav.back())
        assertEquals(first, nav.back())
        assertNull(nav.back())
    }

    @Test
    fun sourceChangesReplaceOnlyTheCurrentVisitAndSurviveRecreation() {
        val nav = BookInfoNavigation(listOf(a))
        nav.open(a, b)
        val changed = b.copy(
            bookUrl = "https://two.test/B", origin = "https://two.test",
            originName = "书源二", wasOnShelf = true, chapterChanged = true,
        )
        nav.updateCurrent(changed)
        assertTrue(nav.open(changed, c))
        val saved = nav.savedState()
        nav.back()
        val restored = BookInfoNavigation(saved)
        assertEquals(c, restored.current)
        assertEquals(changed, restored.back())
        assertEquals(a, restored.back())
        assertFalse(restored.hasPrevious)
    }

    @Test
    fun manyVisitsKeepTheRootAndTheMostRecentStepsInOrder() {
        val nav = BookInfoNavigation(listOf(a))
        val targets = (1..1000).map { visit(it.toString()) }
        targets.forEach { assertTrue(nav.open(nav.current!!, it)) }
        assertEquals(listOf(a) + targets.takeLast(BookInfoNavigation.MAX_VISITS - 1), nav.savedState())
        targets.dropLast(1).takeLast(BookInfoNavigation.MAX_VISITS - 2).asReversed().forEach {
            assertEquals(it, nav.back())
        }
        assertEquals(a, nav.back())
        assertNull(nav.back())
    }
}
