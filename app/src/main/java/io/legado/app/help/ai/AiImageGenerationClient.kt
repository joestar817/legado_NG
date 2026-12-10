package io.legado.app.help.ai

import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import io.legado.app.utils.GSONStrict
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody
import okio.Buffer
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import okio.ForwardingSource
import okio.buffer

private const val MAX_IMAGE_BYTES = 32 * 1024 * 1024
internal const val AI_IMAGE_REFERENCE_MAX_BYTES = 8 * 1024 * 1024
private const val MAX_RESPONSE_METADATA_BYTES = 64 * 1024
private const val IMAGE_TIMEOUT_SECONDS = 300

internal data class AiImageGenerationTarget(
    val feature: AiBuiltinImageFeature,
    val selection: AiModelSelection,
    val modelSource: String,
    val modelName: String,
    val sizes: List<AiImageOutputSize>,
    val supportsReference: Boolean,
)

internal class AiImageReference(val bytes: ByteArray, val mimeType: String) {
    val extension: String get() = if (mimeType == "image/jpeg") "jpg" else mimeType.substringAfter('/')

    fun validate() {
        if (bytes.isEmpty()) throw IOException("Reference image is empty")
        if (bytes.size > AI_IMAGE_REFERENCE_MAX_BYTES) throw IOException("Reference image is too large")
        if (mimeType !in setOf("image/jpeg", "image/png", "image/webp")) {
            throw IOException("Reference image format is unsupported")
        }
    }

    fun base64(): String = bytes.toByteString().base64()
    fun dataUrl(): String = "data:$mimeType;base64,${base64()}"
}

internal class AiImageGenerationHttpException(val statusCode: Int) :
    IOException("Image generation failed with HTTP $statusCode")

internal object AiImageGenerationClient {
    fun targetFor(feature: AiBuiltinImageFeature): AiImageGenerationTarget? = synchronized(AiProviderStore) {
        val selection = aiBuiltinImageModels.selection(feature) ?: return null
        val provider = AiProviderStore.provider(selection.providerId) ?: return null
        val imageModel = provider.resolveImageModel(selection.modelId) ?: return null
        val model = imageModel.model
        AiImageGenerationTarget(
            feature = feature,
            selection = selection,
            modelSource = provider.modelConfigurationKey(),
            modelName = model.displayName(),
            sizes = imageModel.sizeTable.entries,
            supportsReference = imageModel.supportsReference,
        )
    }

    suspend fun generate(
        target: AiImageGenerationTarget,
        prompt: String,
        size: AiImageOutputSize,
        reference: AiImageReference? = null,
        onRequestStarted: () -> Unit = {},
    ): ByteArray {
        val model = synchronized(AiProviderStore) {
            val selection = target.selection
            val provider = AiProviderStore.provider(selection.providerId)
                ?: throw IOException("Image generation model is unavailable")
            if (aiBuiltinImageModels.selection(target.feature) != selection ||
                provider.modelConfigurationKey() != target.modelSource) {
                throw IOException("Image generation model changed")
            }
            provider.resolveImageModel(selection.modelId) ?: throw IOException("Image generation model is unavailable")
        }
        val request = withContext(Dispatchers.IO) { model.request(prompt, size, reference) }
        val client = aiHttpClient(maxOf(model.provider.timeoutSeconds, IMAGE_TIMEOUT_SECONDS))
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
                decodeAiImageGenerationResponse(body, api = model.api)
            }
        }
    }
}

internal fun decodeAiImageGenerationResponse(
    body: ResponseBody,
    maximumImageBytes: Int = MAX_IMAGE_BYTES,
    api: AiImageGenerationApi,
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
            GSONStrict.fromJson(it, JsonObject::class.java)
        }
    } catch (_: JsonParseException) {
        throw IOException("Image generation returned invalid data")
    }
    val base64 = response?.let(api::imageData)
        ?: throw IOException("Image generation returned no image")
    if (base64.length > maxBase64Chars) throw IOException("Generated image is too large")
    val image = base64.decodeBase64()
        ?: throw IOException("Image generation returned invalid image data")
    if (image.size == 0) throw IOException("Image generation returned no image")
    if (image.size > maximumImageBytes) throw IOException("Generated image is too large")
    return image.toByteArray()
}
