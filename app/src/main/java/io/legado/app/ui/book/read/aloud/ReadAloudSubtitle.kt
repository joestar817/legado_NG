package io.legado.app.ui.book.read.aloud

import io.legado.app.help.tts.ReadAloudCursor
import io.legado.app.help.tts.readAloudCharStart
import kotlin.math.ceil
import kotlin.math.roundToInt

internal data class ReadAloudParagraphUi(
    val range: IntRange,
    val text: String,
    /** Leading display-only whitespace was trimmed; the original chapter range is retained. */
    val displayStart: Int = range.first,
) {
    fun displayOffset(chapterPosition: Int): Int {
        if (text.isEmpty()) return 0
        val offset = (chapterPosition - displayStart).coerceIn(0, text.lastIndex)
        return text.readAloudCharStart(offset)
    }

    // 原文段首可能是缩进，定位时选中本段第一条可见台词，不提前染色。
    fun displayCursor(cursor: ReadAloudCursor): ReadAloudCursor =
        if (cursor.start < displayStart) ReadAloudCursor(displayStart) else cursor
}

/** The spoken source has already mapped images and comment icons to equal-length spaces.
 * Retain every nonblank paragraph in full; presentation must never truncate chapter text.
 */
internal fun readAloudSubtitleParagraphs(chapterText: String): List<ReadAloudParagraphUi> {
    var position = 0
    return chapterText.splitToSequence('\n').mapNotNull { raw ->
        val start = position
        position += raw.length + 1
        val first = raw.indexOfFirst { !it.isWhitespace() }
        if (first < 0) null else {
            val end = raw.indexOfLast { !it.isWhitespace() } + 1
            ReadAloudParagraphUi(start..(start + raw.length), raw.substring(first, end), start + first)
        }
    }.toList()
}

/** Follow in viewport-sized steps instead of continuously chasing each estimated character.
 * Keep the current line visible, and never scroll beyond the text's final line.
 */
internal fun readAloudSubtitleScrollOffset(
    textHeight: Int,
    viewportHeight: Int,
    lineTop: Int,
    lineBottom: Int,
): Int {
    if (viewportHeight <= 0 || textHeight <= viewportHeight) return 0
    val maxScroll = textHeight - viewportHeight
    val threshold = (viewportHeight * 0.75f).roundToInt()
    val step = (viewportHeight * 0.42f).roundToInt().coerceAtLeast(1)
    val desired = if (lineBottom <= threshold) 0 else
        ceil((lineBottom - threshold).toDouble() / step).toInt() * step
    val lower = (lineBottom - viewportHeight).coerceIn(0, maxScroll)
    val upper = lineTop.coerceIn(0, maxScroll)
    return if (lower <= upper) desired.coerceIn(lower, upper) else lower
}
