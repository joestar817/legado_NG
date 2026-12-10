package io.legado.app.help.ai

import com.google.gson.Gson
import io.legado.app.ui.config.AiProviderHelpDocuments
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class AiAgnesRouteTest {
    private val main = "https://apihub.agnes-ai.com/v1"
    private val backup = "https://apihub.agnes-ai.cn/v1"
    private val preset = AiDefaultProviders.all().single { it.id == AiDefaultProviders.AGNES_ID }
    private val keyed = preset.copy(apiKey = "international-fixture").withRequestConfiguration(null)

    @Test
    fun switchingBothWaysPreservesKeyCatalogModelEditsAndSelection() {
        val source = keyed.modelConfigurationKey()
        val text = AiModelRegistry.enrich(AiModel("agnes-3.0-flash")).copy(displayName = "My model",
            modelSettings = AiModelSettings(source, referenceContextWindowTokens = 24_000))
        val picture = AiModelRegistry.enrich(AiModel("agnes-image-2.5-flash"))
        val manual = AiModel("private-model", manualModelEndpoint = source)
        val original = keyed.withFetchedModels(listOf(text, picture)).let {
            it.copy(models = listOf(text, picture, manual), availableModelIds = listOf(text.id, picture.id), model = text.id)
        }
        assertEquals(main, original.baseUrl)
        assertEquals(listOf(main, backup), original.baseUrlOptions().map { it.baseUrl })
        val alternate = original.copy(baseUrl = backup).withRequestConfiguration(original)
        val reopened = Gson().fromJson(Gson().toJson(alternate), AiProviderSetting::class.java)
        val returned = reopened.copy(baseUrl = main).withRequestConfiguration(reopened)
        for (current in listOf(alternate, reopened, returned)) {
            assertEquals(source, current.modelConfigurationKey())
            assertEquals(original.model, current.model)
            assertEquals(original.availableModelIds, current.availableModelIds)
            assertEquals(original.models, current.models)
            assertEquals("international-fixture", current.apiKeyForRequest())
            assertFalse(current.catalogRefreshRequired)
            assertTrue(current.catalogLoaded)
            assertNotNull(current.assistantModelChoice(text.id))
            assertEquals(24_000, current.availableCatalogModel(text.id)?.modelSettingsFor(source)?.referenceContextWindowTokens)
            assertNull(current.availableCatalogModel(manual.id))
            assertEquals("agnes", current.officialModelProviderId())
            assertEquals("agnesProviderHelp", AiProviderHelpDocuments.forProvider(current.id, true, current.baseUrl))
            assertNotNull(AiProviderHelpDocuments.modelPage(current))
            assertEquals(listOf(current.baseUrl + "/models"), AiModelEndpointResolver.candidates(current))
            for ((protocol, path) in listOf(AiModelGenerationTestProtocol.CHAT_COMPLETIONS to "/chat/completions",
                AiModelGenerationTestProtocol.RESPONSES to "/responses")) {
                assertEquals(current.baseUrl + path, current.generationUrl(protocol)?.toString())
            }
            val image = requireNotNull(current.resolveImageModel(picture.id))
            val request = image.request("portrait", image.sizeTable.entries.first(),
                AiImageReference(byteArrayOf(1), "image/png"))
            assertEquals(current.baseUrl + "/images/generations", request.url.toString())
            assertEquals("Bearer international-fixture", request.header("Authorization"))
            assertSame(AgnesImages, image.api)
        }
        assertFalse(alternate.matchesCatalogRequest(original))
        assertFalse(returned.matchesCatalogRequest(original))
        assertNull(initialFetchedModelsUpdate(original, returned, listOf(text)))
        assertTrue(alternate.copy(apiKey = "other-account").withRequestConfiguration(alternate).catalogRefreshRequired)
        assertTrue(alternate.copy(useCustomModelsUrl = true, modelsUrl = "/my-models")
            .withRequestConfiguration(alternate).catalogRefreshRequired)
    }

    @Test
    fun refreshingEitherInternationalRouteUsesTheSameCatalogSourceButDifferentPathsStayDistinct() {
        val alt = keyed.copy(baseUrl = "$backup/").withRequestConfiguration(keyed)
        val oldId = "$main/models".toHttpUrl().catalogSourceId()
        assertEquals(oldId, "$main/models".toHttpUrl().catalogSourceId(keyed))
        assertEquals(oldId, "$backup/models".toHttpUrl().catalogSourceId(alt))
        assertNotEquals(oldId, "$backup/other".toHttpUrl().catalogSourceId(alt))
        assertNotEquals(oldId, "$backup/models?view=other".toHttpUrl().catalogSourceId(alt))
        assertNotEquals(oldId, "$backup/models".toHttpUrl().catalogSourceId(keyed.copy(builtIn = false, baseUrl = backup)))
        val oldInfo = AiModelInfo(keyed.modelConfigurationKey(), contextWindow = AiModelValue(12_345), catalogSourceId = oldId)
        val sparse = AiModelInfo(alt.modelConfigurationKey(), catalogSourceId = "$backup/models".toHttpUrl().catalogSourceId(alt))
        assertEquals(12_345, sparse.withPrevious(oldInfo).contextWindow?.value)
    }

    @Test
    fun onlyTheTwoExactInternationalBasesCanShareTheBuiltInCredential() {
        for (url in listOf("https://api.agnes-ai.cn/v1", "https://apihub.agnes-ai.cn.example.org/v1",
            "http://apihub.agnes-ai.cn/v1", "https://apihub.agnes-ai.cn:444/v1",
            "https://user@apihub.agnes-ai.cn/v1", "$backup/other", "$backup?route=1", "$backup#anchor")) {
            val moved = keyed.copy(baseUrl = url).withRequestConfiguration(keyed)
            assertNull(url, moved.officialModelProviderId())
            assertNull(url, moved.agnesInternationalRoute())
            assertTrue(url, moved.apiKeyNeedsReentry())
            assertThrows(AiEndpointException::class.java) { moved.apiKeyForRequest() }
            assertTrue(url, moved.catalogRefreshRequired)
            assertNotEquals(keyed.modelConfigurationKey(), moved.modelConfigurationKey())
            assertNull(AiProviderHelpDocuments.forProvider(moved.id, true, moved.baseUrl))
        }
        val custom = keyed.copy(id = "custom", builtIn = false)
        assertTrue(custom.baseUrlOptions().isEmpty())
        assertTrue(custom.copy(baseUrl = backup).withRequestConfiguration(custom).apiKeyNeedsReentry())
        assertThrows(AiEndpointException::class.java) { buildAiApiEndpoint(backup, "$main/models") }

        val locked = keyed.copy(apiKeyOrigin = "https://other.example/")
        assertTrue(locked.apiKeyNeedsReentry())
        assertTrue(locked.copy(baseUrl = backup).withRequestConfiguration(locked).apiKeyNeedsReentry())
    }
}
