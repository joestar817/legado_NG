package io.legado.app.help.ai

import com.google.gson.annotations.SerializedName

data class AiModel(
    @SerializedName(value = "id", alternate = ["a"])
    val id: String,
    @SerializedName(value = "name", alternate = ["b"])
    val name: String = id,
    @SerializedName(value = "displayName")
    val displayName: String = "",
    @SerializedName(value = "ownedBy", alternate = ["owned_by", "c"])
    val ownedBy: String = "",
    @SerializedName(value = "type")
    val type: AiModelType = AiModelType.CHAT,
    @SerializedName(value = "inputModalities", alternate = ["d"])
    val inputModalities: List<AiModelModality> = emptyList(),
    @SerializedName(value = "outputModalities", alternate = ["e"])
    val outputModalities: List<AiModelModality> = emptyList(),
    @SerializedName(value = "abilities", alternate = ["f"])
    val abilities: List<AiModelAbility> = emptyList(),
    @SerializedName(value = "modelInfo", alternate = ["deepSeekModelInfo"])
    val modelInfo: AiModelInfo? = null,
    @SerializedName(value = "modelSettings", alternate = ["deepSeekModelSettings"])
    val modelSettings: AiModelSettings? = null,
    @SerializedName("manualModelEndpoint")
    val manualModelEndpoint: String? = null,
) {
    internal fun displayName(): String = displayName.orEmpty().ifBlank {
        val modelId = id.orEmpty()
        val rawName = name.orEmpty().ifBlank { modelId }.trim()
        rawName.substringAfterLast('/').ifBlank { modelId.substringAfterLast('/').ifBlank { modelId } }
    }
}

internal fun AiModel.safeInputModalities(): List<AiModelModality> = inputModalities.orEmpty()

internal fun AiModel.safeOutputModalities(): List<AiModelModality> = outputModalities.orEmpty()

internal fun AiModel.safeAbilities(): List<AiModelAbility> = abilities.orEmpty()

internal fun AiModel.safeType(): AiModelType = runCatching { type }.getOrNull() ?: AiModelType.CHAT

enum class AiModelType {
    @SerializedName("chat")
    CHAT,

    @SerializedName("image")
    IMAGE,

    @SerializedName("embedding")
    EMBEDDING,

    @SerializedName("video")
    VIDEO,

    @SerializedName("asr")
    ASR,

    @SerializedName("tts")
    TTS,

    @SerializedName("ocr")
    OCR,

    @SerializedName("other")
    OTHER
}

enum class AiModelModality {
    @SerializedName("text")
    TEXT,

    @SerializedName("image")
    IMAGE,

    @SerializedName("audio")
    AUDIO,

    @SerializedName("video")
    VIDEO,

    @SerializedName("file")
    FILE
}

enum class AiModelAbility {
    @SerializedName("asr")
    ASR,

    @SerializedName("tts")
    TTS,

    @SerializedName("tool")
    TOOL,

    @SerializedName("reasoning")
    REASONING
}
