package io.legado.app.ui.config

import android.content.Context

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.help.ai.AiBuiltinFeature
import io.legado.app.help.ai.AiBuiltinImageFeature
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.AiExternalSearchSettings
import io.legado.app.help.ai.AiModel
import io.legado.app.help.ai.AiModelSelection
import io.legado.app.help.ai.AiProviderSetting
import io.legado.app.help.ai.aiBuiltinModels
import io.legado.app.help.ai.aiBuiltinImageModels
import io.legado.app.help.ai.characterCardModel
import io.legado.app.help.ai.imageGenerationModel
import io.legado.app.ui.design.components.NgSettingsTrailing
import io.legado.app.ui.design.components.compose.NgDockSlider
import io.legado.app.ui.design.components.compose.NgExpandableSettingsItem
import io.legado.app.ui.design.components.compose.NgExpandableSettingsItemVariant
import io.legado.app.ui.design.components.compose.NgFormControlGroup
import io.legado.app.ui.design.components.compose.NgFormGroupDivider
import io.legado.app.ui.design.components.compose.NgFormNumberSettingRow
import io.legado.app.ui.design.components.compose.NgFormNumberSettingRowVariant
import io.legado.app.ui.design.components.compose.NgFormPanelSectionTitle
import io.legado.app.ui.design.components.compose.NgFormSwitchSettingRow
import io.legado.app.ui.design.components.compose.NgSettingsGroup
import io.legado.app.ui.design.components.compose.NgSettingsIcon
import io.legado.app.ui.design.components.compose.NgSettingsItem
import io.legado.app.ui.design.components.compose.NgSettingsSectionLabel
import io.legado.app.ui.design.components.compose.NgSliderVariant
import kotlin.math.roundToInt

@Immutable
internal data class AiPurifyModelSettingsScreenState(
    val modelSummary: String = "",
    val reasoningSummary: String = "",
    val settingsSummary: String = "",
    val reasoningAvailable: Boolean = false,
)

internal sealed interface AiPurifyModelSettingsAction {
    data object SelectModel : AiPurifyModelSettingsAction
    data object SelectReasoning : AiPurifyModelSettingsAction
    data object OpenSettings : AiPurifyModelSettingsAction
}

@Composable
internal fun AiPurifyModelSettingsScreen(
    state: AiPurifyModelSettingsScreenState,
    onAction: (AiPurifyModelSettingsAction) -> Unit,
) {
    AiSingleGroupSettingsScreen {
        AiSettingsEntry(
            title = stringResource(R.string.ai_purify_model_setting),
            summary = state.modelSummary,
            iconRes = R.drawable.ic_ai_purify,
            summaryMaxLines = 2,
            onClick = { onAction(AiPurifyModelSettingsAction.SelectModel) },
        )
        AiSettingsEntry(
            title = stringResource(R.string.ai_purify_reasoning_level),
            summary = state.reasoningSummary,
            iconRes = R.drawable.ic_ai_capability_reasoning,
            summaryMaxLines = 2,
            modifier = Modifier.alpha(if (state.reasoningAvailable) 1f else 0.55f),
            onClick = { onAction(AiPurifyModelSettingsAction.SelectReasoning) },
        )
        AiSettingsEntry(
            title = stringResource(R.string.ai_purify_settings),
            summary = state.settingsSummary,
            iconRes = R.drawable.ic_ai_purify,
            onClick = { onAction(AiPurifyModelSettingsAction.OpenSettings) },
        )
    }
}

@Immutable
internal data class AiCharacterCardModelSettingsState(
    val modelSummary: String = "",
    val reasoningSummary: String = "",
    val reasoningAvailable: Boolean = false,
    val concurrencyLimit: Int = AiConfig.DEFAULT_CHARACTER_CARD_CONCURRENCY_LIMIT,
    val imageModelSummary: String = "",
)

internal fun Context.characterCardModelSettingsState(
    providers: List<AiProviderSetting>,
): AiCharacterCardModelSettingsState {
    val selected = AiConfig.selectedCharacterCardModel(providers)
    val reasoningAvailable = selected?.model?.supportsReasoning() == true
    val reasoningSummary = when {
        selected == null -> getString(R.string.ai_purify_reasoning_select_model_first)
        !reasoningAvailable -> getString(R.string.ai_purify_reasoning_unsupported)
        else -> AiConfig.characterCardReasoningLevel.displayName(this)
    }
    return AiCharacterCardModelSettingsState(
        modelSummary = builtinFeatureModelSummary(AiBuiltinFeature.CHARACTER_CARD, providers),
        reasoningSummary = reasoningSummary,
        reasoningAvailable = reasoningAvailable,
        concurrencyLimit = AiConfig.characterCardConcurrencyLimit,
        imageModelSummary = imageGenerationModelSummary(providers, AiBuiltinImageFeature.CHARACTER_CARD),
    )
}

