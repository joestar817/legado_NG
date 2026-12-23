package io.legado.app.help.ai

import com.google.gson.Gson
import com.google.gson.JsonParser
import io.legado.app.help.ai.AiTtsStoryboardHelper.ContextParagraph
import io.legado.app.help.ai.AiTtsStoryboardHelper.StoryboardCache
import org.junit.Assert.*
import org.junit.Test

class VoiceStageProtocolTest {
    private val name = "山羊头"
    private fun fact(kind: String, age: String?, p: Int, start: Int = 0, end: Int? = null) =
        VoiceStageProtocol.Fact(kind, name, age, p, start, end)
    private fun resolve(facts: List<VoiceStageProtocol.Fact>, state: VoiceStageProtocol.State = VoiceStageProtocol.State(), opening: Map<Long,String> = emptyMap(), contiguous: Boolean = false, actual: Boolean = true) =
        VoiceStageProtocol.resolve("book", 3, facts, state, opening, { if (it == name) 7L else null }, { _, _ -> actual }, contiguous)

    @Test fun unknownAgeDiscoveryDoesNotCreateVoiceSlot() {
        val result = resolve(listOf(fact("a", "young_adult", 0)), VoiceStageProtocol.State(mapOf(7L to "")))
        assertEquals("young_adult", result.state.references[7L]); assertTrue(result.events.isEmpty())
        val conflicting = resolve(listOf(fact("a", "teen", 0)), result.state)
        assertEquals("young_adult", conflicting.state.references[7L]); assertTrue(conflicting.events.isEmpty())
    }
    @Test fun actualGrowthLocksMainAndOriginalStageIsBase() {
        val state = VoiceStageProtocol.State(mapOf(7L to "child"))
        val result = resolve(listOf(fact("g", "teen", 4), fact("u", "child", 7, 5, 10)), state)
        val timeline = VoiceStageTimeline(emptyMap(), result.events)
        assertNull(timeline.at(7, 3, 0)); assertEquals("teen", timeline.at(7, 4, 0))
        assertNull(timeline.at(7, 7, 5)); assertEquals("teen", timeline.at(7, 7, 10))
        assertEquals("teen", timeline.at(7, 7, 4))
        val next = resolve(listOf(fact("a", "child", 1)), result.state, mapOf(7L to "teen"), true)
        assertTrue(next.events.isEmpty()); assertEquals("teen", VoiceStageTimeline(mapOf(7L to "teen"), next.events).at(7, 0, 0))
        val returned = resolve(listOf(fact("g", "child", 5)), next.state, mapOf(7L to "teen"), true)
        assertEquals("base", returned.events.single().band); assertNull(VoiceStageTimeline(mapOf(7L to "teen"), returned.events).at(7, 5, 0))
    }
    @Test fun pendingOnlyAdjacentChapterAndNoEarlyAssignment() {
        val state = VoiceStageProtocol.State(mapOf(7L to "child"))
        val first = resolve(listOf(fact("g", null, 20)), state)
        assertTrue(first.events.isEmpty()); assertEquals(setOf(7L), first.state.pending)
        val next = resolve(listOf(fact("a", "teen", 8)), first.state, contiguous = true)
        assertEquals("teen", next.events.single().band); assertEquals(0, next.events.single().paragraph); assertTrue(next.state.pending.isEmpty())
        assertTrue(resolve(listOf(fact("a", "teen", 8)), first.state, contiguous = false).events.isEmpty())
    }
    @Test fun conflictingEventsAndUnmatchedUtterancesAreIgnored() {
        val state = VoiceStageProtocol.State(mapOf(7L to "young_adult"))
        assertTrue(resolve(listOf(fact("g", "child", 1), fact("g", "child", 2)), state).events.isEmpty())
        assertTrue(resolve(listOf(fact("g", "child", 1), fact("u", "child", 3, 1, 3)), state).events.none { it.endParagraph == null })
        assertTrue(resolve(listOf(fact("u", "child", 1, 1, 5)), state, actual = false).events.isEmpty())
    }
    @Test fun optionalFactsValidateSpeakerAgeAndUniqueEvidenceWithoutBreakingMain() {
        val source = listOf(ContextParagraph(0,"五年后，他十五岁。甲说：“好。”"), ContextParagraph(1,"乙说：“是。”"))
        val units = AiTtsStoryboardHelper.buildUnifiedCandidateUnits(source)
        assertEquals(2, units.size)
        val raw = """R [["R1","甲"],["R2","乙"]]
A
D1|R1
D2|R2
W [["g","R1","P1","P2","五年后",[15,15]],["u","R1",[6,8],["D1","D2"]],["a","R2",[10,13],"P2","乙说"]]"""
        val decoded = UnifiedStoryboardProtocol.decode(raw,source,units,emptyList())
        assertEquals(2, decoded.reply.voices.size)
        val facts = requireNotNull(decoded.voiceFacts)
        assertEquals(2, facts.size); assertEquals("teen", facts.single { it.kind == "g" }.band)
        assertEquals(units[0].ranges[0].start, facts.single { it.kind == "u" }.start)
        val malformed = UnifiedStoryboardProtocol.decode(raw.substringBefore("W [[") + "W {坏格式}",source,units,emptyList())
        assertEquals(2,malformed.reply.voices.size); assertNull(malformed.voiceFacts)
    }
    @Test fun oldCacheWithoutFactsRemainsReadable() {
        val cache = Gson().fromJson("""{"key":"old","generatedAt":3}""", StoryboardCache::class.java)
        assertNull(cache.voiceFactsJson); assertEquals("old",cache.key)
    }
    /** Full real chapters, one unified model response per chapter. Explicitly separate routing safety from recall. */
    @Test fun realUnifiedGrowthResponses() {
        val file = System.getProperty("voiceGrowthCases")?.let { java.io.File(it) }
        org.junit.Assume.assumeTrue(file?.isFile == true)
        val type = object : com.google.gson.reflect.TypeToken<List<GrowthCase>>() {}.type
        val cases = Gson().fromJson<List<GrowthCase>>(requireNotNull(file).readText(Charsets.UTF_8),type)
        assertEquals(4,cases.size)
        var actualGrowth = 0
        for (c in cases) {
            val decoded = UnifiedStoryboardProtocol.decode(c.raw,c.paragraphs,c.units,UnifiedStoryboardProtocol.actorCapabilities)
            val facts = requireNotNull(decoded.voiceFacts) { "Missing W in ${c.k}" }
            val ids = c.base.keys.withIndex().associate { it.value to it.index.toLong() + 1 }
            val refs = c.base.mapKeys { ids.getValue(it.key) }.mapValues { (_, age) -> VoiceStageProtocol.labels.entries.firstOrNull { it.value == age }?.key.orEmpty() }
            val result = VoiceStageProtocol.resolve("real", 0, facts, VoiceStageProtocol.State(refs),emptyMap(),
                { ids[it] },{ _, _ -> true },false)
            if (c.k == "q96") {
                val event = result.events.single { it.endParagraph == null }
                assertEquals(ids["叶音竹"],event.roleId); assertEquals(14,event.paragraph); assertEquals("teen",event.band)
                val timeline = VoiceStageTimeline(emptyMap(),result.events)
                assertNull(timeline.at(event.roleId,13,0)); assertEquals("teen",timeline.at(event.roleId,14,0))
                actualGrowth++
            } else {
                // Neither missing evidence nor a same-band observation may create an incorrect stage slot.
                assertTrue("Unexpected durable change in ${c.k}",result.events.none { it.endParagraph == null })
            }
        }
        assertEquals(1,actualGrowth)
    }
    private data class GrowthCase(
        val k: String, val raw: String, val paragraphs: List<ContextParagraph>,
        val units: List<AiTtsStoryboardHelper.CandidateUnit>, val base: Map<String,String>
    )

}
