package io.legado.app.help.ai

import com.google.gson.Gson
import io.legado.app.help.ai.AiTtsStoryboardHelper.ContextParagraph
import io.legado.app.help.ai.AiTtsStoryboardHelper.StoryboardCache
import io.legado.app.help.ai.AiTtsStoryboardHelper.TextRange
import io.legado.app.ui.book.character.StoryboardSegmentType
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class NestedActorQuoteTest {
    private fun candidates(text: String, actor: Boolean = true) =
        AiTtsStoryboardHelper.buildCandidateUnits(listOf(ContextParagraph(0, text)), preserveNestedQuotes = actor)

    @Test fun balancedSameStyleQuotesStayInsideOneTurn() {
        val text = "甲说：“所谓“规则”，也是“约定”。”乙问：“明白了吗？”"
        assertEquals(listOf("“所谓“规则”，也是“约定”。”", "“明白了吗？”"), candidates(text).map { it.textPreview })
        assertTrue(candidates(text, false).size > 2)
        assertEquals(listOf("“他说‘某个词’，然后离开。”"), candidates("她说：“他说‘某个词’，然后离开。”").map { it.textPreview })
    }

    @Test fun separateQuotedTurnsAndNarrationAreNotMerged() {
        val text = "“第一句。”甲说，“第二句。”旁白提及“术语”。"
        assertEquals(candidates(text, false), candidates(text))
        // No closing delimiter for the outer quote: keep the existing malformed-source fallback.
        val unbalanced = "甲说：“这里出现“词语”，没有外层右引号。"
        assertEquals(candidates(unbalanced, false), candidates(unbalanced))
    }

    @Test fun realChapterBoundariesAndSelectiveCacheReuse() {
        val dir = System.getProperty("nestedActorFixtures")?.let(::File)
        assumeTrue("Real chapter fixtures not configured", dir?.isDirectory == true)
        val gson = Gson()
        val expected = listOf(listOf(34, 37, 40), listOf(11, 13, 17, 17, 20, 23, 24, 25, 31, 34, 37, 42, 45, 46, 52, 52))
        for (i in 1..2) {
            val old = gson.fromJson(File(dir, "chapter$i-cache.json").readText(Charsets.UTF_8), StoryboardCache::class.java)
            val legacy = AiTtsStoryboardHelper.buildCandidateUnits(old.paragraphs, chapterTitle = old.chapterTitle)
            val updated = AiTtsStoryboardHelper.buildCandidateUnits(old.paragraphs, chapterTitle = old.chapterTitle, preserveNestedQuotes = true)
            val nested = updated.filter(UnifiedStoryboardProtocol::hasCompleteNestedQuote)
            assertEquals("chapter $i", expected[i - 1], nested.map { it.ranges.single().paragraphIndex })
            val affected = nested.flatMap { it.ranges }
            fun overlaps(r: TextRange) = affected.any { n -> r.paragraphIndex == n.paragraphIndex && r.start < n.end && n.start < r.end }
            assertEquals(legacy.filterNot { it.ranges.any(::overlaps) }, updated.filterNot { it.ranges.any(::overlaps) })
            assertTrue(AiTtsStoryboardHelper.hasCompleteUnifiedCache(old))
            assertFalse(AiTtsStoryboardHelper.hasCompleteUnifiedCache(old, updated))
            assertTrue(AiTtsStoryboardHelper.hasCompleteUnifiedCache(old, legacy.filterNot { it.ranges.any(::overlaps) }))
            val fixture = old.copy(units = updated, assignments = emptyList())
            File(dir, "chapter$i-updated.json").writeText(gson.toJson(fixture), Charsets.UTF_8)
            File(dir, "chapter$i-prompt.txt").writeText(UnifiedStoryboardProtocol.userPrompt(old.bookName, old.chapterTitle, "[]", old.paragraphs, updated), Charsets.UTF_8)
            println("Real chapter $i: ${legacy.size} -> ${updated.size} candidates, ${nested.size} complete nested turns")
            val response = File(dir, "chapter$i-response.txt")
            if (response.isFile) {
                val mapped = AiTtsStoryboardHelper.decodeUnifiedResponse(response.readText(Charsets.UTF_8), old.paragraphs, updated)
                val cache = old.copy(units = mapped.units, scenes = mapped.scenes, assignments = mapped.assignments)
                assertTrue(AiTtsStoryboardHelper.hasCompleteUnifiedCache(cache, updated))
                val board = with(AiTtsStoryboardHelper) { cache.toChapterStoryboard() }
                val segments = board.scenes.flatMap { it.segments }
                // Independently reviewed speaker identities for the two real chapters (test fixtures only).
                val goat = setOf("山羊头", "人羊", "山羊头男人")
                val woman = setOf("清冷女人", "清冷的女人")
                val doctor = setOf("白大褂", "白大褂男人", "穿白大褂的男人")
                val muscular = setOf("健硕男人", "健硕的男人")
                val tattoo = setOf("花臂男", "花臂男人")
                val reviewed = if (i == 1) listOf(woman, doctor, woman) else listOf(
                    goat, goat, goat, goat, goat, muscular, goat, tattoo, goat, goat, muscular, muscular, muscular, doctor, goat, goat,
                )
                nested.forEachIndexed { turn, unit ->
                    val r = unit.ranges.single()
                    val actual = segments.filter { it.paragraphIndex == r.paragraphIndex && it.start < r.end && r.start < it.end }
                    assertTrue("chapter $i, paragraph ${r.paragraphIndex} split or narrator", actual.isNotEmpty() && actual.all { it.type == StoryboardSegmentType.DIALOGUE })
                    assertEquals(1, actual.map { it.speakerName }.distinct().size)
                    assertTrue("chapter $i, paragraph ${r.paragraphIndex} incorrect speaker", actual.first().speakerName in reviewed[turn])
                }
                old.paragraphs.forEach { p ->
                    assertEquals(p.text.filterNot(Char::isWhitespace), segments.filter { it.paragraphIndex == p.paragraphIndex }.joinToString("") { it.text }.filterNot(Char::isWhitespace))
                }
            }
        }
    }
}