package io.legado.app.help.ai

import com.google.gson.Gson
import com.google.gson.JsonParser
import io.legado.app.data.entities.BookTtsVoiceChapter
import io.legado.app.data.entities.BookTtsVoiceEvent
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
    @Test fun globalJumpReevaluatesAllRolesAndWaitsAcrossContinuousChapters() {
        val state = VoiceStageProtocol.State(mapOf(7L to "child", 8L to "young_adult"))
        val jump = resolve(listOf(VoiceStageProtocol.Fact("j", "", null, 20)), state)
        assertEquals(setOf(7L, 8L), jump.state.pending)
        assertTrue(jump.events.isEmpty())
        val stillWaiting = resolve(emptyList(), jump.state, contiguous = true)
        assertEquals(setOf(7L, 8L), stillWaiting.state.pending)
        val next = resolve(listOf(fact("a", "teen", 8)), stillWaiting.state, contiguous = true)
        assertEquals("teen", next.events.single().band)
        assertEquals(0, next.events.single().paragraph)
        assertEquals(setOf(8L), next.state.pending)
        assertTrue(resolve(listOf(fact("a", "teen", 8)), stillWaiting.state, contiguous = false).events.isEmpty())
    }

    @Test fun stageAnalysisValidatesBirthMaturityAndActualPastUtterance() {
        val source = listOf(ContextParagraph(0,"三年后，他又出生在了襁褓中。甲说：“好。”"),
            ContextParagraph(1,"乙说：“是。”"), ContextParagraph(2,"他后来长成少年。"))
        val units = AiTtsStoryboardHelper.buildUnifiedCandidateUnits(source)
        assertEquals(2, units.size)
        val actors = mapOf("D1" to ("甲" to units[0].ranges), "D2" to ("乙" to units[1].ranges))
        val raw = """{"j":[["P1","P1","三年后"]],"g":[["甲","birth","P1","P1","又出生在了襁褓中","c"],["未知","birth","P1","P1","三年后","o"],["甲","growth","P3","P3","虚构证据","y"]],"a":[["甲","t","P3","后来长成少年"]],"u":[["甲","y",["D1","D2"]]]}"""
        val facts = VoiceStageProtocol.decodeMaturity(raw, source, setOf("甲", "乙"), actors)
        assertEquals(4, facts.size)
        assertEquals("child", facts.single { it.kind == "g" }.band)
        assertEquals("teen", facts.single { it.kind == "a" }.band)
        assertEquals(units[0].ranges[0].start, facts.single { it.kind == "u" }.start)
        assertEquals(0, facts.single { it.kind == "j" }.paragraph)
    }

    @Test fun maturityChangeAtJumpDoesNotDependOnNumericAge() {
        val state = VoiceStageProtocol.State(mapOf(7L to "child"))
        val result = resolve(listOf(VoiceStageProtocol.Fact("j", "", null, 4), fact("a", "teen", 8)), state)
        val timeline = VoiceStageTimeline(emptyMap(), result.events)
        assertNull(timeline.at(7, 3, 0))
        assertEquals("teen", timeline.at(7, 4, 0))
        val reborn = resolve(listOf(fact("g", "child", 2)), state.copy(references = mapOf(7L to "young_adult")))
        assertEquals("child", reborn.events.single().band)
    }

    @Test fun differentBodiesInOneChapterAndFlashbackUseOnlyTheirOwnCoordinates() {
        val rows = listOf("醒来时他变成了孩子。", "十五年后，已是青年。", "录像里他小时候说：“你好。”",
            "又过二十年，他已经两鬓斑白。", "术法逆转，他恢复青年的样貌。")
            .mapIndexed { i, line -> ContextParagraph(i, line) }
        val spoken = AiTtsStoryboardHelper.buildUnifiedCandidateUnits(rows).single().ranges
        val raw = """{"j":[["P2","P2","十五年后"],["P4","P4","又过二十年"]],
            "g":[["山羊头","transform","P1","P1","变成了孩子","c"],["山羊头","transform","P5","P5","恢复青年的样貌","y"]],
            "a":[["山羊头","y","P2","已是青年"],["山羊头","m","P4","两鬓斑白"]],
            "u":[["山羊头","c",["D1"]]]}"""
        val facts = VoiceStageProtocol.decodeMaturity(raw, rows, setOf(name), mapOf("D1" to (name to spoken)))
        val result = resolve(facts, VoiceStageProtocol.State(mapOf(7L to "young_adult")))
        val timeline = VoiceStageTimeline(emptyMap(), result.events)
        assertEquals("middle_aged", timeline.at(7, 3, 0))
        assertEquals("child", timeline.at(7, 0, 0))
        assertNull(timeline.at(7, 1, 0))
        assertEquals("child", timeline.at(7, 2, spoken.single().start))
        assertNull(timeline.at(7, 2, spoken.single().end))
        assertNull(timeline.at(7, 4, 0))
    }

    @Test fun repeatedTransformationsCanReturnToABodyMoreThanOnce() {
        val result = resolve(listOf(fact("g", "child", 1), fact("g", "young_adult", 4),
            fact("g", "child", 6), fact("g", "young_adult", 8)),
            VoiceStageProtocol.State(mapOf(7L to "young_adult")))
        assertEquals(listOf("child", "base", "child", "base"), result.events.map { it.band })
    }

    @Test fun elapsedYearsAreReviewContextNotAnAutomaticVoiceChange() {
        val jump = VoiceStageProtocol.Fact("j", "", null, 3, jumpText = "数百年后")
        val immortal = VoiceStageProtocol.State(mapOf(7L to "young_adult"))
        val result = resolve(listOf(jump, fact("a", "young_adult", 4)), immortal)
        assertTrue(result.events.isEmpty())
        assertEquals(setOf(7L), result.state.pending)
        val next = resolve(emptyList(), result.state, contiguous = true)
        assertEquals("数百年后", next.state.jumpText)
        assertNull(resolve(emptyList(), next.state, contiguous = false).state.jumpText)
        val context = VoiceStageProtocol.reviewContext(setOf(name), mapOf(name to "y"),
            listOf(name, "未出场的人"), next.state.jumpText)
        assertTrue("数百年后" in context && "未出场的人" !in context)
        val aged = resolve(listOf(fact("a", "older_adult", 7)), next.state, contiguous = true)
        assertEquals("older_adult", aged.events.single().band)
        assertTrue(aged.state.pending.isEmpty())
    }

    @Test fun weakOrConflictingChangesAtTheJumpDoNotCancelLaterReview() {
        val jump = VoiceStageProtocol.Fact("j", "", null, 4)
        val state = VoiceStageProtocol.State(mapOf(7L to "child"))
        for (claims in listOf(
            listOf(fact("g", "child", 4)),
            listOf(fact("g", "child", 4), fact("g", "young_adult", 4)),
            listOf(fact("g", "teen", 4), fact("a", "child", 7)),
            listOf(fact("a", "teen", 5), fact("a", "young_adult", 6))
        )) {
            val first = resolve(claims + jump, state)
            assertTrue(first.events.isEmpty())
            assertEquals(setOf(7L), first.state.pending)
            val next = resolve(listOf(fact("a", "teen", 2)), first.state, contiguous = true)
            assertEquals("teen", next.events.single().band)
            assertTrue(next.state.pending.isEmpty())
        }
    }

    @Test fun oldReviewCanRecoverAcrossMentionsButNotAcrossAGapOrAConfirmedChange() {
        fun chapter(i: Int, pending: String) = BookTtsVoiceChapter("work", "book", i, "url$i",
            "facts2:maturity1:context:key", 1L, """{"references":{"7":"child","8":"teen"},"pending":[$pending]}""")
        val earlier = chapter(3, "7,8")
        val change = BookTtsVoiceEvent("book", 4, 8L, 1, 0, null, null, "young_adult")
        val previous = chapter(5, "")
        val restored = VoiceStageStore.priorState(previous, 6, listOf(change)) { listOf(chapter(4, ""), earlier) }
        assertEquals(setOf(7L), restored.pending)
        assertTrue(VoiceStageStore.priorState(previous, 6, emptyList()) { listOf(earlier) }.pending.isEmpty())
        assertTrue(VoiceStageStore.priorState(earlier, 6, emptyList()) { error("gap") }.pending.isEmpty())
        val current = previous.copy(sourceHash = "facts2:maturity2:context:key")
        assertTrue(VoiceStageStore.priorState(current, 6, emptyList()) { error("new chapter") }.pending.isEmpty())
        val old = """[{"kind":"a","speaker":"甲","band":"teen","paragraph":1}]"""
        assertEquals(VoiceStageStore.readFacts(old), VoiceStageStore.readFacts("maturity1:old:$old"))
        assertNull(VoiceStageStore.readFacts("maturity2:broken:["))
        assertNull(VoiceStageStore.readFacts("maturity2:broken:[null]"))
        assertNull(VoiceStageStore.readFacts("maturity1:broken:[{}]"))
    }

    @Test fun independentMaturityRejectsMissingRequiredSections() {
        try {
            VoiceStageProtocol.decodeMaturity("""{"g":[],"a":[]}""", emptyList(), emptySet(), emptyMap())
            org.junit.Assert.fail("Incomplete phase response")
        } catch (_: IllegalArgumentException) { }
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
