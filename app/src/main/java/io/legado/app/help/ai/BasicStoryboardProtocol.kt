package io.legado.app.help.ai

import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import io.legado.app.help.ai.AiTtsStoryboardHelper.CandidateUnit
import io.legado.app.help.ai.AiTtsStoryboardHelper.ContextParagraph
import io.legado.app.help.ai.AiTtsStoryboardHelper.TextRange
import java.io.IOException
import java.io.StringReader

internal object BasicStoryboardProtocol {
    const val NARRATOR = "旁白"
    const val DEFAULT_SPEAKER = "默认对白"
    const val MALE_SPEAKER = "男声"
    const val FEMALE_SPEAKER = "女声"

    private const val FULL_SOURCE_CHARACTERS = 4096
    private const val OMISSION = "〔略〕"
    private const val OUTPUT_INSTRUCTION = "\n\n只输出 {\"t\":[],\"a\":[],\"p\":[]}。"
    private const val PREVIOUS_GUIDANCE =
        "“上章末尾”只用于核对本章开头是否沿着上一章的同一段对话。" +
            "只有地点、动作或谈话对象确实接上时，才用其中写明的说话者。" +
            "正文换场后按当前场景判断。输出仍覆盖本章的全部编号。"
    private const val WINDOW_GUIDANCE =
        "\n\n正文按原段落顺序提供发话前后线索。〔略〕表示部分文字省略，空白表示段落间隔。" +
            "带编号的片段都要写入 a，即使仅给出开头和结尾。依据实际发话动作及前后的正文判断，" +
            "片段里的人名可能是被称呼的人。仅将有原文线索的姓名登记为角色。"
    private const val DASH_DIALOGUE_GUIDANCE =
        "\n\n段首破折号标出这个场景的直接对白。结合紧邻的“他说”“她说”、明确的互相称呼和回应确认身份。" +
            "角色名字可能只出现在对方叫他或她的台词里。确认后在同一场对话里继续用同一个名字，" +
            "认不出具体身份才填默认对白。正换人、有人转述或原文不足以区分时，按对应片段的原文判断。"
    private val thoughtPrefix = Regex("^(?:心[声聲事]|[内內]心)[：:]")
    private val guestPrefix = Regex("^[临臨][时時][：:]")
    private val specialSpeakers = setOf(NARRATOR, DEFAULT_SPEAKER, MALE_SPEAKER, FEMALE_SPEAKER)
    private val codeBlock = Regex("""\A""" + "```" +
        """(?:json)?[ \t]*\r?\n([\s\S]+?)\r?\n""" + "```" + """\z""", RegexOption.IGNORE_CASE)
    private val reservedMarker = Regex("⟦/?[0-9]+N?⟧")
    private val englishReservedMarker = Regex("""\[(?:/?D[0-9]+|Narration|Thought|Spoken aloud|Possible unquoted speech)\]""")
    private val paragraphMarker = Regex("【段[0-9]+】")
    private val englishParagraphMarker = Regex("""\[P[0-9]+\]""")
    private val englishFunctionWords = Regex(
        """\b(?:the|and|of|with|you|they|said|that|this|would|could|which|their|there|were|should)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val boundary = Regex("[。！？；，、：:!?;,]")

    data class Voice(val speaker: String, val thought: Boolean = false, val guest: Boolean = false)

    data class Expression(val style: String, val emotion: String)

    data class ProfileFact(val value: String, val quote: String)

    data class ProfileHint(val gender: ProfileFact?, val ageBand: ProfileFact?)

    data class SceneStart(val paragraphNumber: Int, val background: String)

    data class Reply(
        val voices: List<Voice>,
        val expressions: Map<Int, Expression>,
        val confirmedNamePairs: Set<Int> = emptySet(),
        val profiles: Map<Int, ProfileHint> = emptyMap(),
        val scenes: List<SceneStart> = emptyList(),
        val thoughtUnits: List<CandidateUnit> = emptyList(),
    )

    class ChapterSource(
        val body: String,
        val windowed: Boolean,
        val paragraphs: List<ContextParagraph>,
        val units: List<CandidateUnit>,
        val visible: Map<Int, String>,
    )

    private data class Marker(
        val number: Int,
        val range: TextRange,
        val opens: Boolean,
        val closes: Boolean,
        val unquotedReportClause: Boolean,
    )

    fun isEnglishSource(paragraphs: List<ContextParagraph>): Boolean {
        var letters = 0
        var asciiLetters = 0
        for ((_, text) in paragraphs) {
            for (character in text) {
                when {
                    character in 'a'..'z' || character in 'A'..'Z' -> {
                        asciiLetters++
                        letters++
                    }
                    character.isLetter() -> letters++
                }
            }
        }
        if (asciiLetters < 50 || asciiLetters * 10 < letters * 9) return false
        return paragraphs.asSequence().flatMap { englishFunctionWords.findAll(it.text) }
            .map { it.value.lowercase() }.distinct().take(4).count() == 4
    }

    fun systemPrompt(
        prompt: String,
        hasPrevious: Boolean,
        windowed: Boolean,
        expressionPrompt: String = "",
        dashDialogue: Boolean = false,
        english: Boolean = false,
        checkEnglishNamePairs: Boolean = false,
        scenePrompt: String = "",
    ): String {
        if (english) return buildString {
            append(prompt)
            if (expressionPrompt.isNotEmpty()) append("\n\n").append(expressionPrompt)
            if (scenePrompt.isNotEmpty()) append("\n\n").append(scenePrompt)
            if (checkEnglishNamePairs) append("\n\n").append(ENGLISH_NAME_PAIR_GUIDANCE)
        }
        val guidance = buildString {
            if (hasPrevious) append("\n\n").append(PREVIOUS_GUIDANCE)
            if (dashDialogue) append(DASH_DIALOGUE_GUIDANCE)
        }
        val sourcePrompt = if (windowed) prompt + WINDOW_GUIDANCE else prompt
        val expressions = if (expressionPrompt.isEmpty()) "" else ",\"e\":[]"
        val scenes = if (scenePrompt.isEmpty()) "" else ",\"s\":[]"
        return buildString {
            append(sourcePrompt.replace(OUTPUT_INSTRUCTION, "$guidance\n\n只输出 {\"t\":[],\"a\":[]$expressions,\"p\":[]$scenes}。"))
            if (expressionPrompt.isNotEmpty()) append("\n\n").append(expressionPrompt)
            if (scenePrompt.isNotEmpty()) append("\n\n").append(scenePrompt)
        }
    }

    fun userPrompt(
        book: String,
        chapterTitle: String,
        capabilities: String,
        castJson: String,
        unitCount: Int,
        previous: String,
        chapter: ChapterSource,
        english: Boolean = false,
        englishNamePairsJson: String = "",
    ): String = buildString {
        if (english) {
            appendLine("Book: $book")
            appendLine("Chapter: $chapterTitle")
            appendLine("Expression fields: $capabilities")
            appendLine("Known cast: $castJson")
            appendLine("Marked passages: $unitCount")
            if (previous.isNotEmpty()) {
                appendLine("End of previous chapter")
                appendLine(escapeEnglishMarkers(previous))
            }
            if (englishNamePairsJson.isNotEmpty()) appendLine("Name forms to check: $englishNamePairsJson")
            appendLine("Chapter text")
        } else {
            appendLine("作品 $book")
            appendLine("章节 $chapterTitle")
            appendLine("演绎能力 $capabilities")
            appendLine("已知角色 $castJson")
            appendLine("片段数 $unitCount")
            if (previous.isNotEmpty()) {
                appendLine("上章末尾")
                appendLine(previous)
            }
            appendLine("正文")
        }
        append(chapter.body)
    }

    fun needsPreviousChapter(paragraphs: List<ContextParagraph>, units: List<CandidateUnit>): Boolean {
        val first = units.firstOrNull()?.ranges?.firstOrNull() ?: return false
        return first.paragraphIndex - paragraphs.first().paragraphIndex <= 3
    }

    /** Encode only source text and offsets. The numbers always refer to all original units. */
    fun chapterSource(
        paragraphs: List<ContextParagraph>,
        units: List<CandidateUnit>,
        english: Boolean = false,
        numberParagraphs: Boolean = false,
        fullSource: Boolean = false,
    ): ChapterSource {
        val windowed = !fullSource && paragraphs.sumOf { it.text.length } > FULL_SOURCE_CHARACTERS
        val omission = if (english) "[…]" else OMISSION
        val openingMarker = if (english) "[D" else "⟦"
        val closingMarker = if (english) "[/D" else "⟦/"
        val markerEnd = if (english) ']' else '⟧'
        val markers = units.flatMapIndexed { index, unit ->
            check(unit.ranges.isNotEmpty()) { "基础分镜片段缺少原文位置" }
            unit.ranges.mapIndexed { piece, range ->
                Marker(index + 1, range, piece == 0, piece == unit.ranges.lastIndex,
                    unit.kind == "unquoted_report_clause")
            }
        }.groupBy { it.range.paragraphIndex }
        check(paragraphs.count { it.paragraphIndex in markers } == markers.size) {
            "基础分镜片段未命中原文段落"
        }
        val neighbors = if (windowed) {
            markers.keys.flatMap { p -> listOf(p - 2, p - 1, p + 1, p + 2) }.toSet()
        } else {
            emptySet()
        }
        val lines = ArrayList<String>(paragraphs.size)
        val visible = mutableMapOf<Int, String>()
        var omitted = false
        for ((p, original) in paragraphs) {
            if (windowed && p !in markers && p !in neighbors && !(numberParagraphs && p == 0)) {
                if (!omitted) lines.add(omission)
                omitted = true
                continue
            }
            omitted = false
            val escaped = if (english) escapeEnglishMarkers(original) else {
                original.replace(reservedMarker) { it.value.replace('⟦', '〔').replace('⟧', '〕') }
            }
            val text = when {
                !numberParagraphs -> escaped
                english -> escaped.replace(englishParagraphMarker) { it.value.replace('[', '(').replace(']', ')') }
                else -> escaped.replace(paragraphMarker) { it.value.replace('【', '〔').replace('】', '〕') }
            }
            val prefix = when {
                !numberParagraphs -> ""
                english -> "[P${p + 1}]"
                else -> "【段${p + 1}】"
            }
            val fragments = markers[p]
            if (fragments == null) {
                val prose = if (windowed) {
                    if (english && p + 1 in markers) clip(text, 54, 200, omission)
                    else clip(text, 42, 56, omission)
                } else text
                visible[p] = prose
                lines.add(prefix + prose)
                continue
            }
            val marked = buildString {
                var cursor = 0
                for (marker in fragments.sortedBy { it.range.start }) {
                    val (_, start, end) = marker.range
                    check(start in cursor until end && end <= text.length) { "基础分镜原文范围无效" }
                    if (windowed) append(clip(text.substring(cursor, start), 44, if (english) 180 else 56, omission))
                    else append(text, cursor, start)
                    if (marker.opens) {
                        append(openingMarker).append(marker.number).append(markerEnd)
                        if (marker.unquotedReportClause) append(if (english) "[Possible unquoted speech]" else "【无引号候选】")
                    }
                    val words = text.substring(start, end)
                    append(if (windowed) clip(words, 24, 14, omission) else words)
                    if (marker.closes) append(closingMarker).append(marker.number).append(markerEnd)
                    cursor = end
                }
                if (windowed) append(clip(text.substring(cursor), 52, 36, omission))
                else append(text, cursor, text.length)
            }
            visible[p] = marked
            lines.add(prefix + marked)
        }
        return ChapterSource(lines.joinToString("\n"), windowed, paragraphs, units, visible)
    }

    private fun escapeEnglishMarkers(text: String): String =
        text.replace(englishReservedMarker) { it.value.replace('[', '(').replace(']', ')') }

    private fun clip(text: String, head: Int, tail: Int, omission: String): String {
        if (text.length <= head + tail) return text
        val first = text.take(head)
        val last = text.takeLast(tail)
        val firstEnd = boundary.findAll(first).lastOrNull()?.range?.last?.plus(1) ?: head
        val lastStart = boundary.find(last)?.range?.last?.plus(1) ?: 0
        return first.take(firstEnd.takeIf { it >= head * 2 / 3 } ?: head) +
            omission + last.drop(lastStart.takeIf { it <= tail / 3 } ?: 0)
    }

    fun previousTail(paragraphs: List<String>): String {
        val tail = ArrayDeque<String>()
        var length = 0
        for (paragraph in paragraphs.asReversed()) {
            val line = paragraph.trim()
            if (line.isEmpty()) continue
            if (tail.size == 7 || length + line.length > 500) break
            tail.addFirst(line)
            length += line.length + 1
        }
        return tail.joinToString("\n")
    }

    /** Every numbered source span needs exactly one assignment from the model. */
    fun parse(
        raw: String,
        unitCount: Int,
        includeExpressions: Boolean = false,
        english: Boolean = false,
        englishNamePairCount: Int = 0,
        sceneParagraphCount: Int = 0,
        source: ChapterSource? = null,
    ): Reply {
        val trimmed = raw.trim()
        val json = codeBlock.matchEntire(trimmed)?.groupValues?.get(1) ?: trimmed
        var voices: List<Voice?>? = null
        var expressions: Map<Int, Expression>? = null
        var namePairs: Set<Int>? = null
        var profiles: JsonElement? = null
        var scenes: List<SceneStart>? = null
        var thoughts: JsonElement? = null
        var lastOptionalField = ""
        fun reply(received: List<Voice?>, invalid: String = ""): Reply {
            val numbered = completeVoices(received)
            val extra = readThoughts(thoughts.takeUnless { invalid == "t" }, source)
            val all = numbered + extra.map { it.first }
            return Reply(
                all,
                expressions.takeUnless { invalid == "e" }.orEmpty(),
                namePairs.takeUnless { invalid == "n" }.orEmpty(),
                readProfiles(profiles.takeUnless { invalid == "p" }, all),
                scenes.takeUnless { invalid == "s" }.orEmpty(),
                extra.map { it.second },
            )
        }
        val normalized = normalizeStructuralPunctuation(json)
        // Some models close the attribution object before writing the optional expression object.
        // The strict reader still validates both fields and rejects conflicting attributions.
        val withExpressions = if (includeExpressions) separateExpressionObject.replaceFirst(normalized, ",\"e\":") else normalized
        val framed = if (english && englishNamePairCount > 0) {
            separateNamePairField.replaceFirst(withExpressions, "],\"n\":")
        } else withExpressions
        fun discardBrokenThoughts(error: Exception): Reply {
            voices?.let { return reply(it, "t") }
            // t 在 a 之前损坏时，仅隔离这个首字段。余下的对白仍须完整通过原协议。
            val prefix = brokenThoughtPrefix.find(framed) ?: throw error
            return parse("{" + framed.substring(prefix.range.last + 1), unitCount, includeExpressions,
                sceneParagraphCount = sceneParagraphCount)
        }
        JsonReader(StringReader(framed)).use { reader ->
            reader.strictness = Strictness.STRICT
            reader.beginObject()
            while (true) {
                val nextField = try {
                    reader.hasNext()
                } catch (error: IOException) {
                    if (lastOptionalField == "t") return discardBrokenThoughts(error)
                    val received = voices
                    if (lastOptionalField.isEmpty() || received == null) throw error
                    // 可选字段的外层括号出错时，保留已独立校验的对白。
                    return reply(received, lastOptionalField)
                }
                if (!nextField) break
                when (reader.nextName()) {
                    "t" -> {
                        check(!english) { "分镜心声补充字段未启用" }
                        val field = try {
                            JsonParser.parseReader(reader)
                        } catch (error: JsonSyntaxException) {
                            return discardBrokenThoughts(error)
                        }
                        thoughts = if (thoughts == null) field else JsonNull.INSTANCE
                        lastOptionalField = "t"
                    }
                    "a" -> {
                        check(voices == null) { "分镜对白归属重复" }
                        voices = reader.readVoices(unitCount, english)
                        lastOptionalField = ""
                    }
                    "e" -> {
                        check(expressions == null) { "分镜演绎字段重复" }
                        expressions = try {
                            val field = JsonParser.parseReader(reader)
                            if (includeExpressions) readExpressions(field, unitCount) else emptyMap()
                        } catch (error: JsonSyntaxException) {
                            // 完整的对白归属已经通过校验，演绎补充异常时仍可播放。
                            return reply(voices ?: throw error, "e")
                        }
                        lastOptionalField = "e"
                    }
                    "n" -> {
                        check(english && namePairs == null) { "分镜称谓字段无效或重复" }
                        // Only pairs submitted with this chapter can affect the cast.
                        namePairs = try {
                            readNamePairs(JsonParser.parseReader(reader), englishNamePairCount)
                        } catch (error: JsonSyntaxException) {
                            return reply(voices ?: throw error, "n")
                        }
                        lastOptionalField = "n"
                    }
                    "p" -> {
                        val parsed = try {
                            JsonParser.parseReader(reader)
                        } catch (error: JsonSyntaxException) {
                            return reply(voices ?: throw error, "p")
                        }
                        profiles = if (profiles == null) parsed else JsonNull.INSTANCE
                        lastOptionalField = "p"
                    }
                    "s" -> {
                        check(sceneParagraphCount > 0) { "分镜场景字段未启用" }
                        val parsed = try {
                            readScenes(JsonParser.parseReader(reader), sceneParagraphCount)
                        } catch (error: JsonSyntaxException) {
                            return reply(voices ?: throw error, "s")
                        }
                        scenes = if (scenes == null) parsed else emptyList()
                        lastOptionalField = "s"
                    }
                    else -> error("分镜返回了协议外字段")
                }
            }
            reader.endObject()
            check(reader.peek() == JsonToken.END_DOCUMENT) { "分镜包含额外内容" }
        }
        return reply(checkNotNull(voices) { "分镜缺少对白归属" })
    }

    private val brokenThoughtPrefix = Regex("""\A\{\s*"t"\s*:[\s\S]*?,\s*(?="a"\s*:\s*\[)""")

    // 只定位模型摘出的连续原文。新增片段追加在原编号之后，正文按原段内位置播放。
    private fun readThoughts(value: JsonElement?, source: ChapterSource?): List<Pair<Voice, CandidateUnit>> {
        if (source == null || value == null || !value.isJsonArray || value.asJsonArray.size() == 0) {
            return emptyList()
        }
        val occupied = source.units.flatMapTo(mutableListOf()) { it.ranges }
        return buildList {
            for (entry in value.asJsonArray) {
                val row = entry.takeIf { it.isJsonArray }?.asJsonArray ?: continue
                if (row.size() != 2) continue
                val speaker = row[0].boundedText(128) ?: continue
                if (speaker == NARRATOR || speaker.any { it in "|：:" }) continue
                val text = row[1].takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString?.takeIf { it.isNotBlank() } ?: continue
                val paragraph = source.paragraphs.singleOrNull { text in it.text } ?: continue
                val p = paragraph.paragraphIndex
                val start = paragraph.text.indexOf(text)
                if (start != paragraph.text.lastIndexOf(text) || text !in source.visible[p].orEmpty()) continue
                val end = start + text.length
                if (occupied.any { it.paragraphIndex == p && it.start < end && it.end > start }) continue
                val range = TextRange(p, start, end)
                occupied.add(range)
                val unit = AiTtsStoryboardHelper.makeUnit("thought", "thought", listOf(range), text, "", "")
                add(Voice(speaker, thought = true) to unit)
            }
        }
    }

    private fun readScenes(value: JsonElement, paragraphCount: Int): List<SceneStart> {
        if (!value.isJsonArray) return emptyList()
        val scenes = mutableListOf<SceneStart>()
        var previous = 0
        for (entry in value.asJsonArray) {
            val row = entry.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
            if (row.size() != 2) return emptyList()
            val start = row[0].takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                ?.asString?.toIntOrNull() ?: return emptyList()
            if (start !in previous + 1..paragraphCount) return emptyList()
            val background = row[1].boundedText(120) ?: return emptyList()
            scenes.add(SceneStart(start, background))
            previous = start
        }
        return scenes
    }

    private fun readProfiles(value: JsonElement?, voices: List<Voice?>): Map<Int, ProfileHint> {
        if (value == null || !value.isJsonArray || value.asJsonArray.size() == 0) return emptyMap()
        // 姓名只关联已返回的具名对白。场景段号、角色表序号和对白编号可能同时从 1 开始。
        val bySpeaker = buildMap {
            voices.forEachIndexed { index, voice ->
                if (voice != null && !voice.guest && voice.speaker !in specialSpeakers) {
                    putIfAbsent(voice.speaker, index + 1)
                }
            }
        }
        val seen = mutableSetOf<Int>()
        return buildMap {
            for (entry in value.asJsonArray) {
                val row = entry.takeIf { it.isJsonArray }?.asJsonArray ?: continue
                if (row.size() !in 4..5) continue
                val number = bySpeaker[row[0].boundedText(128) ?: continue] ?: continue
                if (!seen.add(number)) {
                    remove(number)
                    continue
                }
                val gender = row[1].boundedText(1)?.takeIf { it == "m" || it == "f" }
                val ageBand = when (row[2].boundedText(1)) {
                    "c" -> "child"
                    "t" -> "teen"
                    "y" -> "young_adult"
                    "m" -> "middle_aged"
                    "o" -> "older_adult"
                    else -> null
                }
                val genderQuote = row[3].boundedText(48)
                val ageQuote = row[row.size() - 1].boundedText(48)?.takeUnless { it == "~" }
                val genderFact = if (gender != null && genderQuote != null) ProfileFact(gender, genderQuote) else null
                val ageFact = if (ageBand != null && ageQuote != null) ProfileFact(ageBand, ageQuote) else null
                if (genderFact != null || ageFact != null) put(number, ProfileHint(genderFact, ageFact))
            }
        }
    }

    private fun JsonElement.boundedText(limit: Int): String? =
        takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= limit && it.none(Char::isISOControl) }

    private fun readNamePairs(value: JsonElement, count: Int): Set<Int> {
        if (!value.isJsonArray || value.asJsonArray.size() != count) return emptySet()
        val decisions = mutableMapOf<Int, Int>()
        for (entry in value.asJsonArray) {
            if (!entry.isJsonArray || entry.asJsonArray.size() != 2) return emptySet()
            val row = entry.asJsonArray
            val number = row[0].takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toIntOrNull()
                ?: return emptySet()
            val same = row[1].takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toIntOrNull()
                ?: return emptySet()
            if (number !in 1..count || same !in 0..1 || decisions.put(number, same) != null) return emptySet()
        }
        return decisions.filterValues { it == 1 }.keys
    }

    private const val ENGLISH_NAME_PAIR_GUIDANCE =
        "Add n to that object for the numbered name-form questions. Each entry is [number,1] " +
            "if the chapter uses both forms for one person, or [number,0] for different people " +
            "or if the text leaves their identity uncertain. Include one entry for each question, " +
            "even when the attribution a already uses only one form. " +
            "For example, n:[[1,1],[2,0]] confirms pair 1 and does not confirm pair 2."

    private val separateExpressionObject = Regex("""\}\s*\{\s*"e"\s*:""")
    private val separateNamePairField = Regex("""\]\s*\}\s*,\s*"n"\s*:""")

    private fun normalizeStructuralPunctuation(json: String): String {
        if (json.none { it in "，：［］｛｝" }) return json
        return buildString(json.length) {
            var inString = false
            var escaped = false
            for (character in json) {
                if (inString) {
                    append(character)
                    when {
                        escaped -> escaped = false
                        character == '\\' -> escaped = true
                        character == '"' -> inString = false
                    }
                    continue
                }
                if (character == '"') inString = true
                append(
                    when (character) {
                        '，' -> ','
                        '：' -> ':'
                        '［' -> '['
                        '］' -> ']'
                        '｛' -> '{'
                        '｝' -> '}'
                        else -> character
                    },
                )
            }
        }
    }

    private fun completeVoices(values: List<Voice?>): List<Voice> =
        values.map { checkNotNull(it) { "基础分镜回包缺少片段" } }

    private fun JsonReader.readVoices(unitCount: Int, english: Boolean): List<Voice?> {
        val assignments = arrayOfNulls<Voice>(unitCount)
        beginArray()
        while (hasNext()) {
            beginArray()
            check(peek() == JsonToken.NUMBER) { "基础分镜片段号必须是整数" }
            val number = nextString().toIntOrNull()
            check(peek() == JsonToken.STRING) { "基础分镜声源必须是文字" }
            val speaker = nextString()
            endArray()
            // A model may append a narration line for chapter text without an ID.
            if (number == unitCount + 1 && isNarration(speaker, english) &&
                assignments.all { it != null } && !hasNext()
            ) break
            check(number != null && number in 1..unitCount && assignments[number - 1] == null) {
                "基础分镜片段号无效或重复"
            }
            assignments[number - 1] = parseVoice(speaker, english)
        }
        endArray()
        return assignments.asList()
    }

    private fun readExpressions(json: JsonElement, unitCount: Int): Map<Int, Expression> {
        if (!json.isJsonArray) return emptyMap()
        val seen = mutableSetOf<Int>()
        return buildMap {
            for (row in json.asJsonArray) {
                val fields = row.takeIf { it.isJsonArray }?.asJsonArray ?: continue
                if (fields.size() != 3) continue
                val id = fields[0].takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                    ?.asString?.toIntOrNull() ?: continue
                if (id !in 1..unitCount) continue
                if (!seen.add(id)) {
                    remove(id)
                    continue
                }
                val style = fields[1].expressionText(16)
                val emotion = fields[2].expressionText(24).lowercase()
                if (style.isNotEmpty() || emotion.isNotEmpty()) {
                    put(id, Expression(style, emotion))
                }
            }
        }
    }

    private fun JsonElement.expressionText(limit: Int): String =
        takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()
            .trim().take(limit).takeUnless { it.any(Char::isISOControl) }.orEmpty()

    private fun parseVoice(text: String, english: Boolean): Voice {
        val trimmed = text.trim()
        val value = if (english && trimmed.startsWith("THOUGHT:", ignoreCase = true)) trimmed.substringAfter(':').trimStart()
        else thoughtPrefix.replaceFirst(trimmed, "")
        val thought = value != trimmed
        val label = if (english && value.startsWith("GUEST:", ignoreCase = true)) value.substringAfter(':')
        else guestPrefix.replaceFirst(value, "")
        val guest = label != value
        val speaker = label.trim()
        val name = when {
            isNarration(speaker, english) -> NARRATOR
            english && speaker.equals("UNKNOWN", ignoreCase = true) -> DEFAULT_SPEAKER
            else -> when (speaker) {
                "默認對白", "默認对白", "默认對白" -> DEFAULT_SPEAKER
                "男聲" -> MALE_SPEAKER
                "女聲" -> FEMALE_SPEAKER
                else -> speaker
            }
        }
        // A mislabelled thought supplies no speaker identity. Preserve the other assignments.
        if (thought && !guest && name == NARRATOR) return Voice(DEFAULT_SPEAKER, thought = true)
        check(name.isNotEmpty() && name.none { it in "|：:" || it.isISOControl() } &&
            (!(guest || thought) || name != NARRATOR)
        ) { "基础分镜声源格式无效" }
        // Anonymous voice labels already express the fallback identity.
        return Voice(name, thought, guest && name !in specialSpeakers)
    }

    private fun isNarration(speaker: String, english: Boolean): Boolean =
        speaker == NARRATOR || english && speaker.equals("NARRATION", ignoreCase = true)
}
