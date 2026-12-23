package io.legado.app.help.tts

/** A playback paragraph is an exact slice of one whole-chapter paragraph.
 * Page breaks are presentation-only and have no character in chapter coordinates.
 */
internal data class ReadAloudParagraphSlice(
    val sourceParagraphIndex: Int,
    val sourceStart: Int,
    val sourceEnd: Int,
    val chapterPosition: Int,
    val playbackIndex: Int,
)

internal class ReadAloudParagraphProjection(
    chapterText: String,
    playbackParagraphs: List<String>,
) {
    val sourceParagraphs: List<String>
    val slices: List<ReadAloudParagraphSlice>

    init {
        data class Source(val text: String, val position: Int)
        var position = 0
        val sources = chapterText.splitToSequence('\n').mapNotNull { text ->
            val start = position
            position += text.length + 1
            text.takeIf { it.isNotEmpty() }?.let { Source(it, start) }
        }.toList()
        sourceParagraphs = sources.map { it.text }
        var sourceIndex = 0
        var offset = 0
        slices = playbackParagraphs.mapIndexed { playbackIndex, text ->
            val source = sources.getOrNull(sourceIndex)
            check(source != null && text.isNotEmpty() &&
                offset + text.length <= source.text.length &&
                source.text.regionMatches(offset, text, 0, text.length)) {
                "朗读分页与整章正文不一致（段落 ${playbackIndex + 1}）"
            }
            val end = offset + text.length
            ReadAloudParagraphSlice(sourceIndex, offset, end, source.position + offset, playbackIndex)
                .also {
                    if (end == source.text.length) {
                        sourceIndex++
                        offset = 0
                    } else {
                        offset = end
                    }
                }
        }
        check(sourceIndex == sources.size && offset == 0) { "朗读分页未覆盖整章正文" }
    }

    /** At a page boundary prefer the new slice; gaps (original newlines) belong to the next slice. */
    fun playbackIndexAt(chapterPosition: Int): Int {
        if (slices.isEmpty()) return -1
        val found = slices.binarySearchBy(chapterPosition) { it.chapterPosition }
        if (found >= 0) return found
        val preceding = (-found - 2).coerceIn(0, slices.lastIndex)
        val slice = slices[preceding]
        val end = slice.chapterPosition + slice.sourceEnd - slice.sourceStart
        return if (chapterPosition >= end && preceding < slices.lastIndex) preceding + 1 else preceding
    }
}