@Composable
internal fun AiCharacterCardModelSettingsScreen(
    state: AiCharacterCardModelSettingsState,
    enabledPortraitStyles: Int,
    onManagePortraitStyles: () -> Unit,
    onSelectModel: () -> Unit,
    onSelectReasoning: () -> Unit,
    onConcurrencyLimitChange: (Int) -> Unit,
    onConcurrencyLimitChangeFinished: () -> Unit,
    onSelectImageModel: () -> Unit,
) {
    var concurrencyExpanded by rememberSaveable { mutableStateOf(false) }
    val concurrencyTitle = stringResource(R.string.ai_character_card_concurrency_limit)
    val range = AiConfig.CHARACTER_CARD_CONCURRENCY_RANGE
    AiSingleGroupSettingsScreen {
        AiSettingsEntry(
            title = stringResource(R.string.ai_character_card_model),
            summary = state.modelSummary,
            iconRes = R.drawable.ic_read_menu_characters,
            summaryMaxLines = 2,
            onClick = onSelectModel,
        )
        AiSettingsEntry(
            title = stringResource(R.string.ai_purify_reasoning_level),
            summary = state.reasoningSummary,
            iconRes = R.drawable.ic_ai_capability_reasoning,
            summaryMaxLines = 2,
            modifier = Modifier.alpha(if (state.reasoningAvailable) 1f else 0.55f),
            onClick = onSelectReasoning,
        )
        NgExpandableSettingsItem(
            title = concurrencyTitle,
            summary = stringResource(
                R.string.ai_character_card_concurrency_limit_summary,
                state.concurrencyLimit,
            ),
            expanded = concurrencyExpanded,
            onExpandedChange = { concurrencyExpanded = it },
            variant = NgExpandableSettingsItemVariant.REGULAR_LEADING,
            leadingIconRes = R.drawable.ic_ai,
        ) {
            NgDockSlider(
                title = concurrencyTitle,
                valueText = state.concurrencyLimit.toString(),
                minimumText = range.first.toString(),
                maximumText = range.last.toString(),
                value = state.concurrencyLimit.toFloat(),
                valueRange = range.first.toFloat()..range.last.toFloat(),
                steps = range.last - range.first - 1,
                variant = NgSliderVariant.DISCRETE,
                onValueChange = { onConcurrencyLimitChange(it.roundToInt()) },
                onValueChangeFinished = onConcurrencyLimitChangeFinished,
            )
        }
        AiSettingsEntry(
            title = stringResource(R.string.ai_image_generation_model),
            summary = state.imageModelSummary,
            iconRes = R.drawable.ic_ai_model_image,
            summaryMaxLines = 2,
            onClick = onSelectImageModel,
        )
        AiSettingsEntry(
            title = stringResource(R.string.ai_portrait_style_manage),
            summary = stringResource(R.string.ai_portrait_style_enabled_count, enabledPortraitStyles),
            iconRes = R.drawable.ic_ai_portrait_style,
            onClick = onManagePortraitStyles,
        )
    }
}

internal fun Context.imageGenerationModelSummary(
    providers: List<AiProviderSetting>,
    feature: AiBuiltinImageFeature? = null,
): String {
    val selection = if (feature == null) {
        aiBuiltinImageModels.defaultSelection() ?: return getString(R.string.ai_purify_model_not_selected)
    } else {
        aiBuiltinImageModels.overrideSelection(feature) ?: return getString(R.string.ai_builtin_follow_default)
    }
    val provider = providers.firstOrNull { it.id == selection.providerId }
        ?: return getString(R.string.ai_purify_model_unavailable)
    val model = provider.imageGenerationModel(selection.modelId)
        ?: return getString(R.string.ai_purify_model_unavailable)
    return model.displayName()
}

