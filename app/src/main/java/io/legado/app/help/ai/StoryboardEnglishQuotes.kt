package io.legado.app.help.ai

import io.legado.app.help.ai.AiTtsStoryboardHelper.ContextParagraph
import io.legado.app.help.ai.AiTtsStoryboardHelper.TextRange

/** Quote conventions used by English text, including short passages embedded in Chinese. */
internal object StoryboardEnglishQuotes {
    fun findSingleQuote(text: String, delimiter: Char, start: Int): Int {
        var position = text.indexOf(delimiter, start)
        while (position >= 0 && isApostrophe(text, position)) {
            position = text.indexOf(delimiter, position + 1)
        }
        return position
    }

    private val englishElision = Regex("""[‘’](?:m|em|tis|twas|twere|twill|cause|cos|bout|round|til|neath)\b(?!’)""")
    private const val englishQuoteSpeechVerb = "(?:said|asked|answered|replied|cried|called|added|whispered|shouted)"
    private val englishSingleQuoteLead = Regex(
        """\b$englishQuoteSpeechVerb(?: (?:out|aloud|again|quietly|softly))?""" +
            """(?: to [\p{L}’'-]+(?: [\p{L}’'-]+){0,6})?\s*[,;:]?\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val englishSingleQuoteReport = Regex("""\s*[,;]?\s*$englishQuoteSpeechVerb\b""", RegexOption.IGNORE_CASE)

    fun isElidedOpening(text: String, index: Int, repair: Boolean): Boolean =
        isElision(text, index) || repair && isUnpairedEnglishElision(text, index)

    // A paired opening after a Chinese cue takes priority over a possible clipped word.
    private fun isElision(text: String, index: Int): Boolean {
        if (!englishElision.matchesAt(text, index)) return false
        if (text[index] != '‘') return true
        var previous = index - 1
        while (previous >= 0 && text[previous].isWhitespace()) previous--
        if (previous >= 0 && text[previous] !in "：:，。！？" &&
            Character.UnicodeScript.of(text[previous].code) != Character.UnicodeScript.HAN
        ) return true
        val next = text.indexOfAny(charArrayOf('‘', '’'), index + 1)
        return next < 0 || text[next] != '’'
    }

    fun closeAfterElision(text: String, index: Int): Int? {
        if (!beginsEnglishElisionWord(text, index) || hasSingleQuoteSpeechLead(text, index)) return null
        val close = findSingleQuote(text, '’', index + 1)
        if (close <= index + 1 || text[close - 1] !in ".,?!…") return null
        return close.takeIf { text.substring(close + 1).isBlank() || englishSingleQuoteReport.matchesAt(text, close + 1) }
    }

    fun isReportedElision(text: String, previousEnd: Int, start: Int, close: Int): Boolean =
        beginsEnglishElisionWord(text, close) &&
            findSingleQuote(text, '’', close + 1) < 0 && findSingleQuote(text, '‘', close + 1) < 0 &&
            StoryboardEnglishSpeechEvidence.isReportedContinuation(text.substring(previousEnd, start))

    private fun beginsEnglishElisionWord(text: String, index: Int): Boolean =
        text.getOrNull(index - 1)?.isWhitespace() == true &&
            text.getOrNull(index + 1)?.let { it.isLowerCase() && it.isLatinLetter() } == true

    private fun hasSingleQuoteSpeechLead(text: String, index: Int): Boolean =
        englishSingleQuoteLead.containsMatchIn(text.substring((index - 100).coerceAtLeast(0), index))

    private fun isUnpairedEnglishElision(text: String, index: Int): Boolean {
        if (!beginsEnglishElisionWord(text, index)) return false
        val nextOpening = findSingleQuote(text, '‘', index + 1)
        if (nextOpening < 0) return false
        val nextClosing = findSingleQuote(text, '’', index + 1)
        return (nextClosing < 0 || nextOpening < nextClosing) &&
            hasSingleQuoteSpeechLead(text, nextOpening) && !hasSingleQuoteSpeechLead(text, index)
    }

    private fun isWordApostrophe(text: String, index: Int): Boolean =
        text.getOrNull(index - 1)?.isLatinLetter() == true && text.getOrNull(index + 1)?.isLatinLetter() == true

    // Change confirmed delimiters in the scanner only, preserving offsets and source text.
    fun normalizeAsciiSingleQuotes(text: String): String {
        val firstText = text.indexOfFirst { !it.isWhitespace() }
        val lastText = text.indexOfLast { !it.isWhitespace() }
        var opening = -1
        var chars: CharArray? = null
        var index = text.indexOf('\'')
        while (index >= 0) {
            val next = text.indexOf('\'', index + 1)
            if (isWordApostrophe(text, index)) {
                index = next
                continue
            }
            if (opening < 0 && opensAsciiSingleQuote(text, index, firstText)) {
                opening = index
            } else if (opening >= 0 && index > opening + 1 && closesAsciiSingleQuote(text, index, lastText)) {
                val marked = chars ?: text.toCharArray().also { chars = it }
                marked[opening] = '‘'
                marked[index] = '’'
                opening = -1
            }
            index = next
        }
        return chars?.concatToString() ?: text
    }

    private fun opensAsciiSingleQuote(text: String, index: Int, firstText: Int): Boolean {
        val next = text.getOrNull(index + 1) ?: return false
        if (!next.isLetterOrDigit() && next !in "\"“‘'—…") return false
        if (index == firstText) return true
        val previous = text[index - 1]
        if (!previous.isWhitespace()) return previous in ":;—–(["
        if (next.isUpperCase()) return true
        var cursor = index - 1
        while (cursor >= 0 && text[cursor].isWhitespace()) cursor--
        return cursor >= 0 && text[cursor] in "$singleQuotePunctuation(["
    }

    private fun closesAsciiSingleQuote(text: String, index: Int, lastText: Int): Boolean {
        val previous = text[index - 1]
        if (previous.isWhitespace() || previous == '\'') return false
        if (index == lastText) return true
        val next = text[index + 1]
        if (next in ",;.!?:" && text.getOrNull(index + 2) == '\'' &&
            (index + 2 == lastText || asciiSingleQuoteReport.matchesAt(text, index + 3))
        ) return false
        if (!next.isWhitespace()) return next in "$singleQuotePunctuation)]”\""
        return previous in "$singleQuotePunctuation”\"" || asciiSingleQuoteReport.matchesAt(text, index + 1)
    }

    private const val singleQuotePunctuation = ".,;:!?—–…"
    private val asciiSingleQuoteReport = Regex(
        """\s+(?:[\p{L}.]+\s+){0,3}$englishQuoteSpeechVerb\b""", RegexOption.IGNORE_CASE,
    )

    private fun Char.isLatinLetter(): Boolean = Character.UnicodeScript.of(code) == Character.UnicodeScript.LATIN && isLetter()

    fun isApostrophe(text: String, index: Int): Boolean = when (text[index]) {
        '’' -> isWordApostrophe(text, index) || isElision(text, index) || isEnglishNamePossessive(text, index) ||
            text.getOrNull(index - 1) == '‘' && text.getOrNull(index + 1)?.isLatinLetter() == true
        '‘' -> isElision(text, index)
        else -> false
    }

    private val englishPossessiveName = Regex("""\b\p{Lu}[\p{Ll}\p{M}]+s’ (?!He\b|She\b|They\b|We\b|The\b)\p{Lu}[\p{Ll}\p{M}]+""")

    private fun isEnglishNamePossessive(text: String, index: Int): Boolean {
        if (text.getOrNull(index - 1) != 's' || text.indexOf('’', index + 1) < 0) return false
        val start = (index - 40).coerceAtLeast(0)
        val name = englishPossessiveName.find(text.substring(start, (index + 34).coerceAtMost(text.length)))
        return name != null && start + name.range.first + name.value.indexOf('’') == index
    }

    private val introducedEnglishTitle = Regex("""\b(?:called|titled|entitled|named)\s+$""", RegexOption.IGNORE_CASE)
    private val englishTitle = Regex("""\p{Lu}[\p{L}\p{M}\p{N} &'’:\-]{1,58}""")

    fun nestedStraightTitleClose(text: String, start: Int, first: Int): Int? {
        var preceding = start
        var titleStart = first
        var foundTitle = false
        repeat(6) {
            val lead = text.substring(maxOf(preceding, titleStart - 65), titleStart)
            if (!introducedEnglishTitle.containsMatchIn(lead)) {
                return titleStart.takeIf { foundTitle && (lead.isEmpty() || lead.trimEnd().lastOrNull() in listOf('.', '!', '?', '…')) }
            }
            val titleEnd = text.indexOf('"', titleStart + 1)
            if (titleEnd - titleStart !in 3..60 || !englishTitle.matches(text.substring(titleStart + 1, titleEnd))) {
                return null
            }
            preceding = titleEnd + 1
            titleStart = text.indexOf('"', preceding)
            if (titleStart < 0) return null
            foundTitle = true
        }
        return null
    }

    private val englishQuotationContinuation = Regex(
        """(?:and|but|so|then|now|besides|moreover|for|I|we)\b""", RegexOption.IGNORE_CASE,
    )

    private val independentEnglishReport = Regex(
        """^\s*(?:(?:I|he|she|[\p{Lu}][\p{Ll}\p{M}]+)\s+(?:said|asked|replied|answered|called|added)|""" +
            """(?:said|asked|replied|answered|called|added)\s+(?:I|he|she|[\p{Lu}][\p{Ll}\p{M}]+))\b[^“”"]*["“]""",
    )

    fun reopenedRanges(
        paragraphs: List<ContextParagraph>,
        position: Int,
        openingIndex: Int,
        endIndex: Int,
        findClose: (String, Int, Char) -> Int,
    ): List<TextRange> {
        val opening = paragraphs[position].text[openingIndex]
        val startText = paragraphs[position].text.substring(openingIndex + 1, endIndex).trimEnd()
        if (startText.length < 32 || startText.lastOrNull() !in listOf('.', '?', '!', '…', '—')) return emptyList()
        val ranges = arrayListOf<TextRange>()
        for (next in paragraphs.subList(position + 1, minOf(position + 13, paragraphs.size))) {
            val start = next.text.indexOfFirst { !it.isWhitespace() }
            if (next.text.getOrNull(start) != opening) return emptyList()
            val contentStart = start + 1
            if (!englishQuotationContinuation.matchesAt(next.text, contentStart)) return emptyList()
            val close = findClose(next.text, contentStart, opening)
            if (close > contentStart && next.text[close - 1] == ',' &&
                independentEnglishReport.containsMatchIn(next.text.substring(close + 1))
            ) return emptyList()
            val end = if (close < 0) next.text.length else close + 1
            ranges += TextRange(next.paragraphIndex, start, end)
            if (close >= 0) return ranges
        }
        return emptyList()
    }
}
