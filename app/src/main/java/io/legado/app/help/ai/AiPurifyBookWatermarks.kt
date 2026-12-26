package io.legado.app.help.ai

import java.io.BufferedReader
import java.text.Normalizer

/** Evidence from the same TXT for recognizing watermarks and established original wording. */
internal class AiPurifyBookWatermarks private constructor(
    private val numbers: Set<String>,
    private val distributionHeaderLines: Set<String>,
    private val repeatedSuffixNumbers: Set<String> = emptySet(),
    private val openingSuffixes: Map<String, List<OpeningSuffix>> = emptyMap(),
    private val attestedTitles: Set<String> = emptySet(),
    private val attestedTerms: Set<String> = emptySet(),
    private val repeatedPlaceNames: Set<String> = emptySet(),
    private val illustrationHosts: Set<String> = emptySet(),
    private val narrativeIdentifiers: Set<String> = emptySet(),
) {
    val hasGroupNumbers: Boolean get() = numbers.isNotEmpty()
    private val termContextLength = (attestedTerms.maxOfOrNull { it.length } ?: 1) - 1

    fun removesAttestedTerm(row: AiPurifyInput, edit: AiPurifyEdit): Boolean {
        if (edit.type == "noise" && edit.new.isEmpty() && narrativeIdentifiers.isNotEmpty() &&
            edit.old.any { it in 'A'..'Z' || it in '0'..'9' } && shortIdentifier.findAll(row.input).any { identifier ->
                identifier.value in narrativeIdentifiers && edit.start <= identifier.range.last &&
                    identifier.range.first < edit.end
            }
        ) return true
        if (attestedTerms.isEmpty()) return false
        val isolatedHanDeletion = edit.type == "noise" && edit.new.isEmpty() &&
            edit.old.length in 1..3 && edit.old.all(::isHan)
        if (edit.type != "typo" && !isolatedHanDeletion) return false
        val before = row.before.orEmpty().takeLast(termContextLength) + row.input.take(edit.start)
        val after = row.input.drop(edit.end) + row.after.orEmpty().take(termContextLength)
        val left = before.takeLast(termContextLength)
        val right = after.take(termContextLength)
        val original = left + edit.old + right
        val replacement = left + edit.new + right
        return attestedTerms.any { term ->
            term in original && occurrencesOf(replacement, term) < occurrencesOf(original, term)
        }
    }

    private val plainScatteredNumbers = (numbers + repeatedSuffixNumbers).filter { number ->
        number.length in 9..12 && number.toSet().size >= 5
    }

    fun headerEdits(rows: List<AiPurifyInput>): List<AiPurifyEdit> = rows.mapNotNull { row ->
        if (row.id <= headerLineLimit && row.wholeParagraph && row.input.trim() in distributionHeaderLines) {
            AiPurifyEdit(row.id, 0, row.input, "", "ad")
        } else null
    }

    fun confirmIllustrationHost(row: AiPurifyInput): AiPurifyEdit? {
        if (!row.wholeParagraph || illustrationHosts.isEmpty() || '<' !in row.input) return null
        val host = illustrationSource.matchEntire(row.input)?.groups?.get(3) ?: return null
        if (host.value in illustrationHosts) return null
        return illustrationHosts.mapNotNull { intact ->
            val size = host.value.length - intact.length
            if (size !in 9..64) return@mapNotNull null
            val start = host.value.commonPrefixWith(intact).length
            val end = start + size
            if (start < 2 || intact.length - start < 3 || !host.value.regionMatches(end, intact, start, intact.length - start)) {
                return@mapNotNull null
            }
            val code = host.value.substring(start, end)
            val tag = illustrationGroupLabel.find(code)?.takeIf { it.range.first == 0 } ?: return@mapNotNull null
            val alias = code.replace('坝', '巴').replace('壩', '巴')
            if (alias.length !in stampedNumberBoundaries(alias, tag.range.last + 1, backwards = false,
                    groupLabel = true, digitPattern = publisherStampedDigit)
            ) return@mapNotNull null
            AiPurifyEdit(row.id, host.range.first + start, code, "", "noise")
        }.distinct().singleOrNull()
    }

    fun confirmProposedNumber(
        row: AiPurifyInput,
        proposed: List<AiPurifyEdit>,
        hasWordEvidence: (AiPurifyEdit) -> Boolean,
    ): List<AiPurifyEdit> {
        if (!row.wholeParagraph) return emptyList()
        val parts = proposed.filter { it.type == "noise" && it.new.isEmpty() && digitToken.matches(it.old) }
            .distinct().sortedBy { it.start }
        if (parts.size !in 9..12 || parts.zipWithNext().any { (left, right) -> left.end >= right.start } ||
            parts.any { resemblesQuantity(row.input, it) }
        ) return emptyList()
        val number = buildString {
            for (part in parts) append(decode(part.old) ?: return emptyList())
        }
        return parts.takeIf { number in numbers && it.count(hasWordEvidence) >= 2 }.orEmpty()
    }

    fun confirmParagraphPrefixes(
        rows: List<AiPurifyInput>,
        canRemove: (AiPurifyInput, AiPurifyEdit) -> Boolean,
    ): List<AiPurifyEdit> {
        val prefixes = rows.map { row ->
            if (!row.wholeParagraph) return@map null
            val text = paragraphPrefix.find(row.input)?.value ?: return@map null
            val digit = decode(text, headerAlias = true) ?: text.singleOrNull()?.let(paragraphDigitAliases::get)
                ?: return@map null
            Figure(digit, AiPurifyEdit(row.id, 0, text, "", "noise"))
        }
        return buildList {
            for (number in numbers + repeatedSuffixNumbers) {
                for (start in 0..rows.size - number.length) {
                    val matched = prefixes.subList(start, start + number.length)
                    if (matched.indices.any { index ->
                            matched[index]?.digit != number[index] || rows[start + index].id != rows[start].id + index
                        }
                    ) continue
                    val edits = matched.filterNotNull().map { it.edit }
                    val marked = edits.count { edit ->
                        edit.old.any(Char::isDigit) || edit.old in pinyin ||
                            Normalizer.normalize(edit.old, Normalizer.Form.NFKC) != edit.old
                    }
                    val phonetic = edits.count { edit ->
                        edit.old.singleOrNull()?.let { char -> alternateHeaderDigits.any { char in it } } == true
                    }
                    val encodedFigures = edits.count { Normalizer.normalize(it.old, Normalizer.Form.NFKC) != it.old }
                    val startsDialogue = edits.indices.any {
                        rows[start + it].input.getOrNull(edits[it].end) in "“「『〖—…".toList()
                    }
                    if (marked < 2 && (marked == 0 || phonetic < 7 || number.length < 9) ||
                        !startsDialogue && encodedFigures < 4 ||
                        number !in numbers && (marked < 4 || encodedFigures < 2 || !startsDialogue) ||
                        edits.indices.any { !canRemove(rows[start + it], edits[it]) }
                    ) continue
                    addAll(edits)
                    addAll(confirmDistributedGroupPrefix(rows, start + number.length, canRemove))
                }
            }
        }.distinct()
    }

    private fun confirmDistributedGroupPrefix(
        rows: List<AiPurifyInput>,
        start: Int,
        canRemove: (AiPurifyInput, AiPurifyEdit) -> Boolean,
    ): List<AiPurifyEdit> {
        if (start + 4 > rows.size) return emptyList()
        val window = rows.subList(start, start + 4)
        val label = window.mapIndexed { index, row ->
            if (!row.wholeParagraph || row.id != rows[start - 1].id + index + 1) return emptyList()
            val mark = distributedGroupLabelPrefix.find(row.input) ?: return emptyList()
            AiPurifyEdit(row.id, 0, mark.value, "", "noise")
        }
        return label.takeIf {
            distributedPrefixLabel.matches(it.joinToString("") { edit -> edit.old }) &&
                it.indices.all { index -> canRemove(window[index], it[index]) }
        }.orEmpty()
    }

    fun confirmLabeledNumbers(row: AiPurifyInput): List<AiPurifyEdit> {
        if (!row.wholeParagraph) return emptyList()
        val text = row.input
        val labeled = maskedGroupLabel.findAll(text).mapNotNull { label ->
            val digits = StringBuilder(12)
            var marks = 0
            var obscured = 0
            var end = label.range.last + 1
            while (digits.length < 13 && end - label.range.first < 64) {
                var next = end
                while (next < text.length && next - end < 5 && text[next] in numberSeparators) next++
                val token = labeledDigit.matchAt(text, next) ?: break
                val digit = decode(token.value.lowercase(), headerAlias = true) ?: break
                digits.append(digit)
                marks += text.substring(end, next).count { !it.isWhitespace() }
                if (token.value.any { !it.isDigit() && it !in ordinaryNumerals }) obscured++
                end = token.range.last + 1
            }
            val number = digits.toString()
            if (number !in numbers && number !in repeatedSuffixNumbers || marks < 4 || obscured < 2 ||
                end == text.length && label.range.first == 0
            ) {
                return@mapNotNull null
            }
            AiPurifyEdit(row.id, label.range.first, text.substring(label.range.first, end), "", "noise")
        }.toList()
        val searches = searchGroupLabel.findAll(text).mapNotNull { label ->
            searchNumber(text, label).singleOrNull()?.takeIf { it.number in numbers }?.let { code ->
                AiPurifyEdit(row.id, code.from, text.substring(code.from, code.to), "", "noise")
            }
        }.toList()
        val insideTitles = confirmTitleGroupNumbers(row)
        val decoded = labeled + searches + confirmDecoratedGroupNumbers(row) +
            confirmGroupInsidePlaceName(row) + listOfNotNull(confirmFreeGroupPrefix(row), confirmQuotedGroupPrefix(row))
        val confirmed = (insideTitles + decoded.filterNot { code ->
            insideTitles.any { titleCode -> code.start < titleCode.end && titleCode.start < code.end }
        }).distinct()
        return confirmed.filterNot { inner -> confirmed.any { outer ->
            outer.start <= inner.start && outer.end >= inner.end && outer.old.length > inner.old.length
        } }
    }

    private fun confirmTitleGroupNumbers(row: AiPurifyInput): List<AiPurifyEdit> {
        if (attestedTitles.isEmpty() || '《' !in row.input) return emptyList()
        return delimitedTitle.findAll(row.input).mapNotNull { match ->
            val title = match.groups[1]!!
            val text = title.value
            val label = titleGroupLabel.findAll(text).singleOrNull() ?: return@mapNotNull null
            val left = text.substring(0, label.range.first).trimEnd()
            if (left.length < 2) return@mapNotNull null
            val numberStart = label.range.last + 1
            val end = (numberStart + 8 until minOf(text.length, numberStart + 65)).singleOrNull { boundary ->
                left + text.substring(boundary) in attestedTitles && isDecoratedTitleNumber(text.substring(numberStart, boundary))
            } ?: return@mapNotNull null
            // The intact title also establishes whether the space next to the watermark belongs to the insertion.
            AiPurifyEdit(row.id, title.range.first + left.length, text.substring(left.length, end), "", "noise")
        }.toList()
    }

    private fun confirmGroupInsidePlaceName(row: AiPurifyInput): List<AiPurifyEdit> {
        if (repeatedPlaceNames.isEmpty()) return emptyList()
        val text = row.input
        return inlinePlaceGroupLabel.findAll(text).mapNotNull { label ->
            val start = label.range.first
            val numberStart = label.range.last + 1
            val left = text.substring((start - placeNamePrefixLimit).coerceAtLeast(0), start).takeLastWhile(::isHan)
            if (left.length < 3) return@mapNotNull null
            val boundary = (numberStart + 8..minOf(text.lastIndex, numberStart + 48)).singleOrNull { end ->
                val right = placeNameTail.matchAt(text, end)?.value ?: return@singleOrNull false
                if ((maxOf(3, minimumPlaceNameLength - right.length)..left.length).none { width ->
                        left.takeLast(width) + right in repeatedPlaceNames
                    }
                ) return@singleOrNull false
                val body = text.substring(numberStart, end)
                bracketedPlaceDigit.containsMatchIn(body) &&
                    isDecoratedTitleNumber(body.replace('盈', '零').replace('洽', '七'), minimumVisibleDigits = 1)
            } ?: return@mapNotNull null
            AiPurifyEdit(row.id, start, text.substring(start, boundary), "", "noise")
        }.toList()
    }

    private fun isDecoratedTitleNumber(text: String, minimumVisibleDigits: Int = 2): Boolean {
        val digits = stampedDigit.findAll(text).toList()
        if (digits.size !in 8..12 || digits.count { visibleMark(it.value) } < minimumVisibleDigits) return false
        var edge = 0
        for (digit in digits) {
            if (text.substring(edge, digit.range.first).any { it !in stampSeparators }) return false
            edge = digit.range.last + 1
        }
        return edge == text.length
    }

    private fun confirmFreeGroupPrefix(row: AiPurifyInput): AiPurifyEdit? {
        val text = row.input
        val start = text.indexOfFirst { !it.isWhitespace() }
        if (start < 0) return null
        val label = freeGroupLabel.matchAt(text, start) ?: return null
        val afterLabel = label.range.last + 1
        val end = confirmPinyinGroupEnd(text, afterLabel)
            ?: stampedNumberBoundaries(text, afterLabel, backwards = false, groupLabel = true)
                .singleOrNull { edge -> dialogueAfterGroupPrefix.matchAt(text, edge) != null }
            ?: return null
        return AiPurifyEdit(row.id, start, text.substring(start, end), "", "noise")
    }

    private fun confirmPinyinGroupEnd(text: String, afterLabel: Int): Int? {
        val body = text.drop(afterLabel).takeWhile { !it.isWhitespace() }
        val end = afterLabel + body.length
        if (body.length !in 9..64 || end == text.length || body.count { it in pinyinGroupMarks } < 3 ||
            body.any { it !in 'a'..'z' && it !in 'A'..'Z' && it !in pinyinGroupMarks }
        ) return null
        val letters = body.filter { it in 'a'..'z' || it in 'A'..'Z' }.lowercase()
        val confirmed = (numbers.asSequence() + repeatedSuffixNumbers.asSequence()).any { number ->
            number.asSequence().joinToString("") { pinyin[it.digitToInt()] } == letters
        }
        return end.takeIf { confirmed }
    }

    private fun confirmDecoratedGroupNumbers(row: AiPurifyInput): List<AiPurifyEdit> {
        val text = row.input
        val labels = (decoratedGroupLabel.findAll(text) + maskedGroupLabel.findAll(text)).distinctBy { it.range }
        return labels.mapNotNull { label ->
            val start = label.range.first
            val end = label.range.last + 1
            val before = stampedNumberBoundaries(text, start, backwards = true, groupLabel = true).map { it to end }
            val after = stampedNumberBoundaries(text, end, backwards = false, groupLabel = true,
                decoratedLabel = exchangeGroupLabel.matches(label.value)).map { start to it }
            (before + after).singleOrNull()?.let { (from, to) ->
                val codeTag = label.value.singleOrNull() in listOf('帬', '裠')
                val taggedIndex = from == start && codeTag && text.getOrNull(from - 1)?.isDigit() == true &&
                    text.getOrNull(from - 2)?.isLetter() == true
                val startOfCode = if (taggedIndex) from - 1 else groupMarkerStart(text, from)
                AiPurifyEdit(row.id, startOfCode, text.substring(startOfCode, to), "", "noise")
            }
        }.toList()
    }

    private fun confirmQuotedGroupPrefix(row: AiPurifyInput): AiPurifyEdit? {
        val match = quotedGroupPrefix.find(row.input) ?: return null
        val payload = match.groupValues[1]
        if (payload.none { it in "⊙@＠" }) return null
        // This homophone is usable only inside a marked prefix that decodes to an entire known number.
        val digits = payload.replace('是', '事')
        if (0 !in stampedNumberBoundaries(digits, digits.length, backwards = true, groupLabel = true)) return null
        val end = match.range.last + 1
        return AiPurifyEdit(row.id, 1, row.input.substring(1, end), "", "noise")
    }

    private fun groupMarkerStart(text: String, from: Int): Int {
        val grave = '\u0060'
        if (from >= 2 && text[from - 1] == grave && text[from - 2].isLetter() &&
            text.indexOf(grave) == text.lastIndexOf(grave)
        ) return from - 1
        if (from >= 4 && text[from - 3] == '(' && text[from - 2] in 'a'..'z' && text[from - 1] == '.' &&
            text[from - 4].isLetter() && text.indexOf(')', from) < 0
        ) return from - 3
        return from
    }

    fun confirmStampedNumbers(row: AiPurifyInput, stampPattern: Regex): List<AiPurifyEdit> {
        if (!row.wholeParagraph) return emptyList()
        val text = row.input
        return stampPattern.findAll(text).mapNotNull { stamp ->
            val start = stamp.range.first
            val end = stamp.range.last + 1
            val suffixEnd = if (text.getOrNull(end) == '〽') end + 1 else end
            val before = stampedNumberBoundaries(text, start, backwards = true, digitPattern = publisherStampedDigit)
                .map { it to suffixEnd }
            val after = stampedNumberBoundaries(text, end, backwards = false, digitPattern = publisherStampedDigit)
                .map { start to it }
            (before + after).singleOrNull()?.let { (from, to) ->
                val leadingMark = (from - 1 downTo (from - 4).coerceAtLeast(0))
                    .firstOrNull { !text[it].isWhitespace() } ?: -1
                val marker = when {
                    text.getOrNull(from - 1) == '〘' && '〙' !in text -> from - 1
                    from < start && from - leadingMark in 1..4 && text.getOrNull(leadingMark) in listOf('@', '＠') &&
                        text.getOrNull(leadingMark - 1)?.let(::isHan) == true &&
                        text.getOrNull(to)?.let(::isHan) == true -> leadingMark
                    from == start && text.getOrNull(from - 1) == '^' && stamp.value.any { it in "(（[" } &&
                        text.getOrNull(from - 2)?.let(::isHan) == true &&
                        text.getOrNull(to)?.let { isHan(it) && decodeStampDigit(it.toString()) == null } == true -> from - 1
                    else -> from
                }
                AiPurifyEdit(row.id, marker, text.substring(marker, to), "", "noise")
            }
        }.toList()
    }

    private fun stampedNumberBoundaries(
        text: String,
        stampEdge: Int,
        backwards: Boolean,
        groupLabel: Boolean = false,
        decoratedLabel: Boolean = false,
        digitPattern: Regex = stampedDigit,
    ): List<Int> = buildList {
        val from = if (backwards) (stampEdge - 64).coerceAtLeast(0) else stampEdge
        val to = if (backwards) stampEdge else (stampEdge + 64).coerceAtMost(text.length)
        val matches = digitPattern.findAll(text.substring(from, to)).toList()
        val digits = StringBuilder(12)
        var edge = stampEdge
        var encoded = 0
        var ornamentedGaps = 0
        var crossedFullStop = false
        for (token in (if (backwards) matches.asReversed() else matches).take(12)) {
            val start = from + token.range.first
            val end = from + token.range.last + 1
            val gap = if (backwards) text.substring(end, edge) else text.substring(edge, start)
            val internalFullStop = groupLabel && digits.isNotEmpty() &&
                !crossedFullStop && gap.count { it == '。' } == 1
            val decoratedStop = decoratedLabel && digits.isNotEmpty() && gap.count { it in "。！？" } == 1 &&
                gap.any { it in "√♂♀‰％%⌒◆≡≠◇◎∑※≌" }
            if (gap.length > 4 || gap.any { char ->
                    if (groupLabel) endsGroupNumber(char) && !(internalFullStop && char == '。') &&
                        !(decoratedStop && char in "。！？") &&
                        (digits.isEmpty() || char !in internalStampSeparators)
                    else char !in stampSeparators && (digits.isEmpty() || char !in internalStampSeparators)
                }
            ) break
            crossedFullStop = crossedFullStop || internalFullStop
            if (groupLabel && digits.isNotEmpty() && gap.any { it in stampSeparators && it !in " 　()（）[]【】·." }) {
                ornamentedGaps++
            }
            val spelling = token.value
            if (groupLabel && spelling == "⊙" && digits.isNotEmpty()) {
                val withZero = digits.toString() + '0'
                val fits = (numbers.asSequence() + repeatedSuffixNumbers.asSequence()).any { number ->
                    if (backwards) number.endsWith(withZero.reversed()) else number.startsWith(withZero)
                }
                if (!fits) continue
            }
            val roman = romanDigits.indexOf(spelling) + 1
            val alias = spelling.singleOrNull()?.let { char -> stampedAliases.indexOfFirst { char in it } } ?: -1
            val joinedRoman = spelling.length > 4 && spelling.all { it in "IVX" }
            val decoded = if (joinedRoman) decodeJoinedRomanDigits(spelling, digits.toString(), backwards) ?: break
                else (decodeStampDigit(spelling) ?: break).toString()
            if (digits.length + decoded.length > 12) break
            digits.append(decoded)
            edge = if (backwards) start else end
            if (joinedRoman || roman > 0 || alias >= 0 || spelling.any { !it.isDigit() } && visibleMark(spelling)) {
                encoded += decoded.length
            }
            if (digits.length < 9 || encoded < 2 && ornamentedGaps < 3) continue
            val number = if (backwards) digits.reversed().toString() else digits.toString()
            if (number in numbers || number in repeatedSuffixNumbers) {
                val closingBracket = if (!backwards && start > stampEdge) when (text[start - 1]) {
                    '（' -> '）'
                    '(' -> ')'
                    else -> null
                } else null
                val bracketAfterDigit = if (backwards) when (text.getOrNull(start - 1)) {
                    '（' -> '）'
                    '(' -> ')'
                    else -> null
                } else null
                val beginsWithBracketedDigit = bracketAfterDigit != null &&
                    text.substring(end, minOf(end + 4, stampEdge)).trimStart().firstOrNull() == bracketAfterDigit
                add(when {
                    beginsWithBracketedDigit -> edge - 1
                    closingBracket != null && text.getOrNull(edge) == closingBracket -> edge + 1
                    else -> edge
                })
            }
        }
    }

    private fun decodeJoinedRomanDigits(roman: String, digits: String, backwards: Boolean): String? {
        val spelling = if (backwards) roman.reversed() else roman
        return (numbers.asSequence() + repeatedSuffixNumbers.asSequence())
            .map { if (backwards) it.reversed() else it }
            .filter { it.startsWith(digits) }
            .mapNotNull { number ->
                var offset = 0
                for (index in digits.length until number.length) {
                    val token = romanDigits.getOrNull(number[index].digitToInt() - 1) ?: return@mapNotNull null
                    val emitted = if (backwards) token.reversed() else token
                    if (!spelling.startsWith(emitted, offset)) return@mapNotNull null
                    offset += emitted.length
                    if (offset == spelling.length) return@mapNotNull number.substring(digits.length, index + 1)
                }
                null
            }.distinct().take(2).toList().singleOrNull()
    }

    fun recoverScatteredNumbers(
        row: AiPurifyInput,
        accepted: List<AiPurifyEdit>,
        canRemove: (AiPurifyEdit) -> Boolean,
    ): List<AiPurifyEdit> {
        if (!row.wholeParagraph || accepted.size < 4) return emptyList()
        val figures = digitToken.findAll(row.input).mapNotNull { match ->
            decode(match.value)?.let { digit ->
                Figure(digit, AiPurifyEdit(row.id, match.range.first, match.value, "", "noise"))
            }
        }.take(25).toList()
        if (figures.size !in 8..24) return emptyList()

        val removed = figures.map { (_, figure) ->
            accepted.any { edit ->
                edit.type == "noise" && edit.new.isEmpty() && edit.start <= figure.start && edit.end >= figure.end
            }
        }.toBooleanArray()
        val anchorCount = removed.count { it }
        val unusualAnchors = figures.indices.count { index ->
            removed[index] && figures[index].edit.old.any { it.code > 127 && it !in ordinaryNumerals }
        }
        val markedNumber = anchorCount >= 6 && unusualAnchors >= 4
        val plainNumber = anchorCount >= 5 && figures.indices.all { index ->
            !removed[index] || figures[index].edit.old.singleOrNull()?.let { it in "零〇" || it in ordinaryNumerals } == true
        }
        if (!markedNumber && !plainNumber) return emptyList()

        val usable = figures.mapIndexed { index, (_, edit) ->
            removed[index] || accepted.none { it.start < edit.end && edit.start < it.end } &&
                !resemblesQuantity(row.input, edit) && canRemove(edit)
        }.toBooleanArray()
        var solution: List<Int>? = null
        for (number in numbers + repeatedSuffixNumbers) {
            val counts = countAlignments(figures, number, removed, usable)
            if (counts[0][0][0] == 0) continue
            if (counts[0][0][0] > 1 || solution != null) return emptyList()
            // Unmarked figures need stronger corroboration from the full nine-digit number.
            if (!markedNumber && (number.length < 9 || anchorCount * 2 <= number.length)) continue
            var digit = 0
            solution = buildList {
                for (index in figures.indices) {
                    if (digit == number.length) break
                    if (usable[index] && figures[index].digit == number[digit] && counts[index + 1][digit + 1][0] > 0) {
                        add(index)
                        digit++
                    }
                }
            }
        }
        val aligned = solution ?: return recoverScatteredLeadingDigit(row.input, figures, removed, usable)
        val missing = aligned.filterNot { removed[it] }.map { figures[it].edit }
        if (!markedNumber) return missing
        val tailMarks = scatteredTailSeparators(row, aligned.map { figures[it].edit }, accepted)
        return missing + tailMarks.filter(canRemove)
    }

    private fun recoverScatteredLeadingDigit(
        text: String,
        figures: List<Figure>,
        removed: BooleanArray,
        usable: BooleanArray,
    ): List<AiPurifyEdit> {
        val anchors = figures.indices.filter { removed[it] }
        if (anchors.size < 7) return emptyList()
        val middle = anchors.joinToString("") { figures[it].digit.toString() }
        val number = plainScatteredNumbers.singleOrNull { it.length == middle.length + 2 && it.drop(1).dropLast(1) == middle }
            ?: return emptyList()
        // A matching story quantity cannot be removed to complete the fingerprint.
        val tail = figures.indices.singleOrNull { index ->
            index > anchors.last() && !usable[index] && figures[index].digit == number.last() &&
                resemblesQuantity(text, figures[index].edit) &&
                figures[index].edit.start - figures[anchors.last()].edit.end in 1..18
        } ?: return emptyList()
        if (figures[tail].edit.old.singleOrNull() !in ordinaryNumerals.toList()) return emptyList()
        val head = (0 until anchors.first()).singleOrNull { index ->
            usable[index] && figures[index].digit == number.first() &&
                figures[anchors.first()].edit.start - figures[index].edit.end in 1..12
        } ?: return emptyList()
        return listOf(figures[head].edit)
    }

    private fun scatteredTailSeparators(
        row: AiPurifyInput,
        figures: List<AiPurifyEdit>,
        accepted: List<AiPurifyEdit>,
    ): List<AiPurifyEdit> {
        val text = row.input
        val end = text.trimEnd().length
        val tail = text.substring(figures.last().end, end)
        if (tail.length > 6 || tail.any { it !in scatteredTailMarks }) return emptyList()
        var first = figures.lastIndex
        while (first > 0) {
            val between = text.substring(figures[first - 1].end, figures[first].start)
            if (between.length > 5 || between.any { it !in scatteredTailMarks && it !in scatteredInternalStops }) break
            first--
        }
        val start = figures[first].start
        if (figures.size - first < 3 || end - start > 36 ||
            text.getOrNull(start - 1) !in "，,。！？!?…”」』".toList()
        ) return emptyList()
        val gaps = (first until figures.lastIndex).map { figures[it].end until figures[it + 1].start } +
            listOf(figures.last().end until end)
        if (gaps.sumOf { gap -> gap.count { !text[it].isWhitespace() } } < 3) return emptyList()
        val prefix = text.substring(0, start)
        if (gaps.any { gap -> gap.any { text[it] == '“' } } && prefix.count { it == '“' } != prefix.count { it == '”' } ||
            gaps.any { gap -> gap.any { text[it] == '"' } } && prefix.count { it == '"' } % 2 != 0
        ) return emptyList()
        return gaps.flatMap { gap ->
            gap.filter { at -> accepted.none { at >= it.start && at < it.end } }.map { at ->
                AiPurifyEdit(row.id, at, text[at].toString(), "", "noise")
            }
        }
    }

    fun confirmScatteredNumber(
        row: AiPurifyInput,
        canRemoveQuantity: (AiPurifyEdit) -> Boolean = { false },
        canRemove: (AiPurifyEdit) -> Boolean,
    ): List<AiPurifyEdit> {
        if (!row.wholeParagraph) return emptyList()
        val figures = labeledDigit.findAll(row.input).mapNotNull { match ->
            decode(match.value.lowercase(), headerAlias = true)?.let { digit ->
                Figure(digit, AiPurifyEdit(row.id, match.range.first, match.value, "", "noise"))
            }
        }.take(maximumInlineFigures + 1).toList()
        if (figures.size !in 8..maximumInlineFigures) return emptyList()
        val proseEnd = row.input.lastIndexOf('。') + 1
        val tail = row.input.substring(proseEnd).trimEnd()
        val decoratedTail = proseEnd > 0 && decoratedFigureTail.matches(tail) &&
            tail.count { it in "∨∧ˇ＊☆★№〻⌒" } >= 2 &&
            ('」' !in tail || '「' !in row.input) && ('』' !in tail || '『' !in row.input)
        val marked = BooleanArray(figures.size) { index ->
            val token = figures[index].edit.old
            visibleMark(token) || decoratedTail && token.singleOrNull() in "壹贰貳叁參肆伍陆陸柒捌玖〇".toList()
        }
        if (marked.count { it } < minimumInlineMarks) return emptyList()
        val usable = BooleanArray(figures.size) { index ->
            val edit = figures[index].edit
            !resemblesQuantity(row.input, edit) && canRemove(edit)
        }
        if (marked.indices.count { marked[it] && usable[it] } < minimumInlineMarks) return emptyList()

        val resolved = uniqueScatteredAlignment(figures, numbers + repeatedSuffixNumbers, usable, marked, minimumInlineMarks)
        if (resolved.isEmpty()) return confirmScatteredDialogueNumber(row, figures, usable, canRemoveQuantity, canRemove)
        if (decoratedTail) {
            val tailFigures = figures.filter { it.edit.start >= proseEnd }
            if (tailFigures.size >= 3 && tailFigures.all { it.edit in resolved }) {
                val ornaments = (proseEnd until proseEnd + tail.length).filter { index ->
                    tailFigures.none { index in it.edit.start until it.edit.end }
                }.map { index -> AiPurifyEdit(row.id, index, row.input[index].toString(), "", "noise") }
                return resolved + ornaments.filter(canRemove)
            }
        }
        return resolved + trailingScatteredMarks(row, resolved).filter(canRemove)
    }

    private fun confirmScatteredDialogueNumber(
        row: AiPurifyInput,
        figures: List<Figure>,
        usable: BooleanArray,
        canRemoveQuantity: (AiPurifyEdit) -> Boolean,
        canRemove: (AiPurifyEdit) -> Boolean,
    ): List<AiPurifyEdit> {
        if (row.after.orEmpty().trimStart().firstOrNull() !in listOf('“', '「', '『')) return emptyList()
        val suffix = dialogueCodeSuffix.find(row.input) ?: return emptyList()
        val terminal = figures.indexOfLast { it.edit.start == suffix.groups[1]!!.range.first }
        if (terminal < 0 || !usable[terminal]) return emptyList()
        val mark = suffix.groups[2]!!
        val trailingMark = AiPurifyEdit(row.id, mark.range.first, mark.value, "", "noise")
        if (!canRemove(trailingMark)) return emptyList()
        val encoded = BooleanArray(figures.size) { index ->
            val token = figures[index].edit.old
            token.any { it !in '0'..'9' && it !in plainDigits }
        }
        if (encoded.count { it } < 7) return emptyList()
        val singleSeat = seatCount.findAll(row.input).map { it.groups[1]!!.range.first }.take(2).toList().singleOrNull()
        val allow = BooleanArray(figures.size) { index ->
            val edit = figures[index].edit
            encoded[index] && usable[index] || edit.start == singleSeat && canRemoveQuantity(edit)
        }
        val required = BooleanArray(figures.size) { it == terminal }
        val resolved = uniqueScatteredAlignment(figures, numbers, allow, encoded, requiredMarks = 7, required = required)
        return if (resolved.isEmpty()) emptyList() else resolved + trailingMark
    }

    fun confirmPlainScatteredNumber(row: AiPurifyInput, canRemove: (AiPurifyEdit) -> Boolean): List<AiPurifyEdit> {
        if (!row.wholeParagraph || plainScatteredNumbers.isEmpty()) return emptyList()
        val text = row.input
        val figures = plainFigure.findAll(text).filter { plainInsertionAt(text, it.range.first) }.map { match ->
            val digit = plainDigits.indexOf(match.value.single().let { if (it == '〇') '零' else it })
            Figure('0' + digit, AiPurifyEdit(row.id, match.range.first, match.value, "", "noise"))
        }.take(maximumPlainFigures + 1).toList()
        if (figures.size !in 9..maximumPlainFigures) return emptyList()
        val usable = BooleanArray(figures.size) { index -> canRemove(figures[index].edit) }
        // A complete, unique fingerprint is required when none of the characters is visibly encoded.
        val alignment = uniqueScatteredAlignment(figures, plainScatteredNumbers, usable, separated = true)
        return alignment.takeIf { it.isNotEmpty() && it.last().end - it.first().start >= 28 }.orEmpty()
    }

    private fun plainInsertionAt(text: String, at: Int): Boolean {
        val digit = text[at]
        val left = text.getOrNull(at - 1)
        val right = text.getOrNull(at + 1)
        if (left == '第' || left?.isDigit() == true || right?.isDigit() == true) return false
        val beforeUnit = right != null && right in quantityUnits
        if (left == '两' && digit !in "一三" && beforeUnit) return true
        if (left == '一' && digit in "五六七八九" && beforeUnit) return true
        if (at >= 2 && left == '了' && text[at - 2] in "点摇" && right == text[at - 2] &&
            text.getOrNull(at + 2) == '头'
        ) return true
        if (at >= 2 && text[at - 2] == '更' && left == '时' && right == '分') return true
        val afterRight = text.getOrNull(at + 2)
        if (right == '一' && afterRight != null && afterRight in "副个只件位套") {
            return digit != '一' && (left == null || left !in plainDigits)
        }
        if (right == '一' && afterRight == '声' && left in listOf('叫', '喊', '呼', '唤', '答')) return digit != '一'
        return !beforeUnit && (right == null || right !in plainDigits && right != '〇') &&
            (left == null || left !in "十百千万亿")
    }

    private fun uniqueScatteredAlignment(
        figures: List<Figure>,
        knownNumbers: Iterable<String>,
        usable: BooleanArray,
        marked: BooleanArray? = null,
        requiredMarks: Int = 0,
        separated: Boolean = false,
        required: BooleanArray = BooleanArray(figures.size),
    ): List<AiPurifyEdit> {
        var solution: List<AiPurifyEdit>? = null
        for (number in knownNumbers) {
            if (number.length > figures.size) continue
            val counts = countAlignments(figures, number, required, usable, marked, requiredMarks, separated)
            when (counts[0][0][requiredMarks]) {
                0 -> continue
                2 -> return emptyList()
            }
            if (solution != null) return emptyList()
            solution = buildList {
                var digit = 0
                var needed = requiredMarks
                var index = 0
                while (index < figures.size && digit < number.length) {
                    val nextNeed = if (marked?.get(index) == true) (needed - 1).coerceAtLeast(0) else needed
                    val next = nextScatteredFigure(figures, index, separated)
                    if (usable[index] && figures[index].digit == number[digit] &&
                        counts[next][digit + 1][nextNeed] != 0
                    ) {
                        add(figures[index].edit)
                        digit++
                        needed = nextNeed
                        index = next
                    } else {
                        index++
                    }
                }
            }
        }
        return solution.orEmpty()
    }

    private fun trailingScatteredMarks(row: AiPurifyInput, figures: List<AiPurifyEdit>): List<AiPurifyEdit> {
        val last = figures.last()
        val nearTail = figures[figures.lastIndex - 1]
        val text = row.input
        if (text.getOrNull(nearTail.start - 1)?.let { it in "。！？”」』" } != true) return emptyList()
        val inside = text.substring(nearTail.end, last.start)
        val tail = text.substring(last.end).trimEnd()
        if (inside.length > 3 || tail.length !in 2..5 || tail.count { it in codeOrnaments } < 2 ||
            inside.any { it.isWhitespace() || it !in numberSeparators && it != '—' } ||
            tail.any { it.isWhitespace() || it !in numberSeparators }
        ) return emptyList()
        return listOf(nearTail.end to inside, last.end to tail).mapNotNull { (start, marks) ->
            marks.takeIf(String::isNotBlank)?.let { AiPurifyEdit(row.id, start, it, "", "noise") }
        }
    }

    fun confirmParagraphSuffixes(
        rows: List<AiPurifyInput>,
        canRemove: (AiPurifyInput, AiPurifyEdit) -> Boolean,
    ): List<AiPurifyEdit> {
        val figures = rows.map { row ->
            if (!row.wholeParagraph) return@map null
            val text = row.input.trimEnd()
            val (token, digit) = suffixFigure(text) ?: return@map null
            Figure(digit, AiPurifyEdit(row.id, token.range.first, token.value, "", "noise"))
        }
        return buildList {
            if (rows.firstOrNull()?.id in listOf(1, 2)) addAll(confirmOpeningGroupLabel(rows, canRemove))
            for (row in rows) {
                if (row.id > 2 || !row.wholeParagraph) continue
                val text = row.input.trimEnd()
                val after = row.after.orEmpty().trimStart()
                val marker = openingSuffixes[text.trimStart()].orEmpty()
                    .filter { after.startsWith(it.following) }.map { it.marker }.distinct().singleOrNull() ?: continue
                val edit = AiPurifyEdit(row.id, text.length - marker.length, marker, "", "noise")
                if (canRemove(row, edit)) add(edit)
            }
            for (number in numbers + repeatedSuffixNumbers) {
                for (start in 0..figures.size - number.length) {
                    val window = figures.subList(start, start + number.length)
                    if (window.indices.any { index ->
                            window[index]?.digit != number[index] || rows[start + index].id != rows[start].id + index
                        }
                    ) continue
                    val edits = window.filterNotNull().map { it.edit }
                    if (edits.indices.any { !canRemove(rows[start + it], edits[it]) }) continue
                    addAll(edits)
                    addAll(confirmDistributedGroupLabel(rows, start, canRemove))
                    addAll(confirmDistributedGroupLabel(rows, start + number.length, canRemove, afterNumber = true))
                }
            }
            for (start in 4..figures.size - suffixFingerprintLength) {
                if (figures[start] == null || figures.getOrNull(start + suffixFingerprintLength) != null) continue
                val label = confirmDistributedGroupLabel(rows, start, canRemove)
                if (label.isEmpty()) continue
                val window = figures.subList(start, start + suffixFingerprintLength)
                if (window.indices.any { window[it] == null || rows[start + it].id != rows[start].id + it }) continue
                val digits = window.filterNotNull()
                if (digits.map { it.digit }.distinct().size < 5 || digits.count { visibleMark(it.edit.old) } < 3) continue
                if (digits.indices.any { !canRemove(rows[start + it], digits[it].edit) }) continue
                addAll(label)
                addAll(digits.map { it.edit })
            }
        }.distinct()
    }

    private fun confirmOpeningGroupLabel(
        rows: List<AiPurifyInput>,
        canRemove: (AiPurifyInput, AiPurifyEdit) -> Boolean,
    ): List<AiPurifyEdit> {
        if (rows.size < 5) return emptyList()
        val window = rows.subList(0, 5)
        val label = window.mapIndexed { index, row ->
            if (!row.wholeParagraph || row.id != window.first().id + index) return emptyList()
            val match = distributedGroupLabelSuffix.find(row.input.trimEnd()) ?: return emptyList()
            AiPurifyEdit(row.id, match.range.first, match.value, "", "noise")
        }
        return label.takeIf {
            openingGroupLabel.matches(it.joinToString("") { edit -> edit.old }) &&
                it.indices.all { index -> canRemove(window[index], it[index]) }
        }.orEmpty()
    }

    private fun confirmDistributedGroupLabel(
        rows: List<AiPurifyInput>,
        start: Int,
        canRemove: (AiPurifyInput, AiPurifyEdit) -> Boolean,
        afterNumber: Boolean = false,
    ): List<AiPurifyEdit> {
        val pattern = if (afterNumber) distributedSuffixLabel else distributedGroupLabel
        for (length in if (afterNumber) 6..6 else 4..5) {
            val first = if (afterNumber) start else start - length
            val last = first + length
            if (first < 0 || last > rows.size) continue
            val labelRows = rows.subList(first, last)
            val firstId = if (afterNumber) rows[start - 1].id + 1 else rows[start].id - length
            if (labelRows.indices.any { labelRows[it].id != firstId + it }) continue
            val label = labelRows.mapNotNull { row ->
                if (!row.wholeParagraph) return@mapNotNull null
                val match = distributedGroupLabelSuffix.find(row.input.trimEnd()) ?: return@mapNotNull null
                AiPurifyEdit(row.id, match.range.first, match.value, "", "noise")
            }
            if (label.size == length && pattern.matches(label.joinToString("") { it.old }) &&
                label.indices.all { canRemove(labelRows[it], label[it]) }
            ) return label
        }
        return emptyList()
    }

    /** Counts complete paths up to two. An already removed figure must belong to the path. */
    private fun countAlignments(
        figures: List<Figure>,
        number: String,
        removed: BooleanArray,
        usable: BooleanArray,
        marked: BooleanArray? = null,
        requiredMarks: Int = 0,
        separated: Boolean = false,
    ): Array<Array<IntArray>> {
        val paths = Array(figures.size + 1) { Array(number.length + 1) { IntArray(requiredMarks + 1) } }
        paths[figures.size][number.length][0] = 1
        for (index in figures.indices.reversed()) {
            val next = nextScatteredFigure(figures, index, separated)
            for (digit in 0..number.length) {
                val matches = digit < number.length && usable[index] && figures[index].digit == number[digit]
                for (needed in 0..requiredMarks) {
                    val without = if (removed[index]) 0 else paths[index + 1][digit][needed]
                    val nextNeed = if (marked?.get(index) == true) (needed - 1).coerceAtLeast(0) else needed
                    val with = if (matches) paths[next][digit + 1][nextNeed] else 0
                    paths[index][digit][needed] = minOf(without + with, 2)
                }
            }
        }
        return paths
    }

    private fun nextScatteredFigure(figures: List<Figure>, index: Int, separated: Boolean): Int =
        if (separated && figures.getOrNull(index + 1)?.edit?.start == figures[index].edit.end) index + 2 else index + 1

    private fun resemblesQuantity(text: String, edit: AiPurifyEdit): Boolean {
        val before = text.getOrNull(edit.start - 1)
        val after = text.getOrNull(edit.end)
        if (before?.isDigit() == true || after?.isDigit() == true) return true
        val digit = edit.old.singleOrNull() ?: return false
        if (digit !in ordinaryNumerals) return false
        if (digit != '一' && facialExpression.matchAt(text, edit.end) != null &&
            text.substring(0, edit.start).endsWith("脑袋")
        ) return false
        if (digit != '一' && after == '一' && before?.let { it == '第' || it in ordinaryNumerals } != true &&
            text.getOrNull(edit.end + 1)?.let { it in shortCountingWords || it == '副' } == true
        ) return false
        if (text.startsWith("时候", edit.end) && edit.start >= 2 &&
            text.substring(edit.start - 2, edit.start) in setOf("这个", "那个")
        ) return false
        if (before == '两' && digit == '二' && after?.let { it in shortCountingWords } == true) return false
        // 一七个 has a damaged 一…个, while 三四个 is an ordinary approximate count.
        if (before == '一' && digit in "五六七八九" && after?.let { it in shortCountingWords } == true) return false
        return before?.let { it == '第' || it in ordinaryNumerals } == true ||
            after?.let { it in ordinaryNumerals || it in quantityUnits } == true
    }

    private data class Figure(val digit: Char, val edit: AiPurifyEdit)

    private data class SearchNumber(val number: String, val from: Int, val to: Int)

    private data class OpeningSuffix(
        val text: String,
        val marker: String,
        val following: String,
        val fingerprints: Set<String>,
    )

    private data class InferredGroupNumbers(
        val suffixes: Set<String>,
        val searches: Set<String>,
        val openingSuffixes: Map<String, List<OpeningSuffix>>,
        val titles: Set<String>,
    )

    private data class SuffixOccurrences(
        val firstSpelling: String,
        var lastLine: Int,
        var count: Int,
        var varied: Boolean,
        var marked: Boolean,
    )

    companion object {
        private const val headerLineLimit = 16
        private const val headerCharLimit = 4096
        private const val suffixScanLimit = 8_000_000
        private const val titleLimit = 4096
        private const val suffixFingerprintLength = 9
        private const val maximumInlineFigures = 40
        private const val maximumPlainFigures = 28
        private const val minimumInlineMarks = 4
        private const val ordinaryNumerals = "一二三四五六七八九"
        private const val plainDigits = "零一二三四五六七八九"
        private val plainFigure = Regex("[${plainDigits}〇]")
        private const val shortCountingWords = "个条只人位朵根把张口"
        private const val quantityUnits = "个条只人位朵根把张口年岁日点斤丈寸尺米万千万百十层回次时分"
        private val distributorNotice = Regex("""每日更新.{0,30}(?:小说群|QQ群)|群内少广告|[发發]文件群|资源来自于?网络|本书由.{0,24}整理|更多全网小说尽在""")
        private val illustrationSource = Regex(
            """^[ \t　]*<img[ \t]+src[ \t]*=[ \t]*(["'])(https?://)([^/"'?#:\s]+)(/[^"'<>\s]+)\1[^<>\r\n]*>[ \t　]*$""",
            RegexOption.IGNORE_CASE,
        )
        private val illustrationGroupLabel = Regex("""^[囷群峮羣裙](?:[聊撩])?""")
        private val asciiHost = Regex("""(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.)+[a-z]{2,24}""", RegexOption.IGNORE_CASE)
        private val groupDeclaration = Regex(
            """(?:小说群|QQ群|外群|群号|中转群)(?:\s*[0-9０-９]{1,2}[号號])?[\s　:：】\]—─-]{0,12}([0-9０-９]{8,12})(?![0-9０-９])""",
            RegexOption.IGNORE_CASE,
        )
        private val remarkedGroupDeclaration = Regex(
            """(?:来自\p{sc=Han}{1,8})?${groupDeclaration.pattern}\s*(?:【群内少广告】|（[发發]文件群）|\([发發]文件群\))""",
            RegexOption.IGNORE_CASE,
        )
        private val hanDigits = listOf("零〇", "一壹伊", "二贰貳弍佴", "三叁參彡弎", "四肆驷", "五伍", "六陆陸", "七柒", "八捌", "九玖")
        private val pinyin = listOf("ling", "yi", "er", "san", "si", "wu", "liu", "qi", "ba", "jiu")
        private val digitToken = Regex(
            "(?<![A-Za-z])(?:" + pinyin.joinToString("|") + "|lin)(?![A-Za-z])" +
                "|[0-9０-９①-⑨⑴-⑼⒈-⒐㈠-㈨㊀-㊈" + hanDigits.joinToString("") + "]",
        )
        private val alternateHeaderDigits = listOf(
            "岭琳玲淋陵令林磷", "洢依易疑诒", "而耳尔洱迩佴", "散山仨杉潵", "斯死丝私寺柶",
            "武舞芜呜悟吴乌午物务勿巫", "流瘤琉漉辘榴璐溜留", "起倛妻启奇乞祁企", "吧巴芭扒哵", "久韭揂舅就纠揪钩",
        )
        private val paragraphDigitAliases = mapOf(
            '邻' to '0', '鄰' to '0', '浏' to '6', '瀏' to '6', '熝' to '6', '咎' to '9',
            '跉' to '0', '咝' to '4', '柳' to '6',
            '伞' to '3', '鸠' to '9', '跁' to '8', '樲' to '2', '澌' to '4', '魃' to '8', '期' to '7', '艾' to '2',
            '粶' to '6', '娰' to '4',
        )
        private val suffixDigitAliases = mapOf(
            '珥' to '2', '参' to '3', '缌' to '4', '緦' to '4', '旿' to '5', '污' to '5', '柳' to '6', '岓' to '7', '倃' to '9',
        )
        private val paragraphSuffixAlias = Regex("(?<=[。！？…!?“”」』—─])[${suffixDigitAliases.keys.joinToString("")}]$")
        private val distributedGroupLabelSuffix = Regex("(?<=[。！？…!?“”」』—─:：])[提搜找书書索裙群羣峮曉晓朔嗖蒐嗦转轉qQｑＱuUｕＵnNｎＮ:：]$")
        private val distributedGroupLabel = Regex("(?:[提搜找][书書]|搜索[qQｑＱ])[裙群羣峮][:：]")
        private val distributedSuffixLabel = Regex("[曉晓搜嗖蒐][朔索嗦][qｑ][uｕ][nｎ][:：]", RegexOption.IGNORE_CASE)
        private val openingGroupLabel = Regex("[转轉][qｑ][uｕ][nｎ][:：]", RegexOption.IGNORE_CASE)
        private val distributedGroupLabelPrefix = Regex("""^[昭招找提搜樹树書书裙群羣峮:：](?=[\p{sc=Han}“「『])""")
        private val distributedPrefixLabel = Regex("[昭招找提搜][樹树書书][裙群羣峮][:：]")
        private val paragraphPrefix = Regex(
            "^(?:" + pinyin.joinToString("|") + "|lin|[0-9０-９①-⑨⑴-⑼⒈-⒐㈠-㈨㊀-㊈" +
                hanDigits.joinToString("") + alternateHeaderDigits.joinToString("") + paragraphDigitAliases.keys.joinToString("") +
                "])(?=[\\p{sc=Han}“「『〖—…])",
        )
        private const val groupNumberOrnaments = "々ˇˉˊˋ"
        private const val labelSeparators = """(?:[$groupNumberOrnaments]|[^\p{L}\p{N}\r\n，,。！？；“”「」])"""
        private val freeGroupLabel = Regex("""[月玥越免]$labelSeparators{0,4}[費费]$labelSeparators{0,4}[群羣峮]$labelSeparators{0,4}[:：]""")
        private val dialogueAfterGroupPrefix = Regex("""[ \t　]+[“「『]""")
        private val quotedGroupPrefix = Regex("""^[“「『]([^“”「」『』，,。！？；\r\n]{9,24}?)[帬裠](?=\p{sc=Han})""")
        private const val pinyinGroupMarks = "+☆★【】≈↓↑\u0060№∈±×‖⊙＊_％%≡≠※◆·｜"
        private val exchangeGroupLabel = Regex("""[交焦][流榴][’'｀]{0,2}[「『]?[qｑ][uｕ][nｎ][:：]""", RegexOption.IGNORE_CASE)
        private val searchGroupLabel = Regex("""[sｓ][oｏ][uｕ][sｓ][uｕ][oｏ][:：]""", RegexOption.IGNORE_CASE)
        private val titleGroupLabel = Regex("""[群羣峮裙][_.·-]{0,2}[聊撩][:：]?""")
        private val delimitedTitle = Regex("""《([^《》\r\n]{4,112})》""")
        private val plainTitle = Regex("""《(\p{sc=Han}{4,48})》""")
        private val decoratedGroupLabel = Regex(
            """(?:[找搜蒐]$labelSeparators{0,5}[书書]$labelSeparators{0,5}[群羣峮]$labelSeparators{0,5}[:：]|""" +
                """${titleGroupLabel.pattern}|[羣峮](?=[ 　\t]{1,3}[\p{L}\p{N}])|""" +
                """[群羣峮宭](?=[①-⑨⑴-⑼⒈-⒐㈠-㈨㊀-㊈]|[IVX]{1,4}(?![A-Za-z]))|""" +
                """(?<=[①-⑨⑴-⑼⒈-⒐㈠-㈨㊀-㊈])(?:[群羣峮宭]|[帬裠](?=的|$))|""" +
                """(?<=[0-9０-９])[帬裠]|[麇裙踆]|[帬裠](?=[（(])|""" +
                """(?<=\p{sc=Han})[羣峮宭]|""" +
                """${exchangeGroupLabel.pattern}|""" +
                """[中仲肿腫]$labelSeparators{0,3}。$labelSeparators{0,2}[zｚ][hｈ][uｕ][aａ][nｎ][qｑ][uｕ][nｎ][:：]|""" +
                """[中仲肿腫]$labelSeparators{0,3}[转轉]$labelSeparators{0,4}[qｑ][uｕ][nｎ][:：]?|""" +
                """(?<![\p{L}\p{N}])箘|(?<![A-Za-zＡ-Ｚａ-ｚ])(?:[中仲肿腫]$labelSeparators{0,4})?[qｑ]\^?[uｕ]\^?[nｎ][:：]?|""" +
                """${searchGroupLabel.pattern})""",
            RegexOption.IGNORE_CASE,
        )
        private val maskedGroupLabel = Regex(
            """(?:[中仲肿腫]$labelSeparators{0,3}[转轉]$labelSeparators{0,4}[群羣峮]|""" +
                """日$labelSeparators{0,2}更$labelSeparators{0,3}[群羣峮]|""" +
                """[嗖搜蒐]$labelSeparators{0,4}[索嗦]|[群羣峮]$labelSeparators{0,3}[聊撩])$labelSeparators{0,4}[:：]""",
        )
        private val labeledDigit = Regex(
            "(?i:(?<![A-Za-z])(?:" + pinyin.joinToString("|") + "|lin)(?![A-Za-z]))" +
                "|[0-9０-９①-⑨⑴-⑼⒈-⒐㈠-㈨㊀-㊈" + hanDigits.joinToString("") +
                alternateHeaderDigits.joinToString("") + "]",
        )
        private val romanDigits = listOf("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX")
        private val stampedAliases = listOf(
            "⊙球笼冷坽棂灵錂龄另冥澪掕鲮鈴铃邻鄰霖", "引医懿印翼亦艺吆怡异尹意", "鸸陾児爾倭栮侕", "衫鏾傘伞掺厁珊氵叄钐陕删",
            "罒牭俬似师咝思逝娰事", "邬逜焐无無鸥鷗屋", "鹨蕗轳翏熘刘劉镏珋锍", "齐崎霓弃泣琦漆气器旗", "跁玐紦罢把拔疤爸岜", "鸠疚汣蹴镹酒",
        )
        private val stampDigitVariants = mapOf(
            '叄' to '3', '污' to '5', '吾' to '5', '捂' to '5', '柳' to '6', '遛' to '6',
            '虾' to '8', '氿' to '9', '咎' to '9',
        )
        private val stampedPinyin = "(?:${pinyin.joinToString("|")}|lin)"
        private val stampedDigit = Regex(
            "(?<![A-Za-z])[IVX]{1,36}(?=$stampedPinyin(?![A-Za-z])|[^A-Za-z]|$)|" +
                "(?<=[IVX])$stampedPinyin(?![A-Za-z])|亻[尔爾]|" +
                "[${stampedAliases.joinToString("")}${stampDigitVariants.keys.joinToString("")}]|${labeledDigit.pattern}",
        )
        private val publisherStampedDigit = Regex(
            "(?i:(?<![A-Za-z])(?:[oｏＯ]|e[〡丨|]r)(?![A-Za-z]))|${stampedDigit.pattern}",
        )
        private val suffixNumberToken = Regex("(?<=[。！？…!?“”」』—─])(?:" + labeledDigit.pattern + ")$")
        private val paragraphSpeechSuffix = Regex("(?<=[:：~～])(?:" + labeledDigit.pattern + ")$")
        private val exactSuffixToken = Regex(
            "(?<=[。！？…!?“”」』—─》】）)])(?:[${stampedAliases.joinToString("")}]|${labeledDigit.pattern})$",
        )
        private val chapterHeading = Regex("""^第[一二三四五六七八九十百千零〇0-9０-９]{1,10}[章节卷回](?:[ 　：:]|$)""")
        private val dialogueCodeSuffix = Regex("""[:：]([０-９])([＿_])[“「『][ 　]*$""")
        private val seatCount = Regex("""(?:找|寻|挑)了([1-9])(?:块|片)(?:青石|石板|石头|木板)[0-9０-９①-⑨⑴-⑼]{0,2}坐[0-9０-９①-⑨⑴-⑼]{0,2}下""")
        private val facialExpression = Regex("""一脸(?:不解|疑惑|茫然|惊讶|错愕|无辜)""")
        private val decoratedFigureTail = Regex("""^[\p{N}零一二三四五六七八九][\p{N}零一二三四五六七八九—─∨∧！？」』ˇ＊☆★№〻⌒]{5,21}$""")
        private val maskedNumberEnding = Regex("""[麇裙]""")
        private const val codeOrnaments = "⌒◆≡≠◇◎∑※≌"
        private const val numberSeparators = " 　·∨∶∧∪○％%±≈♀♂｀'’〝〞…（()）〔〕【】〈〉《》;=＠@“”□■々℃≯∵" + codeOrnaments
        private val stampSeparators = numberSeparators.filterNot { it in "…〝〞“”" } + "[]<&-〠〱〜"
        private const val internalStampSeparators = "\"〃|〰衤\$＄\\"
        private val scatteredTailMarks = stampSeparators + "∞#~′\$．★"
        private const val scatteredInternalStops = "。\"“"
        private val spaces = Regex("""[\s　]+""")
        private const val definedTermLimit = 96
        private const val minimumPlaceNameLength = 7
        private const val placeNamePrefixLimit = 10
        private const val placeNameCandidateLimit = 4096
        private val placeEndings = listOf("学院", "学园", "大学", "研究院", "公会", "商会")
        private val placeNameEnding = Regex(placeEndings.joinToString("|"))
        private val placeNameTail = Regex("""\p{sc=Han}{0,9}?(?:${placeNameEnding.pattern})""")
        private val inlinePlaceGroupLabel = Regex("""(?<=\p{sc=Han})[qｑ][uｕ][nｎ][:：]?""", RegexOption.IGNORE_CASE)
        private val bracketedPlaceDigit = Regex("""[（(][零一二三四五六七八九0-9０-９][）)]""")
        private const val termOpenQuotes = "“‘「『"
        private val termIntroductionVerbs = listOf("称作", "称为", "叫作", "叫做", "简称", "俗称", "又称", "名为")
        private val termIntroductions = Regex(
            """(?:赛事|比赛|竞技|项目|法术|魔法|术式|咒语|招式|职业|仪式|药剂|武器|道具|称号|头衔)""" +
                """[^。！？；;“”‘’「」『』]{0,16}?(?:${termIntroductionVerbs.joinToString("|")})[ 　]*""" +
                """([“‘「『])([\p{sc=Han}]{2,8})([”’」』])""",
        )
        private val techniqueIntroductionVerbs = listOf("研发", "发明", "创造", "创制")
        private val inventedTechnique = Regex(
            """(?:${techniqueIntroductionVerbs.joinToString("|")})(?:出了|了)([\p{sc=Han}]{2,4})的(?:魔法|法术|术式)[，,。！？；”」]""",
        )
        private val techniqueNouns = listOf("魔法", "法术", "术式")
        private val friendshipCatchphrase = Regex(
            """[“「『]?(?:好朋友|好友|好兄弟|好姐妹)[，,][ \t　]*(\p{sc=Han}{3,8})[。！!?？][”」』]?""",
        )
        private val explainsFriendshipCatchphrase = Regex(
            """(?:朋友|好友|兄弟|姐妹)[^，,。！？]{0,12}[，,][^，,。！？]{0,12}""" +
                """(?:好到|亲密到)(\p{sc=Han}{3,8})的程度""",
        )
        private const val shortIdentifierPattern = """(?<![A-Za-z0-9])[A-Z]{2,6}[0-9]{1,2}(?![A-Za-z0-9])"""
        private val shortIdentifier = Regex(shortIdentifierPattern)
        private val narrativeIdentifier = Regex(
            """($shortIdentifierPattern)([里中内](?=\p{sc=Han})|(?:回来|回去|离开|出现|出发|说完)后|""" +
                """的(?:成员|队员|队长|名字|代号)|(?:唯一|唯独)被)""",
        )

        fun fromLocalText(reader: BufferedReader, checkActive: () -> Unit = {}): AiPurifyBookWatermarks? {
            reader.mark(headerCharLimit + 1)
            val buffer = CharArray(headerCharLimit)
            var size = 0
            while (size < buffer.size) {
                val read = reader.read(buffer, size, buffer.size - size)
                if (read <= 0) break
                size += read
            }
            val header = fromBookStart(String(buffer, 0, size))
            reader.reset()
            val terms = DefinedTerms()
            val identifiers = NarrativeIdentifiers()
            val lines = boundedLocalText(reader, checkActive).onEach(terms::observe).onEach(identifiers::observe)
            if (header == null) {
                lines.forEach { }
                val attested = terms.confirmed()
                return if (attested.isEmpty() && identifiers.confirmed.isEmpty()) null else AiPurifyBookWatermarks(
                    emptySet(), emptySet(), attestedTerms = attested, narrativeIdentifiers = identifiers.confirmed,
                )
            }
            val places = RepeatedPlaceNames()
            val illustrationHosts = IllustrationHosts()
            val inferred = inferGroupNumbers(lines.onEach(places::observe).onEach(illustrationHosts::observe), header.numbers)
            val confirmed = header.numbers + inferred.searches
            val recurrent = inferred.suffixes.filterNot { part ->
                confirmed.any { it.contains(part) }
            }.toSet()
            return AiPurifyBookWatermarks(
                confirmed, header.distributionHeaderLines, recurrent, inferred.openingSuffixes, inferred.titles,
                terms.confirmed(), places.confirmed, illustrationHosts.confirmed, identifiers.confirmed,
            )
        }

        private class NarrativeIdentifiers {
            private val firstUsage = linkedMapOf<String, String>()
            val confirmed = linkedSetOf<String>()

            fun observe(line: String) {
                if (line.length > 4096 || line.none { it in '0'..'9' } || line.none { it in 'A'..'Z' }) return
                for (match in narrativeIdentifier.findAll(line)) {
                    val (_, name, usage) = match.groupValues
                    if (name in confirmed) continue
                    val previousUsage = firstUsage[name]
                    if (previousUsage != null && previousUsage != usage) {
                        confirmed.add(name)
                        firstUsage.remove(name)
                    } else if (firstUsage.size + confirmed.size < 128) {
                        firstUsage.putIfAbsent(name, usage)
                    }
                }
            }
        }

        private class IllustrationHosts {
            private val firstPath = linkedMapOf<String, String>()
            val confirmed = linkedSetOf<String>()

            fun observe(line: String) {
                if ('<' !in line || line.length > 4096) return
                val source = illustrationSource.matchEntire(line) ?: return
                val host = source.groupValues[3]
                if (host in confirmed || host.length > 253 || !asciiHost.matches(host)) return
                val path = source.groupValues[4]
                val example = firstPath[host]
                if (example != null && example != path) confirmed.add(host)
                else if (firstPath.size < 64) firstPath.putIfAbsent(host, path)
            }
        }

        private class RepeatedPlaceNames {
            private val candidates = linkedMapOf<String, MutableSet<String>>()
            val confirmed = mutableSetOf<String>()

            fun observe(text: String) {
                if (placeEndings.none { it in text }) return
                for (suffix in placeNameEnding.findAll(text)) {
                    val end = suffix.range.last + 1
                    val from = (suffix.range.first - placeNamePrefixLimit).coerceAtLeast(0)
                    val left = text.substring(from, suffix.range.first).takeLastWhile(::isHan)
                    for (width in (minimumPlaceNameLength - suffix.value.length)..left.length) {
                        val start = suffix.range.first - width
                        val name = text.substring(start, end)
                        if (name in confirmed) continue
                        if (name !in candidates && candidates.size + confirmed.size >= placeNameCandidateLimit) continue
                        val contexts = candidates.getOrPut(name) { mutableSetOf() }
                        val context = text.substring((start - 10).coerceAtLeast(0), (end + 10).coerceAtMost(text.length))
                        if (contexts.add(context) && contexts.size == 3) {
                            confirmed += name
                            candidates.remove(name)
                        }
                    }
                }
            }
        }

        private fun boundedLocalText(reader: BufferedReader, checkActive: () -> Unit): Sequence<String> = sequence {
            var remaining = suffixScanLimit
            for ((index, raw) in reader.lineSequence().withIndex()) {
                if (index % 256 == 0) checkActive()
                remaining -= raw.length + 1
                if (remaining < 0) break
                yield(raw)
            }
        }

        private class DefinedTerms {
            private class PendingTerm(var requiresTechniqueNoun: Boolean) {
                val examples = linkedSetOf<String>()
            }

            private val pending = linkedMapOf<String, PendingTerm>()
            private val attested = linkedSetOf<String>()
            private val friendshipSayings = linkedSetOf<String>()
            private val explainedFriendshipSayings = linkedSetOf<String>()

            fun observe(text: String) {
                if (text.length <= 256 && ("朋友" in text || "好友" in text || "兄弟" in text || "姐妹" in text)) {
                    if (friendshipSayings.size < definedTermLimit) {
                        friendshipCatchphrase.matchEntire(text.trim())?.groupValues?.get(1)?.let(friendshipSayings::add)
                    }
                    if (explainedFriendshipSayings.size < definedTermLimit && "的程度" in text) {
                        explainsFriendshipCatchphrase.find(text)?.groupValues?.get(1)?.let(explainedFriendshipSayings::add)
                    }
                }
                val mentionsTechnique = techniqueNouns.any { it in text }
                val terms = pending.iterator()
                while (terms.hasNext()) {
                    val (term, evidence) = terms.next()
                    if (evidence.requiresTechniqueNoun && !mentionsTechnique) continue
                    val start = text.indexOf(term)
                    if (start < 0 || text.getOrNull(start - 1)?.let { it in termOpenQuotes } == true) continue
                    val end = start + term.length
                    if (evidence.requiresTechniqueNoun && techniqueNouns.none { text.startsWith(it, end) }) continue
                    evidence.examples += text.substring((start - 12).coerceAtLeast(0), (end + 12).coerceAtMost(text.length))
                    if (evidence.examples.size >= 2) {
                        attested += term
                        terms.remove()
                    }
                }
                val remaining = definedTermLimit - pending.size - attested.size
                if (remaining <= 0) return
                if (termIntroductionVerbs.any { it in text }) {
                    termIntroductions.findAll(text).take(remaining).forEach { introduced ->
                        val opening = termOpenQuotes.indexOf(introduced.groupValues[1].single())
                        val term = introduced.groupValues[2]
                        if (term !in attested && "”’」』"[opening] == introduced.groupValues[3].single()) {
                            pending.getOrPut(term) { PendingTerm(false) }.requiresTechniqueNoun = false
                        }
                    }
                }
                if (mentionsTechnique && techniqueIntroductionVerbs.any { it in text }) {
                    val remainingNames = definedTermLimit - pending.size - attested.size
                    inventedTechnique.findAll(text).take(remainingNames).forEach { introduced ->
                        val term = introduced.groupValues[1]
                        if (term !in attested) pending.getOrPut(term) { PendingTerm(true) }
                    }
                }
            }

            fun confirmed(): Set<String> = attested + friendshipSayings.intersect(explainedFriendshipSayings)
        }

        private fun occurrencesOf(text: String, word: String): Int {
            var count = 0
            var start = text.indexOf(word)
            while (start >= 0) {
                count++
                start = text.indexOf(word, start + 1)
            }
            return count
        }

        private fun inferGroupNumbers(
            lines: Sequence<String>,
            declared: Set<String>,
        ): InferredGroupNumbers {
            val observations = mutableMapOf<String, SuffixOccurrences>()
            val inline = mutableMapOf<String, SuffixOccurrences>()
            val searches = mutableMapOf<String, SuffixOccurrences>()
            val window = ArrayDeque<Pair<Char, String>>(suffixFingerprintLength)
            val exactWindow = ArrayDeque<Pair<Char, String>>(12)
            val openingSuffixes = mutableListOf<OpeningSuffix>()
            val titles = mutableSetOf<String>()
            var followingHeading = false
            var opening: OpeningSuffix? = null
            for ((index, raw) in lines.withIndex()) {
                if (observations.size >= 4096) break
                val text = raw.trimEnd()
                if (text.isEmpty()) continue
                if (titles.size < titleLimit && '《' in text) {
                    plainTitle.findAll(text).take(titleLimit - titles.size).forEach { titles += it.groupValues[1] }
                }
                val plain = text.trimStart()
                val heading = plain.startsWith('第') && chapterHeading.containsMatchIn(plain)
                opening?.let { candidate ->
                    if (!heading && plain.length >= 6) openingSuffixes += candidate.copy(following = plain.take(64))
                }
                opening = null
                val figure = suffixFigure(text)
                if (figure == null) {
                    exactWindow.clear()
                } else {
                    val (token, digit) = figure
                    if (exactWindow.size == 12) exactWindow.removeFirst()
                    exactWindow.addLast(digit to token.value)
                    if (followingHeading && !heading && plain.length >= 16) {
                        val fingerprints = (8..exactWindow.size).mapNotNull { size ->
                            val tail = exactWindow.takeLast(size)
                            if (tail.count { visibleMark(it.second) } < 3) null
                            else tail.joinToString("") { it.first.toString() }
                        }.toSet()
                        if (fingerprints.isNotEmpty()) opening = OpeningSuffix(plain, token.value, "", fingerprints)
                    }
                }
                followingHeading = heading
                if (searches.size < 4096) {
                    for (label in searchGroupLabel.findAll(text)) {
                        val code = searchNumber(text, label).singleOrNull() ?: continue
                        val spelling = if (code.from < label.range.first) text.substring(code.from, label.range.first)
                        else text.substring(label.range.last + 1, code.to)
                        recordNumber(searches, code.number, spelling, index, marked = true)
                    }
                }
                if (inline.size < 4096) {
                    for (ending in maskedNumberEnding.findAll(text)) {
                        val (number, spelling) = inlineNumberBefore(text, ending.range.first) ?: continue
                        recordNumber(inline, number, spelling, index, marked = true)
                    }
                }
                val spelling = findSuffixToken(text)?.value
                val digit = spelling?.let { decode(it.lowercase(), headerAlias = true) }
                if (spelling == null || digit == null) {
                    window.clear()
                    continue
                }
                if (window.size == suffixFingerprintLength) window.removeFirst()
                window.addLast(digit to spelling)
                if (window.size < suffixFingerprintLength) continue
                val number = window.joinToString("") { it.first.toString() }
                if (number.toSet().size < 5) continue
                val form = window.joinToString("/") { it.second }
                val marked = window.count { (_, token) -> visibleMark(token) } >= 2
                recordNumber(observations, number, form, index, marked)
            }
            val suffixes = observations.filterValues { it.count >= 3 && it.varied && it.marked }.keys +
                inline.filterValues { it.count >= 2 && it.varied }.keys
            val labeled = searches.filterValues { it.count >= 2 && it.varied }.keys
            val known = declared + suffixes + labeled
            return InferredGroupNumbers(suffixes, labeled, openingSuffixes.filter { code ->
                code.fingerprints.any(known::contains)
            }.groupBy { it.text }, titles)
        }

        private fun searchNumber(text: String, label: MatchResult): List<SearchNumber> =
            listOfNotNull(readSearchNumber(text, label, backwards = true), readSearchNumber(text, label, backwards = false))

        private fun readSearchNumber(text: String, label: MatchResult, backwards: Boolean): SearchNumber? {
            val labelStart = label.range.first
            val labelEnd = label.range.last + 1
            val from = if (backwards) (labelStart - 64).coerceAtLeast(0) else labelEnd
            val to = if (backwards) labelStart else (labelEnd + 64).coerceAtMost(text.length)
            val matches = stampedDigit.findAll(text.substring(from, to)).toList()
            var edge = if (backwards) labelStart else labelEnd
            val digits = StringBuilder(12)
            var encoded = 0
            var ornaments = 0
            for (token in if (backwards) matches.asReversed() else matches) {
                val start = from + token.range.first
                val end = from + token.range.last + 1
                val gap = if (backwards) text.substring(end, edge) else text.substring(edge, start)
                if (gap.length > 4 || gap.any(::endsGroupNumber)) break
                val digit = decodeStampDigit(token.value) ?: break
                if (digits.isNotEmpty() && gap.any { it in "☆★＊∈｜" ||
                        it in stampSeparators && it !in " 　()（）[]【】·."
                    }) ornaments++
                if (token.value.any { !it.isDigit() && it !in plainDigits }) encoded++
                digits.append(digit)
                if (digits.length > 12) return null
                edge = if (backwards) start else end
            }
            if (digits.length !in 9..12 || digits.toSet().size < 5 || encoded < 2 && ornaments < 3) return null
            return if (backwards) SearchNumber(digits.reverse().toString(), edge, labelEnd)
            else SearchNumber(digits.toString(), labelStart, edge)
        }

        private fun inlineNumberBefore(text: String, end: Int): Pair<String, String>? {
            val candidate = text.substring((end - 60).coerceAtLeast(0), end)
            val tokens = stampedDigit.findAll(candidate).toList().takeLast(suffixFingerprintLength)
            if (tokens.size != suffixFingerprintLength || tokens.count { visibleMark(it.value) || it.value in romanDigits } < 2) {
                return null
            }
            var edge = candidate.length
            val digits = StringBuilder(suffixFingerprintLength)
            for (token in tokens.asReversed()) {
                val gap = candidate.substring(token.range.last + 1, edge)
                if (gap.length > 4 || gap.any(::endsGroupNumber)) return null
                digits.append(decodeStampDigit(token.value) ?: return null)
                edge = token.range.first
            }
            if (digits.toSet().size < 5) return null
            return digits.reverse().toString() to candidate.substring(edge)
        }

        private fun recordNumber(
            observations: MutableMap<String, SuffixOccurrences>,
            number: String,
            form: String,
            line: Int,
            marked: Boolean,
        ) {
            val previous = observations[number]
            if (previous == null) {
                observations[number] = SuffixOccurrences(form, line, 1, false, marked)
            } else if (line - previous.lastLine >= 20) {
                previous.lastLine = line
                previous.count++
                previous.varied = previous.varied || previous.firstSpelling != form
                previous.marked = previous.marked || marked
            }
        }

        private fun endsGroupNumber(char: Char) =
            char !in groupNumberOrnaments && (char.isLetterOrDigit() || char in "，,。！？；…\r\n")

        private fun decodeStampDigit(spelling: String): Char? {
            if (spelling.length == 1 && spelling[0] in "oOｏＯ") return '0'
            if (spelling.length == 3 && spelling[0].lowercaseChar() == 'e' &&
                spelling[1] in "〡丨|" && spelling[2].lowercaseChar() == 'r'
            ) return '2'
            if (spelling == "亻尔" || spelling == "亻爾") return '2'
            val roman = romanDigits.indexOf(spelling)
            if (roman >= 0) return '1' + roman
            spelling.singleOrNull()?.let(stampDigitVariants::get)?.let { return it }
            val alias = spelling.singleOrNull()?.let { char -> stampedAliases.indexOfFirst { char in it } } ?: -1
            return if (alias >= 0) '0' + alias else decode(spelling.lowercase(), headerAlias = true)
        }

        private fun findSuffixToken(text: String): MatchResult? =
            suffixNumberToken.find(text, (text.length - 4).coerceAtLeast(0))

        private fun suffixFigure(text: String): Pair<MatchResult, Char>? {
            val edge = (text.length - 5).coerceAtLeast(0)
            val token = findSuffixToken(text) ?: paragraphSuffixAlias.find(text, edge)
                ?: paragraphSpeechSuffix.find(text, edge) ?: exactSuffixToken.find(text, edge) ?: return null
            val digit = token.value.singleOrNull()?.let(suffixDigitAliases::get) ?: decodeStampDigit(token.value) ?: return null
            return token to digit
        }

        private fun visibleMark(token: String): Boolean =
            token.any(Char::isDigit) || token.lowercase() in pinyin || token.equals("lin", true) ||
                Normalizer.normalize(token, Normalizer.Form.NFKC) != token

        private fun isHan(char: Char): Boolean = Character.UnicodeScript.of(char.code) == Character.UnicodeScript.HAN

        fun isObfuscatedDigit(char: Char): Boolean =
            stampedAliases.any { char in it } || alternateHeaderDigits.any { char in it }

        fun fromBookStart(text: CharSequence): AiPurifyBookWatermarks? {
            val lines = text.lineSequence().map { it.trim().removePrefix("\uFEFF") }.filter { it.isNotEmpty() }
                .take(headerLineLimit).toList()
            if (lines.count { distributorNotice.containsMatchIn(it) } < 2) return null
            val numbers = lines.asSequence().filter { it.length <= 100 }
                .flatMap { groupDeclaration.findAll(it) }
                .map { match -> match.groupValues[1].map { '0' + it.digitToInt() }.joinToString("") }
                .take(12).toSet()
            if (numbers.isEmpty()) return null
            val distribution = lines.filter { line ->
                if (isRemarkedGroupDeclaration(line)) return@filter true
                val labels = line.split(spaces)
                labels.size in 8..12 && labels.mapNotNull { decode(it, headerAlias = true) }.let { digits ->
                    digits.size == labels.size && digits.joinToString("") in numbers
                }
            }.toSet()
            return AiPurifyBookWatermarks(numbers, distribution)
        }

        fun isRemarkedGroupDeclaration(line: String): Boolean = remarkedGroupDeclaration.matches(line.trim())

        private fun decode(token: String, headerAlias: Boolean = false): Char? {
            val normalized = Normalizer.normalize(token, Normalizer.Form.NFKC).trim('(', ')').trimEnd('.')
            val digit = normalized.singleOrNull()?.let { char ->
                char.digitToIntOrNull() ?: hanDigits.indexOfFirst { char in it }.takeIf { it >= 0 }
                ?: if (headerAlias) alternateHeaderDigits.indexOfFirst { char in it }.takeIf { it >= 0 } else null
            } ?: if (normalized == "lin") 0 else pinyin.indexOf(normalized).takeIf { it >= 0 }
            return digit?.let { '0' + it }
        }
    }
}
