package io.legado.app.help.ai

import com.google.gson.annotations.SerializedName
import io.legado.app.help.book.ContentEdit
import io.legado.app.help.book.ContentPositionMap
import java.security.MessageDigest

internal data class AiPurifyChapterPatch(
    @SerializedName("url") val url: String,
    @SerializedName("chapter") val chapterIndex: Int,
    @SerializedName("source") val sourceDigest: String,
    @SerializedName("edits") val edits: List<AiPurifyEdit>,
) {
    /** Apply to exactly the edition of this chapter that supplied the model input. */
    fun apply(input: String, positions: ContentPositionMap?): String {
        val paragraphs = bodyRanges(input)
        val original = paragraphs.map { range -> input.substring(range) }
        if (digest(original) != sourceDigest) return input
        val ranges = ArrayList<ContentEdit>()
        for (edit in edits.sortedWith(compareBy(AiPurifyEdit::id, AiPurifyEdit::start))) {
            val range = paragraphs.getOrNull(edit.id - 1) ?: return input
            if (edit.start < 0 || edit.end > range.last - range.first + 1 ||
                !input.startsWith(edit.old, range.first + edit.start)
            ) return input
            val change = ContentEdit(range.first + edit.start, range.first + edit.end, edit.new)
            if (ranges.lastOrNull()?.end?.let { change.start < it } == true) return input
            ranges.add(change)
        }
        var cursor = 0
        val result = buildString {
            for (edit in ranges) {
                append(input, cursor, edit.start)
                append(edit.replacement)
                cursor = edit.end
            }
            append(input, cursor, input.length)
        }
        positions?.record(input, result, ranges)
        return result
    }

    companion object {
        fun digest(paragraphs: List<String>): String = MessageDigest.getInstance("SHA-256")
            .digest(paragraphs.joinToString("\n").toByteArray(Charsets.UTF_8))
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

        fun paragraph(text: String): String = text.trim(::isPadding)

        private fun isPadding(char: Char): Boolean = char.code <= 0x20 || char == '　'

        private fun bodyRanges(input: String): List<IntRange> = buildList {
            forEachBodyRange(input) { start, end -> add(start until end) }
        }

        internal inline fun forEachBodyRange(input: String, emit: (Int, Int) -> Unit) {
            var cursor = 0
            while (cursor < input.length) {
                val stop = input.indexOf('\n', cursor).takeIf { it >= 0 } ?: input.length
                var start = cursor
                var end = stop
                while (start < end && isPadding(input[start])) start++
                while (start < end && isPadding(input[end - 1])) end--
                if (start < end) emit(start, end)
                cursor = stop + 1
            }
        }
    }
}

internal data class AiPurifyChapterSlice(val id: Int, val start: Int, val end: Int)
