package io.legado.app.ui.book.read.aloud

import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.help.tts.normalizeStoryboardSynthesisText
import io.legado.app.ui.book.character.ChapterStoryboard
import io.legado.app.ui.book.character.StoryboardSegment
import io.legado.app.ui.book.character.StoryboardSegmentType

internal data class DialogueSpeaker(
    val key: String,
    val name: String,
    val avatarUri: String?,
    val gender: String,
)

internal data class DialogueLine(
    val start: Int,
    val displayStart: Int,
    val paragraph: Int,
    val text: String,
    val speaker: DialogueSpeaker?,
    val thought: Boolean,
) {
    /** 朗读游标指向已读部分的末端，不把代理对从中间截断。 */
    fun visibleEnd(position: Int): Int {
        var end = (position - displayStart).coerceIn(0, text.length)
        if (end in 1 until text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end++
        return end
    }
}

internal class DialogueChapter(
    val lines: List<DialogueLine>,
    val rightSpeaker: String?,
) {
    fun indexAt(position: Int): Int {
        if (lines.isEmpty()) return -1
        val index = lines.binarySearchBy(position) { it.start }
        return if (index < 0) (-index - 2).coerceAtLeast(0) else index
    }
}

/**
 * 使用朗读服务切页前的分镜。分镜按非空行编号（包括纯空格行），播放器进度按
 * 非空白段编号；两者只用正文的 UTF-16 位置衔接。无法核对的段落保留原文。
 */
internal fun readAloudDialogue(
    content: String,
    storyboard: ChapterStoryboard?,
    characters: List<BookCharacter>,
    cast: List<BookTtsCastRole>,
    previousRight: String? = null,
): DialogueChapter {
    val cards = characters.filter { it.enabled }.associateBy { it.id }
    val roles = cast.filter { it.isRoutableRole() }.associateBy { it.id }
    val lead = cards.values.firstOrNull {
        it.roleTag == BookCharacter.RoleTag.MALE_LEAD || it.roleTag == BookCharacter.RoleTag.FEMALE_LEAD
    }
    val segments = storyboard?.scenes.orEmpty().flatMap { it.segments }.groupBy { it.paragraphIndex }
    val speakers = mutableMapOf<String, DialogueSpeaker>()
    fun resolve(segment: StoryboardSegment): DialogueSpeaker? {
        if (segment.type == StoryboardSegmentType.NARRATION) return null
        val guest = segment.identityType == StoryboardSegment.IdentityType.GUEST
        val role = if (guest) null else roles[segment.castRoleId]
        val card = if (guest) null else cards[segment.speakerId] ?: cards[role?.linkedCharacterId]
        val name = card?.name ?: role?.name ?: segment.speakerName.orEmpty().trim()
        val key = when {
            card != null -> "card:${card.id}"
            role != null -> "cast:${role.id}"
            guest -> "guest:${segment.guestToken ?: name}"
            name.isNotEmpty() -> "name:$name"
            else -> "unknown:${segment.paragraphIndex}:${segment.start}"
        }
        return speakers.getOrPut(key) {
            DialogueSpeaker(key, name, card?.avatarUri, card?.gender ?: role?.gender ?: segment.speakerGender)
        }
    }
    val lines = mutableListOf<DialogueLine>()
    var position = 0
    var sourceIndex = 0
    var paragraph = 0
    for (raw in content.splitToSequence('\n')) {
        val base = position
        position += raw.length + 1
        val text = raw.removeSuffix("\r")
        if (text.isEmpty()) continue
        val parts = segments[sourceIndex++].orEmpty()
        if (text.isBlank()) continue
        fun append(start: Int, end: Int, part: StoryboardSegment?) {
            if (start >= end) return
            val original = text.substring(start, end)
            val shown = normalizeStoryboardSynthesisText(original, part?.type).ifBlank { original.trim() }
            if (shown.isEmpty()) return
            lines += DialogueLine(
                start = base + start,
                displayStart = base + start + original.indexOf(shown),
                paragraph = paragraph,
                text = shown,
                speaker = part?.let(::resolve),
                thought = part?.type == StoryboardSegmentType.THOUGHT,
            )
        }
        val ordered = parts.sortedBy { it.start }
        var cursor = 0
        val matches = ordered.all { part ->
            val valid = part.start >= cursor && part.end > part.start && part.end <= text.length &&
                part.end - part.start == part.text.length && text.startsWith(part.text, part.start)
            cursor = part.end
            valid
        }
        cursor = 0
        if (matches) for (part in ordered) {
            append(cursor, part.start, null)
            append(part.start, part.end, part)
            cursor = part.end
        }
        append(cursor, text.length, null)
        paragraph++
    }
    // 优先按角色卡的主角标记，其次让没有主角卡的书在本次听书中固定同一个人。
    val right = lead?.let { "card:${it.id}" } ?: previousRight
        ?: roles.values.firstOrNull()?.let { role ->
            cards[role.linkedCharacterId]?.let { "card:${it.id}" } ?: "cast:${role.id}"
        } ?: speakers.keys.firstOrNull { !it.startsWith("guest:") && !it.startsWith("unknown:") }
    return DialogueChapter(lines, right)
}
