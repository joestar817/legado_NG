package io.legado.app.help.ai

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import io.legado.app.help.ai.AiTtsStoryboardHelper.CandidateUnit
import io.legado.app.help.ai.AiTtsStoryboardHelper.ContextParagraph
import io.legado.app.help.ai.AiTtsStoryboardHelper.SceneRange
import io.legado.app.help.ai.AiTtsStoryboardHelper.TextRange
import java.io.StringReader
import io.legado.app.help.tts.TtsEngineCapability

/** Shared structural protocol for all storyboard capabilities; the model decides identity and semantics. */
internal object UnifiedStoryboardProtocol {
    private val header = Regex("""(?m)^[ \t]*([RSPTVELW])(?:[ \t]*(?:\r?\n[ \t]*)?(?=\[)|[ \t]*\r?$|(?<=W)[ \t]+)|^[ \t]*(A)[ \t]*\r?$""")
    private val roleId = Regex("""R[1-9]\d*""")
    private val dialogueId = Regex("""D([1-9]\d*)""")
    private val paragraphId = Regex("""P([1-9]\d*)""")
    private val literals = Regex("""⟦/?D[0-9]+⟧|【P[0-9]+】""")
    private val specialVoices = mapOf(
        "N" to BasicStoryboardProtocol.NARRATOR, "X" to BasicStoryboardProtocol.NARRATOR, "U" to BasicStoryboardProtocol.DEFAULT_SPEAKER,
        "M" to BasicStoryboardProtocol.MALE_SPEAKER, "F" to BasicStoryboardProtocol.FEMALE_SPEAKER
    )
    private val ageBands = mapOf("c" to "child", "t" to "teen", "y" to "young_adult", "m" to "middle_aged", "o" to "older_adult")

    class Invalid(message: String) : IllegalStateException(message)
    data class Decoded(
        val reply: BasicStoryboardProtocol.Reply,
        val instructions: Map<Int, String>,
        val scenes: List<SceneRange>,
        val optionalWarnings: Int,
        val expressions: Map<Int, Expressive> = emptyMap(),
        val aliases: List<AliasHint> = emptyList(),
        val voiceFacts: List<VoiceStageProtocol.Fact>? = null,
        val nonverbalUnits: Set<Int> = emptySet(),
    )

    data class AliasHint(val speaker: String, val alias: String, val evidence: String)

    data class Expressive(val styles: List<String>, val emotion: String?, val intensity: Float?)

    val actorCapabilities = listOf(TtsEngineCapability.SCENE_CONTEXT, TtsEngineCapability.PERFORMANCE_INSTRUCTION)

    data class Requirements(val capabilities: List<String>) {
        val scene = TtsEngineCapability.SCENE_CONTEXT in capabilities
        val actor = TtsEngineCapability.PERFORMANCE_INSTRUCTION in capabilities
        val style = TtsEngineCapability.STYLE_TAGS in capabilities
        val emotion = TtsEngineCapability.EMOTION in capabilities
        val intensity = TtsEngineCapability.EMOTION_INTENSITY in capabilities
        val expressions = style || emotion || intensity
    }

    /** Match directional nesting, including an unambiguous reversed final delimiter. */
    internal fun nestedQuoteEnds(text: String): Map<Int, Int> {
        val openers = mapOf('“' to '”', '‘' to '’', '「' to '」', '『' to '』')
        data class Frame(val start: Int, val close: Char, var nested: Boolean = false)
        val stack = ArrayDeque<Frame>()
        val ends = mutableMapOf<Int, Int>()
        text.forEachIndexed { index, ch ->
            if (ch in "‘’" && StoryboardEnglishQuotes.isApostrophe(text, index)) return@forEachIndexed
            val close = openers[ch]
            if (close != null) {
                stack.addLast(Frame(index, close))
            } else if (ch in openers.values) {
                val frame = stack.lastOrNull()
                if (frame?.close == ch) {
                    stack.removeLast()
                    if (frame.nested) ends[frame.start] = index
                    stack.lastOrNull()?.nested = true
                } else {
                    stack.clear()
                }
            }
        }
        // Some sources type a second opening mark at the end of a spoken sentence.
        // Recover only a single open outer turn containing closed inner quotes. Never alter offsets.
        if (stack.size == 2) {
            val outer = stack.first()
            val last = stack.last().start
            val lead = text.take(outer.start).trimEnd().lastOrNull()
            if (outer.nested && text[outer.start] == text[last] && text[last] in "“「『" &&
                last == text.indexOfLast { !it.isWhitespace() } && text[last - 1] in "。！？!?…" &&
                (lead == null || lead == '：' || lead == ':')
            ) {
                ends[outer.start] = last
            }
        }
        return ends
    }

