package io.legado.app.help.ai

internal enum class AiImageGenerationProtocol {
    OPENAI,
    AGNES,
}

internal fun AiProviderSetting.imageGenerationProtocol(): AiImageGenerationProtocol? =
    when (officialModelProviderId()) {
        "openai" -> AiImageGenerationProtocol.OPENAI
        AiDefaultProviders.AGNES_ID -> AiImageGenerationProtocol.AGNES
        else -> null
    }

internal fun AiProviderSetting.imageGenerationModels(): List<AiModel> {
    val protocol = imageGenerationProtocol() ?: return emptyList()
    return mapAvailableCatalogModels { model -> imageGenerationModel(model, protocol) }
}

internal fun AiProviderSetting.imageGenerationModel(modelId: String): AiModel? {
    val protocol = imageGenerationProtocol() ?: return null
    val model = availableCatalogModel(modelId) ?: return null
    return imageGenerationModel(model, protocol)
}

private fun AiProviderSetting.imageGenerationModel(
    model: AiModel,
    protocol: AiImageGenerationProtocol,
): AiModel? {
    if (model.id.isNullOrBlank() || protocol.outputSizeTable(model.id) == null) return null
    return effectiveModelCapabilities(model).takeIf {
        it.safeType() == AiModelType.IMAGE &&
            AiModelModality.TEXT in it.safeInputModalities() &&
            AiModelModality.IMAGE in it.safeOutputModalities()
    }
}

internal fun AiModel.supportsImageReference(): Boolean =
    AiModelModality.IMAGE in safeInputModalities()