@Immutable
internal data class AiReadAloudModelSettingsScreenState(
    val modelSummary: String = "",
    val reasoningSummary: String = "",
    val preloadSummary: String = "",
    val preloadCount: Int = AiConfig.DEFAULT_READ_ALOUD_STORYBOARD_PRELOAD_COUNT,
    val reasoningAvailable: Boolean = false,
)

internal sealed interface AiReadAloudModelSettingsAction {
    data object SelectModel : AiReadAloudModelSettingsAction
    data object SelectReasoning : AiReadAloudModelSettingsAction
    data class PreloadCountChanged(val value: Int) : AiReadAloudModelSettingsAction
    data object PreloadCountChangeFinished : AiReadAloudModelSettingsAction
}

@Composable
internal fun AiReadAloudModelSettingsScreen(
    state: AiReadAloudModelSettingsScreenState,
    onAction: (AiReadAloudModelSettingsAction) -> Unit,
) {
    var preloadExpanded by rememberSaveable { mutableStateOf(false) }
    AiSingleGroupSettingsScreen {
        AiSettingsEntry(
            title = stringResource(R.string.ai_read_aloud_storyboard_model_setting),
            summary = state.modelSummary,
            iconRes = R.drawable.ic_ai,
            summaryMaxLines = 2,
            onClick = { onAction(AiReadAloudModelSettingsAction.SelectModel) },
        )
        AiSettingsEntry(
            title = stringResource(R.string.ai_read_aloud_reasoning_level),
            summary = state.reasoningSummary,
            iconRes = R.drawable.ic_ai_capability_reasoning,
            summaryMaxLines = 2,
            modifier = Modifier.alpha(if (state.reasoningAvailable) 1f else 0.55f),
            onClick = { onAction(AiReadAloudModelSettingsAction.SelectReasoning) },
        )
        NgExpandableSettingsItem(
            title = stringResource(R.string.ai_read_aloud_storyboard_preload_count),
            summary = state.preloadSummary,
            expanded = preloadExpanded,
            onExpandedChange = { preloadExpanded = it },
            variant = NgExpandableSettingsItemVariant.REGULAR_LEADING,
            leadingIconRes = R.drawable.ic_ai,
        ) {
            NgDockSlider(
                title = stringResource(R.string.ai_read_aloud_storyboard_preload_count),
                valueText = state.preloadCount.toString(),
                minimumText = AiConfig.MIN_READ_ALOUD_STORYBOARD_PRELOAD_COUNT.toString(),
                maximumText = AiConfig.MAX_READ_ALOUD_STORYBOARD_PRELOAD_COUNT.toString(),
                value = state.preloadCount.toFloat(),
                valueRange = AiConfig.MIN_READ_ALOUD_STORYBOARD_PRELOAD_COUNT.toFloat()..
                    AiConfig.MAX_READ_ALOUD_STORYBOARD_PRELOAD_COUNT.toFloat(),
                steps = AiConfig.MAX_READ_ALOUD_STORYBOARD_PRELOAD_COUNT -
                    AiConfig.MIN_READ_ALOUD_STORYBOARD_PRELOAD_COUNT - 1,
                variant = NgSliderVariant.DISCRETE,
                onValueChange = { value ->
                    onAction(
                        AiReadAloudModelSettingsAction.PreloadCountChanged(
                            value.roundToInt()
                        )
                    )
                },
                onValueChangeFinished = {
                    onAction(AiReadAloudModelSettingsAction.PreloadCountChangeFinished)
                },
            )
        }
    }
}

@Immutable
internal data class AiAssistantModelSettingsScreenState(
    val modelSummary: String = "",
    val reasoningSummary: String = "",
    val contextWindowSummary: String = "",
    val compactionThresholdSummary: String = "",
    val internalMcpEnabled: Boolean = false,
    val internalMcpSummary: String = "",
    val memoryEnabled: Boolean = false,
    val memorySummary: String = "",
    val operationPermissionSummary: String = "",
    val reasoningAvailable: Boolean = false,
)

internal sealed interface AiAssistantModelSettingsAction {
    data object SelectModel : AiAssistantModelSettingsAction
    data object SelectReasoning : AiAssistantModelSettingsAction
    data object SelectContextWindow : AiAssistantModelSettingsAction
    data object SelectCompactionThreshold : AiAssistantModelSettingsAction
    data object OpenWebSettings : AiAssistantModelSettingsAction
    data class InternalMcpChanged(val enabled: Boolean) : AiAssistantModelSettingsAction
    data class MemoryChanged(val enabled: Boolean) : AiAssistantModelSettingsAction
    data object OpenMemory : AiAssistantModelSettingsAction
    data object OpenOperationPermission : AiAssistantModelSettingsAction
}

