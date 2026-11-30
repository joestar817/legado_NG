package io.legado.app.help.ai

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonPrimitive
import com.google.gson.annotations.SerializedName
import io.legado.app.utils.GSONStrict
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSink
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import okio.ForwardingSource
import okio.buffer

private const val IMAGE_GENERATION_PATH = "/images/generations"
private const val IMAGE_EDIT_PATH = "/images/edits"
private const val MAX_IMAGE_BYTES = 32 * 1024 * 1024
internal const val AI_IMAGE_REFERENCE_MAX_BYTES = 8 * 1024 * 1024
private const val MAX_RESPONSE_METADATA_BYTES = 64 * 1024
private const val IMAGE_TIMEOUT_SECONDS = 300

internal data class AiImageGenerationTarget(
    val feature: AiBuiltinImageFeature,
    val selection: AiModelSelection,
    val modelName: String,
    val providerName: String,
    val sizes: List<AiImageOutputSize>,
    val supportsReference: Boolean,
)

internal class AiImageReference(val bytes: ByteArray, val mimeType: String)

internal class AiImageGenerationHttpException(val statusCode: Int) :
    IOException("Image generation failed with HTTP $statusCode")

internal object AiImageGenerationClient {
    fun targetFor(feature: AiBuiltinImageFeature): AiImageGenerationTarget? = synchronized(AiProviderStore) {
        val selection = aiBuiltinImageModels.selection(feature) ?: return null
        val provider = AiProviderStore.provider(selection.providerId) ?: return null
        val model = provider.imageGenerationModel(selection.modelId) ?: return null
        val sizes = provider.imageOutputSizeTable(model.id)?.entries.orEmpty()
        if (sizes.isEmpty() || !hasImageGenerationEndpoint(provider)) return null
        AiImageGenerationTarget(
            feature = feature,
            selection = selection,
            modelName = model.displayName.orEmpty().trim().ifBlank {
                model.name.orEmpty().trim().substringAfterLast('/').ifBlank { model.id }
            },
            providerName = provider.name,
            sizes = sizes,
            supportsReference = model.supportsImageReference(),
        )
    }

    suspend fun generate(
        target: AiImageGenerationTarget,
        prompt: String,
        size: AiImageOutputSize,
        reference: AiImageReference? = null,
        onRequestStarted: () -> Unit = {},
    ): ByteArray {
        val provider = synchronized(AiProviderStore) {
            val selection = target.selection
            if (aiBuiltinImageModels.selection(target.feature) != selection) {
                throw IOException("Image generation model changed")
            }
            AiProviderStore.provider(selection.providerId)
                ?: throw IOException("Image generation model is unavailable")
        }
        val request = withContext(Dispatchers.IO) {
            buildAiImageGenerationRequest(provider, target.selection.modelId, prompt, size, reference)
        }
        val client = aiHttpClient(maxOf(provider.timeoutSeconds, IMAGE_TIMEOUT_SECONDS))
            .newBuilder()
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
        currentCoroutineContext().ensureActive()
        onRequestStarted()
        return client.newCall(request).readCancellableStream { response ->
            response.use {
                if (!it.isSuccessful) throw AiImageGenerationHttpException(it.code)
                val body = it.body ?: throw IOException("Image generation returned no image")
                decodeAiImageGenerationResponse(body)
            }
        }
    }
}

private fun hasImageGenerationEndpoint(provider: AiProviderSetting): Boolean =
    runCatching { buildAiApiEndpoint(provider.baseUrl, IMAGE_GENERATION_PATH) }.isSuccess