    internal fun hasCompleteNestedQuote(unit: CandidateUnit): Boolean =
        unit.ranges.size == 1 && nestedQuoteEnds(unit.textPreview)[0] == unit.textPreview.lastIndex

    /** Complete source, only structural delimiters and original UTF-16 offsets. */
    fun chapterSource(paragraphs: List<ContextParagraph>, units: List<CandidateUnit>): String {
        data class Mark(val number: Int, val range: TextRange, val first: Boolean, val last: Boolean)
        val marks = units.flatMapIndexed { i, unit ->
            check(unit.ranges.isNotEmpty()) { "分镜候选缺少位置" }
            unit.ranges.mapIndexed { j, range -> Mark(i + 1, range, j == 0, j == unit.ranges.lastIndex) }
        }.groupBy { it.range.paragraphIndex }
        check(paragraphs.count { it.paragraphIndex in marks } == marks.size) { "分镜候选未命中正文" }
        return paragraphs.joinToString("\n") { p ->
            val text = p.text.replace(literals) { m ->
                m.value.replace('⟦', '〔').replace('⟧', '〕').replace('【', '〔').replace('】', '〕')
            }
            buildString {
                append("【P${p.paragraphIndex + 1}】")
                var cursor = 0
                for (m in marks[p.paragraphIndex].orEmpty().sortedBy { it.range.start }) {
                    val r = m.range
                    check(r.start in cursor until r.end && r.end <= text.length) { "分镜候选范围无效" }
                    append(text, cursor, r.start)
                    if (m.first) append("⟦D${m.number}⟧")
                    append(text, r.start, r.end)
                    if (m.last) append("⟦/D${m.number}⟧")
                    cursor = r.end
                }
                append(text, cursor, text.length)
            }
        }
    }

    fun userPrompt(book: String, title: String, rosterJson: String, paragraphs: List<ContextParagraph>, units: List<CandidateUnit>, previous: String = ""): String =
        buildString {
            appendLine("作品 $book")
            appendLine("章节 $title")
            appendLine("已知角色（正名、别称） $rosterJson")
            if (previous.isNotBlank()) appendLine("前章末尾（仅作上下文，不是本章，不得为其分配编号） $previous")
            appendLine("待归因D共" + units.size + "个，D1..D" + units.size + "，每个必须返回。")
            appendLine("正文")
            append(chapterSource(paragraphs, units))
        }

