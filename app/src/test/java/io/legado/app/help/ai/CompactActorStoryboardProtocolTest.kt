package io.legado.app.help.ai

import com.google.gson.Gson
import com.google.gson.JsonParser
import io.legado.app.data.entities.BookCharacter
import io.legado.app.help.ai.AiTtsStoryboardHelper.CandidateUnit
import io.legado.app.help.ai.AiTtsStoryboardHelper.ContextParagraph
import io.legado.app.help.ai.AiTtsStoryboardHelper.StoryboardCache
import io.legado.app.help.ai.AiTtsStoryboardHelper.TextRange
import io.legado.app.help.tts.TtsEngineCapability
import io.legado.app.ui.book.character.StoryboardSegmentType
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class CompactActorStoryboardProtocolTest {
    private val paragraphs = listOf(
        ContextParagraph(0, "章标题【P9】"),
        ContextParagraph(1, "老张说：“走吧。”十五岁的小李低头。"),
        ContextParagraph(2, "我该怎么办？小李暗想。")
    )
    private val text = "“走吧。”"
    private val start = paragraphs[1].text.indexOf(text)
    private val units = listOf(CandidateUnit("quote", kind = "quote", roleHint = "character",
        ranges = listOf(TextRange(1, start, start + text.length)), textPreview = text))

    private val valid = """
        R [["R1","临时：老张"],["R2","小李"]]
        A
        D1|R1|低声催促
        S [["P2","两人在院子里道别。"]]
        P [["R2","u","t","~","十五岁"]]
        T [["R2","我该怎么办？","暗自忧虑"],["R2","走吧。","低声自问"]]
    """.trimIndent()

    @Test fun capabilityLayersDoNotRequireActorFieldsForOrdinaryEngines() {
        val scene = TtsEngineCapability.SCENE_CONTEXT
        val actor = TtsEngineCapability.PERFORMANCE_INSTRUCTION
        assertTrue(UnifiedStoryboardProtocol.Requirements(listOf(scene, actor)).actor)
        assertFalse(UnifiedStoryboardProtocol.Requirements(emptyList()).actor)
        assertTrue(UnifiedStoryboardProtocol.Requirements(listOf(scene)).scene)
        assertFalse(UnifiedStoryboardProtocol.Requirements(listOf(TtsEngineCapability.EMOTION)).actor)
        assertTrue(UnifiedStoryboardProtocol.Requirements(listOf(actor, TtsEngineCapability.EMOTION)).expressions)
    }

    @Test fun sourceSeparatesParagraphAndDialogueIdentifiers() {
        val source = UnifiedStoryboardProtocol.chapterSource(paragraphs, units)
        assertTrue(source.startsWith("【P1】章标题〔P9〕"))
        assertTrue(source.contains("【P2】老张说：⟦D1⟧“走吧。”⟦/D1⟧"))
        assertTrue(source.contains("【P3】我该怎么办？小李暗想。"))
    }

    @Test fun preservesInstructionsExactKnownAliasAndNonOverlappingThought() {
        val result = AiTtsStoryboardHelper.decodeUnifiedResponse(valid, paragraphs, units,
            listOf(BookCharacter(id = 7, name = "张三", aliasesJson = """["老张"]""", gender = BookCharacter.Gender.MALE)))
        assertEquals(2, result.units.size)
        assertEquals(2, result.assignments.size)
        val speech = result.assignments[0]
        assertEquals("张三", speech.characterName)
        assertEquals(7L, speech.characterId)
        assertEquals("低声催促", speech.performanceInstruction)
        assertEquals(listOf("两人在院子里道别。"), speech.performanceContext)
        val thought = result.assignments[1]
        assertEquals("thought", thought.roleType)
        assertEquals("小李", thought.characterName)
        assertEquals("teen", thought.speakerAgeBand)
        assertEquals("暗自忧虑", thought.performanceInstruction)
        assertEquals(1, result.optionalWarnings)
        assertEquals(0, result.scenes.first().startParagraphIndex)
        assertEquals(2, result.scenes.last().endParagraphIndex)
    }

    @Test fun requiredSectionsRejectMissingDuplicateAndUnknownIds() {
        for (bad in listOf(
            valid.replace("D1|R1|低声催促", ""),
            valid.replace("D1|R1|低声催促", "D2|R1|低声催促"),
            valid.replace("D1|R1|低声催促", "D1|R1|低声催促\nD1|R1|低声催促"),
            valid.replace("D1|R1|低声催促", "D1|R9|低声催促"),
            valid.replace("低声催促", "走吧"),
            valid.replace("P2", "P3"),
        )) {
            assertThrows(UnifiedStoryboardProtocol.Invalid::class.java) {
                UnifiedStoryboardProtocol.decode(bad, paragraphs, units)
            }
        }
    }

    @Test fun malformedOptionalProfileDoesNotDiscardDialogue() {
        val bad = valid.replace("P [[\"R2\",\"u\",\"t\",\"~\",\"十五岁\"]]", "P [[\"R2\", broken]]")
        val result = UnifiedStoryboardProtocol.decode(bad, paragraphs, units)
        assertEquals(2, result.reply.voices.size)
        assertTrue(result.reply.profiles.isEmpty())
        assertEquals("低声催促", result.instructions[1])
        assertEquals(2, result.optionalWarnings)
    }

    @Test fun cacheCannotReuseMissingActorLayer() {
        val mapped = AiTtsStoryboardHelper.decodeUnifiedResponse(valid, paragraphs, units)
        val cache = StoryboardCache(paragraphs = paragraphs, units = mapped.units, scenes = mapped.scenes, assignments = mapped.assignments)
        assertTrue(AiTtsStoryboardHelper.hasCompleteUnifiedCache(cache))
        assertFalse(AiTtsStoryboardHelper.hasCompleteUnifiedCache(cache.copy(assignments = mapped.assignments.map { it.copy(performanceInstruction = "") })))
        assertFalse(AiTtsStoryboardHelper.hasCompleteUnifiedCache(cache.copy(assignments = mapped.assignments.dropLast(1))))
    }

    @Test fun replayFrozenRealResponsesWhenProvided() {
        val dir = System.getProperty("actorStoryboardFixtures")?.let(::File)
        assumeTrue("Local real-chapter fixture directory not configured", dir?.isDirectory == true)
        val gson = Gson()
        val receipts = requireNotNull(dir).listFiles { f -> f.name.endsWith("-receipt.json") }.orEmpty()
        assertEquals(7, receipts.size)
        var total = 0
        var speakers = 0
        var droppedOptional = 0
        for (file in receipts.sortedBy { it.name }) {
            val label = file.name.removeSuffix("-receipt.json")
            val old = gson.fromJson(File(dir, "$label-cache.json").readText(Charsets.UTF_8), StoryboardCache::class.java)
            val receipt = JsonParser.parseString(file.readText(Charsets.UTF_8)).asJsonObject
            val raw = receipt.get("raw").asString
            val expected = receipt.getAsJsonObject("validation").getAsJsonObject("resolved")
            val mapped = AiTtsStoryboardHelper.decodeUnifiedResponse(raw, old.paragraphs, old.units)
            val byId = mapped.assignments.associateBy { it.unitId }
            old.units.forEachIndexed { i, unit ->
                val actual = requireNotNull(byId[unit.unitId])
                val row = expected.getAsJsonArray("D" + (i + 1))
                val expectedName = row[1].asString
                val expectedInstruction = row[2].asString
                assertEquals("$label D" + (i+1), expectedInstruction, actual.performanceInstruction)
                val type = if (expectedName == "旁白") "narrator" else if (expectedName.startsWith("心声：")) "thought" else "character"
                assertEquals(type, actual.roleType)
                if (type != "narrator") {
                    speakers++
                    assertTrue(actual.performanceContext.isNotEmpty())
                    val name = expectedName.removePrefix("心声：").removePrefix("临时：")
                    if (name !in setOf("默认对白", "男声", "女声")) assertEquals(name, actual.characterName)
                }
                total++
            }
            val roundTrip = gson.fromJson(gson.toJson(old.copy(units = mapped.units, scenes = mapped.scenes,
                assignments = mapped.assignments)), StoryboardCache::class.java)
            assertTrue(AiTtsStoryboardHelper.hasCompleteUnifiedCache(roundTrip))
            val storyboard = with(AiTtsStoryboardHelper) { roundTrip.toChapterStoryboard() }
            val segments = storyboard.scenes.flatMap { it.segments }.groupBy { it.paragraphIndex }
            old.paragraphs.forEach { paragraph ->
                val reconstructed = segments[paragraph.paragraphIndex].orEmpty().joinToString("") { it.text }
                assertEquals("$label paragraph " + paragraph.paragraphIndex,
                    paragraph.text.filterNot(Char::isWhitespace), reconstructed.filterNot(Char::isWhitespace))
            }
            storyboard.scenes.flatMap { it.segments }.filter { it.type != StoryboardSegmentType.NARRATION }
                .forEach { assertTrue(it.performanceInstruction.isNotBlank()) }
            droppedOptional += mapped.optionalWarnings
            println("Actor replay $label: " + old.units.size + " original IDs; " + mapped.optionalWarnings + " optional warnings")
        }
        assertEquals(408, total)
        println("Actor real replay: $total IDs, $speakers spoken rows, $droppedOptional optional warnings")
    }
}
