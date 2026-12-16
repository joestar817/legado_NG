package io.legado.app.help.ai

import com.google.gson.annotations.SerializedName

internal data class AiPurifyReviewRow(
    @SerializedName("source") val source: AiPurifyInput,
    @SerializedName("cues") val cues: List<AiPurifyCue>,
    @SerializedName("accepted") val accepted: List<AiPurifyEdit>,
    @SerializedName("tickets") val tickets: List<AiPurifyReviewTicket>,
)

internal data class AiPurifyCue(
    @SerializedName("start") val start: Int,
    @SerializedName("text") val text: String,
    @SerializedName("reason") val reason: String,
)

internal data class AiPurifyReviewTicket(
    @SerializedName("key") val key: String,
    @Transient val rowId: Int,
    @SerializedName("draft") val draft: AiPurifyRuleCandidate,
    @SerializedName("localEdits") val edits: List<AiPurifyEdit>,
    @SerializedName("tailAlternative") val tailAlternative: AiPurifyEdit?,
    @SerializedName("observations") val observations: List<String>,
    @Transient val sourceProof: Boolean = false,
)

internal data class AiPurifyReviewDecision(
    @SerializedName("key") val key: String?,
    @SerializedName("action") val action: String?,
    @SerializedName("rules") val rules: List<AiPurifyRuleCandidate?>? = null,
)

internal data class AiPurifyReviewReply(
    @SerializedName("decisions") val decisions: List<AiPurifyReviewDecision?>? = null,
    @SerializedName("additional") val additional: List<AiPurifyRuleCandidate?>? = null,
)

internal data class AiPurifyReviewPacketRow(
    @SerializedName("source") val source: AiPurifyInput,
    @SerializedName("cues") val cues: List<AiPurifyCue>?,
    @SerializedName("accepted") val accepted: List<AiPurifyEdit>?,
    @SerializedName("tickets") val tickets: List<AiPurifyReviewPacketTicket>?,
)

internal data class AiPurifyReviewPacketTicket(
    @SerializedName("key") val key: String,
    @SerializedName("localEdits") val edits: List<AiPurifyEdit>?,
    @SerializedName("draft") val draft: AiPurifyRuleCandidate?,
    @SerializedName("tailAlternative") val tailAlternative: AiPurifyEdit?,
    @SerializedName("observations") val observations: List<String>?,
)
