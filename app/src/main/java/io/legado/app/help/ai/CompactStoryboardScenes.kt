package io.legado.app.help.ai

import io.legado.app.help.ai.AiTtsStoryboardHelper.CandidateUnit
import io.legado.app.help.ai.AiTtsStoryboardHelper.ContextParagraph
import io.legado.app.help.ai.AiTtsStoryboardHelper.SceneRange
import io.legado.app.help.ai.BasicStoryboardProtocol.SceneStart
import io.legado.app.help.ai.CompactStoryboardProtocol.Assignment

internal class CompactStoryboardScenes(
    paragraphs: List<ContextParagraph>,
    private val units: List<CandidateUnit>,
    roster: List<BasicStoryboardSource.Actor>,
    private val english: Boolean,
) {
    private val lines = paragraphs.associate { it.paragraphIndex to it.text }
    private val lastParagraph = paragraphs.lastOrNull()?.paragraphIndex ?: -1
    private val rangesByParagraph = units.flatMap { it.ranges }.groupBy { it.paragraphIndex }
    private val nameOwners = roster.flatMap { actor ->
        (listOf(actor.name) + actor.aliases).filter { it.length >= 2 }.map { it to actor.name }
    }.groupBy({ it.first }, { it.second })

    fun ranges(hints: List<SceneStart>, assignments: List<Assignment>): List<SceneRange> {
        if (hints.isEmpty()) return emptyList()
        val spoken = assignments.filter { it.roleNumber != CompactStoryboardProtocol.NARRATOR }.mapNotNull { assignment ->
            val spans = units[assignment.unitNumber - 1].ranges
            spans.firstOrNull()?.let { it.paragraphIndex..spans.last().paragraphIndex }
        }
        val first = hints.first()
        val starts = when {
            first.paragraphNumber == 1 -> hints
            // The model may leave out the chapter heading. A later background must not cover earlier speech.
            spoken.any { it.first < first.paragraphNumber - 1 } -> listOf(SceneStart(1, "")) + hints
            else -> listOf(first.copy(paragraphNumber = 1)) + hints.drop(1)
        }
        val boundaries = starts.filter { hint ->
            val index = hint.paragraphNumber - 1
            spoken.none { index > it.first && index <= it.last }
        }
        return boundaries.mapIndexed { index, hint ->
            SceneRange(
                sceneId = "scene_${index + 1}",
                title = hint.background,
                startParagraphIndex = hint.paragraphNumber - 1,
                endParagraphIndex = boundaries.getOrNull(index + 1)?.paragraphNumber?.minus(2) ?: lastParagraph,
            )
        }
    }

    fun context(unit: CandidateUnit, scene: SceneRange?, speaker: String?, thought: Boolean): List<String> = buildList {
        scene?.title?.takeIf(String::isNotBlank)?.let(::add)
        if (thought) {
            add(if (english) "This is an internal thought." else "这是角色的心声。")
        }
        adjacentProse(unit, speaker)?.let(::add)
    }

    private fun adjacentProse(unit: CandidateUnit, speaker: String?): String? {
        val first = unit.ranges.firstOrNull() ?: return null
        val line = lines[first.paragraphIndex] ?: return null
        val siblings = rangesByParagraph[first.paragraphIndex].orEmpty()
        val left = siblings.filter { it.end <= first.start }.maxOfOrNull { it.end } ?: 0
        val before = line.substring(left, first.start).trim(::trimCue)
        if (before.isNotEmpty()) {
            var start = (before.length - MAX_CUE_LENGTH).coerceAtLeast(0)
            if (before[start].isLowSurrogate()) start++
            return before.substring(start)
        }

        // Only take a directly attached, same-actor report within this paragraph.
        val last = unit.ranges.last()
        if (speaker.isNullOrBlank() || last.paragraphIndex != first.paragraphIndex) return null
        val right = siblings.filter { it.start >= last.end }.minOfOrNull { it.start } ?: line.length
        val after = line.substring(last.end, right).trim(::trimCue).takeWhile { it !in "。！？；.!?;" }
        val form = (nameOwners.keys.asSequence() + sequenceOf(speaker)).filter { name ->
            after.startsWith(name, ignoreCase = english) &&
                (!english || after.getOrNull(name.length)?.isLetterOrDigit() != true)
        }.maxByOrNull(String::length) ?: return null
        val owner = nameOwners[form]?.distinct()?.singleOrNull() ?: form.takeUnless { form in nameOwners }
        if (owner != speaker) return null
        var end = after.length.coerceAtMost(MAX_CUE_LENGTH)
        if (after.getOrNull(end)?.isLowSurrogate() == true) end--
        return after.substring(0, end).trim(::trimCue).takeIf(String::isNotEmpty)
    }

    private fun trimCue(character: Char): Boolean = character.isWhitespace() || character in "：:，,"

    private companion object {
        const val MAX_CUE_LENGTH = 64
    }
}
