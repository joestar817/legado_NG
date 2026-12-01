package io.legado.app.help.ai

import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink

private val imageApis = mapOf(
    "openai" to OpenAiImages(),
    AiDefaultProviders.AGNES_ID to AgnesImages,
    "gemini" to GeminiImages,
    "volcengine" to ArkImages,
)
private val compatibleImages = OpenAiImages(compatible = true)
private val presetEndpoints by lazy {
    buildMap {
        for (preset in AiDefaultProviders.all()) {
            put(preset.type to preset.baseUrl.trimEnd('/'), preset)
            for (route in preset.baseUrlOptions()) put(preset.type to route.baseUrl, preset)
        }
    }
}

internal fun AiProviderSetting.imageGenerationApi(): AiImageGenerationApi? {
    val endpoint = baseUrl.trim().toHttpUrlOrNull() ?: return null
    if (endpoint.hasUserInfo() || endpoint.query != null || endpoint.fragment != null) return null
    if (builtIn) return imageApis[officialModelProviderId()]
    val preset = presetEndpoints[type to endpoint.toString().trimEnd('/')]
    if (preset != null) return imageApis[preset.id]
    return when (type) {
        AiProviderType.OPENAI -> compatibleImages
        AiProviderType.GOOGLE -> GeminiImages
        AiProviderType.CLAUDE -> null
    }
}

internal fun AiProviderSetting.imageGenerationModels(): List<AiModel> {
    val api = imageGenerationApi() ?: return emptyList()
    return mapAvailableCatalogModels { resolveImageModel(it, api)?.model }
}

internal fun AiProviderSetting.imageGenerationModel(modelId: String): AiModel? = resolveImageModel(modelId)?.model

internal fun AiProviderSetting.resolveImageModel(modelId: String): AiImageModel? {
    val api = imageGenerationApi() ?: return null
    val model = availableCatalogModel(modelId) ?: return null
    return resolveImageModel(model, api)
}

private fun AiProviderSetting.resolveImageModel(
    model: AiModel,
    api: AiImageGenerationApi,
): AiImageModel? {
    if (model.id.isNullOrBlank()) return null
    val effective = effectiveModelCapabilities(model)
    if (!api.accepts(effective) || AiModelModality.TEXT !in effective.safeInputModalities() ||
        AiModelModality.IMAGE !in effective.safeOutputModalities()) return null
    val sizes = api.sizes(effective.id) ?: return null
    return AiImageModel(this, effective, api, sizes)
}

internal class AiImageModel(
    val provider: AiProviderSetting,
    val model: AiModel,
    val api: AiImageGenerationApi,
    val sizeTable: AiImageOutputSizeTable,
) {
    val supportsReference: Boolean get() = api.supportsReference(model)

    fun request(prompt: String, size: AiImageOutputSize, reference: AiImageReference? = null): Request {
        if (prompt.isBlank()) throw IOException("Image prompt is empty")
        if (size !in sizeTable.entries) throw IOException("Image size is unavailable for this model")
        if (reference != null) {
            if (!supportsReference) throw IOException("Image model does not support reference images")
            reference.validate()
        }
        val key = provider.apiKeyForRequest().trim()
        if (key.isEmpty() || key.any { it !in '!'..'~' }) throw IOException("Image API key is unavailable or invalid")
        val request = api.request(this, prompt, size, reference, key)
        val payload = checkNotNull(request.body)
        // Generated images may incur a charge. A one-shot body also keeps image data out of NetworkLog.
        return request.newBuilder().post(object : RequestBody() {
            override fun contentType() = payload.contentType()
            override fun contentLength() = payload.contentLength()
            override fun writeTo(sink: BufferedSink) = payload.writeTo(sink)
            override fun isOneShot() = true
        }).build()
    }
}
