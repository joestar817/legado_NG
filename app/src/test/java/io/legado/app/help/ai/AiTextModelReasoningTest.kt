package io.legado.app.help.ai

import com.google.gson.JsonParser
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiTextModelReasoningTest {
    private val request = AiTextParams(maxTokens = 1600, networkLogSource = "fixture")

    @Test fun workBuddySwitchIsScopedToTheAccountAndManualEffortSettingsAreIndependent() {
        val account = AiDefaultProviders.all().single { it.isWorkBuddyAccountProvider() }
        val custom = account.copy(builtIn = false, baseUrl = "https://example.invalid", chatCompletionsPath = "/chat/completions")
        for (id in listOf("hy4flash-free", "Hy4-Flash", "hy4", "HY4-STD")) {
            val model = AiModel(id, modelSettings = AiModelSettings(account.modelConfigurationKey(), reasoningEffort = "high"))
            val target = AiTextModel(account, model)
            val off = checkNotNull(target.withoutReasoning(request))
            assertEquals(AiReasoningProtocol.THINKING, off.assistantReasoningProtocol)
            assertEquals(off, target.withReasoning("off", request))
            assertEquals("high", model.modelSettings?.reasoningEffort)
            assertNull(AiTextModel(custom, model).withoutReasoning(request))
        }
        val hy4 = AiModel("hy4flash-free", modelSettings = AiModelSettings(
            account.modelConfigurationKey(), capabilityOverrides = setOf(AiModelCapabilityField.REASONING),
        ))
        assertFalse(account.modelReasoning(hy4).supported)
        assertTrue(checkNotNull(AiTextModel(account, hy4).withoutReasoning(request)).disableThinking)
    }

    @Test fun aConfirmedPlainModelCanRunWhileMissingOrStaleCapabilitiesCannotAuthorizeOff() {
        val provider = AiDefaultProviders.all().single { it.id == "openai" }
        val high = request.copy(enableThinking = true, reasoningEffort = "high", assistantReasoningMaxTokens = 256)
        val plain = checkNotNull(AiTextModel(provider, AiModel("gpt-4.1")).withoutReasoning(high))
        assertEquals(request, plain)
        val proxy = provider.copy(id = "custom", builtIn = false, baseUrl = "https://example.invalid")
        val model = AiModel("gpt-4.1", modelInfo = AiModelInfo(proxy.modelConfigurationKey(), reasoning = AiModelValue(false)))
        assertEquals(request, AiTextModel(proxy, model).withoutReasoning(high))
        assertNull(AiTextModel(proxy.copy(catalogRefreshRequired = true), model).withoutReasoning(high))
        assertNull(AiTextModel(proxy.copy(baseUrl = "https://other.invalid"), model).withoutReasoning(high))
    }

    @Test fun disablingUsesTheModelsActualInterfaceAndTheSameMetadataAsTheEncoder() {
        val provider = AiProviderSetting(
            id = "local", name = "Local", baseUrl = "https://example.invalid/v1", type = AiProviderType.OPENAI,
            builtIn = false, thinkingParam = "custom_switch", useResponsesApi = false,
        )
        val model = AiModel("local-chat", modelSettings = AiModelSettings(provider.modelConfigurationKey()))
        val off = checkNotNull(AiTextModel(provider, model).withoutReasoning(request))
        val wire = AiChatClient().buildRequestBody(provider, model, emptyList(), emptyList(), off, false)
        assertEquals("disabled", wire.getAsJsonObject("custom_switch").get("type").asString)
        val responses = model.copy(modelSettings = model.modelSettings!!.copy(interfacePreference = AiModelInterfacePreference.RESPONSES))
        assertNull(AiTextModel(provider, responses).withoutReasoning(request))
        assertFalse(provider.modelReasoning(responses).canDisable)

        val account = AiDefaultProviders.all().single { it.isChatGptSubscription() }
        val info = AiModelInfo(account.modelConfigurationKey(), effortLevels = AiModelValue(listOf("none", "high")))
        val chosen = AiModel("account-model", modelInfo = info)
        val subscriptionOff = checkNotNull(AiTextModel(account, chosen).withoutReasoning(request))
        val codec = AiOpenAiResponsesCodec(account, chosen.id, "/responses", chatGptAccessToken = "fixture",
            modelInfo = account.reasoningCatalogInfo(chosen))
        val body = Buffer().also { codec.request(emptyList(), emptyList(), subscriptionOff, true, null).body!!.writeTo(it) }.readUtf8()
        assertEquals("none", JsonParser.parseString(body).asJsonObject.getAsJsonObject("reasoning").get("effort").asString)
        val noOff = chosen.copy(modelInfo = info.copy(effortLevels = AiModelValue(listOf("high")), canDisableThinking = AiModelValue(true)))
        assertNull(AiTextModel(account, noOff).withoutReasoning(request))
        assertNull(AiTextModel(account.copy(chatGptAccountId = "other"), chosen).withoutReasoning(request))
        val saved = account.copy(models = listOf(chosen))
        assertEquals(subscriptionOff, AiTextModel(saved, AiModel(chosen.id)).withoutReasoning(request))
        val unlisted = AiTextModel(account, AiModel("gpt-6-luna"))
        assertNull(unlisted.withoutReasoning(request))
        assertNull(unlisted.withReasoning("high", request).reasoningEffort)
    }

    @Test fun mandatoryAndUnverifiedThinkingModesCannotBeUsedForExtraction() {
        val gemini = AiDefaultProviders.all().single { it.id == "gemini" }
        assertNull(AiTextModel(gemini, AiModel("gemini-2.5-pro")).withoutReasoning(AiTextParams(maxTokens = 1600)))
        assertNull(AiTextModel(gemini, AiModel("unknown")).withoutReasoning(AiTextParams(maxTokens = 1600)))
        val flash = checkNotNull(AiTextModel(gemini, AiModel("gemini-2.5-flash")).withoutReasoning(AiTextParams(maxTokens = 1600)))
        assertTrue(flash.disableThinking)
        assertFalse(flash.enableThinking)
    }

    @Test fun hy4PortraitExtractionSendsAnExplicitThinkingSwitchOnTheActualWireBody() {
        val provider = AiDefaultProviders.all().single { it.id == "workbuddy" }
        val model = AiModel("hy4flash-free")
        val params = checkNotNull(AiTextModel(provider, model).withoutReasoning(AiTextParams(maxTokens = 4096)))
        val body = AiChatClient().buildRequestBody(provider, model, emptyList(), emptyList(), params, true)
        assertEquals("disabled", body.getAsJsonObject("thinking").get("type").asString)
        assertEquals(4096, body.get("max_tokens").asInt)
    }

    @Test fun nativeAndResponsesRequestsOverrideHighReasoningAtTheWire() {
        fun body(request: Request) = JsonParser.parseString(Buffer().apply {
            checkNotNull(request.body).writeTo(this)
        }.readUtf8()).asJsonObject
        for ((id, modelId) in listOf("gemini" to "gemini-2.5-flash", "claude" to "claude-sonnet-4-5", "openai" to "gpt-5.4")) {
            val provider = AiDefaultProviders.all().single { it.id == id }.copy(apiKey = "fixture")
            val model = AiModel(modelId, modelSettings = AiModelSettings(
                catalogEndpoint = provider.modelConfigurationKey(), reasoningEffort = "high",
            ))
            val params = checkNotNull(AiTextModel(provider, model).withoutReasoning(AiTextParams(maxTokens = 1600)))
            val codec = when (id) {
                "gemini" -> AiGeminiContentCodec(provider, modelId)
                "claude" -> AiClaudeMessagesCodec(provider, modelId)
                else -> AiOpenAiResponsesCodec(provider, modelId, "/responses")
            }
            val wire = body(codec.request(emptyList(), emptyList(), params, false, null))
            when (id) {
                "gemini" -> assertEquals(0, wire.getAsJsonObject("generationConfig").getAsJsonObject("thinkingConfig").get("thinkingBudget").asInt)
                "claude" -> assertEquals("disabled", wire.getAsJsonObject("thinking").get("type").asString)
                else -> assertEquals("none", wire.getAsJsonObject("reasoning").get("effort").asString)
            }
        }
    }
}
