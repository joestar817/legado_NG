package io.legado.app.ui.book.explore

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.rule.ExploreKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExploreNavigationTest {
    @Test
    fun onlyRealVerticalTravelTogglesCategoriesAndItNeverConsumesTheDrag() {
        val scroll = ExploreCategoryScroll(8f)
        fun move(y: Float) = scroll.onPostScroll(Offset(0f, y), Offset.Zero, NestedScrollSource.UserInput)

        scroll.onPostScroll(Offset(0f, -40f), Offset.Zero, NestedScrollSource.SideEffect)
        scroll.onPostScroll(Offset(80f, 0f), Offset(0f, -80f), NestedScrollSource.UserInput)
        move(-5f)
        assertTrue(scroll.expanded)
        assertEquals(Offset.Zero, move(-4f))
        assertFalse(scroll.expanded)
        move(4f)
        move(-2f)
        move(5f)
        assertFalse(scroll.expanded)
        move(4f)
        assertTrue(scroll.expanded)
        move(-12f)
        scroll.show()
        assertTrue(scroll.expanded)
    }

    @Test
    fun sourceFoldersKeepTheDiscoveryScopeAndRestoreTheUsersGroup() {
        val a = BookSourcePart("a", "A", "Fiction,Audio,有发现")
        val b = BookSourcePart("b", "B", "有发现")
        val c = BookSourcePart("c", "C", "Audio")
        val options = buildExploreSourceOptions(
            listOf(a, b, c), listOf("Audio", "有发现", "Fiction"), listOf("removed", "b", "a"),
            "All", "Recent", "Unknown",
        )
        assertEquals(listOf("Recent", "All", "Unknown", "Audio", "Fiction"), options.groups.map { it.label })
        assertEquals(listOf(b, a), options.groups.first().sources)
        assertEquals(listOf(a, c), options.groupFor(null, "a")?.sources)
        assertEquals(listOf(a), options.groupFor("group:Fiction", "a")?.sources)
        assertEquals(listOf(b), options.groupFor("group:removed", "b")?.sources)
        assertEquals(listOf(a, b, c), options.groupFor(null, "missing")?.sources)
    }

    @Test
    fun switchBackOnlyRestoresAValidKindAndExplicitEntryRetainsItsOwnUrl() {
        val first = ExploreKind("First", "/1")
        val next = ExploreKind("Second", "/2")
        val anchor = ExploreBookAnchor("/2", 3, "book-5", 17, ExploreShowLayoutMode.LIST)
        assertEquals(next, listOf(first, next).resolveExploreKind(null, null, anchor))
        assertEquals(first, listOf(first).resolveExploreKind(null, null, anchor))
        assertEquals(ExploreKind("External", "/3"), listOf(first).resolveExploreKind("/3", "External", anchor))
        assertNull(emptyList<ExploreKind>().resolveExploreKind(null, null, anchor))
    }

    @Test
    fun explicitEntryAndRestorePreferTheRightNameForASharedUrl() {
        val weekly = ExploreKind("Weekly", "/rank")
        val monthly = ExploreKind("Monthly", "/rank")
        val kinds = listOf(weekly, monthly)
        val state = ExploreShowUiState(kinds = kinds, selectedKind = monthly)
        val anchor = state.bookAnchor(0, 0, ExploreShowLayoutMode.LIST)
        assertEquals(monthly, kinds.resolveExploreKind("/rank", "Monthly", null))
        assertEquals(monthly, kinds.resolveExploreKind(null, null, anchor))
        assertEquals(monthly, kinds.reversed().resolveExploreKind(null, null, anchor))

        val aliases = listOf(weekly, weekly.copy(viewName = "'Alternate'"))
        val alternate = state.copy(kinds = aliases, selectedKind = aliases.last())
        val position = alternate.bookAnchor(0, 0, ExploreShowLayoutMode.LIST)
        assertTrue(aliases.resolveExploreKind(null, null, position) === aliases.last())
    }

    @Test
    fun switchingAwayDuringRestoreDoesNotLoseTheSavedPage() {
        val saved = ExploreBookAnchor("/rank", 4, "book-73", 9, ExploreShowLayoutMode.GRID)
        val pending = ExploreShowUiState(
            selectedKind = ExploreKind("Rank", "/rank"), restoreAnchor = saved, isContentLoading = true,
        )
        assertEquals(saved, pending.bookAnchor(0, 0, ExploreShowLayoutMode.GRID))
    }

    @Test
    fun sourcePositionFollowsTheFirstVisibleBookRatherThanTheLastLoadedPage() {
        val state = ExploreShowUiState(
            selectedKind = ExploreKind("Rank", "/rank"),
            books = listOf(SearchBook(bookUrl = "a"), SearchBook(bookUrl = "b")),
            bookPages = mapOf("a" to 3, "b" to 4), firstLoadedPage = 3, lastLoadedPage = 4,
        )
        assertEquals(
            ExploreBookAnchor("/rank", 3, "a", 21, ExploreShowLayoutMode.GRID, kindTitle = "Rank"),
            state.bookAnchor(0, 21, ExploreShowLayoutMode.GRID),
        )
        assertNull(ExploreShowUiState().bookAnchor(0, 0, ExploreShowLayoutMode.GRID))
    }
}
