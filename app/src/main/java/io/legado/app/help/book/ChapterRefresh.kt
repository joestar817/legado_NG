package io.legado.app.help.book

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter

/** The raw URL includes request options. A relative URL must still resolve to the same resource. */
internal fun BookChapter.hasSameChapterAddress(other: BookChapter): Boolean =
    bookUrl == other.bookUrl && url.isNotBlank() && url == other.url &&
        !isVolume && !other.isVolume &&
        (baseUrl == other.baseUrl || getAbsoluteURL() == other.getAbsoluteURL())

internal fun Book.canReuseChapterCache(updated: Book): Boolean =
    !isLocal && !updated.isLocal && !isWebFile && !updated.isWebFile &&
        bookUrl == updated.bookUrl && origin == updated.origin &&
        isImage == updated.isImage && isAudio == updated.isAudio && isVideo == updated.isVideo &&
        getFolderNameNoCache() == updated.getFolderNameNoCache()

/** Always built from the stored TOC under the book's publication lock, never from a UI snapshot. */
internal class ChapterRefresh(
    bookUrl: String,
    private val previous: List<BookChapter>,
    private val incoming: List<BookChapter>,
) {
    private val byUrl = incoming.associateBy(BookChapter::url)
    private val moved = ArrayList<BookChapter>()
    private val targets = ArrayList<BookChapter>()
    private val unmatched = ArrayList<BookChapter>()
    val changesExisting: Boolean

    init {
        // Room has unique keys on both (bookUrl,url) and (bookUrl,index). Do not let
        // INSERT OR REPLACE silently select a winner in a malformed directory.
        require(byUrl.size == incoming.size && previous.distinctBy { it.url }.size == previous.size)
        require(incoming.withIndex().all { (i, c) -> c.bookUrl == bookUrl && c.index == i })
        require(previous.withIndex().all { (i, c) -> c.bookUrl == bookUrl && c.index == i })
        val matched = BooleanArray(incoming.size)
        var changed = false
        for (old in previous) {
            val new = replacement(old.index)
            if (new == null) {
                // Synthetic volume headings do not identify a downloadable chapter.
                val same = incoming.getOrNull(old.index)
                if (old.isVolume && same?.isVolume == true && old.url == same.url && old.title == same.title) {
                    matched[old.index] = true
                } else {
                    changed = true
                }
                continue
            }
            matched[new.index] = true
            if (old.index != new.index || old.title != new.title) {
                changed = true
                moved.add(old)
                targets.add(new)
            }
        }
        incoming.filterTo(unmatched) { !matched[it.index] }
        changesExisting = changed
    }

    fun replacement(oldIndex: Int): BookChapter? {
        val old = previous.getOrNull(oldIndex) ?: return null
        return byUrl[old.url]?.takeIf(old::hasSameChapterAddress)
    }

    fun remapProgress(book: Book, displayTitle: (BookChapter) -> String) {
        val new = replacement(book.durChapterIndex) ?: return
        book.durChapterIndex = new.index
        book.durChapterTitle = displayTitle(new)
        // durChapterPos is relative to this chapter, including image and audio positions.
    }

    fun <T> publish(book: Book, commit: () -> T): T {
        if (previous.isEmpty() || (moved.isEmpty() && unmatched.isEmpty())) return commit()
        return withReorderedChapterCache(book, moved, targets, unmatched, commit)
    }
}
