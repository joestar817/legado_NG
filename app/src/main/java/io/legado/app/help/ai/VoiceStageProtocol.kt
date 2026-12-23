package io.legado.app.help.ai

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName
import io.legado.app.data.entities.BookTtsVoiceEvent
import io.legado.app.ui.book.character.ChapterStoryboard
import io.legado.app.ui.book.character.StoryboardSegmentType

/** 年龄事实与音色绑定分离。模型只报告年龄及真实时间变化，本地决定是否需要新槽。 */
internal object VoiceStageProtocol {
    const val VERSION_PREFIX = "facts2:"
    const val BASE = "base"
    val labels = mapOf("child" to "0-11", "teen" to "12-17", "young_adult" to "18-35", "middle_aged" to "36-59", "older_adult" to "60+")
    private fun band(age: Int) = when (age) {
        in 0..11 -> "child"
        in 12..17 -> "teen"
        in 18..35 -> "young_adult"
        in 36..59 -> "middle_aged"
        else -> "older_adult"
    }
    private fun JsonElement.ageBand(): String? {
        val values = takeIf { it.isJsonArray }?.asJsonArray ?: return null
        if (values.size() != 2) return null
        val lo = values[0].strictInt()?.takeIf { it in 0..1000 } ?: return null
        val hi = values[1].strictInt()?.takeIf { it in lo..1000 } ?: return null
        return band(lo).takeIf { it == band(hi) }
    }
    private fun JsonElement.strictInt() = takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toIntOrNull()
    private fun JsonElement.string() = takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    private fun JsonElement.paragraph() = string()?.removePrefix("P")?.toIntOrNull()?.minus(1)?.takeIf { it >= 0 && string()?.startsWith("P") == true }

    data class Fact(
        @SerializedName("kind") val kind: String,
        @SerializedName("speaker") val speaker: String,
        @SerializedName("band") val band: String?,
        @SerializedName("paragraph") val paragraph: Int,
        @SerializedName("start") val start: Int = 0,
        @SerializedName("end") val end: Int? = null,
    )
    data class State(
        // 空字符串为已登记但未知的原声年龄；后续只可首次确认，不重新选原声。
        @SerializedName("references") val references: Map<Long, String> = emptyMap(),
        @SerializedName("pending") val pending: Set<Long> = emptySet(),
    )
    data class Resolution(val state: State, val events: List<BookTtsVoiceEvent>)

    /** W 可选区段；无效项独立忽略，不重试主分镜。D/T/V 编号只允许命中实际归因到同一 R 的片段。 */
    fun decode(
        array: JsonArray,
        paragraphs: List<AiTtsStoryboardHelper.ContextParagraph>,
        names: Map<String, String>,
        spoken: Map<String, Pair<String, List<AiTtsStoryboardHelper.TextRange>>>,
    ): List<Fact> = buildList {
        fun anchor(p: Int?, quote: String?): Int? {
            if (p == null || quote.isNullOrBlank() || quote.length > 80) return null
            val matches = paragraphs.filter { quote in it.text }
            val exact = matches.singleOrNull()?.takeIf { it.text.indexOf(quote) == it.text.lastIndexOf(quote) }
            return exact?.paragraphIndex // 仅唯一逐字锚点可机械校正段号，不模糊匹配。
        }
        val candidates = mutableListOf<Fact>()
        for (element in array) {
            val row = element.takeIf { it.isJsonArray }?.asJsonArray ?: continue
            if (row.size() < 3) continue
            val kind = row[0].string() ?: continue
            val id = row[1].string() ?: continue
            val name = names[id] ?: continue
            when (kind) {
                "a" -> if (row.size() == 5) {
                    val band = row[2].ageBand() ?: continue
                    val p = anchor(row[3].paragraph(), row[4].string()) ?: continue
                    candidates.add(Fact(kind, name, band, p))
                }
                "g" -> if (row.size() == 6) {
                    val p = row[2].paragraph()?.takeIf { start -> paragraphs.any { it.paragraphIndex == start } } ?: continue
                    anchor(row[3].paragraph(), row[4].string()) ?: continue
                    val band = if (row[5].isJsonNull) null else row[5].ageBand() ?: continue
                    candidates.add(Fact(kind, name, band, p))
                }
                "u" -> if (row.size() == 4 && row[3].isJsonArray) {
                    val band = row[2].ageBand() ?: continue
                    for (unit in row[3].asJsonArray) {
                        val unitId = unit.string() ?: continue
                        val match = spoken[unitId] ?: continue
                        if (match.first != id) continue
                        for (r in match.second) candidates.add(Fact(kind, name, band, r.paragraphIndex, r.start, r.end))
                    }
                }
            }
        }
        // 同一片段存在相互矛盾的事实时不换音；不同估计落同一声档则可合并。
        addAll(candidates.groupBy { listOf(it.kind, it.speaker, it.paragraph, it.start, it.end) }.values.mapNotNull { rows ->
            rows.distinct().singleOrNull()
        })
    }

