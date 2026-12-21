package io.legado.app.help.ai

import io.legado.app.help.ai.AiTtsStoryboardHelper.ContextParagraph
import io.legado.app.help.ai.BasicStoryboardProtocol.Reply
import io.legado.app.help.ai.BasicStoryboardProtocol.Voice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactStoryboardAttributionTest {
    private val actors = listOf(BasicStoryboardSource.Actor("阿青", emptyList()), BasicStoryboardSource.Actor("叶宁", emptyList()))

    @Test
    fun trustsTheModelsGenderAndAgeWithoutInterpretingItsQuotes() {
        val plan = CompactStoryboardAttribution(actors)
        val reply = BasicStoryboardProtocol.parse(
            """{"a":[[1,"岳母"],[2,"叶宁"]],"p":[["岳母","f","m","岳母","年届不惑"],["叶宁","m","u","小舅"]]}""", 2,
        )
        val result = plan.resolve(reply)
        assertEquals(listOf(3, 2), result.assignments.map { it.roleNumber })
        val profiles = plan.resolveProfiles(reply, result)
        assertEquals(CompactStoryboardAttribution.SpeakerProfile("f", "middle_aged"), profiles[3])
        assertEquals("m", profiles[2]?.gender)
    }

    @Test
    fun temporaryVoiceDirectionIsNotAPersonFactAndDoesNotEraseIndependentAge() {
        val plan = CompactStoryboardAttribution(actors)
        val reply = BasicStoryboardProtocol.parse(
            """{"a":[[1,"阿青"],[2,"叶宁"]],"p":[["阿青","f","t","~","十七岁"],["叶宁","u","o","前辈"]]}""", 2,
        )
        val profiles = plan.resolveProfiles(reply, plan.resolve(reply))
        assertEquals(CompactStoryboardAttribution.SpeakerProfile(null, "teen", "f"), profiles[1])
        assertEquals(CompactStoryboardAttribution.SpeakerProfile(null, "older_adult"), profiles[2])
    }

    @Test
    fun profileReferencesRequireUniqueNamedSpeakersEvenWhenNumbersOverlap() {
        val reply = BasicStoryboardProtocol.parse(
            """{"p":[[1,"m","y","姓名"],["未发言者","m","y","旁人"],["男声","m","o","老人"],
                 ["叶宁","f","u","姑娘"],["叶宁","m","t","少年"],["小童","f","c","小孩"],
                 ["阿青","invalid","t","","十六岁"]],"a":[[1,"白云"],[2,"叶宁"],[3,"男声"],[4,"临时：小童"],[5,"阿青"]]}""", 5,
        )
        assertEquals(setOf(5), reply.profiles.keys)
        assertNull(reply.profiles.getValue(5).gender)
        assertEquals("teen", reply.profiles.getValue(5).ageBand?.value)
    }

    @Test
    fun conflictingAliasesDiscardOnlyTheConflictingField() {
        val plan = CompactStoryboardAttribution(listOf(BasicStoryboardSource.Actor("叶宁", listOf("阿宁"))))
        val reply = BasicStoryboardProtocol.parse(
            """{"a":[[1,"叶宁"],[2,"阿宁"]],"p":[["叶宁","f","m","她","四十岁"],["阿宁","m","m","他","五十岁"]]}""", 2,
        )
        assertEquals(mapOf(1 to CompactStoryboardAttribution.SpeakerProfile(null, "middle_aged")),
            plan.resolveProfiles(reply, plan.resolve(reply)))
    }

    @Test
    fun keepsCompleteVoicesAndExpressionsWhenTheProfileSuffixIsTruncated() {
        val truncated = """{"a":[[1,"叶宁"]],"e":[[1,"平静",""]],"p":[["叶宁","f","m","""
        val reply = BasicStoryboardProtocol.parse(truncated, unitCount = 1, includeExpressions = true)
        assertEquals(listOf(Voice("叶宁")), reply.voices)
        assertEquals(mapOf(1 to BasicStoryboardProtocol.Expression("平静", "")), reply.expressions)
        assertTrue(reply.profiles.isEmpty())
    }

    @Test
    fun preservesModelAttributionThoughtAndExpressionOnEachUnit() {
        val reply = Reply(
            listOf(Voice("阿青"), Voice("叶宁", thought = true), Voice("送信人", guest = true)),
            mapOf(1 to BasicStoryboardProtocol.Expression("急促", "紧张"), 3 to BasicStoryboardProtocol.Expression("轻声", "")),
        )
        val result = CompactStoryboardAttribution(actors).resolve(reply)
        assertEquals(listOf(1, 2, 3), result.assignments.map { it.roleNumber })
        assertEquals(listOf(false, true, false), result.assignments.map { it.isThought })
        assertEquals(listOf("急促", "", "轻声"), result.assignments.map { it.style })
        assertEquals("紧张", result.assignments.first().emotion)
        assertTrue(result.roles.getValue(3).isGuest)
    }

    @Test
    fun missingSpeakerIsAProtocolErrorEvenWhenOtherSpeakersAreKnown() {
        val error = runCatching { BasicStoryboardProtocol.parse("""{"a":[[1,"叶宁"]]}""", 2) }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
    }

    @Test
    fun neverAssignsAnAmbiguousAliasToAnExistingPerson() {
        val roster = listOf("甲", "乙").map { BasicStoryboardSource.Actor(it, listOf("小王")) }
        val reply = BasicStoryboardProtocol.parse("""{"a":[[1,"小王"],[2,"甲"]]}""", 2)
        assertEquals(listOf(3, 1), CompactStoryboardAttribution(roster).resolve(reply).assignments.map { it.roleNumber })
    }

    @Test
    fun englishTitlesAreScopedToTheChapterAndOnlyProtectedBindingsAreReused() {
        val roster = listOf("Mrs. Reed", "Clara Reed", "Alice Reed").map { BasicStoryboardSource.Actor(it, emptyList()) }
        val title = CompactStoryboardProtocol.Assignment(1, 1, false, "quiet", "")
        val initial = CompactStoryboardProtocol.Result(emptyMap(), listOf(title))
        fun chapter(fullName: String, protected: List<String> = emptyList()) = StoryboardEnglishSpeechEvidence.chapterNames(
            listOf(ContextParagraph(0, "Mrs. Reed opened the door. $fullName walked in.")), roster, protected,
        )
        val first = chapter("Clara Reed").applyTo(initial, roster, setOf(1))
        val second = chapter("Alice Reed").applyTo(initial, roster, setOf(1))
        assertEquals(title.copy(roleNumber = 2), first.assignments.single())
        assertEquals(title.copy(roleNumber = 3), second.assignments.single())

        val undecided = chapter("Alice Reed").applyTo(initial, roster, emptySet())
        assertTrue(undecided.roles.getValue(undecided.assignments.single().roleNumber).isGuest)
        assertEquals(initial, chapter("Alice Reed", protected = listOf("Mrs. Reed")).applyTo(initial, roster, setOf(1)))
    }
}
