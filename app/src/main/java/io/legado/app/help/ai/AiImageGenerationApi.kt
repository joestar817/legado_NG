package io.legado.app.help.ai

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/** Wire contract for a single image, optionally guided by one reference image. */
internal interface AiImageGenerationApi {
    fun sizes(modelId: String): AiImageOutputSizeTable?

    fun accepts(model: AiModel): Boolean = model.safeType() == AiModelType.IMAGE

    fun supportsReference(model: AiModel): Boolean = AiModelModality.IMAGE in model.safeInputModalities()

    fun request(
        model: AiImageModel, prompt: String, size: AiImageOutputSize, reference: AiImageReference?, key: String,
    ): Request

    fun imageData(response: JsonObject): String? =
        response.arrayOrNull("data")?.firstOrNull()?.takeIf { it.isJsonObject }
            ?.asJsonObject?.imageString("b64_json")
}

internal class OpenAiImages(private val compatible: Boolean = false) : AiImageGenerationApi {
    override fun sizes(modelId: String) = openAiImageSizes(modelId.substringAfterLast('/'), compatible)

    override fun request(
        model: AiImageModel, prompt: String, size: AiImageOutputSize, reference: AiImageReference?, key: String,
    ): Request {
        val id = model.model.id
        val explicitBase64 = !id.substringAfterLast('/').startsWith("gpt-image-") &&
            (compatible || id.startsWith("dall-e-"))
        if (reference != null) {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
                addFormDataPart("model", id)
                addFormDataPart("prompt", prompt)
                if (size != AiImageOutputSize.ModelDefault) addFormDataPart("size", size.size)
                addFormDataPart("n", "1")
                if (explicitBase64) addFormDataPart("response_format", "b64_json")
                addFormDataPart("image", "reference.${reference.extension}",
                    reference.bytes.toRequestBody(reference.mimeType.toMediaType()))
            }.build()
            return model.bearerRequest("/images/edits", key, body)
        }
        val body = JsonObject().apply {
            addProperty("model", id)
            addProperty("prompt", prompt)
            if (size != AiImageOutputSize.ModelDefault) addProperty("size", size.size)
            addProperty("n", 1)
            if (explicitBase64) addProperty("response_format", "b64_json")
        }
        return model.bearerRequest("/images/generations", key, jsonBody(body))
    }
}

internal object AgnesImages : AiImageGenerationApi {
    override fun sizes(modelId: String) = agnesImageSizes(modelId)

    override fun request(
        model: AiImageModel, prompt: String, size: AiImageOutputSize, reference: AiImageReference?, key: String,
    ): Request {
        val body = JsonObject().apply {
            addProperty("model", model.model.id)
            addProperty("prompt", prompt)
            addProperty("size", size.size)
            if (model.sizeTable.sizeTiers.isNotEmpty()) addProperty("ratio", size.ratio)
            if (reference == null) {
                addProperty("return_base64", true)
            } else {
                add("extra_body", JsonObject().apply {
                    add("image", JsonArray().apply { add(reference.dataUrl()) })
                    addProperty("response_format", "b64_json")
                })
            }
        }
        return model.bearerRequest("/images/generations", key, jsonBody(body))
    }
}

internal object ArkImages : AiImageGenerationApi {
    override fun sizes(modelId: String) = arkImageSizes(modelId)

    override fun supportsReference(model: AiModel): Boolean =
        !model.id.contains("seedream-3-") && super.supportsReference(model)

    override fun request(
        model: AiImageModel, prompt: String, size: AiImageOutputSize, reference: AiImageReference?, key: String,
    ): Request {
        val body = JsonObject().apply {
            addProperty("model", model.model.id)
            addProperty("prompt", prompt)
            if (size != AiImageOutputSize.ModelDefault) addProperty("size", size.size)
            addProperty("response_format", "b64_json")
            reference?.let { addProperty("image", it.dataUrl()) }
        }
        return model.bearerRequest("/images/generations", key, jsonBody(body))
    }
}

internal object GeminiImages : AiImageGenerationApi {
    override fun sizes(modelId: String) = geminiImageSizes(modelId)

    // Some generateContent models declare both text and image output in their catalog.
    override fun accepts(model: AiModel) = model.safeType() == AiModelType.IMAGE || model.safeType() == AiModelType.CHAT

    override fun request(
        model: AiImageModel, prompt: String, size: AiImageOutputSize, reference: AiImageReference?, key: String,
    ): Request {
        val parts = JsonArray().apply {
            add(JsonObject().apply { addProperty("text", prompt) })
            reference?.let {
                add(JsonObject().apply {
                    add("inlineData", JsonObject().apply {
                        addProperty("mimeType", it.mimeType)
                        addProperty("data", it.base64())
                    })
                })
            }
        }
        val content = JsonObject().apply {
            addProperty("role", "user")
            add("parts", parts)
        }
        val body = JsonObject().apply {
            add("contents", JsonArray().apply { add(content) })
            add("generationConfig", JsonObject().apply {
                add("responseModalities", JsonArray().apply { add("IMAGE") })
                if (size != AiImageOutputSize.ModelDefault) add("imageConfig", JsonObject().apply {
                    addProperty("aspectRatio", size.ratio)
                    if (model.sizeTable.sizeTiers.isNotEmpty()) addProperty("imageSize", size.size)
                })
            })
        }
        val id = model.model.id.removePrefix("models/")
        val url = buildAiApiEndpoint(model.provider.baseUrl, "/models").toHttpUrl().newBuilder()
            .addPathSegment("$id:generateContent").build()
        return Request.Builder().url(url).header("x-goog-api-key", key).post(jsonBody(body)).build()
    }

    override fun imageData(response: JsonObject): String? {
        val candidate = response.arrayOrNull("candidates")?.firstOrNull()?.takeIf { it.isJsonObject }
            ?.asJsonObject ?: return null
        if (candidate.imageString("finishReason")?.let { it != "STOP" } == true) return null
        return candidate.objectOrNull("content")?.arrayOrNull("parts")?.firstNotNullOfOrNull { element ->
            val part = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@firstNotNullOfOrNull null
            if (part.get("thought")?.takeIf { it.isJsonPrimitive }?.asBoolean == true) return@firstNotNullOfOrNull null
            val inline = part.objectOrNull("inlineData") ?: return@firstNotNullOfOrNull null
            inline.imageString("data")?.takeIf { inline.imageString("mimeType")?.startsWith("image/") == true }
        }
    }
}

private fun JsonObject.imageString(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun AiImageModel.bearerRequest(path: String, key: String, body: RequestBody): Request =
    Request.Builder().url(buildAiApiEndpoint(provider.baseUrl, path)).header("Authorization", "Bearer $key")
        .post(body).build()
