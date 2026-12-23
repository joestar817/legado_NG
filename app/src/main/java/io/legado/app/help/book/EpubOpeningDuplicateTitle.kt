package io.legado.app.help.book

/** Locate a complete opening heading, even when the publisher puts artwork before it. */
internal object EpubOpeningDuplicateTitle {
    fun find(content: String, title: String): ContentPositionMap.Range? {
        val expected = title.filterNot(Char::isWhitespace)
        if (expected.isEmpty()) return null
        var lineStart = 0
        var headingStart = -1
        var matched = 0
        // Only inspect the opening block. Never search inside the novel or remove inline images.
        while (lineStart < content.length) {
            val end = content.indexOf('\n', lineStart).takeIf { it >= 0 } ?: content.length
            val line = content.substring(lineStart, end).trim()
            val next = if (end < content.length) end + 1 else end
            if (line.isEmpty() || headingStart < 0 && HtmlImageTags.anyImageTag.containsMatchIn(line) &&
                HtmlImageTags.anyImageTag.replace(line, "").isBlank()) {
                lineStart = next
                continue
            }
            if (headingStart < 0) headingStart = lineStart
            val letters = line.filterNot(Char::isWhitespace)
            // Whole heading lines only, matching every character except whitespace.
            if (!expected.startsWith(letters, matched)) return null
            matched += letters.length
            if (matched == expected.length) return ContentPositionMap.Range(headingStart, next)
            lineStart = next
        }
        return null
    }

    fun remove(content: String, range: ContentPositionMap.Range, positions: ContentPositionMap?): String {
        val result = content.removeRange(range.start, range.end)
        positions?.removedTitle = positions.sourceRange(range.start, range.end)
        positions?.record(content, result, listOf(ContentEdit(range.start, range.end, "")), display = false)
        return result
    }
}