@Composable
internal fun AiAssistantModelSettingsScreen(
    state: AiAssistantModelSettingsScreenState,
    searchSettings: AiExternalSearchSettings,
    onAction: (AiAssistantModelSettingsAction) -> Unit,
) {
    AiSingleGroupSettingsScreen {
        AiSettingsEntry(
            title = stringResource(R.string.ai_assistant_model_setting),
            summary = state.modelSummary,
            iconRes = R.drawable.ic_ai,
            summaryMaxLines = 2,
            onClick = { onAction(AiAssistantModelSettingsAction.SelectModel) },
        )
        AiSettingsEntry(
            title = stringResource(R.string.ai_assistant_reasoning_level),
            summary = state.reasoningSummary,
            iconRes = R.drawable.ic_ai_capability_reasoning,
            summaryMaxLines = 2,
            modifier = Modifier.alpha(if (state.reasoningAvailable) 1f else 0.55f),
            onClick = { onAction(AiAssistantModelSettingsAction.SelectReasoning) },
        )
        AiSettingsEntry(
            title = stringResource(R.string.ai_assistant_context_window),
            summary = state.contextWindowSummary,
            iconRes = R.drawable.ic_ai_context_menu,
            summaryMaxLines = 2,
            onClick = { onAction(AiAssistantModelSettingsAction.SelectContextWindow) },
        )
        AiSettingsEntry(
            title = stringResource(R.string.ai_context_compaction_threshold),
            summary = state.compactionThresholdSummary,
            iconRes = R.drawable.ic_read_aloud_speed,
            summaryMaxLines = 2,
            onClick = { onAction(AiAssistantModelSettingsAction.SelectCompactionThreshold) },
        )
        AiSettingsEntry(
            title = stringResource(R.string.ai_assistant_web_settings),
            summary = assistantWebSettingsSummary(searchSettings),
            iconRes = R.drawable.ic_cfg_web,
            summaryMaxLines = 2,
            onClick = { onAction(AiAssistantModelSettingsAction.OpenWebSettings) },
        )
        AiSettingsSwitchEntry(
            title = stringResource(R.string.ai_internal_mcp),
            summary = state.internalMcpSummary,
            iconRes = R.drawable.ic_ai_capability_tool,
            checked = state.internalMcpEnabled,
            onCheckedChange = {
                onAction(AiAssistantModelSettingsAction.InternalMcpChanged(it))
            },
        )
        AiSettingsSwitchEntry(
            title = stringResource(R.string.ai_memory),
            summary = state.memorySummary,
            iconRes = R.drawable.ic_ai_context_menu,
            checked = state.memoryEnabled,
            rowClickToggles = false,
            showClickIndication = true,
            onClick = { onAction(AiAssistantModelSettingsAction.OpenMemory) },
            onCheckedChange = { onAction(AiAssistantModelSettingsAction.MemoryChanged(it)) },
        )
        AiSettingsEntry(
            title = stringResource(R.string.ai_operation_permission),
            summary = state.operationPermissionSummary,
            iconRes = R.drawable.ic_lock_outline,
            summaryMaxLines = 2,
            onClick = { onAction(AiAssistantModelSettingsAction.OpenOperationPermission) },
        )
    }
}

internal enum class AiPurifyNumberField {
    PARAGRAPH_LIMIT,
    CHAPTER_CONCURRENCY,
    CHAPTER_RETRY_COUNT,
    CHAPTER_SEGMENT_LIMIT,
    CHAPTER_SAMPLE_LIMIT,
}

