package io.legado.app.ui.config

import android.app.Application
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.AiModel
import io.legado.app.help.ai.AiModelInfo
import io.legado.app.help.ai.AiModelModality
import io.legado.app.help.ai.AiModelValue
import io.legado.app.help.ai.AiProviderSetting
import io.legado.app.help.ai.AiProviderStore
import io.legado.app.help.ai.AiProviderType
import io.legado.app.help.ai.modelConfigurationKey
import io.legado.app.help.ai.withFetchedModels
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h780dp", application = InterfaceFontTestApplication::class)
class AiChatReasoningGaugeTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun choosingAnEffortInTheChatSheetUpdatesTheComposerButton() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val base = AiProviderSetting(id = "test-chat-dial", name = "Test", type = AiProviderType.OPENAI,
            builtIn = false, baseUrl = "http://127.0.0.1:1", apiKey = "fixture", effortParam = "reasoning_effort")
        val model = AiModel("test-model", inputModalities = listOf(AiModelModality.TEXT),
            outputModalities = listOf(AiModelModality.TEXT), modelInfo = AiModelInfo(
                endpoint = base.modelConfigurationKey(), reasoning = AiModelValue(true),
                canDisableThinking = AiModelValue(false), effortLevels = AiModelValue(listOf("low", "high")),
            ))
        val provider = base.withFetchedModels(listOf(model))
        AiProviderStore.saveProviders(listOf(provider))
        assertTrue(AiConfig.saveAssistantModel(provider.id, model.id))
        AiConfig.saveAssistantModelReasoning(provider, model, "low")
        ActivityScenario.launch<AiChatActivity>(Intent(context, AiChatActivity::class.java)).use {
            val button = compose.onNodeWithContentDescription(context.getString(R.string.ai_assistant_reasoning_level))
            button.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "low")).performClick()
            compose.onNodeWithText("low").assertIsDisplayed()
            compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
                .performSemanticsAction(SemanticsActions.SetProgress) { set -> set(2f) }
            compose.onNodeWithText("high").assertIsDisplayed()
            Espresso.pressBack()
            button.assertIsDisplayed().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "high"))
            assertEquals("high", AiConfig.assistantModelReasoning(provider, model).selected)
        }
    }
}
