package io.legado.app.ui.book.read.page.api

import io.legado.app.ui.book.read.page.entities.TextChapter

internal data class IllustrationParagraph(
    val chapter: TextChapter,
    val index: Int,
    val text: String,
)

/** One selected slice per source paragraph. Context is kept on the original chapter. */
internal fun illustrationSelection(
    range: ReaderSelection,
    chapters: List<TextChapter>,
): List<IllustrationParagraph> {
    if (range.endChapterIndex < range.chapterIndex || chapters.any { !it.isCompleted }) return emptyList()
    if (chapters.map { it.chapter.index } != (range.chapterIndex..range.endChapterIndex).toList()) return emptyList()
    return chapters.flatMap { chapter ->
        val text = chapter.getContent()
        val start = if (chapter.chapter.index == range.chapterIndex) range.chapterPosition else 0
        val end = if (chapter.chapter.index == range.endChapterIndex) range.endChapterPosition else text.length
        if (start < 0 || end > text.length || end <= start) return emptyList()
        val lines = chapter.pages.asSequence().flatMap { it.lines.asSequence() }
            .filter { !it.isTitle && it.sourceParagraphIndex in chapter.sourceParagraphs.indices && it.charSize > 0 }
            .groupBy { it.sourceParagraphIndex }
        lines.mapNotNull { (index, paragraph) ->
            val first = maxOf(start, paragraph.first().chapterPosition)
            val last = minOf(end, paragraph.last().let { it.chapterPosition + it.charSize })
            if (first >= last) return@mapNotNull null
            val selected = text.substring(first, last).trim()
            selected.takeIf { it.any { c -> !c.isWhitespace() && c != '\uFFFC' } }?.let {
                IllustrationParagraph(chapter, index, it)
            }
        }
    }
}
