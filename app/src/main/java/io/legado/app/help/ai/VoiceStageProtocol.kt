package io.legado.app.help.ai

import com.google.gson.JsonParser
import io.legado.app.data.entities.BookTtsVoiceEvent
import io.legado.app.ui.book.character.ChapterStoryboard

/** 模型决定时间层与年龄。本地只转换坐标、解析枚举并核对角色引用。 */
internal object VoiceStageProtocol {
    val labels = mapOf(
        "child" to "0-11", "teen" to "12-17", "young_adult" to "18-35",
        "middle_aged" to "36-59", "older_adult" to "60+",
    )
    private val bands = labels.entries.associate { it.value to it.key }

    data class Turn(val paragraph: Int, val temporary: Boolean, val actors: Map<String, String>)

    data class Reply(val turns: List<Turn>, val memo: String) {
        fun events(
            bookUrl: String, chapterIndex: Int, paragraphCount: Int, roleId: (String) -> Long?
        ): List<BookTtsVoiceEvent> = buildList {
            turns.forEachIndexed { index, turn ->
                // 空行也会结束上一段往事。不能等同一人下次开口才切回。
                val end = if (turn.temporary) turns.getOrNull(index + 1)?.paragraph ?: paragraphCount else null
                val roles = turn.actors.entries.mapNotNull { (name, band) ->
                    roleId(name)?.let { it to band }
                }.groupBy({ it.first }, { it.second })
                for ((id, values) in roles) {
                    val band = values.distinct().singleOrNull() ?: continue
                    add(BookTtsVoiceEvent(bookUrl, chapterIndex, id, turn.paragraph, 0, end, end?.let { 0 }, band))
                }
            }
        }
    }

    fun parse(json: String, paragraphCount: Int): Reply {
        val root = JsonParser.parseString(json).asJsonObject
        val turns = root.getAsJsonArray("v").map { row ->
            val cells = row.asJsonArray
            require(cells.size() == 4 && cells[0].asJsonPrimitive.isNumber)
            val number = cells[0].asString.toInt()
            require(number in 1..paragraphCount)
            val temporary = when (cells[1].asString) {
                "主线" -> false
                "往事" -> true
                else -> error("未知时间层")
            }
            val actors = cells[3].asJsonObject.entrySet().associate { (name, age) ->
                require(name.isNotBlank() && age.asJsonPrimitive.isString)
                name to requireNotNull(bands[age.asString]) { "声龄不在约定范围内" }
            }
            Turn(number - 1, temporary, actors)
        }
        require(turns.zipWithNext().all { (left, right) -> left.paragraph < right.paragraph })
        val memo = root.get("m")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
            ?.asString?.takeIf { it.length <= 180 }.orEmpty()
        return Reply(turns, memo)
    }
}

/** 入章只带长期变化。一次取出全章事件，按片段原文位置查找，不使用播放器的先后顺序。 */
internal class VoiceStageTimeline(
    val opening: Map<Long, String>,
    events: List<BookTtsVoiceEvent>,
) {
    private val byRole = events.groupBy { it.roleId }

    fun at(roleId: Long, paragraph: Int, offset: Int): String? {
        val event = byRole[roleId]?.lastOrNull { change ->
            (paragraph > change.paragraph || paragraph == change.paragraph && offset >= change.startOffset) &&
                (change.endParagraph == null || paragraph < change.endParagraph ||
                    paragraph == change.endParagraph && offset < (change.endOffset ?: 0))
        }
        return event?.band ?: opening[roleId]
    }

    fun applyTo(storyboard: ChapterStoryboard): ChapterStoryboard =
        storyboard.copy(scenes = storyboard.scenes.map { scene ->
            scene.copy(segments = scene.segments.map { segment ->
                val stage = segment.castRoleId?.let { at(it, segment.paragraphIndex, segment.start) }
                if (stage == segment.voiceStage) segment else segment.copy(voiceStage = stage)
            })
        })
}