    fun systemPrompt(base: String, capabilities: List<String>, english: Boolean = false): String = buildString {
        val r = Requirements(capabilities)
        appendLine(base.trim())
        appendLine(if (r.actor) "A的每个实际发声或直接心声行必须为D编号|声源ID|演员指导；指导4–16汉字或4–40字符的简短英文。N、X仅两项；X无需演员指导。T、V每行第三项为相同指导。" else "A每行恰好D编号|声源ID，不生成演员指导。T、V每行仅前两项。")
        appendLine(if (r.scene) "S为必需分场数组，每行[P编号,共享客观场景背景]，首场从P1开始覆盖开头心声和对白，起点递增；只在真实时空或独立事件转场处分场。背景10–30汉字或简短英文。无发声可S []。" else "不需要S场景，不输出S。")
        if (r.expressions) {
            appendLine("E是可选稀疏演绎数组，每行[片段编号,[风格标签],情绪,强度]，片段编号为D编号，或T/V数组中的原始1起始行号如T1。仅明确语气有依据才填写，普通语气省略。不得改变声源。")
            appendLine(if (r.style) "风格为0–4个短标签，每个最多16字符。" else "风格固定[]。")
            appendLine(if (r.emotion) "情绪使用happy、sad、angry、fear、surprise、disgust或空字符串。" else "情绪固定空字符串。")
            appendLine(if (r.intensity) "强度是有情绪且有依据时的0到1数值，否则null。" else "强度固定null。")
        } else appendLine("不需要E演绎标签，不输出E。")
        if (english) appendLine("正文是英语：角色正名、别称和临时称谓保留原文语言，不翻译名字；同一人物的全名、姓氏和称号统一，不重复角色。演员指导/场景若需要使用简短英文。")
        appendLine("严格按下面的分区格式输出；示例的角色与文本不属于本章，不得照抄。R表只收R加数字的编号，N/X/U/M/F只能直接写在A的声源栏，禁止以任何名称登记到R表。")
        appendLine("R [[\"R1\",\"李四\"],[\"R2\",\"临时：店员\"]]")
        appendLine("A")
        appendLine(if (r.actor) "D1|R1|低声催促\nD2|U|急切回答\nD3|N\nD4|H:R2|暗自疑惑\nD5|X" else "D1|R1\nD2|U\nD3|N\nD4|H:R2\nD5|X")
        if (r.scene) appendLine("S [[\"P1\",\"雨夜客栈，两人等候来客。\"]]")
        appendLine("P [[\"R1\",\"m\",\"y\",\"他抬头\",\"~\"]]")
        appendLine(if (r.actor) "T [[\"R2\",\"我该怎么办？\",\"暗自犹豫\"]]" else "T [[\"R2\",\"我该怎么办？\"]]")
        appendLine("V []")
        appendLine("L []")
        if (r.expressions) {
            val style = if (r.style) "[\"认真\"]" else "[]"
            val emotion = if (r.emotion) "\"angry\"" else "\"\""
            val intensity = if (r.intensity) "0.6" else "null"
            appendLine("E [[\"D1\",$style,$emotion,$intensity]]")
            appendLine("E必须是上述JSON数组，禁止使用A的竖线行格式；对有明确信息的质问、愤怒、喜悦、紧张等语气给出所需标签，不要将有明显语气的整章一律置空。")
        }
        appendLine("R和A必须完整；S若要求则必须完整。P/T/V/E/L可选并独立校验。只返回这些分区。")
    }

