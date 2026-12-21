package io.legado.app.help.ai

import io.legado.app.help.ai.AiTtsStoryboardHelper.CandidateUnit
import io.legado.app.help.ai.AiTtsStoryboardHelper.ContextParagraph
import io.legado.app.help.ai.AiTtsStoryboardHelper.TextRange
import io.legado.app.help.ai.BasicStoryboardSource.Actor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactStoryboardProtocolTest {

    @Test
    fun marksOriginalRangesWithoutResendingText() {
        val text = "🌙李青说：‘走。’这里的‘走’是个字。"
        val quote = "‘走。’"
        val reference = "‘走’"
        val paragraphs = listOf(ContextParagraph(4, text), ContextParagraph(8, "李青推开了门。"))
        val units = listOf(
            CandidateUnit(ranges = listOf(TextRange(4, text.indexOf(quote), text.indexOf(quote) + quote.length))),
            CandidateUnit(
                roleHint = "narrator",
                ranges = listOf(TextRange(4, text.indexOf(reference), text.indexOf(reference) + reference.length))
            )
        )

        val result = BasicStoryboardProtocol.chapterSource(paragraphs, units)

        assertEquals("🌙李青说：⟦1⟧‘走。’⟦/1⟧这里的⟦2⟧‘走’⟦/2⟧是个字。\n李青推开了门。", result.body)
    }

    @Test
    fun resolvesKnownAliasesNewRolesAndExpressionsByTheOriginalUnitNumber() {
        val rows = listOf("“这可不行。”", "李青回了一句：“明白。”", "“……”").mapIndexed(::ContextParagraph)
        val cast = listOf(Actor("林舟", emptyList()), Actor("方宁", listOf("阿宁")))
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        val reply = BasicStoryboardProtocol.parse(
            """{"a":[[3,"旁白"],[1,"心声：阿宁"],[2,"李青"]],"e":[[1,"严肃","sad"]]}""",
            unitCount = units.size,
            includeExpressions = true,
        )
        val result = CompactStoryboardAttribution(cast).resolve(reply)

        assertEquals(listOf(2, 3, CompactStoryboardProtocol.NARRATOR), result.assignments.map { it.roleNumber })
        assertTrue(result.assignments.first().isThought)
        assertEquals("严肃", result.assignments.first().style)
        assertEquals("sad", result.assignments.first().emotion)
        assertEquals("李青", result.roles.getValue(3).name)
    }

    @Test
    fun keepsAnonymousDialogueDistinctFromNarrationWithoutCreatingCastMembers() {
        val rows = listOf("“来了吗？”", "“来了。”", "“谁？”", "“……”").mapIndexed(::ContextParagraph)
        val units = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
        val reply = BasicStoryboardProtocol.parse(
            """{"a":[[1,"男声"],[2,"女声"],[3,"默认对白"],[4,"旁白"]]}""",
            unitCount = units.size,
        )
        val result = CompactStoryboardAttribution(emptyList()).resolve(reply)

        assertTrue(result.roles.isEmpty())
        assertEquals(
            listOf(
                CompactStoryboardProtocol.ANONYMOUS_MALE, CompactStoryboardProtocol.ANONYMOUS_FEMALE,
                0, CompactStoryboardProtocol.NARRATOR,
            ),
            result.assignments.map { it.roleNumber },
        )
    }
}