    /** 纯状态机：先认定基准事实、再认定永久事件，最后逐句应用临时覆盖。 */
    fun resolve(
        bookUrl: String, chapterIndex: Int, facts: List<Fact>, state: State,
        opening: Map<Long, String>, roleId: (String) -> Long?,
        actualSpeaker: (Fact, Long) -> Boolean,
        contiguous: Boolean,
    ): Resolution {
        val refs = state.references.toMutableMap()
        val pending = if (contiguous) state.pending.toMutableSet() else mutableSetOf()
        val events = mutableListOf<BookTtsVoiceEvent>()
        val byRole = facts.mapNotNull { row -> roleId(row.speaker)?.let { it to row } }.groupBy({ it.first }, { it.second })
        for (id in (byRole.keys + pending).distinct()) {
            val rows = byRole[id].orEmpty()
            val observations = rows.filter { it.kind == "a" && it.band in labels }
            val rawChanges = rows.filter { it.kind == "g" && (it.band == null || it.band in labels) }
            // 同一角色、同一个目标档却出现不同起点，拒绝整组。主线与当章过去事实冲突也拒绝。
            val changes = rawChanges.groupBy { it.band }.values.mapNotNull { group ->
                group.distinctBy { it.paragraph }.singleOrNull()
            }.groupBy { it.paragraph }.values.mapNotNull { it.singleOrNull() }.sortedBy { it.paragraph }
            val firstChange = changes.firstOrNull()?.paragraph ?: Int.MAX_VALUE
            if (refs[id].isNullOrBlank()) {
                observations.filter { it.paragraph < firstChange }.mapNotNull { it.band }.distinct().singleOrNull()?.let { refs[id] = it }
            }
            fun currentBand(): String? = (events.lastOrNull { it.roleId == id && it.endParagraph == null }?.band ?: opening[id])
                .takeUnless { it == BASE } ?: refs[id]?.takeIf { it in labels }
            fun accept(start: Int, target: String?) {
                if (target == null) { pending.add(id); return }
                if (target !in labels) return
                // 过去同档发言若与主线变化冲突，宁可保留主线原音。
                if (rows.any { it.kind == "u" && it.band == target && it.paragraph >= start }) return
                pending.remove(id)
                val old = currentBand()
                if (old == null) { refs[id] = target; return } // 首次年龄发现不创建新槽
                if (old == target) return
                val slot = if (target == refs[id]) BASE else target
                events.add(BookTtsVoiceEvent(bookUrl, chapterIndex, id, start, 0, null, null, slot))
            }
            if (id in pending) {
                val target = observations.filter { it.paragraph < firstChange }.mapNotNull { it.band }.distinct().singleOrNull()
                // 未知年龄只等待相邻下一章，不能让旧跳年无限跨章传播。
                pending.remove(id)
                if (target != null) accept(0, target)
            }
            changes.forEachIndexed { i, row ->
                val end = changes.getOrNull(i + 1)?.paragraph ?: Int.MAX_VALUE
                val inferred = observations.filter { it.paragraph in row.paragraph until end }.mapNotNull { it.band }.distinct()
                if (row.band != null && inferred.any { it != row.band }) return@forEachIndexed
                accept(row.paragraph, row.band ?: inferred.singleOrNull())
            }
            if (id !in refs) refs[id] = ""
        }
        val mainEvents = events.toList()
        val main = VoiceStageTimeline(opening, mainEvents)
        for ((id, rows) in byRole) {
            val reference = refs[id]?.takeIf { it in labels } ?: continue
            val local = rows.filter { it.kind == "u" && it.band in labels && it.end != null && it.end > it.start }
                .groupBy { it.paragraph to it.start }.values.mapNotNull { it.distinctBy { row -> row.band to row.end }.singleOrNull() }
            for (row in local) {
                if (!actualSpeaker(row, id)) continue
                val current = main.at(id, row.paragraph, row.start) ?: reference
                if (row.band == current) continue
                // 单句临时覆盖，不进入后章状态；同一坐标永久事件优先。
                if (mainEvents.any { it.roleId == id && it.paragraph == row.paragraph && it.startOffset == row.start }) continue
                events.add(BookTtsVoiceEvent(bookUrl, chapterIndex, id, row.paragraph, row.start, row.paragraph, row.end,
                    if (row.band == reference) BASE else requireNotNull(row.band)))
            }
        }
        return Resolution(State(refs, pending), events.sortedWith(compareBy({ it.paragraph }, { it.startOffset })))
    }

