package io.legado.app.ui.config

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.window.Dialog
import io.legado.app.R
import io.legado.app.help.ai.AiBuiltinFeature
import io.legado.app.help.ai.AiModel
import io.legado.app.help.ai.AiProviderSetting
import io.legado.app.help.ai.AiProviderStore
import io.legado.app.help.ai.AiReasoningSelection
import io.legado.app.help.ai.DEFAULT_REASONING_CHOICE
import io.legado.app.help.ai.DISABLE_REASONING_CHOICE
import io.legado.app.help.ai.ENABLE_REASONING_CHOICE
import io.legado.app.help.ai.AiTextModelResolution
import io.legado.app.help.ai.selectedTextModel
import io.legado.app.help.ai.aiBuiltinModels
import io.legado.app.help.ai.resolveBuiltinTextModel
import io.legado.app.help.ai.modelReasoning
import io.legado.app.help.ai.reasoningBudgetChoice
import io.legado.app.help.ai.resolveChoice
import io.legado.app.ui.design.components.NgDialogVariant
import io.legado.app.ui.design.components.compose.NgDialog
import io.legado.app.ui.design.components.compose.NgDialogTextActionButton
import io.legado.app.ui.design.components.compose.NgFormField
import io.legado.app.ui.design.components.compose.NgFormFieldVariant

@Composable
internal fun AiAssistantReasoningControls(
    model: AiAssistantConfigUi.AssistantModelOption,
    onChanged: () -> Unit,
) {
    AiModelReasoningControls(
        title = stringResource(R.string.ai_assistant_reasoning_title),
        createPicker = model::reasoningPicker,
        onChanged = onChanged,
    )
}

@Composable
internal fun AiModelReasoningControls(
    title: String,
    createPicker: () -> AiModelReasoningPicker?,
    onChanged: () -> Unit,
) {
    var revision by remember(createPicker) { mutableIntStateOf(0) }
    val picker = remember(createPicker, revision) { createPicker() } ?: return
    var editingBudget by remember(createPicker) { mutableStateOf(false) }
    val budgetRange = picker.budgetRange
    AiReasoningScale(
        title = title,
        picker = picker,
        footer = if (budgetRange == null) null else {
            {
                NgDialogTextActionButton(
                    text = stringResource(R.string.ai_reasoning_budget),
                    onClick = { editingBudget = true },
                )
            }
        },
        onSelect = { index ->
            picker.select(index)
            revision++
            onChanged()
        },
    )
    if (editingBudget && budgetRange != null) {
        var input by remember { mutableStateOf(picker.budgetTokens?.toString().orEmpty()) }
        val tokens = input.trim().toIntOrNull()?.takeIf { it in budgetRange }
        Dialog(onDismissRequest = { editingBudget = false }) {
            NgDialog(
                title = stringResource(R.string.ai_reasoning_budget),
                variant = NgDialogVariant.EDITOR,
                actions = {
                    NgDialogTextActionButton(
                        text = stringResource(android.R.string.cancel),
                        onClick = { editingBudget = false },
                    )
                    NgDialogTextActionButton(
                        text = stringResource(R.string.save),
                        enabled = tokens != null,
                        onClick = {
                            if (tokens != null) {
                                picker.selectBudget(tokens)
                                editingBudget = false
                                revision++
                                onChanged()
                            }
                        },
                    )
                },
            ) {
                NgFormField(
                    label = stringResource(R.string.ai_reasoning_budget_token_label),
                    value = input,
                    onValueChange = { input = it },
                    isError = input.isNotBlank() && tokens == null,
                    supportingText = stringResource(
                        R.string.ai_reasoning_budget_range, budgetRange.first, budgetRange.last,
                    ),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    variant = NgFormFieldVariant.DIALOG_UNDERLINE,
                )
            }
        }
    }
}

