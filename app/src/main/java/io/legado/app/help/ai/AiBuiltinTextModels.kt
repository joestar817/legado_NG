package io.legado.app.help.ai

import androidx.annotation.StringRes
import io.legado.app.R
import splitties.init.appCtx

internal sealed interface AiTextModelResolution {
    data class Available(val target: AiTextModel) : AiTextModelResolution
    data class Unavailable(@param:StringRes val reason: Int) : AiTextModelResolution

    fun requireModel(): AiTextModel = when (this) {
        is Available -> target
        is Unavailable -> error(appCtx.getString(reason))
    }
}

// A shared default must satisfy every feature that can inherit it.
private val AiBuiltinFeature?.needsTextTools: Boolean
    get() = this?.requiresTools ?: AiBuiltinFeature.entries.any { it.requiresTools }

private fun AiModel.textCapabilityIssue(requiresTools: Boolean): Int? = when {
    !isTextChatModel() -> R.string.ai_builtin_text_required
    requiresTools && AiModelAbility.TOOL !in safeAbilities() -> R.string.ai_builtin_tools_required
    else -> null
}

private fun AiBuiltinFeature?.requiresReasoningOff(): Boolean =
    this == AiBuiltinFeature.READ_ALOUD

internal fun AiProviderSetting.builtinTextCandidates(
    feature: AiBuiltinFeature?,
    requireReasoningOff: Boolean = feature.requiresReasoningOff(),
): List<AiModel> {
    val needsTools = feature.needsTextTools
    val source = modelConfigurationKey()
    val vendor = modelPresetProviderId()
    return mapAvailableCatalogModels { raw ->
        effectiveModelCapabilities(raw, source, vendor).takeIf {
            it.textCapabilityIssue(needsTools) == null &&
                (!requireReasoningOff || AiTextModel(this, it).withoutReasoning(AiTextParams()) != null)
        }
    }
}

internal fun AiProviderSetting.resolveTextModel(modelId: String, requiresTools: Boolean = false): AiTextModelResolution {
    val raw = availableCatalogModel(modelId) ?: return AiTextModelResolution.Unavailable(
        modelProviderIssue() ?: if (catalogRefreshRequired) R.string.ai_model_catalog_refresh_required
        else R.string.ai_purify_model_unavailable,
    )
    val model = effectiveModelCapabilities(raw)
    val issue = model.textCapabilityIssue(requiresTools)
    return if (issue == null) AiTextModelResolution.Available(AiTextModel(this, model))
    else AiTextModelResolution.Unavailable(issue)
}

internal fun resolveBuiltinTextModel(
    feature: AiBuiltinFeature?,
    selection: AiModelSelection?,
    providers: List<AiProviderSetting> = AiProviderStore.providers(),
    requireReasoningOff: Boolean = feature.requiresReasoningOff(),
): AiTextModelResolution {
    if (selection == null) return AiTextModelResolution.Unavailable(when (feature) {
        AiBuiltinFeature.CHARACTER_CARD -> R.string.ai_character_card_pick_model
        AiBuiltinFeature.SCENE_ILLUSTRATION -> R.string.reader_scene_select_model
        null -> R.string.ai_builtin_default_model_unset
        else -> R.string.ai_purify_reasoning_select_model_first
    })
    val provider = providers.firstOrNull { it.id == selection.providerId }
        ?: return AiTextModelResolution.Unavailable(R.string.ai_purify_model_unavailable)
    val resolved = provider.resolveTextModel(selection.modelId, feature.needsTextTools)
    if (requireReasoningOff && resolved is AiTextModelResolution.Available &&
        resolved.target.withoutReasoning(AiTextParams()) == null
    ) return AiTextModelResolution.Unavailable(R.string.ai_read_aloud_requires_reasoning_off)
    return resolved
}

internal fun AiBuiltinFeature.selectedTextModel(
    providers: List<AiProviderSetting> = AiProviderStore.providers(),
): AiTextModelResolution = resolveBuiltinTextModel(this, aiBuiltinModels.selection(this), providers)

/** A null selection on a feature picks its current default. Explicit clearing is handled by the preference store. */
internal fun saveBuiltinTextModel(
    feature: AiBuiltinFeature?,
    selection: AiModelSelection?,
): AiTextModelResolution = synchronized(AiProviderStore) {
    val target = selection ?: feature?.let { aiBuiltinModels.defaultSelection() }
    val result = resolveBuiltinTextModel(feature, target)
    if (result is AiTextModelResolution.Available) {
        if (feature == null) aiBuiltinModels.saveDefault(target) else aiBuiltinModels.saveOverride(feature, selection)
    }
    result
}