internal fun AiPurifyNumberField.valueRange(): IntRange {
    return when (this) {
        AiPurifyNumberField.PARAGRAPH_LIMIT -> {
            AiConfig.MIN_PURIFY_PARAGRAPH_LIMIT..AiConfig.MAX_PURIFY_PARAGRAPH_LIMIT
        }
        AiPurifyNumberField.CHAPTER_CONCURRENCY -> {
            AiConfig.MIN_PURIFY_CHAPTER_CONCURRENCY_LIMIT..
                AiConfig.MAX_PURIFY_CHAPTER_CONCURRENCY_LIMIT
        }
        AiPurifyNumberField.CHAPTER_RETRY_COUNT -> {
            AiConfig.MIN_PURIFY_CHAPTER_RETRY_COUNT..AiConfig.MAX_PURIFY_CHAPTER_RETRY_COUNT
        }
        AiPurifyNumberField.CHAPTER_SEGMENT_LIMIT -> {
            AiConfig.MIN_PURIFY_CHAPTER_SEGMENT_LIMIT..AiConfig.MAX_PURIFY_CHAPTER_SEGMENT_LIMIT
        }
        AiPurifyNumberField.CHAPTER_SAMPLE_LIMIT -> {
            AiConfig.MIN_PURIFY_CHAPTER_SAMPLE_LIMIT..AiConfig.MAX_PURIFY_CHAPTER_SAMPLE_LIMIT
        }
    }
}

internal enum class AiPurifyRuleType {
    TYPO,
    NOISE,
    AD,
}

@Immutable
internal data class AiPurifySettingsScreenState(
    val paragraphAutoApply: Boolean = false,
    val paragraphAutoApplySummary: String = "",
    val paragraphIntercept: Boolean = false,
    val paragraphLimit: String = "",
    val chapterAutoApply: Boolean = false,
    val chapterAutoApplySummary: String = "",
    val chapterIntercept: Boolean = false,
    val chapterRuleTypo: Boolean = true,
    val chapterRuleNoise: Boolean = true,
    val chapterRuleAd: Boolean = true,
    val chapterConcurrency: String = "",
    val chapterRetryCount: String = "",
    val chapterSegmentLimit: String = "",
    val chapterSampleLimit: String = "",
)

internal sealed interface AiPurifySettingsAction {
    data class ParagraphAutoApplyChanged(val enabled: Boolean) : AiPurifySettingsAction
    data class ParagraphInterceptChanged(val enabled: Boolean) : AiPurifySettingsAction
    data class ChapterAutoApplyChanged(val enabled: Boolean) : AiPurifySettingsAction
    data class ChapterInterceptChanged(val enabled: Boolean) : AiPurifySettingsAction
    data class ChapterRuleTypeChanged(
        val type: AiPurifyRuleType,
        val enabled: Boolean,
    ) : AiPurifySettingsAction
    data class NumberChanged(
        val field: AiPurifyNumberField,
        val value: String,
    ) : AiPurifySettingsAction
    data class NumberStepChanged(
        val field: AiPurifyNumberField,
        val value: Int,
    ) : AiPurifySettingsAction
    data class NumberStepFinished(val field: AiPurifyNumberField) : AiPurifySettingsAction
    data class NumberFocusLost(val field: AiPurifyNumberField) : AiPurifySettingsAction
}

