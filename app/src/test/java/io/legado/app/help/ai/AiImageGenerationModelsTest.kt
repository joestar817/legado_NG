package io.legado.app.help.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiImageGenerationModelsTest {
    @Test
    fun enabledCatalogsOfferImageModelsAlongsideChatModels() {
        val cases = listOf(
            Triple("gemini", "gemini-2.5-flash-image", "gemini-2.5-flash"),
            Triple("gemini", "gemini-3.1-flash-image", "gemini-3.1-pro-preview"),
            Triple("volcengine", "doubao-seedream-4-5-251128", "doubao-seed-1-6"),
            Triple("volcengine", "doubao-seedream-5-0-lite-260128", "doubao-seed-1-6"),
            Triple("volcengine", "dola-seedream-5-5-261028", "doubao-seed-1-6"),
            Triple("volcengine", "seedream-4-0-250828", "doubao-seed-1-6"),
            Triple("openai", "gpt-image-2", "gpt-4o"),
            Triple(AiDefaultProviders.AGNES_ID, "agnes-image-2.0-flash", "agnes-3.0-flash"),
            Triple(AiDefaultProviders.AGNES_ID, "agnes-image-2.1-flash", "agnes-3.0-flash"),
            Triple(AiDefaultProviders.AGNES_ID, "agnes-image-2.5-flash", "agnes-3.0-flash"),
        )
        for ((providerId, imageModelId, chatModelId) in cases) {
            val models = listOf(imageModelId, chatModelId).map { AiModelRegistry.enrich(AiModel(it)) }
            val provider = AiDefaultProviders.all().first { it.id == providerId }
                .copy(apiKey = "fixture-only")
                .withFetchedModels(models)

            assertEquals(listOf(imageModelId), provider.imageGenerationModels().map(AiModel::id))
            assertEquals(imageModelId, provider.imageGenerationModel(imageModelId)?.id)
            assertNull(provider.imageGenerationModel(chatModelId))
        }
    }

    @Test
    fun enabledOpenAiCatalogImageModelsAreSelectableAcrossVersions() {
        val imageIds = listOf(
            "gpt-image-1.5",
            "gpt-image-2",
            "gpt-image-2-2026-04-21",
            "gpt-image-2.5-flare",
            "gpt-image-2.5-flare-2026-09-08",
            "gpt-image-2.5-sunburst",
            "gpt-image-2.5-sunburst-2026-09-08",
            "gpt-image-2.6-flare",
            "gpt-image-2.6-sunburst",
        )
        val models = imageIds.map { AiModelRegistry.enrich(AiModel(it)) }
        val newModel = AiModel(
            "future-text-to-image",
            type = AiModelType.IMAGE,
            inputModalities = listOf(AiModelModality.TEXT),
            outputModalities = listOf(AiModelModality.IMAGE),
        )
        val provider = AiDefaultProviders.all().first { it.id == "openai" }
            .copy(apiKey = "fixture-only")
            .withFetchedModels(models + newModel)
        val disabledModelId = "gpt-image-2.5-flare"
        val enabledIds = imageIds.filterNot { it == disabledModelId } + newModel.id
        val filtered = provider.copy(availableModelIds = enabledIds)

        assertEquals(enabledIds, filtered.imageGenerationModels().map(AiModel::id))
        assertNull(filtered.imageGenerationModel(disabledModelId))
        for (id in enabledIds) {
            val model = requireNotNull(filtered.imageGenerationModel(id))
            assertEquals(id, model.id)
            assertEquals(id != newModel.id, filtered.resolveImageModel(id)?.supportsReference)
        }
    }

    @Test
    fun onlyEnabledModelsWithImplementedRoutesCanBeTheDefault() {
        val model = AiModelRegistry.enrich(AiModel("gpt-image-2.6-flare"))
        val provider = AiDefaultProviders.all().first { it.id == "openai" }
            .copy(apiKey = "fixture-only")
            .withFetchedModels(listOf(model))

        assertEquals(listOf(model.id), provider.imageGenerationModels().map(AiModel::id))
        val unavailable = listOf(
            provider.copy(enabled = false),
            provider.copy(apiKey = ""),
            provider.copy(availableModelIds = emptyList()),
            provider.copy(catalogRefreshRequired = true),
            provider.copy(baseUrl = "https://example.invalid/v1"),
            provider.copy(builtIn = false, type = AiProviderType.CLAUDE),
        )
        for (setting in unavailable) {
            assertTrue(setting.imageGenerationModels().isEmpty())
            assertNull(setting.imageGenerationModel(model.id))
        }
    }

    @Test
    fun generationRequiresTextInputAndImageOutput() {
        val model = AiModel(
            "edit-only",
            type = AiModelType.IMAGE,
            inputModalities = listOf(AiModelModality.IMAGE),
            outputModalities = listOf(AiModelModality.IMAGE),
        )
        val provider = AiDefaultProviders.all().first { it.id == "openai" }
            .copy(apiKey = "fixture-only")
            .withFetchedModels(listOf(model))

        assertTrue(provider.imageGenerationModels().isEmpty())
        assertNull(provider.imageGenerationModel(model.id))
        assertNull(provider.copy(id = "custom").imageGenerationApi())
    }
}