    val prompt = """
W是可选身体年龄事实区段，只报告原文事实，不选择声音。原声已经绑定；首次知道年龄不是时间变化。主线真实成长、转生或变年轻才是g；过去重演、录像、回忆中即使长大也不是g。现在评论过去的人仍在现实。只对R中的已知身份给出事实，无法确定省略。W每项：
["a","R1",[年龄最小整数,年龄最大整数],"P证据段","本段唯一连续逐字年龄依据"]，仅当下主线年龄事实；
["g","R1","P真实时间变化起点","P证据段","本段唯一连续逐字变化依据",[新年龄最小整数,新年龄最大整数]]，年龄暂未知可填null，真实跳年章尾无对白亦登记；年龄后来才明确时起点仍是真实进入新时期的首段；
["u","R1",[实际年龄最小整数,实际年龄最大整数],["D1","D4"]]，只列确知在过去身体时期实际开口且与当下年龄不同的发言，按同一角色同一年龄合并，T/V编号亦可。现实发言绝不列入u。年龄区间须有身体年龄事实，不凭称号或情绪推测。g不要重复同一变化或给多个矛盾起点。没有事实 W []。W独立于A、R、P，不改变对白归属。
""".trimIndent()
}

/** 整章固定坐标查询，不依赖播放/预取顺序。base哨兵表示恢复首次绑定，而不是另选一个声龄槽。 */
internal class VoiceStageTimeline(val opening: Map<Long, String>, events: List<BookTtsVoiceEvent>) {
    private val byRole = events.groupBy { it.roleId }
    fun at(roleId: Long, paragraph: Int, offset: Int): String? {
        val event = byRole[roleId]?.lastOrNull { change ->
            (paragraph > change.paragraph || paragraph == change.paragraph && offset >= change.startOffset) &&
                (change.endParagraph == null || paragraph < change.endParagraph || paragraph == change.endParagraph && offset < (change.endOffset ?: 0))
        }
        return (event?.band ?: opening[roleId]).takeUnless { it == VoiceStageProtocol.BASE }
    }
    fun applyTo(storyboard: ChapterStoryboard): ChapterStoryboard = storyboard.copy(scenes = storyboard.scenes.map { scene ->
        scene.copy(segments = scene.segments.map { segment ->
            val stage = segment.castRoleId?.takeIf { segment.type != StoryboardSegmentType.NARRATION }?.let { at(it, segment.paragraphIndex, segment.start) }
            if (stage == segment.voiceStage) segment else segment.copy(voiceStage = stage)
        })
    })
}
