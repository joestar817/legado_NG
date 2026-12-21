package io.legado.app.help.tts

import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.data.entities.BookCharacterTtsBinding.Slot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookTtsBindingPolicyTest {
    private val base = RoleVoiceKey(42, Slot.BASE)
    private val child = RoleVoiceKey(42, "child")
    private val fixed = RoleVoiceKey(42, Slot.ALL)
    private val auto = BookCharacterTtsBinding.castRole("book", 42).copy(
        engineId = "engine", voiceId = "voice-a", slot = Slot.BASE,
        bindingMode = BookCharacterTtsBinding.BindingMode.AUTO
    )

    @Test
    fun playbackOnlyFillsEmptySlotsAndRespectsWholeBookChoice() {
        val bindings = mutableMapOf(base to auto)
        assertFalse(bindings.needsAssignment(base))
        assertTrue(bindings.needsAssignment(child))
        assertTrue(bindings.needsAssignment(base, replaceAuto = true))
        bindings[child] = auto.copy(slot = "child", voiceId = null, autoEvidenceSignature = "checked")
        assertTrue(bindings.needsAssignment(child))
        for (mode in listOf("manual", "inherit")) {
            bindings[fixed] = auto.copy(slot = Slot.ALL, bindingMode = mode, voiceId = null)
            assertFalse(bindings.needsAssignment(child))
            assertFalse(bindings.needsAssignment(base, replaceAuto = true))
        }
        bindings.remove(fixed)
        assertFalse(bindings.needsAssignment(base))
        assertTrue(bindings.needsAssignment(child))
    }

    @Test
    fun confidenceAndCatalogRefreshAffectDisplayWithoutReplacingTheSavedVoice() {
        val provisional = auto.copy(autoConfidence = 0.52f)
        assertEquals(BookTtsBindingPolicy.AutoState.PENDING, BookTtsBindingPolicy.autoState(provisional, emptySet()))
        assertEquals(BookTtsBindingPolicy.AutoState.PROVISIONAL, BookTtsBindingPolicy.autoState(provisional, setOf("voice-a")))
        assertEquals(BookTtsBindingPolicy.AutoState.STABLE, BookTtsBindingPolicy.autoState(auto, setOf("voice-a")))
        assertFalse(mapOf(base to provisional).needsAssignment(base))
    }
}