internal fun buildAiImageGenerationRequest(
    provider: AiProviderSetting,
    modelId: String,
    prompt: String,
    size: AiImageOutputSize,
    reference: AiImageReference? = null,
): Request {
    val protocol = provider.imageGenerationProtocol()
        ?: throw IOException("Image model is unavailable")
    val multipartEdit = protocol == AiImageGenerationProtocol.OPENAI && reference != null
    val path = if (multipartEdit) IMAGE_EDIT_PATH else IMAGE_GENERATION_PATH
    val endpoint = buildAiApiEndpoint(provider.baseUrl, path)
    val model = provider.imageGenerationModel(modelId)
        ?: throw IOException("Image model is unavailable")
    val sizes = protocol.outputSizeTable(model.id)
        ?: throw IOException("Image model is unavailable")
    if (size !in sizes.entries) throw IOException("Image size is unavailable for this model")
    if (prompt.isBlank()) throw IOException("Image prompt is empty")
    if (reference != null && !model.supportsImageReference()) {
        throw IOException("Image model does not support reference images")
    }
    val apiKey = provider.apiKeyForRequest().trim()
    if (apiKey.isEmpty() || apiKey.any { it !in '!'..'~' }) {
        throw IOException("Image API key is unavailable or invalid")
    }
    val referenceExtension = reference?.let {
        if (it.bytes.isEmpty()) throw IOException("Reference image is empty")
        if (it.bytes.size > AI_IMAGE_REFERENCE_MAX_BYTES) throw IOException("Reference image is too large")
        when (it.mimeType) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> throw IOException("Reference image format is unsupported")
        }
    }
    val payload = if (multipartEdit) {
        checkNotNull(reference)
        MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", modelId)
            .addFormDataPart("prompt", prompt)
            .addFormDataPart("size", size.size)
            .addFormDataPart("n", "1")
            .addFormDataPart("image", "reference.$referenceExtension", reference.bytes.toRequestBody(reference.mimeType.toMediaType()))
            .build()
    } else {
        JsonObject().apply {
            addProperty("model", modelId)
            addProperty("prompt", prompt)
            addProperty("size", size.size)
            when (protocol) {
                AiImageGenerationProtocol.OPENAI -> addProperty("n", 1)
                AiImageGenerationProtocol.AGNES -> {
                    if (sizes.sizeTiers.isNotEmpty()) addProperty("ratio", size.ratio)
                    if (reference == null) {
                        addProperty("return_base64", true)
                    } else {
                        val image = "data:${reference.mimeType};base64,${reference.bytes.toByteString().base64()}"
                        add("extra_body", JsonObject().apply {
                            add("image", JsonArray().apply { add(image) })
                            addProperty("response_format", "b64_json")
                        })
                    }
                }
            }
        }.toString().toRequestBody(jsonMediaType)
    }
    // A submitted generation may incur a charge. NetworkLog also skips one-shot bodies.
    val requestBody = object : RequestBody() {
        override fun contentType() = payload.contentType()
        override fun contentLength() = payload.contentLength()
        override fun writeTo(sink: BufferedSink) = payload.writeTo(sink)
        override fun isOneShot() = true
    }
    return Request.Builder()
        .url(endpoint)
        .header("Authorization", "Bearer $apiKey")
        .post(requestBody)
        .build()
}

internal fun decodeAiImageGenerationResponse(
    body: ResponseBody,
    maximumImageBytes: Int = MAX_IMAGE_BYTES,
): ByteArray {
    val maxBase64Chars = (maximumImageBytes.toLong() + 2) / 3 * 4
    val maxResponseBytes = maxBase64Chars + MAX_RESPONSE_METADATA_BYTES
    if (body.contentLength() > maxResponseBytes) {
        throw IOException("Image generation response is too large")
    }
    val source = object : ForwardingSource(body.source()) {
        private var remaining = maxResponseBytes

        override fun read(sink: Buffer, byteCount: Long): Long {
            val count = super.read(sink, minOf(byteCount, remaining + 1))
            if (count > remaining) throw IOException("Image generation response is too large")
            if (count > 0) remaining -= count
            return count
        }
    }.buffer()
    val response = try {
        source.inputStream().reader(Charsets.UTF_8).use {
            GSONStrict.fromJson(it, ImageGenerationResponse::class.java)
        }
    } catch (_: JsonParseException) {
        throw IOException("Image generation returned invalid data")
    }
    val base64 = response?.data?.firstOrNull()?.base64?.takeIf { it.isString }?.asString
        ?: throw IOException("Image generation returned no image")
    if (base64.length > maxBase64Chars) throw IOException("Generated image is too large")
    val image = base64.decodeBase64()
        ?: throw IOException("Image generation returned invalid image data")
    if (image.size == 0) throw IOException("Image generation returned no image")
    if (image.size > maximumImageBytes) throw IOException("Generated image is too large")
    return image.toByteArray()
}

private data class ImageGenerationResponse(
    @SerializedName("data") val data: List<ImageGenerationItem?>?,
)

private data class ImageGenerationItem(
    @SerializedName("b64_json") val base64: JsonPrimitive?,
)
