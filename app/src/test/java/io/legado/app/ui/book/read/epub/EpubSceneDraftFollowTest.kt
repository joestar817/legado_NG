package io.legado.app.ui.book.read.epub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EpubSceneDraftFollowTest {
    @Test
    fun followsCurrentDocumentByOnePage() {
        assertEquals(2, epubSceneDraftNextPage(document = 3, page = 1, pageCount = 4, draftDocument = 3))
        assertNull(epubSceneDraftNextPage(document = 3, page = 3, pageCount = 4, draftDocument = 3))
    }

    @Test
    fun onlyInspectsNextDocumentFromTheLastPage() {
        assertEquals(0, epubSceneDraftNextPage(document = 3, page = 3, pageCount = 4, draftDocument = 4))
        assertEquals(0, epubSceneDraftNextPage(document = 3, page = 0, pageCount = 1, draftDocument = 4))
        assertNull(epubSceneDraftNextPage(document = 3, page = 2, pageCount = 4, draftDocument = 4))
    }

    @Test
    fun ignoresFartherAndPreviousDocumentsAndMissingLayout() {
        assertNull(epubSceneDraftNextPage(document = 3, page = 3, pageCount = 4, draftDocument = 5))
        assertNull(epubSceneDraftNextPage(document = 3, page = 3, pageCount = 4, draftDocument = 2))
        assertNull(epubSceneDraftNextPage(document = 3, page = -1, pageCount = 0, draftDocument = 4))
    }
}