@Composable
internal fun AiPurifySettingsScreen(
    state: AiPurifySettingsScreenState,
    onAction: (AiPurifySettingsAction) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val numberKeyboardActions = KeyboardActions(
        onDone = { focusManager.clearFocus() },
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 20.dp),
    ) {
        NgSettingsSectionLabel(stringResource(R.string.ai_purify_paragraph_section))
        NgFormControlGroup(
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            NgFormSwitchSettingRow(
                title = stringResource(R.string.ai_purify_auto_apply),
                summary = state.paragraphAutoApplySummary,
                checked = state.paragraphAutoApply,
                onCheckedChange = {
                    onAction(AiPurifySettingsAction.ParagraphAutoApplyChanged(it))
                },
            )
            NgFormGroupDivider(horizontalPadding = 14.dp)
            NgFormSwitchSettingRow(
                title = stringResource(R.string.ai_purify_exception_intercept),
                summary = stringResource(R.string.ai_purify_exception_intercept_summary),
                checked = state.paragraphIntercept,
                onCheckedChange = {
                    onAction(AiPurifySettingsAction.ParagraphInterceptChanged(it))
                },
            )
            NgFormGroupDivider(horizontalPadding = 14.dp)
            AiPurifyNumberFormRow(
                title = stringResource(R.string.ai_purify_paragraph_limit),
                summary = stringResource(R.string.ai_purify_paragraph_limit_summary),
                field = AiPurifyNumberField.PARAGRAPH_LIMIT,
                value = state.paragraphLimit,
                keyboardActions = numberKeyboardActions,
                onAction = onAction,
            )
        }

        Spacer(Modifier.height(18.dp))
        NgSettingsSectionLabel(stringResource(R.string.ai_purify_chapter_section))
        NgFormControlGroup(
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            NgFormSwitchSettingRow(
                title = stringResource(R.string.ai_purify_auto_apply),
                summary = state.chapterAutoApplySummary,
                checked = state.chapterAutoApply,
                onCheckedChange = {
                    onAction(AiPurifySettingsAction.ChapterAutoApplyChanged(it))
                },
            )
            NgFormGroupDivider(horizontalPadding = 14.dp)
            NgFormSwitchSettingRow(
                title = stringResource(R.string.ai_purify_exception_intercept),
                summary = stringResource(R.string.ai_purify_chapter_exception_intercept_summary),
                checked = state.chapterIntercept,
                onCheckedChange = {
                    onAction(AiPurifySettingsAction.ChapterInterceptChanged(it))
                },
            )
            NgFormGroupDivider(horizontalPadding = 14.dp)
            NgFormPanelSectionTitle(
                title = stringResource(R.string.ai_purify_chapter_rule_types),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
            NgFormGroupDivider(horizontalPadding = 14.dp)
            NgFormSwitchSettingRow(
                title = stringResource(R.string.ai_purify_rule_type_typo_full),
                checked = state.chapterRuleTypo,
                onCheckedChange = {
                    onAction(
                        AiPurifySettingsAction.ChapterRuleTypeChanged(
                            AiPurifyRuleType.TYPO,
                            it,
                        )
                    )
                },
            )
            NgFormGroupDivider(horizontalPadding = 14.dp)
            NgFormSwitchSettingRow(
                title = stringResource(R.string.ai_purify_rule_type_noise_full),
                checked = state.chapterRuleNoise,
                onCheckedChange = {
                    onAction(
                        AiPurifySettingsAction.ChapterRuleTypeChanged(
                            AiPurifyRuleType.NOISE,
                            it,
                        )
                    )
                },
            )
            NgFormGroupDivider(horizontalPadding = 14.dp)
            NgFormSwitchSettingRow(
                title = stringResource(R.string.ai_purify_rule_type_ad_full),
                checked = state.chapterRuleAd,
                onCheckedChange = {
                    onAction(
                        AiPurifySettingsAction.ChapterRuleTypeChanged(
                            AiPurifyRuleType.AD,
                            it,
                        )
                    )
                },
            )
            NgFormGroupDivider(horizontalPadding = 14.dp)
            AiPurifyNumberFormRow(
                title = stringResource(R.string.ai_purify_chapter_concurrency_limit),
                summary = stringResource(R.string.ai_purify_chapter_concurrency_limit_summary),
                field = AiPurifyNumberField.CHAPTER_CONCURRENCY,
                value = state.chapterConcurrency,
                keyboardActions = numberKeyboardActions,
                onAction = onAction,
            )
            NgFormGroupDivider(horizontalPadding = 14.dp)
            AiPurifyNumberFormRow(
                title = stringResource(R.string.ai_purify_chapter_retry_count),
                summary = stringResource(R.string.ai_purify_chapter_retry_count_summary),
                field = AiPurifyNumberField.CHAPTER_RETRY_COUNT,
                value = state.chapterRetryCount,
                keyboardActions = numberKeyboardActions,
                onAction = onAction,
            )
            NgFormGroupDivider(horizontalPadding = 14.dp)
            AiPurifyNumberFormRow(
                title = stringResource(R.string.ai_purify_chapter_segment_limit),
                summary = stringResource(R.string.ai_purify_chapter_segment_limit_summary),
                field = AiPurifyNumberField.CHAPTER_SEGMENT_LIMIT,
                value = state.chapterSegmentLimit,
                keyboardActions = numberKeyboardActions,
                onAction = onAction,
            )
            NgFormGroupDivider(horizontalPadding = 14.dp)
            AiPurifyNumberFormRow(
                title = stringResource(R.string.ai_purify_chapter_sample_limit),
                summary = stringResource(R.string.ai_purify_chapter_sample_limit_summary),
                field = AiPurifyNumberField.CHAPTER_SAMPLE_LIMIT,
                value = state.chapterSampleLimit,
                keyboardActions = numberKeyboardActions,
                onAction = onAction,
            )
        }
    }
}

internal fun AiProviderSetting.builtinTextModels(): List<AiModel> {
    val available = effectiveAvailableModelIds().toSet()
    if (available.isEmpty()) return emptyList()
    return displayModels().filter { it.safeId() in available && it.supportsChatText() }
}

