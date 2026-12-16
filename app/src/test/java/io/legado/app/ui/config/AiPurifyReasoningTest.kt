package io.legado.app.ui.config

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import io.legado.app.R
import io.legado.app.help.ai.AiBuiltinFeature
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.AiModel
import io.legado.app.help.ai.AiModelInfo
import io.legado.app.help.ai.AiModelModality
import io.legado.app.help.ai.AiModelSelection
import io.legado.app.help.ai.AiModelValue
import io.legado.app.help.ai.AiProviderSetting
import io.legado.app.help.ai.AiProviderStore
import io.legado.app.help.ai.AiProviderType
import io.legado.app.help.ai.AiPurifyHelper
import io.legado.app.help.ai.AiPurifyInput
import io.legado.app.help.ai.aiBuiltinModels
import io.legado.app.help.ai.isPurifyReviewRequest
import io.legado.app.help.ai.modelConfigurationKey
import io.legado.app.help.ai.withFetchedModels
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AiPurifyReasoningTest {
    @Test
    fun sharedPreferenceFollowsActualModelForBothPurificationRequests() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>().also { it.injectAsAppCtx() }
        val auto = app.getString(R.string.ai_reasoning_level_auto)
        val requests = LinkedBlockingQueue<JsonObject>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val body = JsonParser.parseString(exchange.requestBody.bufferedReader().use { it.readText() }).asJsonObject
            requests.add(body)
            val reply = when {
                exchange.requestURI.path.endsWith("/responses") ->
                    """{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"{\"rules\":[]}"}]}]}"""
                body.isPurifyReviewRequest() ->
                    """{"choices":[{"message":{"role":"assistant","content":"{\"additional\":[]}"},"finish_reason":"stop"}]}"""
                else ->
                    """{"choices":[{"message":{"role":"assistant","content":"{\"rules\":[]}"},"finish_reason":"stop"}]}"""
            }.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, reply.size.toLong())
            exchange.responseBody.use { it.write(reply) }
        }
        server.start()
        try {
            fun provider(id: String, responses: Boolean, efforts: List<String>): AiProviderSetting {
                val base = AiProviderSetting(
                    id = id, name = id, builtIn = false, type = AiProviderType.OPENAI,
                    baseUrl = "http://127.0.0.1:${server.address.port}", apiKey = "fixture",
                    useResponsesApi = responses, responsesApiPath = "/responses", effortParam = "reasoning_effort",
                )
                val model = AiModel(
                    id = "same-model", inputModalities = listOf(AiModelModality.TEXT),
                    outputModalities = listOf(AiModelModality.TEXT),
                    modelInfo = AiModelInfo(
                        endpoint = base.modelConfigurationKey(), toolCalling = AiModelValue(true), reasoning = AiModelValue(true),
                        canDisableThinking = AiModelValue(false), effortLevels = AiModelValue(efforts),
                    ),
                )
                return base.withFetchedModels(listOf(model))
            }
            val a = provider("fixture_a", true, listOf("low", "xhigh", "max"))
            val b = provider("fixture_b", false, listOf("low", "high"))
            AiProviderStore.saveProviders(listOf(a, b))
            aiBuiltinModels.saveDefault(AiModelSelection(a.id, a.models.single().id))
            aiBuiltinModels.saveOverride(AiBuiltinFeature.PURIFY, null)
            AiConfig.saveAssistantModelReasoning(a, a.models.single(), "low")

            fun picker(provider: AiProviderSetting) = provider.reasoningPicker(provider.models.single(), AiBuiltinFeature.PURIFY)
            fun purifyWithOverride() = AiConfig.savePurifyModel(b.id, b.models.single().id)
            fun followDefault() = aiBuiltinModels.saveOverride(AiBuiltinFeature.PURIFY, null)
            val assistant = AiAssistantConfigUi.AssistantModelOption(a, a.models.single()).reasoningPicker()
            val initial = picker(a)
            assertEquals(assistant.currentLabels(app), initial.currentLabels(app))
            assertEquals(listOf(auto, "low", "xhigh", "max"), initial.currentLabels(app))
            assertEquals(auto, initial.selectedLabel(app))
            initial.select(initial.currentLabels(app).indexOf("xhigh"))
            assertEquals("low", assistant.selectedLabel(app))
            AiPurifyHelper.purify(listOf(AiPurifyInput(1, "原句。")))
            assertEquals("xhigh", requests.remove().getAsJsonObject("reasoning").get("effort").asString)

            purifyWithOverride()
            assertEquals(auto, picker(b).selectedLabel(app))
            AiPurifyHelper.generateRuleCandidates(listOf("原句。"))
            repeat(2) { round ->
                val request = requests.remove()
                assertEquals(round == 1, request.isPurifyReviewRequest())
                assertFalse(request.has("reasoning_effort"))
            }
            assertEquals("xhigh", AiBuiltinFeature.PURIFY.reasoningChoice)
            followDefault()
            assertEquals("xhigh", picker(a).selectedLabel(app))
            AiPurifyHelper.purify(listOf(AiPurifyInput(1, "原句。")))
            assertEquals("xhigh", requests.remove().getAsJsonObject("reasoning").get("effort").asString)

            purifyWithOverride()
            val bPicker = picker(b)
            bPicker.select(bPicker.currentLabels(app).indexOf("low"))
            AiPurifyHelper.generateRuleCandidates(listOf("原句。"))
            repeat(2) { round ->
                val request = requests.remove()
                assertEquals(round == 1, request.isPurifyReviewRequest())
                assertEquals("low", request.get("reasoning_effort").asString)
            }
            followDefault()
            assertEquals("low", picker(a).selectedLabel(app))
            AiPurifyHelper.purify(listOf(AiPurifyInput(1, "原句。")))
            assertEquals("low", requests.remove().getAsJsonObject("reasoning").get("effort").asString)

            val last = picker(a)
            last.select(last.currentLabels(app).indexOf("max"))
            AiPurifyHelper.purify(listOf(AiPurifyInput(1, "原句。")))
            assertEquals("max", requests.remove().getAsJsonObject("reasoning").get("effort").asString)
            purifyWithOverride()
            val fallback = picker(b)
            assertTrue(fallback.allowReselect)
            fallback.select(fallback.selectedIndex)
            followDefault()
            assertEquals(auto, picker(a).selectedLabel(app))
            assertEquals("auto", AiBuiltinFeature.PURIFY.reasoningChoice)
            assertEquals("low", AiConfig.assistantModelReasoning(a, a.models.single()).selected)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun disabledThinkingAndBudgetAreCheckedAgainstEachNativeModel() {
        val app = ApplicationProvider.getApplicationContext<Application>().also { it.injectAsAppCtx() }
        val provider = AiProviderSetting(
            id = "native", name = "Native", builtIn = false, type = AiProviderType.GOOGLE,
            baseUrl = "https://example.invalid", apiKey = "fixture",
        )
        val flash = AiModel("gemini-2.5-flash")
        val pro = AiModel("gemini-2.5-pro")
        val off = app.getString(R.string.ai_reasoning_level_off)
        val auto = app.getString(R.string.ai_reasoning_level_auto)
        AiBuiltinFeature.PURIFY.reasoningChoice = "off"
        assertEquals(off, provider.reasoningPicker(flash, AiBuiltinFeature.PURIFY).selectedLabel(app))
        val required = provider.reasoningPicker(pro, AiBuiltinFeature.PURIFY)
        assertFalse(off in required.currentLabels(app))
        assertEquals(auto, required.selectedLabel(app))
        assertEquals("off", AiBuiltinFeature.PURIFY.reasoningChoice)
        provider.reasoningPicker(flash, AiBuiltinFeature.PURIFY).selectBudget(64)
        assertEquals(64, provider.reasoningPicker(flash, AiBuiltinFeature.PURIFY).budgetTokens)
        assertEquals(auto, provider.reasoningPicker(pro, AiBuiltinFeature.PURIFY).selectedLabel(app))
        assertEquals("budget:64", AiBuiltinFeature.PURIFY.reasoningChoice)
        assertEquals(64, provider.reasoningPicker(flash, AiBuiltinFeature.PURIFY).budgetTokens)
    }

    @Test
    fun builtinFeaturesKeepIndependentPreferencesAcrossModelsIncludingOffAndBudget() {
        val app = ApplicationProvider.getApplicationContext<Application>().also { it.injectAsAppCtx() }
        val provider = AiProviderSetting(id = "native", name = "Native", type = AiProviderType.GOOGLE,
            builtIn = false, baseUrl = "https://example.invalid", apiKey = "fixture")
        val flash = AiModel("gemini-2.5-flash")
        val pro = AiModel("gemini-2.5-pro")
        val features = AiBuiltinFeature.entries
        features.forEach { it.reasoningChoice = "auto" }
        features.forEach { feature ->
            val off = provider.reasoningPicker(flash, feature)
            off.select(off.options.indexOf("off"))
            assertEquals(AiDialMode.AUTO, provider.reasoningPicker(pro, feature).let { it.dialAt(it.selectedIndex).mode })
            val restored = provider.reasoningPicker(flash, feature)
            assertEquals(AiDialMode.OFF, restored.dialAt(restored.selectedIndex).mode)
            restored.selectBudget(64)
            assertEquals(64, provider.reasoningPicker(flash, feature).budgetTokens)
            features.filter { it != feature }.forEach { assertEquals("auto", it.reasoningChoice) }
            val reset = provider.reasoningPicker(pro, feature)
            reset.select(reset.selectedIndex)
            assertEquals(app.getString(R.string.ai_reasoning_level_auto), provider.reasoningPicker(flash, feature).selectedLabel(app))
        }
    }
}
