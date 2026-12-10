package io.legado.app.help.ai

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.constant.PreferKey
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class AiBuiltinModelPreferencesTest {
    private val preferences = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("builtin-model-test", Context.MODE_PRIVATE)
    private val models = AiBuiltinModelPreferences.reasoning { preferences }
    private val shared = AiModelSelection("shared-provider", "shared-model")
    private val replacement = AiModelSelection("other-provider", "other-model")
    private val custom = AiModelSelection("custom-provider", "custom-model")

    @Test
    fun existingFeatureChoicesOverrideTheSharedDefault() {
        preferences.edit {
            putString(PreferKey.aiPurifyProviderId, custom.providerId)
            putString(PreferKey.aiPurifyModelId, custom.modelId)
        }
        assertNull(models.selection(AiBuiltinFeature.CHARACTER_CARD))

        models.saveDefault(shared)
        models.saveDefault(replacement)

        assertEquals(custom, models.selection(AiBuiltinFeature.PURIFY))
        assertEquals(replacement, models.selection(AiBuiltinFeature.CHARACTER_CARD))
        assertEquals(replacement, models.selection(AiBuiltinFeature.READ_ALOUD))
        assertEquals(replacement, models.selection(AiBuiltinFeature.SCENE_ILLUSTRATION))

        models.saveOverride(AiBuiltinFeature.PURIFY, null)
        assertEquals(replacement, models.selection(AiBuiltinFeature.PURIFY))
    }

    @Test
    fun bulkFollowAndUndoPreserveOtherSettingsAndLaterOverrides() {
        preferences.edit {
            putString(PreferKey.aiPurifyReasoningLevel, "high")
            putString(PreferKey.aiCharacterCardReasoningLevel, "low")
            putString(PreferKey.aiReadAloudStoryboardReasoningLevel, "medium")
            putString(PreferKey.aiSceneIllustrationReasoningLevel, "low")
            putString(PreferKey.aiAssistantProviderId, "assistant-provider")
            putString(PreferKey.aiAssistantModelId, "assistant-model")
        }
        models.saveDefault(shared)
        models.saveOverride(AiBuiltinFeature.PURIFY, custom)
        models.saveOverride(AiBuiltinFeature.CHARACTER_CARD, custom)

        val previous = models.followDefaultForAll()
        assertEquals(2, previous.size)
        AiBuiltinFeature.entries.forEach { assertEquals(shared, models.selection(it)) }

        models.saveOverride(AiBuiltinFeature.PURIFY, replacement)
        models.restoreOverrides(previous)
        assertEquals(replacement, models.selection(AiBuiltinFeature.PURIFY))
        assertEquals(custom, models.selection(AiBuiltinFeature.CHARACTER_CARD))
        assertEquals("high", preferences.getString(PreferKey.aiPurifyReasoningLevel, null))
        assertEquals("low", preferences.getString(PreferKey.aiCharacterCardReasoningLevel, null))
        assertEquals("medium", preferences.getString(PreferKey.aiReadAloudStoryboardReasoningLevel, null))
        assertEquals("low", preferences.getString(PreferKey.aiSceneIllustrationReasoningLevel, null))
        assertEquals("assistant-provider", preferences.getString(PreferKey.aiAssistantProviderId, null))
        assertEquals("assistant-model", preferences.getString(PreferKey.aiAssistantModelId, null))
    }

    @Test
    fun imageDefaultsReuseTheSavedModelAndOverridesStayIndependent() {
        preferences.edit {
            putString(PreferKey.aiImageGenerationProviderId, shared.providerId)
            putString(PreferKey.aiImageGenerationModelId, shared.modelId)
        }
        val images = AiBuiltinModelPreferences.image { preferences }
        models.saveDefault(replacement)
        images.saveOverride(AiBuiltinImageFeature.SCENE_ILLUSTRATION, custom)

        assertEquals(shared, images.selection(AiBuiltinImageFeature.CHARACTER_CARD))
        assertEquals(custom, images.selection(AiBuiltinImageFeature.SCENE_ILLUSTRATION))
        assertEquals(replacement, models.selection(AiBuiltinFeature.SCENE_ILLUSTRATION))

        val previous = images.followDefaultForAll()
        assertEquals(shared, images.selection(AiBuiltinImageFeature.SCENE_ILLUSTRATION))
        images.restoreOverrides(previous)
        assertEquals(custom, images.selection(AiBuiltinImageFeature.SCENE_ILLUSTRATION))
    }
}