internal fun AiProviderSetting.sharedBuiltinModels(): List<AiModel> =
    builtinTextModels().mapNotNull { characterCardModel(it.safeId()) }

internal fun Context.builtinDefaultModelSummary(providers: List<AiProviderSetting>): String {
    val selection = aiBuiltinModels.defaultSelection()
        ?: return getString(R.string.ai_builtin_default_model_unset)
    return builtinModelSummary(selection, providers)
}

private fun Context.builtinModelSummary(
    selection: AiModelSelection?,
    providers: List<AiProviderSetting>,
    feature: AiBuiltinFeature? = null,
    includeProvider: Boolean = true,
): String {
    if (selection == null) return getString(R.string.ai_purify_model_not_selected)
    val provider = providers.firstOrNull { it.enabled && it.id == selection.providerId }
        ?: return getString(R.string.ai_purify_model_unavailable)
    val model = when (feature) {
        null -> provider.sharedBuiltinModels().firstOrNull { it.safeId() == selection.modelId }
        AiBuiltinFeature.CHARACTER_CARD -> provider.characterCardModel(selection.modelId)
        else -> provider.builtinTextModels().firstOrNull { it.safeId() == selection.modelId }
    } ?: return getString(R.string.ai_purify_model_unavailable)
    return if (includeProvider) {
        getString(R.string.ai_purify_model_selected_summary, model.displayName(), provider.name)
    } else model.displayName()
}

internal fun Context.builtinFeatureModelSummary(
    feature: AiBuiltinFeature,
    providers: List<AiProviderSetting>,
): String {
    val customSelection = aiBuiltinModels.overrideSelection(feature)
        ?: return getString(R.string.ai_builtin_follow_default)
    return getString(
        R.string.ai_builtin_model_source_summary,
        getString(R.string.ai_builtin_override_model),
        builtinModelSummary(customSelection, providers, feature),
    )
}

@Immutable
internal data class AiBuiltinModelSettingsState(
    val defaultSummary: String = "",
    val defaultImageSummary: String = "",
    val overrideSummaries: Map<AiBuiltinFeature, String> = emptyMap(),
)

internal fun Context.builtinModelSettingsState(providers: List<AiProviderSetting>): AiBuiltinModelSettingsState {
    val default = aiBuiltinModels.defaultSelection()
    val overrides = AiBuiltinFeature.entries.mapNotNull { feature ->
        aiBuiltinModels.overrideSelection(feature)?.let { selection ->
            feature to builtinModelSummary(selection, providers, feature, includeProvider = false)
        }
    }.toMap()
    return AiBuiltinModelSettingsState(
        defaultSummary = builtinModelSummary(default, providers, includeProvider = false),
        defaultImageSummary = imageGenerationModelSummary(providers),
        overrideSummaries = overrides,
    )
}

@Composable
internal fun AiBuiltinModelSettingsScreen(
    state: AiBuiltinModelSettingsState,
    onSelectDefault: () -> Unit,
    onSelectDefaultImage: () -> Unit,
    onOpenFeature: (AiBuiltinFeature) -> Unit,
) {
    AiSingleGroupSettingsScreen {
        AiSettingsEntry(
            title = stringResource(R.string.ai_builtin_default_model),
            summary = state.defaultSummary,
            iconRes = R.drawable.ic_ai_default_model,
            onClick = onSelectDefault,
        )
        AiSettingsEntry(
            title = stringResource(R.string.ai_builtin_default_image_model),
            summary = state.defaultImageSummary,
            iconRes = R.drawable.ic_ai_model_image,
            onClick = onSelectDefaultImage,
        )
        AiBuiltinFeature.entries.forEach { feature ->
            val (title, icon) = when (feature) {
                AiBuiltinFeature.PURIFY -> R.string.ai_purify to R.drawable.ic_ai_purify
                AiBuiltinFeature.CHARACTER_CARD -> R.string.ai_character_card to R.drawable.ic_read_menu_characters
                AiBuiltinFeature.READ_ALOUD -> R.string.ai_read_aloud to R.drawable.ic_ai_capability_tts
                AiBuiltinFeature.SCENE_ILLUSTRATION -> R.string.ai_scene_illustration to R.drawable.ic_ai_model_image
            }
            AiSettingsEntry(
                title = stringResource(title),
                summary = state.overrideSummaries[feature] ?: stringResource(R.string.ai_builtin_follow_default),
                iconRes = icon,
                onClick = { onOpenFeature(feature) },
            )
        }
    }
}

