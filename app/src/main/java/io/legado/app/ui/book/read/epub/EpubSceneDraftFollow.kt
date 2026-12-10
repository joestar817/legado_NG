package io.legado.app.ui.book.read.epub

/** The page to inspect in the draft's document, if it could be reached with one forward turn. */
internal fun epubSceneDraftNextPage(
    document: Int,
    page: Int,
    pageCount: Int,
    draftDocument: Int,
): Int? {
    if (page !in 0 until pageCount) return null
    return when {
        draftDocument == document && page < pageCount - 1 -> page + 1
        draftDocument == document + 1 && page == pageCount - 1 -> 0
        else -> null
    }
}
