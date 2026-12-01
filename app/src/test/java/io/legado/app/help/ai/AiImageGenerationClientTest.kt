package io.legado.app.help.ai

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import okhttp3.MediaType
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AiImageGenerationClientTest {
    private val providers = AiDefaultProviders.all().associateBy { it.id }
    private val openAiModels = listOf(
        "gpt-image-2",
        "gpt-image-2-2026-04-21",
        "gpt-image-2.5-flare",
        "gpt-image-2.5-sunburst-2026-09-08",
        "gpt-image-2.6-flare",
        "gpt-image-2.6-sunburst",
    )
    private val agnesTieredModels = listOf("agnes-image-2.1-flash", "agnes-image-2.5-flash")
    private val agnesPixelModel = "agnes-image-2.0-flash"
    private val openAi = providers.getValue("openai").copy(apiKey = "openai-test-key")
        .withFetchedModels((openAiModels + "gpt-4o").map { AiModelRegistry.enrich(AiModel(it)) })
    private val agnes = providers.getValue(AiDefaultProviders.AGNES_ID).copy(apiKey = "agnes-test-key")
        .withFetchedModels((agnesTieredModels + agnesPixelModel).map { AiModelRegistry.enrich(AiModel(it)) })
    private val prompt = "校服立绘\n\"细领带\""
    private val openAiSize = AiImageOutputSize("2:3", "1024x1536", 1024, 1536)
    private val agnesSize = AiImageOutputSize("2:3", "2K", 1664, 2496)
    private val reference = AiImageReference("face-reference".toByteArray(), "image/jpeg")

    @Test
    fun geminiEncodesPromptReferenceAndNativeSizeAndReadsOnlyTheFinalImage() {
        val id = "gemini-3.1-flash-image"
        val provider = providers.getValue("gemini").copy(apiKey = "google-fixture")
            .withFetchedModels(listOf(AiModelRegistry.enrich(AiModel(id))))
        val model = requireNotNull(provider.resolveImageModel(id))
        val size = model.sizeTable.entries.single { it.ratio == "2:3" && it.size == "2K" }
        for (guide in listOf(null, reference)) {
            val request = model.request(prompt, size, guide)
            assertEquals("/v1beta/models/$id:generateContent", request.url.encodedPath)
            assertEquals("google-fixture", request.header("x-goog-api-key"))
            assertEquals(null, request.header("Authorization"))
            assertTrue(request.body!!.isOneShot())
            val body = request.json()
            val parts = body.getAsJsonArray("contents")[0].asJsonObject.getAsJsonArray("parts")
            assertEquals(prompt, parts[0].asJsonObject.get("text").asString)
            assertEquals(if (guide == null) 1 else 2, parts.size())
            if (guide != null) {
                val inline = parts[1].asJsonObject.getAsJsonObject("inlineData")
                assertEquals("image/jpeg", inline.get("mimeType").asString)
                assertEquals("ZmFjZS1yZWZlcmVuY2U=", inline.get("data").asString)
            }
            val config = body.getAsJsonObject("generationConfig")
            assertEquals("IMAGE", config.getAsJsonArray("responseModalities").single().asString)
            assertEquals("2K", config.getAsJsonObject("imageConfig").get("imageSize").asString)
            assertEquals("2:3", config.getAsJsonObject("imageConfig").get("aspectRatio").asString)
        }
        val reply = """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"thought":true,"inlineData":{"mimeType":"image/png","data":"Aw=="}},{"text":"picture"},{"inlineData":{"mimeType":"image/png","data":"AQI="}}]}}]}"""
        assertArrayEquals(byteArrayOf(1, 2), reply.toResponseBody(jsonMediaType).use {
            decodeAiImageGenerationResponse(it, api = model.api)
        })
        for (invalid in listOf(reply.replace("STOP", "SAFETY"), reply.replace("AQI=", ""),
            reply.replace("image/png", "text/plain"))) {
            assertThrows(IOException::class.java) {
                invalid.toResponseBody(jsonMediaType).use { decodeAiImageGenerationResponse(it, api = model.api) }
            }
        }
    }

    @Test
    fun gemini25OnlySendsAspectRatioAndNeverFabricatesAnImageSizeTier() {
        val id = "gemini-2.5-flash-image"
        val model = requireNotNull(providers.getValue("gemini").copy(apiKey = "fixture")
            .withFetchedModels(listOf(AiModelRegistry.enrich(AiModel(id)))).resolveImageModel(id))
        val size = model.sizeTable.entries.single { it.ratio == "2:3" }
        assertEquals(832 to 1248, size.width to size.height)
        val config = model.request(prompt, size).json().getAsJsonObject("generationConfig").getAsJsonObject("imageConfig")
        assertEquals(setOf("aspectRatio"), config.keySet())
    }

    @Test
    fun seedreamUsesNativePixelsAndAnOptionalReferenceOnTheSameEndpoint() {
        val id = "doubao-seedream-4-5-251128"
        val model = requireNotNull(providers.getValue("volcengine").copy(apiKey = "ark-fixture")
            .withFetchedModels(listOf(AiModelRegistry.enrich(AiModel(id)))).resolveImageModel(id))
        val size = model.sizeTable.entries.single { it.size == "1664x2496" }
        for (guide in listOf(null, reference)) {
            val request = model.request(prompt, size, guide)
            assertEquals("https://ark.cn-beijing.volces.com/api/v3/images/generations", request.url.toString())
            assertEquals("Bearer ark-fixture", request.header("Authorization"))
            assertTrue(request.body!!.isOneShot())
            val body = request.json()
            assertEquals(id, body.stringOrNull("model"))
            assertEquals(prompt, body.stringOrNull("prompt"))
            assertEquals("1664x2496", body.stringOrNull("size"))
            assertEquals("b64_json", body.stringOrNull("response_format"))
            assertEquals(guide?.dataUrl(), body.stringOrNull("image"))
        }
    }

    @Test
    fun customImagesUseTheConfiguredOriginAndLeaveUnknownDimensionsToTheModel() {
        val image = AiModel("studio-painter", type = AiModelType.IMAGE,
            inputModalities = listOf(AiModelModality.TEXT, AiModelModality.IMAGE),
            outputModalities = listOf(AiModelModality.IMAGE))
        val provider = openAi.copy(id = "studio", builtIn = false, baseUrl = "https://studio.example/v2",
            apiKey = "studio-key", availableModelSelectionInitialized = false).withFetchedModels(listOf(image))
        val model = requireNotNull(provider.resolveImageModel(image.id))
        val size = model.sizeTable.entries.single()
        assertEquals(AiImageOutputSize.ModelDefault, size)
        val request = model.request(prompt, size)
        assertEquals("https://studio.example/v2/images/generations", request.url.toString())
        assertEquals("Bearer studio-key", request.header("Authorization"))
        assertEquals("b64_json", request.json().stringOrNull("response_format"))
        assertFalse(request.json().has("size"))
        val edit = model.request(prompt, size, reference)
        assertEquals("/v2/images/edits", edit.url.encodedPath)
        val form = Buffer().apply { edit.body!!.writeTo(this) }.readUtf8()
        assertTrue(form.contains("filename=\"reference.jpg\""))
        assertFalse(form.contains("name=\"size\""))
        assertEquals(null, provider.copy(apiKeyOrigin = "https://elsewhere.example/").resolveImageModel(image.id))
        assertEquals(null, provider.copy(baseUrl = "https://user@studio.example/v2").resolveImageModel(image.id))
    }

    @Test
    fun openAiSendsPixelSizeAndOneImageWithItsOwnKey() {
        for (model in openAiModels) {
            val request = buildAiImageGenerationRequest(openAi, model, prompt, openAiSize)
            val json = request.json()

            assertEquals("POST", request.method)
            assertEquals("https://api.openai.com/v1/images/generations", request.url.toString())
            assertEquals("Bearer openai-test-key", request.header("Authorization"))
            assertTrue(requireNotNull(request.body).isOneShot())
            assertEquals(setOf("model", "prompt", "size", "n"), json.keySet())
            assertEquals(model, json.get("model").asString)
            assertEquals(prompt, json.get("prompt").asString)
            assertEquals("1024x1536", json.get("size").asString)
            assertEquals(1, json.get("n").asInt)
        }
    }

    @Test
    fun agnesSendsTierAndRatioAndRequestsInlineImageWithItsOwnKey() {
        for (model in agnesTieredModels) {
            val request = buildAiImageGenerationRequest(agnes, model, prompt, agnesSize)
            val json = request.json()

            assertEquals("POST", request.method)
            assertEquals("https://apihub.agnes-ai.com/v1/images/generations", request.url.toString())
            assertEquals("Bearer agnes-test-key", request.header("Authorization"))
            assertTrue(requireNotNull(request.body).isOneShot())
            assertEquals(setOf("model", "prompt", "size", "ratio", "return_base64"), json.keySet())
            assertEquals(model, json.get("model").asString)
            assertEquals(prompt, json.get("prompt").asString)
            assertEquals("2K", json.get("size").asString)
            assertEquals("2:3", json.get("ratio").asString)
            assertTrue(json.get("return_base64").asBoolean)
        }
    }

    @Test
    fun openAiUploadsOneReferenceImageToEditsAtTheSelectedPixelSize() {
        for (model in openAiModels) {
            val request = buildAiImageGenerationRequest(openAi, model, prompt, openAiSize, reference)
            val body = requireNotNull(request.body)
            val wire = Buffer().apply { body.writeTo(this) }.readUtf8()

            assertEquals("POST", request.method)
            assertEquals("https://api.openai.com/v1/images/edits", request.url.toString())
            assertEquals("Bearer openai-test-key", request.header("Authorization"))
            assertEquals("multipart", body.contentType()?.type)
            assertEquals("form-data", body.contentType()?.subtype)
            assertTrue(body.isOneShot())
            for ((field, value) in mapOf("model" to model, "prompt" to prompt, "size" to "1024x1536", "n" to "1")) {
                assertTrue(wire.contains("name=\"$field\"\r\n\r\n$value\r\n"))
            }
            assertTrue(wire.contains("name=\"image\"; filename=\"reference.jpg\"\r\nContent-Type: image/jpeg\r\n\r\nface-reference\r\n"))
            assertFalse(wire.contains("input_fidelity"))
        }
    }

    @Test
    fun agnesUploadsADataUriAndRequestsInlineOutputWithTheSelectedTierAndRatio() {
        for (model in agnesTieredModels) {
            val request = buildAiImageGenerationRequest(agnes, model, prompt, agnesSize, reference)
            val json = request.json()

            assertEquals("POST", request.method)
            assertEquals("https://apihub.agnes-ai.com/v1/images/generations", request.url.toString())
            assertEquals("Bearer agnes-test-key", request.header("Authorization"))
            assertTrue(requireNotNull(request.body).isOneShot())
            assertEquals(setOf("model", "prompt", "size", "ratio", "extra_body"), json.keySet())
            assertEquals(model, json.get("model").asString)
            assertEquals(prompt, json.get("prompt").asString)
            assertEquals("2K", json.get("size").asString)
            assertEquals("2:3", json.get("ratio").asString)
            val extra = json.getAsJsonObject("extra_body")
            assertEquals("b64_json", extra.get("response_format").asString)
            assertEquals(1, extra.getAsJsonArray("image").size())
            assertEquals("data:image/jpeg;base64,ZmFjZS1yZWZlcmVuY2U=", extra.getAsJsonArray("image")[0].asString)
        }
    }

    @Test
    fun agnes20SendsPixelSizeWithAndWithoutReference() {
        val pixelSize = AiImageOutputSize("3:4", "768x1024", 768, 1024)
        val generation = buildAiImageGenerationRequest(agnes, agnesPixelModel, prompt, pixelSize)
        val edit = buildAiImageGenerationRequest(agnes, agnesPixelModel, prompt, pixelSize, reference)
        val generationJson = generation.json()
        val editJson = edit.json()

        assertEquals("https://apihub.agnes-ai.com/v1/images/generations", generation.url.toString())
        assertEquals(generation.url, edit.url)
        assertEquals(setOf("model", "prompt", "size", "return_base64"), generationJson.keySet())
        assertEquals(setOf("model", "prompt", "size", "extra_body"), editJson.keySet())
        assertEquals("768x1024", generationJson.get("size").asString)
        assertEquals("768x1024", editJson.get("size").asString)
        assertTrue(generationJson.get("return_base64").asBoolean)
        val extra = editJson.getAsJsonObject("extra_body")
        assertEquals("b64_json", extra.get("response_format").asString)
        assertEquals("data:image/jpeg;base64,ZmFjZS1yZWZlcmVuY2U=", extra.getAsJsonArray("image")[0].asString)
    }

    @Test
    fun textOnlyImageModelCanGenerateAndRejectsReference() {
        val model = AiModel(
            "future-text-to-image",
            type = AiModelType.IMAGE,
            inputModalities = listOf(AiModelModality.TEXT),
            outputModalities = listOf(AiModelModality.IMAGE),
        )
        val provider = providers.getValue("openai").copy(apiKey = "openai-test-key")
            .withFetchedModels(listOf(model))
        val request = buildAiImageGenerationRequest(provider, model.id, prompt, openAiSize)

        assertEquals(model.id, request.json().get("model").asString)
        assertThrows(IOException::class.java) {
            buildAiImageGenerationRequest(provider, model.id, prompt, openAiSize, reference)
        }
    }

    @Test
    fun referenceRejectsEmptyUnsupportedAndOversizedImages() {
        val invalidReferences = listOf(
            AiImageReference(byteArrayOf(), "image/png"),
            AiImageReference(reference.bytes, "text/html"),
            AiImageReference(ByteArray(AI_IMAGE_REFERENCE_MAX_BYTES + 1), "image/png"),
        )
        for (invalid in invalidReferences) {
            assertThrows(IOException::class.java) {
                buildAiImageGenerationRequest(openAi, "gpt-image-2", prompt, openAiSize, invalid)
            }
            assertThrows(IOException::class.java) {
                buildAiImageGenerationRequest(agnes, "agnes-image-2.5-flash", prompt, agnesSize, invalid)
            }
        }
    }

    @Test
    fun requestRejectsUnsupportedModelSizeAndEndpoint() {
        assertThrows(IOException::class.java) {
            buildAiImageGenerationRequest(openAi, "gpt-image-2", prompt, agnesSize)
        }
        assertThrows(IOException::class.java) {
            buildAiImageGenerationRequest(agnes, "agnes-image-2.0-flash", prompt, agnesSize)
        }
        assertThrows(IOException::class.java) {
            buildAiImageGenerationRequest(openAi, "gpt-4o", prompt, openAiSize)
        }
        assertThrows(IOException::class.java) {
            val disabled = openAi.copy(availableModelIds = emptyList())
            buildAiImageGenerationRequest(disabled, "gpt-image-2", prompt, openAiSize)
        }
        assertThrows(IOException::class.java) {
            val proxy = openAi.copy(baseUrl = "https://example.invalid/v1")
            buildAiImageGenerationRequest(proxy, "gpt-image-2", prompt, openAiSize)
        }
        assertThrows(IOException::class.java) {
            val invalid = openAi.copy(baseUrl = "${openAi.baseUrl}?proxy=true")
            buildAiImageGenerationRequest(invalid, "gpt-image-2", prompt, openAiSize)
        }
    }

    @Test
    fun decodeReadsTheFirstInlineImageAndIgnoresMetadata() {
        val json = """{"data":[{"b64_json":"AQID"},{"b64_json":"BA=="}],"created":123}"""
        val bytes = json.toResponseBody(jsonMediaType).use { decodeAiImageGenerationResponse(it, api = AgnesImages) }

        assertArrayEquals(byteArrayOf(1, 2, 3), bytes)
    }

    @Test
    fun decodeRejectsMalformedMissingAndNonStringImageData() {
        val invalidResponses = listOf(
            """{"data":[{"b64_json":"not valid base64!hidden-content"}]}""",
            """{"data":[{"url":"https://example.invalid/hidden-content"}]}""",
            """{"data":[{"b64_json":1234}]}""",
            """{"data":[{"b64_json":""}]}""",
            """{"data":[]}""",
            """{"data":[{"b64_json":"AQID"}]""",
        )
        for (json in invalidResponses) {
            val error = assertThrows(IOException::class.java) {
                json.toResponseBody(jsonMediaType).use { decodeAiImageGenerationResponse(it, api = AgnesImages) }
            }
            assertFalse(error.message.orEmpty().contains("hidden-content"))
        }
    }

    @Test
    fun decodeRejectsOversizedImageAndUnknownLengthResponse() {
        val json = """{"data":[{"b64_json":"AQID"}]}"""
        assertThrows(IOException::class.java) {
            json.toResponseBody(jsonMediaType).use { decodeAiImageGenerationResponse(it, 2, AgnesImages) }
        }
        val response = object : ResponseBody() {
            private val bytes = Buffer().writeUtf8(" ".repeat(70 * 1024)).writeUtf8(json)

            override fun contentType(): MediaType = jsonMediaType
            override fun contentLength() = -1L
            override fun source() = bytes
        }
        assertThrows(IOException::class.java) {
            response.use { decodeAiImageGenerationResponse(it, 3, AgnesImages) }
        }
    }

    private fun buildAiImageGenerationRequest(
        provider: AiProviderSetting, modelId: String, prompt: String, size: AiImageOutputSize,
        reference: AiImageReference? = null,
    ): Request = (provider.resolveImageModel(modelId) ?: throw IOException("Image model is unavailable"))
        .request(prompt, size, reference)

    private fun Request.json(): JsonObject = Buffer().let { bodyBuffer ->
        requireNotNull(body).writeTo(bodyBuffer)
        JsonParser.parseString(bodyBuffer.readUtf8()).asJsonObject
    }
}