@Immutable
internal data class AiSceneIllustrationSettingsState(
    val modelSummary: String = "",
    val reasoningSummary: String = "",
    val reasoningAvailable: Boolean = false,
    val imageModelSummary: String = "",
)

@Composable
internal fun AiSceneIllustrationSettingsScreen(
    state: AiSceneIllustrationSettingsState,
    onSelectModel: () -> Unit,
    onSelectReasoning: () -> Unit,
    onSelectImageModel: () -> Unit,
    enabledSceneStyles: Int,
    onManageStyles: () -> Unit,
) {
    AiSingleGroupSettingsScreen {
        AiSettingsEntry(
            title = stringResource(R.string.ai_builtin_feature_model),
            summary = state.modelSummary,
            iconRes = R.drawable.ic_ai_capability_reasoning,
            summaryMaxLines = 2,
            onClick = onSelectModel,
        )
        AiSettingsEntry(
            title = stringResource(R.string.ai_purify_reasoning_level),
            summary = state.reasoningSummary,
            iconRes = R.drawable.ic_ai_capability_reasoning,
            modifier = Modifier.alpha(if (state.reasoningAvailable) 1f else 0.55f),
            onClick = onSelectReasoning,
        )
        AiSettingsEntry(
            title = stringResource(R.string.ai_image_generation_model),
            summary = state.imageModelSummary,
            iconRes = R.drawable.ic_ai_model_image,
            onClick = onSelectImageModel,
        )
        AiSettingsEntry(
            title = stringResource(R.string.ai_scene_style_manage),
            summary = stringResource(R.string.ai_portrait_style_enabled_count, enabledSceneStyles),
            iconRes = R.drawable.ic_ai_portrait_style,
            onClick = onManageStyles,
        )
    }
}

@Composable
private fun AiSingleGroupSettingsScreen(
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 20.dp),
    ) {
        NgSettingsGroup { content() }
    }
}

@Composable
private fun AiSettingsEntry(
    title: String,
    summary: String,
    @DrawableRes iconRes: Int,
    summaryMaxLines: Int = 1,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    NgSettingsItem(
        title = title,
        summary = summary,
        summaryMaxLines = summaryMaxLines,
        modifier = modifier,
        trailingSpacing = 0.dp,
        onClick = onClick,
        leading = {
            NgSettingsIcon(
                painter = painterResource(iconRes),
                contentDescription = null,
            )
        },
    )
}

@Composable
private fun AiSettingsSwitchEntry(
    title: String,
    summary: String,
    @DrawableRes iconRes: Int,
    checked: Boolean,
    rowClickToggles: Boolean = true,
    showClickIndication: Boolean = false,
    onClick: (() -> Unit)? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    NgSettingsItem(
        title = title,
        summary = summary,
        summaryMaxLines = 2,
        trailing = NgSettingsTrailing.SWITCH,
        checked = checked,
        onCheckedChange = onCheckedChange,
        trailingSpacing = 0.dp,
        showClickIndication = showClickIndication,
        onClick = onClick ?: if (rowClickToggles) {
            { onCheckedChange(!checked) }
        } else {
            null
        },
        leading = {
            NgSettingsIcon(
                painter = painterResource(iconRes),
                contentDescription = null,
            )
        },
    )
}

@Composable
private fun AiPurifyNumberFormRow(
    title: String,
    summary: String,
    field: AiPurifyNumberField,
    value: String,
    keyboardActions: KeyboardActions,
    onAction: (AiPurifySettingsAction) -> Unit,
) {
    NgFormNumberSettingRow(
        title = title,
        summary = summary,
        value = value,
        onValueChange = {
            onAction(AiPurifySettingsAction.NumberChanged(field, it))
        },
        valueWidth = 56.dp * LocalDensity.current.fontScale.coerceAtLeast(1f),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Number,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = keyboardActions,
        valueRange = field.valueRange(),
        onStepValueChange = { value ->
            onAction(AiPurifySettingsAction.NumberStepChanged(field, value))
        },
        onStepValueChangeFinished = {
            onAction(AiPurifySettingsAction.NumberStepFinished(field))
        },
        onFocusLost = {
            onAction(AiPurifySettingsAction.NumberFocusLost(field))
        },
        variant = NgFormNumberSettingRowVariant.COMPACT_CHEVRONS,
    )
}
