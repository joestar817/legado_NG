package io.legado.app.ui.config

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.help.ai.AiBuiltinFeature
import io.legado.app.help.ai.AiBuiltinImageFeature
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.AiImageGenerationClient
import io.legado.app.help.ai.AiModel
import io.legado.app.help.ai.AiModelInfo
import io.legado.app.help.ai.AiModelSelection
import io.legado.app.help.ai.AiModelType
import io.legado.app.help.ai.AiModelValue
import io.legado.app.help.ai.AiProviderSetting
import io.legado.app.help.ai.AiProviderStore
import io.legado.app.help.ai.AiProviderType
import io.legado.app.help.ai.AiTextParams
import io.legado.app.help.ai.modelConfigurationKey
import io.legado.app.help.ai.saveBuiltinTextModel
import io.legado.app.help.ai.selectedTextModel
import io.legado.app.help.ai.withFetchedModels
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h720dp", application = InterfaceFontTestApplication::class)
class AiBuiltinModelSummaryTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun selectingAndFollowingTheDefaultKeepsTheRememberedDepth() {
        verifyBuiltinModelNamesAndDepth(ApplicationProvider.getApplicationContext())
    }

    @Test
    fun longNameUsesOneLineInTheOverviewAndPurificationSettings() {
        val name = "DeepSeek-V4.1-Flash " + "自定义显示名称".repeat(8)
        val details = mutableStateOf(false)
        val title = ApplicationProvider.getApplicationContext<Context>().getString(R.string.ai_purify)
        val theme = NgThemeResolver.resolve(NgLegacyThemeInput(
            primaryColor = 0xffeef1ff.toInt(), accentColor = 0xff38608f.toInt(),
            backgroundColor = -1, bottomBackground = -1, errorColor = 0xffb3261e.toInt(), isDark = false, isEInk = true,
        ))
        compose.setContent {
            NgAppTheme(snapshot = theme, updateSystemBars = false) {
                if (details.value) {
                    AiPurifyModelSettingsScreen(AiPurifyModelSettingsScreenState(modelSummary = name)) {}
                } else {
                    AiBuiltinModelSettingsScreen(
                        AiBuiltinModelSettingsState(featureSummaries = mapOf(AiBuiltinFeature.PURIFY to name)),
                        onSelectDefault = {}, onSelectDefaultImage = {},
                        onOpenFeature = { details.value = it == AiBuiltinFeature.PURIFY },
                    )
                }
            }
        }
        fun assertOneLine() {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(name, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals(1, layouts.single().lineCount)
            assertTrue(layouts.single().isLineEllipsized(0))
        }
        assertOneLine()
        compose.onNodeWithText(title).performClick()
        assertOneLine()
    }
}

internal fun verifyBuiltinModelNamesAndDepth(context: Context) {
    val provider = AiProviderSetting(
        id = "model-summary-fixture", name = "WorkBuddy", builtIn = false, type = AiProviderType.OPENAI,
        apiKey = "fixture", baseUrl = "https://example.invalid/v1", effortParam = "reasoning_effort",
    )
    fun model(id: String, name: String, efforts: List<String>) = AiModel(
        id = id, displayName = name,
        modelInfo = AiModelInfo(
            endpoint = provider.modelConfigurationKey(),
            inputModalities = AiModelValue(listOf("text")), outputModalities = AiModelValue(listOf("text")),
            toolCalling = AiModelValue(true), reasoning = AiModelValue(true), effortLevels = AiModelValue(efforts),
        ),
    )
    val rich = model("custom-rich", "DeepSeek-V4.1-Flash", listOf("low", "high"))
    val limited = model("custom-limited", "默认测试模型", listOf("low"))
    val image = AiModel(
        id = "fixture/portrait-v1", type = AiModelType.IMAGE,
        modelInfo = AiModelInfo(
            endpoint = provider.modelConfigurationKey(),
            inputModalities = AiModelValue(listOf("text")), outputModalities = AiModelValue(listOf("image")),
        ),
    )
    AiProviderStore.saveProvider(provider.withFetchedModels(listOf(rich, limited, image)))
    val providers = AiProviderStore.providers()
    val custom = AiModelSelection(provider.id, rich.id)
    saveBuiltinTextModel(null, AiModelSelection(provider.id, limited.id)).requireModel()
    check(context.builtinDefaultModelSummary(providers) == limited.displayName)
    check(AiConfig.saveAssistantModel(provider.id, rich.id))
    check(AiAssistantConfigUi.selectedModelLabel(providers) == rich.displayName)
    for (feature in AiBuiltinImageFeature.entries) {
        check(AiConfig.saveImageGenerationModel(feature, AiModelSelection(provider.id, image.id)))
        check(context.imageGenerationModelSummary(providers, feature) == "portrait-v1")
        check(AiImageGenerationClient.targetFor(feature)?.modelName == "portrait-v1")
    }

    for (feature in listOf(AiBuiltinFeature.PURIFY, AiBuiltinFeature.CHARACTER_CARD)) {
        fun assertState(summary: String, displayedDepth: String, requestEffort: String?) {
            check(context.builtinFeatureModelSummary(feature, providers) == summary)
            check(context.builtinModelSettingsState(providers).featureSummaries[feature] == summary)
            check(context.builtinReasoningSetting(feature, providers).summary == displayedDepth)
            check(feature.reasoningChoice == "high")
            val target = feature.selectedTextModel(providers).requireModel()
            check(target.withReasoning(feature.reasoningChoice, AiTextParams()).reasoningEffort == requestEffort)
        }
        saveBuiltinTextModel(feature, custom).requireModel()
        val picker = checkNotNull(feature.reasoningPicker(providers))
        picker.select(picker.options.indexOf("high"))
        assertState(rich.displayName, "high", "high")

        saveBuiltinTextModel(feature, null).requireModel()
        assertState(context.getString(R.string.ai_builtin_follow_default), context.getString(R.string.ai_reasoning_level_auto), null)

        saveBuiltinTextModel(feature, custom).requireModel()
        assertState(rich.displayName, "high", "high")
    }
}