    fun decode(raw: String, paragraphs: List<ContextParagraph>, units: List<CandidateUnit>, capabilities: List<String> = actorCapabilities): Decoded {
        val req = Requirements(capabilities)
        val fence = 96.toChar().toString().repeat(3)
        val text = raw.trim().let { input ->
            if (input.startsWith(fence) && input.endsWith(fence)) input.lines().drop(1).dropLast(1).joinToString("\n").trim()
            else input
        }
        val headers = header.findAll(text).toList()
        requireValid(headers.isNotEmpty() && text.substring(0, headers.first().range.first).isBlank(), "缺少分镜分区")
        val blocks = headers.mapIndexed { i, m ->
            m.groupValues[1].ifBlank { m.groupValues[2] } to text.substring(
                m.range.last + 1, headers.getOrNull(i + 1)?.range?.first ?: text.length
            ).trim()
        }.groupBy({ it.first }, { it.second })
        fun requiredBlock(key: String): String =
            blocks[key]?.singleOrNull() ?: throw Invalid("缺少或重复分镜分区 $key")
        fun parseArray(value: String): JsonArray? = runCatching {
            JsonReader(StringReader(value)).use { reader ->
                reader.strictness = Strictness.STRICT
                val parsed = JsonParser.parseReader(reader)
                if (!parsed.isJsonArray || reader.peek() != JsonToken.END_DOCUMENT) null else parsed.asJsonArray
            }
        }.getOrNull()
        fun requiredArray(key: String): JsonArray =
            parseArray(requiredBlock(key)) ?: throw Invalid("分镜分区 $key 格式无效")
        var warnings = 0
        fun optionalArray(key: String): JsonArray {
            val values = blocks[key].orEmpty()
            if (values.isEmpty()) return JsonArray()
            val array = values.singleOrNull()?.let(::parseArray)
            if (array == null) warnings++
            return array ?: JsonArray()
        }

        val roles = linkedMapOf<String, BasicStoryboardProtocol.Voice>()
        for (entry in requiredArray("R")) {
            val values = entry.takeIf { it.isJsonArray }?.asJsonArray ?: throw Invalid("无效角色表项")
            requireValid(values.size() >= 2 && values[0].isJsonPrimitive && values[0].asJsonPrimitive.isString &&
                values[1].isJsonPrimitive && values[1].asJsonPrimitive.isString, "无效角色表项")
            // Unrequested extra metadata must not discard valid identity/attribution. Only L can persist aliases.
            if (values.size() > 2) warnings++
            val id = values[0].asString
            val name = values[1].asString.trim()
            val guest = name.startsWith("临时：") || name.startsWith("临时:") || name.startsWith("guest:", ignoreCase = true)
            val display = if (guest) name.drop(if (name.startsWith("guest:", ignoreCase = true)) 6 else 3).trim() else name
            requireValid(roleId.matches(id) && display.isNotBlank() && display.length <= 128 &&
                display !in specialVoices && display !in specialVoices.values, "非法角色编号或名称")
            requireValid(roles.put(id, BasicStoryboardProtocol.Voice(display, guest = guest)) == null, "重复角色编号 $id")
        }
        fun voice(code: String): BasicStoryboardProtocol.Voice? {
            val thought = code.startsWith("H:")
            val id = code.removePrefix("H:")
            val base = roles[id] ?: specialVoices[id]?.let { BasicStoryboardProtocol.Voice(it) } ?: return null
            if (thought && id in setOf("N", "X")) return null
            return base.copy(thought = thought)
        }
        fun sanitized(instruction: String, text: String) =
            AiTtsStoryboardHelper.sanitizePerformanceInstruction(instruction, text, true)

        data class Row(val voice: BasicStoryboardProtocol.Voice, val role: String, val instruction: String)
        val rows = linkedMapOf<Int, Row>()
        for (line in requiredBlock("A").lineSequence().filter { it.isNotBlank() }) {
            val fields = line.trim().split('|')
            requireValid(fields.size in 2..3, "分镜对白行格式无效")
            val number = dialogueId.matchEntire(fields[0])?.groupValues?.get(1)?.toIntOrNull()
                ?: throw Invalid("非法对白编号")
            requireValid(number in 1..units.size, "未知对白 D$number")
            val code = fields[1]
            val speaker = voice(code) ?: throw Invalid("未知声源 $code")
            val instruction = fields.getOrNull(2).orEmpty()
            val actor = if (code in setOf("N", "X") || !req.actor) {
                if (instruction.isNotBlank()) warnings++
                ""
            } else {
                sanitized(instruction, units[number - 1].textPreview).also {
                    requireValid(it.isNotBlank(), "对白 D$number 缺少有效表演指令")
                }
            }
            requireValid(rows.put(number, Row(speaker, code.removePrefix("H:"), actor)) == null, "重复对白 D$number")
        }
        val missing = (1..units.size).filter { it !in rows }
        requireValid(missing.isEmpty(), "缺少对白 " + missing.take(8).joinToString { "D$it" })
        val ordered = (1..units.size).map { rows.getValue(it) }.toMutableList()
        val additional = mutableListOf<CandidateUnit>()
        val occupied = units.flatMap { it.ranges }.toMutableList()
        val expressionIds = (1..units.size).associate { "D$it" to it }.toMutableMap()
        for (section in listOf("T", "V")) {
            val isThought = section == "T"
            for ((index, entry) in optionalArray(section).withIndex()) {
                val row = entry.strings(if (req.actor) 3 else 2)
                if (row == null || row[0] in setOf("N", "X") || row[0].startsWith("H:") || row[1].isBlank()) { warnings++; continue }
                val v = voice(row[0])
                val words = row[1]
                val matching = paragraphs.flatMap { p ->
                    val i = p.text.indexOf(words)
                    when {
                        i < 0 -> emptyList()
                        i != p.text.lastIndexOf(words) -> listOf(null, null)
                        else -> listOf(TextRange(p.paragraphIndex, i, i + words.length))
                    }
                }
                val range = matching.singleOrNull()
                val instruction = if (req.actor) sanitized(row[2], words) else ""
                if (v == null || range == null || req.actor && instruction.isBlank() || occupied.any {
                        it.paragraphIndex == range.paragraphIndex && it.start < range.end && range.start < it.end
                    }) {
                    warnings++
                    continue
                }
                occupied.add(range)
                val role = if (isThought) "thought" else "character"
                additional.add(AiTtsStoryboardHelper.makeUnit(if (isThought) "thought" else "model_unquoted_speech", role, listOf(range), words, "", ""))
                ordered.add(Row(v.copy(thought = isThought), row[0], instruction))
                expressionIds[section + (index + 1)] = ordered.size
            }
        }

        val expressions = mutableMapOf<Int, Expressive>()
        val seenExpressions = mutableSetOf<Int>()
        if (req.expressions) for (entry in optionalArray("E")) {
            val row = entry.takeIf { it.isJsonArray }?.asJsonArray
            if (row == null || row.size() != 4 || !row[0].isJsonPrimitive || !row[0].asJsonPrimitive.isString || !row[1].isJsonArray || !row[2].isJsonPrimitive || !row[2].asJsonPrimitive.isString) { warnings++; continue }
            val number = expressionIds[row[0].asString]
            if (number == null || ordered[number - 1].voice.speaker == BasicStoryboardProtocol.NARRATOR) { warnings++; continue }
            if (!seenExpressions.add(number)) { expressions.remove(number); warnings++; continue }
            val styles = if (req.style) row[1].asJsonArray.mapNotNull { t ->
                t.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.trim()?.takeIf { it.length in 1..16 }
            }.distinct().take(4) else emptyList()
            val emotion = row[2].asString.trim().lowercase().takeIf { req.emotion && it in setOf("happy", "sad", "angry", "fear", "surprise", "disgust") }
            val intensity = row[3].takeIf { req.intensity && emotion != null && it.isJsonPrimitive }?.asString?.toFloatOrNull()?.takeIf { it in 0f..1f }
            if (styles.isNotEmpty() || emotion != null) expressions[number] = Expressive(styles, emotion, intensity)
        }

        val profiles = mutableMapOf<String, BasicStoryboardProtocol.ProfileHint>()
        val profileSeen = mutableSetOf<String>()
        fun fact(value: String?, quote: String, allowHint: Boolean): BasicStoryboardProtocol.ProfileFact? {
            if (value == null || quote.isBlank()) return null
            if (quote == "~") return value.takeIf { allowHint }?.let { BasicStoryboardProtocol.ProfileFact(it, quote) }
            return value.takeIf { quote.length <= 48 && paragraphs.any { p -> quote in p.text } }
                ?.let { BasicStoryboardProtocol.ProfileFact(it, quote) }
        }
        for (entry in optionalArray("P")) {
            val row = entry.strings(5)
            if (row == null || row[0] !in roles) { warnings++; continue }
            if (!profileSeen.add(row[0])) {
                profiles.remove(row[0])
                warnings++
                continue
            }
            val gender = fact(row[1].takeIf { it == "m" || it == "f" }, row[3], true)
            val age = fact(ageBands[row[2]], row[4], false)
            if (gender != null || age != null) profiles[row[0]] = BasicStoryboardProtocol.ProfileHint(gender, age)
        }

        // An alias is durable only when its exact evidence contains both this established name and the alias.
        val aliases = optionalArray("L").mapNotNull { entry ->
            val row = entry.strings(3)
            val speaker = row?.get(0)?.let { roles[it]?.speaker }
            val alias = row?.get(1)?.trim().orEmpty()
            val evidence = row?.get(2).orEmpty()
            if (speaker == null || alias.isBlank() || alias.length > 128 || alias == speaker || evidence.length !in 1..160 ||
                alias !in evidence || speaker !in evidence || paragraphs.none { evidence in it.text }) {
                warnings++
                null
            } else AliasHint(speaker, alias, evidence)
        }.distinct()

        val allUnits = units + additional
        val starts = (if (req.scene) requiredArray("S") else JsonArray()).map { item ->
            val row = item.strings(2) ?: throw Invalid("场景格式无效")
            val n = paragraphId.matchEntire(row[0])?.groupValues?.get(1)?.toIntOrNull() ?: throw Invalid("非法场景段号")
            val title = row[1].trim()
            requireValid(n in 1..paragraphs.size && title.isNotBlank() && title.length <= 80, "无效场景")
            n - 1 to title
        }
        requireValid(starts.zipWithNext().all { (a, b) -> a.first < b.first }, "场景段号未递增")
        val firstSpoken = ordered.indices.filter { ordered[it].voice.speaker != BasicStoryboardProtocol.NARRATOR }
            .flatMap { allUnits[it].ranges }.minOfOrNull { it.paragraphIndex }
        if (req.scene && firstSpoken != null) requireValid(starts.isNotEmpty() && starts.first().first <= firstSpoken, "场景未覆盖首个对白")
        val fullStarts = when {
            paragraphs.isEmpty() -> emptyList()
            starts.isEmpty() -> listOf(0 to "正文")
            starts.first().first > 0 -> listOf(0 to "正文") + starts
            else -> starts
        }
        val scenes = fullStarts.mapIndexed { index, start ->
            SceneRange("actor_scene_" + (index + 1), start.second, start.first,
                fullStarts.getOrNull(index + 1)?.first?.minus(1) ?: paragraphs.last().paragraphIndex)
        }
        val facts = blocks["W"]?.singleOrNull()?.let(::parseArray)?.let { table ->
            val spoken = expressionIds.mapNotNull { (id, number) ->
                val row = ordered[number - 1]
                if (row.role !in roles) null else id to (row.role to allUnits[number - 1].ranges)
            }.toMap()
            VoiceStageProtocol.decode(table, paragraphs, roles.mapValues { it.value.speaker }, spoken)
        }
        return Decoded(
            BasicStoryboardProtocol.Reply(
                voices = ordered.map { it.voice }, expressions = emptyMap(),
                profiles = ordered.mapIndexedNotNull { i, row -> profiles[row.role]?.let { i + 1 to it } }.toMap(),
                thoughtUnits = additional,
            ),
            ordered.mapIndexed { i, row -> i + 1 to row.instruction }.toMap(), scenes, warnings, expressions, aliases, facts,
            nonverbalUnits = ordered.mapIndexedNotNull { i, row -> (i + 1).takeIf { row.role == "X" } }.toSet(),
        )
    }

    private fun JsonElement.strings(size: Int): List<String>? {
        if (!isJsonArray || asJsonArray.size() != size) return null
        val out = mutableListOf<String>()
        for (value in asJsonArray) {
            if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString) return null
            out.add(value.asString)
        }
        return out
    }

    private fun requireValid(value: Boolean, message: String) {
        if (!value) throw Invalid(message)
    }
}
