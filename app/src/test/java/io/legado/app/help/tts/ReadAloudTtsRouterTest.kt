package io.legado.app.help.tts

import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.data.entities.VoiceRef
import io.legado.app.ui.book.character.StoryboardSegment
import io.legado.app.ui.book.character.StoryboardSegmentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadAloudTtsRouterTest {
    private fun engine(id: String) = TtsEngineSetting(
        id = id, name = id, type = TtsEngineType.SCRIPT, enabled = true,
        voices = listOf(TtsVoice("01", "同名声音"), TtsVoice("other", "试听")),
        activeVoiceId = "other"
    )
    private val child = engine("A")
    private val adult = engine("B")
    private val narrator = engine("N")
    private val line = StoryboardSegment(
        StoryboardSegmentType.DIALOGUE, 0, "我记得。", "林舟", "", castRoleId = 7
    )
    private val young = BookCharacterTtsBinding.castRole("book", 7).copy(
        engineId = "A", voiceId = "01", bindingMode = "auto", slot = "child"
    )
    private val older = young.copy(engineId = "B", slot = "young_adult")
    private val fixed = older.copy(slot = "all", bindingMode = "manual")

    private fun route(
        rows: List<BookCharacterTtsBinding>,
        segment: StoryboardSegment = line,
        roleEngineId: String = "A",
        engines: List<TtsEngineSetting> = listOf(child, adult),
        ignored: Set<Long> = emptySet()
    ) = ReadAloudTtsRouter(
        rows.roleBindings(), roleEngineId, engines.associateBy { it.id }, setOf(7),
        names = mapOf("小舟" to 7L), linkedRoles = mapOf(21L to 7L), ignoredRoles = ignored
    ).route(segment, narrator)

    @Test fun historyAndThoughtUseTheSameStageWithoutConsultingPlaybackOrder() {
        val rows = listOf(older.copy(engineId = "A", voiceId = "other"), young)
        val past = line.copy(voiceStage = "child")
        val present = line.copy(voiceStage = "young_adult")
        assertEquals("other", route(rows, present).voiceId)
        assertEquals("A", route(rows, past).engine.id)
        assertEquals("A", route(rows, past.copy(type = StoryboardSegmentType.THOUGHT)).engine.id)
        assertEquals("01", route(rows, past).voiceId)
        assertEquals("other", route(rows, present).voiceId)
        assertEquals("B", route(rows + fixed, past).engine.id)
        assertNull(route(rows + fixed, past).voiceStage)
        assertEquals("A", route(rows, past).engine.id)
    }

    @Test fun fixedMissingOrDisabledNeverFallsThroughToAnAutomaticVoice() {
        val past = line.copy(voiceStage = "child")
        val rows = listOf(young, fixed)
        val out = route(rows, past)
        assertEquals("B", out.engine.id)
        assertFalse(out.bindingUnavailable)
        assertFalse(out.needsAssignment)
        assertTrue(route(rows, past, engines = listOf(child)).bindingUnavailable)
        assertTrue(route(rows, past, engines = listOf(child, adult.copy(enabled = false))).bindingUnavailable)
        assertTrue(route(rows, past, engines = listOf(child, adult.copy(disabledVoiceIds = listOf("01")))).bindingUnavailable)
        assertTrue(route(listOf(young, fixed.copy(pending = true)), past).bindingUnavailable)
        assertTrue(route(listOf(young.copy(pending = true)), past).bindingUnavailable)
    }

    @Test fun missingStageIsNotTheBaseOrAnEnginePreview() {
        val rows = listOf(young.copy(slot = "base"), older)
        val result = route(rows, line.copy(voiceStage = "child"))
        assertTrue(result.needsAssignment)
        assertNull(result.voiceId)
        assertEquals("A", route(rows).engine.id)
        assertTrue(route(listOf(fixed.copy(archived = "126:B"))).needsAssignment)
    }

    @Test fun narratorIsIndependentOfTheRoleEngine() {
        val rows = listOf(fixed)
        val narration = route(rows, line.copy(type = StoryboardSegmentType.NARRATION))
        assertEquals("N", narration.engine.id)
        assertEquals("other", narration.voiceId)
        val delegated = route(listOf(fixed.copy(bindingMode = "inherit", engineId = "", voiceId = null)))
        assertTrue(delegated.byNarrator)
        assertEquals("N", delegated.engine.id)
        assertTrue(route(rows, line.copy(identityType = StoryboardSegment.IdentityType.GUEST)).byNarrator)
        assertTrue(route(rows, ignored = setOf(7)).byNarrator)
        assertTrue(route(rows, line.copy(castRoleId = null, speakerName = null)).byNarrator)
        assertEquals("B", route(rows, line.copy(speakerName = "新名字")).engine.id)
        assertEquals("B", route(rows, line.copy(speakerId = 21, castRoleId = 90)).engine.id)
        assertEquals("B", route(rows, line.copy(castRoleId = null, speakerName = "小舟")).engine.id)
    }

    @Test fun guestVoicesStayOutOfPermanentBindingsAndOtherChapters() {
        val guest = line.copy(castRoleId = null, speakerName = "守卫", identityType = "guest", guestToken = "first:守卫")
        val router = ReadAloudTtsRouter(emptyMap(), "A", mapOf(child.id to child), emptySet(),
            guests = mapOf("first:守卫" to VoiceRef("A", "01")))
        assertEquals("A", router.route(guest, narrator).engine.id)
        assertTrue(router.route(guest.copy(guestToken = "other:守卫"), narrator).needsAssignment)
        assertTrue(router.route(guest.copy(guestToken = null), narrator).byNarrator)
    }

    @Test fun changingEngineDiscardsOnlyAutomaticAndGuestChoicesFromOtherEngines() {
        val auto = young.copy(slot = "base")
        assertTrue(route(listOf(auto), roleEngineId = "B").needsAssignment)
        assertEquals("A", route(listOf(auto)).engine.id)
        val guest = line.copy(guestToken = "once", castRoleId = null)
        val router = ReadAloudTtsRouter(emptyMap(), "B", mapOf("A" to child, "B" to adult),
            emptySet(), guests = mapOf("once" to VoiceRef("A", "01")))
        assertTrue(router.route(guest, narrator).needsAssignment)
        assertEquals("B", route(listOf(fixed), roleEngineId = "A").engine.id)
    }

    @Test fun occupiedAndMissingAreScopedToEngineAndVoiceTogether() {
        val actual = child.copy(disabledVoiceIds = listOf("other")).castingVoices()
        assertEquals(setOf(VoiceRef("A", "01")), actual.keys)
        assertTrue(child.copy(enabled = false).castingVoices().isEmpty())
        val key = RoleVoiceKey(7, "child")
        val pending = listOf(young.copy(pending = true)).roleBindings()
        assertFalse(pending.needsAssignment(key))
        assertTrue(pending.needsAssignment(key, replaceAuto = true))
        assertFalse(listOf(fixed.copy(pending = true)).roleBindings().needsAssignment(key, replaceAuto = true))
    }
}
