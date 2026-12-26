package io.legado.app.ui.book.character

import io.legado.app.R
import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.help.ai.VoiceStageStore
import io.legado.app.ui.config.TtsVoiceCategory
import io.legado.app.data.dao.BookCharacterDao.ActiveVoiceStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Test

class BookCharacterVoiceTest {
    @Test
    fun baseStageUsesOriginalAgeThenExistingVoiceCategoryThenOriginalVoice() {
        assertEquals(RoleVoiceStageLabel(R.string.character_tts_stage_child, 0),
            roleVoiceStageLabel("base", "child", TtsVoiceCategory.YOUNG_MALE))
        assertEquals(RoleVoiceStageLabel(R.string.character_tts_stage_teen, 1),
            roleVoiceStageLabel("teen", "child", TtsVoiceCategory.BOY))
        assertEquals(RoleVoiceStageLabel(R.string.tts_group_boy, 0),
            roleVoiceStageLabel("base", null, TtsVoiceCategory.BOY))
        assertEquals(RoleVoiceStageLabel(R.string.tts_group_system, 5),
            roleVoiceStageLabel("base", null, TtsVoiceCategory.SYSTEM))
        assertEquals(RoleVoiceStageLabel(R.string.character_tts_stage_base, 6),
            roleVoiceStageLabel("base", null, TtsVoiceCategory.UNSPECIFIED))
    }

    @Test
    fun originalStageReferencesIgnoreUnknownAndConflictingSources() {
        val first = """{"references":{"7":"child","8":"young_adult","9":""},"pending":[]}"""
        val second = """{"references":{"7":"child","8":"middle_aged","9":"teen"},"pending":[]}"""
        assertEquals(mapOf(7L to "child", 9L to "teen"),
            VoiceStageStore.originalReferenceBands(listOf(first, second)))
    }

    @Test
    fun rosterDoesNotPickOneAgeAsTheWholeBookVoice() {
        val role = BookCharacterTtsBinding.castRole("book", 7).copy(
            engineId = "engine", voiceId = "adult", bindingMode = "auto", slot = "young_adult"
        )
        val child = role.copy(slot = "child", voiceId = "child")
        val fixed = role.copy(slot = "all", bindingMode = "manual", voiceId = "fixed")
        val rows = listOf(child, role, role.copy(slot = "middle_aged"), role.copy(engineId = "other", slot = "older_adult"))
        val active = rows.map { ActiveVoiceStage(it.targetId, it.slot) }.toSet()
        val all = rows.roleVoiceSummaries(true, "engine", active).getValue(7L)
        assertNull(all.binding)
        assertEquals(2, all.voiceCount)
        assertEquals("other", rows.roleVoiceSummaries(true, "other", active).getValue(7L).binding?.engineId)
        assertNull(rows.roleVoiceSummaries(true, null, active)[7L])
        assertEquals(fixed, (rows + fixed).roleVoiceSummaries(true, "other", active).getValue(7L).binding)
        assertNull(rows.roleVoiceSummaries(false, "engine", active)[7L])
        assertEquals(role, listOf(role).roleVoiceSummaries(true, "engine", active).getValue(7L).binding)
    }

    @Test
    fun oldAutomaticStageIsNotDisplayedUntilReferencedByTrustedTimeline() {
        val base = BookCharacterTtsBinding.castRole("book", 7L).copy(engineId = "engine", voiceId = "base", bindingMode = "auto", slot = "base")
        val stale = base.copy(slot = "young_adult", voiceId = "old")
        val rows = listOf(base, stale)
        assertEquals(base, rows.roleVoiceSummaries(true, "engine", emptySet()).getValue(7L).binding)
        assertEquals(2, rows.roleVoiceSummaries(true, "engine", setOf(ActiveVoiceStage(7L, "young_adult"))).getValue(7L).voiceCount)
        assertEquals(2, listOf(base, stale.copy(bindingMode = "manual")).roleVoiceSummaries(true, "engine", emptySet()).getValue(7L).voiceCount)
        assertEquals(base, rows.roleVoiceSummaries(true, "engine", setOf(ActiveVoiceStage(8L, "young_adult"))).getValue(7L).binding)
    }

    @Test
    fun replacingVoiceKeepsRoleIdentityAndExistingSettings() {
        val current = BookCharacterTtsBinding.castRole("book", 12L).copy(
            engineId = "engine",
            voiceId = "old",
            bindingMode = BookCharacterTtsBinding.BindingMode.AUTO,
            slot = "child",
            emotionStyleMapJson = """{"calm":"gentle"}""",
            createdAt = 10L,
            updatedAt = 20L,
        )

        val updated = current.withSelectedVoice(
            "engine", "new", BookCharacterTtsBinding.BindingMode.MANUAL, now = 30L,
        )

        assertEquals(
            current.copy(voiceId = "new", bindingMode = BookCharacterTtsBinding.BindingMode.MANUAL,
                updatedAt = 30L, slot = BookCharacterTtsBinding.Slot.ALL),
            updated,
        )
        assertNotSame(current, updated)
        assertEquals("old", current.voiceId)
    }

    @Test
    fun choosingNarratorKeepsTheRoleWithoutCopyingAConcreteVoice() {
        val current = BookCharacterTtsBinding.castRole("book", 12L).copy(
            engineId = "engine",
            voiceId = "old",
            createdAt = 0L,
        )

        val updated = current.withSelectedVoice(
            "engine", null, BookCharacterTtsBinding.BindingMode.INHERIT, now = 30L,
        )

        assertEquals(current.targetId, updated.targetId)
        assertEquals(BookCharacterTtsBinding.BindingMode.INHERIT, updated.bindingMode)
        assertEquals(30L, updated.createdAt)
        assertEquals(30L, updated.updatedAt)
        assertNull(updated.voiceId)
    }
}