internal class AiModelReasoningPicker(
    private val reasoning: AiReasoningSelection,
    val allowReselect: Boolean = false,
    private val onSelect: (String) -> Unit,
) {
    val options: List<String> get() = reasoning.options
    val available: Boolean get() = reasoning.hasControls
    val selectedIndex: Int get() = reasoning.options.indexOf(reasoning.selected).coerceAtLeast(0)
    val budgetRange: IntRange? get() = reasoning.budgetRange
    val budgetTokens: Int? get() = reasoning.budgetTokens

    fun currentLabels(context: Context): List<String> = reasoning.options.map { label(context, it) }

    fun selectedLabel(context: Context): String = label(context, reasoning.selected)

    fun description(context: Context): String? = if (reasoning.isTrial) {
        context.getString(R.string.ai_assistant_reasoning_trial)
    } else {
        null
    }

    fun dialAt(index: Int): AiReasoningDial = reasoning.dial(options[index])

    fun select(index: Int) {
        reasoning.options.getOrNull(index)?.let(onSelect)
    }

    fun selectBudget(tokens: Int) {
        if (reasoning.budgetRange?.contains(tokens) == true) onSelect(reasoningBudgetChoice(tokens))
    }

    private fun label(context: Context, value: String): String {
        reasoning.budgetTokens?.takeIf { value == reasoning.selected }?.let { tokens ->
            return context.getString(R.string.ai_catalog_token_count, java.text.NumberFormat.getIntegerInstance().format(tokens))
        }
        return when (value) {
            DISABLE_REASONING_CHOICE -> context.getString(R.string.ai_reasoning_level_off)
            DEFAULT_REASONING_CHOICE -> context.getString(R.string.ai_reasoning_level_auto)
            ENABLE_REASONING_CHOICE -> context.getString(R.string.ai_reasoning_level_on)
            else -> value
        }
    }
}

internal fun AiProviderSetting.reasoningPicker(model: AiModel, feature: AiBuiltinFeature): AiModelReasoningPicker {
    val preferred = feature.reasoningChoice
    val selection = modelReasoning(model).resolveChoice(preferred)
    return AiModelReasoningPicker(selection, allowReselect = preferred != selection.selected) {
        feature.reasoningChoice = it
    }
}

@Immutable
internal data class AiReasoningSetting(
    val summary: String = "",
    val dial: AiReasoningDial = AiReasoningDial(),
    val available: Boolean = false,
)

internal fun Context.reasoningSetting(
    picker: AiModelReasoningPicker?,
    @StringRes noModel: Int = R.string.ai_purify_reasoning_select_model_first,
    @StringRes unsupported: Int = R.string.ai_purify_reasoning_unsupported,
): AiReasoningSetting = when {
    picker == null -> AiReasoningSetting(getString(noModel))
    !picker.available -> AiReasoningSetting(getString(unsupported))
    else -> AiReasoningSetting(picker.selectedLabel(this), picker.dialAt(picker.selectedIndex), true)
}

internal fun AiBuiltinFeature.reasoningPicker(
    providers: List<AiProviderSetting> = AiProviderStore.providers(),
): AiModelReasoningPicker? {
    val target = (selectedTextModel(providers) as? AiTextModelResolution.Available)?.target ?: return null
    return target.provider.reasoningPicker(target.model, this)
}

internal fun Context.builtinReasoningSetting(feature: AiBuiltinFeature, providers: List<AiProviderSetting>): AiReasoningSetting {
    val selection = aiBuiltinModels.selection(feature)
    val result = resolveBuiltinTextModel(feature, selection, providers)
    if (selection != null && result is AiTextModelResolution.Unavailable) return AiReasoningSetting(getString(result.reason))
    val choice = (result as? AiTextModelResolution.Available)?.target
    return reasoningSetting(choice?.provider?.reasoningPicker(choice.model, feature), noModel = when (feature) {
        AiBuiltinFeature.READ_ALOUD -> R.string.ai_read_aloud_reasoning_select_model_first
        AiBuiltinFeature.SCENE_ILLUSTRATION -> R.string.ai_scene_illustration_reasoning_select_model_first
        else -> R.string.ai_purify_reasoning_select_model_first
    }, unsupported = if (feature == AiBuiltinFeature.READ_ALOUD) R.string.ai_read_aloud_reasoning_unsupported
        else R.string.ai_purify_reasoning_unsupported)
}
