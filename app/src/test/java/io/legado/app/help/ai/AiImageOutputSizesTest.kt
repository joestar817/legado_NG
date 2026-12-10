package io.legado.app.help.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiImageOutputSizesTest {
    private val providers = AiDefaultProviders.all().associateBy { it.id }
    private val agnes = providers.getValue(AiDefaultProviders.AGNES_ID)
    private val openAi = providers.getValue("openai")

    @Test
    fun agnesFlashProfilesHaveAllDocumentedRatioAndTierCombinations() {
        val table = requireNotNull(agnes.imageGenerationApi()?.sizes("agnes-image-2.5-flash"))
        val ratios = listOf("1:1", "3:4", "4:3", "16:9", "9:16", "2:3", "3:2", "21:9")
        val tiers = listOf("1K", "2K", "3K", "4K")

        assertEquals(table, agnes.imageGenerationApi()?.sizes("agnes-image-2.1-flash"))
        assertFalse(table.examplesOnly)
        assertEquals(tiers, table.sizeTiers)
        assertEquals(ratios.flatMap { ratio -> tiers.map { ratio to it } }, table.entries.map { it.ratio to it.size })
        assertEquals(
            AiImageOutputSize("16:9", "1K", 1312, 736),
            table.entries.single { it.ratio == "16:9" && it.size == "1K" },
        )
        assertEquals(
            AiImageOutputSize("2:3", "2K", 1664, 2496),
            table.entries.single { it.ratio == "2:3" && it.size == "2K" },
        )
    }

    @Test
    fun gptImage2FamilySharesTheDocumentedPixelExamples() {
        val table = requireNotNull(openAi.imageGenerationApi()?.sizes("gpt-image-2"))

        for (id in listOf(
            "gpt-image-2-2026-04-21",
            "gpt-image-2.5-flare",
            "gpt-image-2.5-flare-2026-09-08",
            "gpt-image-2.5-sunburst",
            "gpt-image-2.6-flare",
            "gpt-image-2.6-sunburst",
        )) {
            assertEquals(table, openAi.imageGenerationApi()?.sizes(id))
        }
        assertTrue(table.examplesOnly)
        assertTrue(table.sizeTiers.isEmpty())
        assertEquals(
            listOf("1024x1024", "1536x1024", "1024x1536", "2048x2048", "2048x1152", "3840x2160", "2160x3840"),
            table.entries.map(AiImageOutputSize::size),
        )
        assertEquals(
            AiImageOutputSize("2:3", "1024x1536", 1024, 1536),
            table.entries.single { it.ratio == "2:3" },
        )
    }

    @Test
    fun otherOpenAiImageModelsUseTheStandardPixelSizes() {
        val table = requireNotNull(openAi.imageGenerationApi()?.sizes("gpt-image-1.5"))

        assertEquals(table, openAi.imageGenerationApi()?.sizes("future-text-to-image"))
        assertFalse(table.examplesOnly)
        assertTrue(table.sizeTiers.isEmpty())
        assertEquals(listOf("1024x1024", "1536x1024", "1024x1536"), table.entries.map(AiImageOutputSize::size))
    }

    @Test
    fun agnes20UsesDocumentedPixelSizeExamples() {
        val table = requireNotNull(agnes.imageGenerationApi()?.sizes("agnes-image-2.0-flash"))

        assertTrue(table.sizeTiers.isEmpty())
        assertEquals(listOf("1024x1024", "1024x768", "768x1024"), table.entries.map(AiImageOutputSize::size))
    }

    @Test
    fun sceneUsesTheChosenSizeAndKeepsItsPortraitDefaultWhenTheModelChanges() {
        val agnesSizes = requireNotNull(agnes.imageGenerationApi()?.sizes("agnes-image-2.5-flash")).entries
        val openAiSizes = requireNotNull(openAi.imageGenerationApi()?.sizes("gpt-image-2")).entries
        val agnes20Sizes = requireNotNull(agnes.imageGenerationApi()?.sizes("agnes-image-2.0-flash")).entries
        val landscape = agnesSizes.single { it.ratio == "16:9" && it.size == "2K" }

        assertEquals(landscape, agnesSizes.preferredSceneSize(landscape.selectionKey))
        assertEquals("768x1024", agnes20Sizes.preferredSceneSize(landscape.selectionKey)?.size)
        assertEquals("1024x1536", openAiSizes.preferredSceneSize(landscape.selectionKey)?.size)
        assertEquals("3:4", agnesSizes.preferredSceneSize(null)?.ratio)
    }

    @Test
    fun officialAdaptersStayBoundToTheirEndpointsAndCustomSourcesUseTheirDeclaredApi() {
        val openAiProxy = openAi.copy(baseUrl = "https://example.invalid/v1")
        val customAgnes = agnes.copy(builtIn = false)

        assertNull(openAiProxy.imageGenerationApi()?.sizes("gpt-image-2"))
        assertEquals(agnes.imageGenerationApi()?.sizes("agnes-image-2.5-flash"), customAgnes.imageGenerationApi()?.sizes("agnes-image-2.5-flash"))
        assertNull(agnes.imageGenerationApi()?.sizes("gpt-image-2"))
    }
}
