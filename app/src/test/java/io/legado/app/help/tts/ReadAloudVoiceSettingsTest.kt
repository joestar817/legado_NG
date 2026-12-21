package io.legado.app.help.tts

import io.legado.app.data.entities.TtsReadingProfile
import io.legado.app.data.entities.VoiceRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ReadAloudVoiceSettingsTest {
    private fun engine(id: String) = TtsEngineSetting(
        id = id, name = id, type = TtsEngineType.SCRIPT,
        voices = listOf(TtsVoice("01", "甲"), TtsVoice("02", "乙"))
    )

    private val engines = listOf(engine("A"), engine("B"), engine("N"))
    private val defaults = TtsReadingProfile("", "A", "01", "N", "02", "B")
    private val book = TtsReadingProfile("book")

    @Test
    fun emptyProfilesResolveTheNamedSpeakersByEngineAndVoiceId() {
        val next = engine("next_edge_proxy").copy(voices = listOf(TtsVoice("zh-CN-YunxiNeural", "云希")))
        val fish = engine("local_fish_userkey_all_v1").copy(
            voices = listOf(TtsVoice("c787a9ed111c4bd981e4a92ee852deed", "说书先生"))
        )
        val state = ReadingVoiceSettings(book, TtsReadingProfile(""))
        val available = listOf(next.copy(id = "other"), fish.copy(id = "duplicate"), fish, next)
        assertEquals(next.id, state.playback(false, available).engine?.id)
        assertEquals("云希", state.playback(false, available).engine?.activeVoice()?.name)
        assertEquals(fish.id, state.roleEngine(available)?.id)
        assertEquals(fish.id, state.playback(true, available).engine?.id)
        assertEquals("说书先生", state.playback(true, available).engine?.activeVoice()?.name)
        assertNull(state.playback(true, available.filterNot { it.id == fish.id }).engine)
        assertNull(state.playback(false, available.filterNot { it.id == next.id }).engine)
        assertNull(state.playback(true, listOf(fish.copy(disabledVoiceIds = listOf(fish.voices.first().id)))).engine)
    }

    @Test
    fun changingTheAutomaticEngineNeverReplacesAnIndependentNarrator() {
        val state = ReadingVoiceSettings(book.copy(roleEngine = "A"), defaults)
        assertEquals("A", state.roleEngine(engines)?.id)
        assertEquals("N", state.playback(true, engines).engine?.id)
        assertEquals(true, state.followsDefault(VoiceUse.NARRATOR))
        assertEquals(false, state.followsDefault(null))
        val next = state.copy(defaults = defaults.copy(roleEngine = "N", narratorEngine = "B"))
        assertEquals("A", next.roleEngine(engines)?.id)
        assertEquals("B", next.playback(true, engines).engine?.id)
        assertEquals("N", next.copy(local = book).roleEngine(engines)?.id)
    }

    @Test
    fun newBooksUseTheSelectedEngineWithoutConfirmation() {
        val state = ReadingVoiceSettings(book, defaults)
        assertEquals("A", state.playback(false, engines).engine?.id)
        assertEquals("N", state.playback(true, engines).engine?.id)
        assertEquals("02", state.playback(true, engines).engine?.activeVoiceId)
        assertEquals(setOf(VoiceRef("B", "01"), VoiceRef("B", "02")),
            state.roleEngine(engines)?.castingVoices()?.keys)
    }

    @Test
    fun matchingExplicitChoiceRemainsPinnedWhenDefaultsChange() {
        val local = book.copy(roleEngine = "B", narratorEngine = "N", narratorVoice = "02")
        val changed = ReadingVoiceSettings(local, defaults.copy(singleVoice = "02", roleEngine = "A",
            narratorEngine = "B", narratorVoice = "01"))
        assertEquals("B", changed.roleEngineId)
        assertEquals(VoiceSelection("N", "02"), changed.choice(VoiceUse.NARRATOR))
        assertEquals(VoiceSelection("A", "02"), changed.choice(VoiceUse.SINGLE))
        assertEquals("A", changed.copy(local = book).roleEngineId)
    }

    @Test
    fun singleAndNarratorNeverRequireMembershipOfTheRoleEngine() {
        val system = engine("system").copy(type = TtsEngineType.SYSTEM)
        val local = book.copy(singleEngine = system.id)
        val state = ReadingVoiceSettings(local, defaults)
        assertEquals(system.id, state.playback(false, engines + system).engine?.id)
        assertNull(VoiceSelection(system.id, null).resolve(engines + system, VoiceUse.NARRATOR))
        assertNull(state.copy(local = book.copy(roleEngine = system.id)).roleEngine(engines + system))
        assertNull(state.copy(defaults = defaults.copy(roleEngine = null)).playback(false, engines + system).error)
        assertNotNull(state.copy(defaults = defaults.copy(roleEngine = null)).playback(true, engines).error)
    }

    @Test
    fun disabledOrEmptyExplicitEngineDoesNotFallBackToAnother() {
        val state = ReadingVoiceSettings(book.copy(roleEngine = "A"), defaults)
        val other = engines.drop(1)
        assertNotNull(state.playback(true, other).error)
        assertNotNull(state.playback(true, other + engine("A").copy(enabled = false)).error)
        assertNotNull(state.playback(true, other + engine("A").copy(disabledVoiceIds = listOf("01", "02"))).error)
        assertNull(state.playback(true, engines).error)
        assertNotNull(state.copy(local = book.copy(narratorVoice = "gone", narratorEngine = "A"))
            .playback(true, engines).error)
    }
}
