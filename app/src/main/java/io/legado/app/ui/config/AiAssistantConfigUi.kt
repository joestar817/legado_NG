package io.legado.app.ui.config

import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.help.ai.AiReasoningSelection
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.AiDefaultProviders
import io.legado.app.help.ai.AiManager
import io.legado.app.help.ai.AiModel
import io.legado.app.help.ai.modelConfigurationKey
import io.legado.app.help.ai.AiModelAbility
import io.legado.app.help.ai.AiModelGenerationIssue
import io.legado.app.help.ai.AiModelModality
import io.legado.app.help.ai.AiModelType
import io.legado.app.help.ai.AiProviderSetting
import io.legado.app.help.ai.AiProviderStore
import io.legado.app.help.ai.AiProviderType
import io.legado.app.help.ai.assistantModelChoice
import io.legado.app.help.ai.assistantModelChoices
import io.legado.app.help.ai.hasRequestCredentials
import io.legado.app.help.ai.catalogFetchRequired
import io.legado.app.help.ai.effectiveModelInfo
import io.legado.app.help.ai.isTextChatModel
import io.legado.app.help.ai.missingCatalogModelName
import io.legado.app.help.ai.modelPresetProviderId
import io.legado.app.help.ai.withCatalogCapabilities
import io.legado.app.help.ai.resolveModelGenerationRoute
import io.legado.app.help.ai.usesAccountLogin
import io.legado.app.help.config.NgThemeRuntimeAssets
import io.legado.app.lib.theme.accentColor
import io.legado.app.ui.design.components.compose.NgDrawerContentCardStyle
import io.legado.app.ui.design.components.compose.NgDrawerDefaults
import io.legado.app.ui.widget.dialog.createNgBottomDrawerComposeHost
import io.legado.app.ui.widget.dialog.createNgBottomDrawerViewHost
import io.legado.app.utils.applyTint
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.showWithAppNavigationBarVisibility
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx

@Composable
internal fun rememberHasAssistantModelSelection(): Boolean {
    val preferences = LocalContext.current.defaultSharedPreferences
    var selected by remember(preferences) { mutableStateOf(AiConfig.hasAssistantModelSelection) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == PreferKey.aiAssistantProviderId || key == PreferKey.aiAssistantModelId) {
                selected = AiConfig.hasAssistantModelSelection
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        selected = AiConfig.hasAssistantModelSelection
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return selected
}

object AiAssistantConfigUi {

    data class AssistantModelOption(
        val provider: AiProviderSetting,
        val model: AiModel
    )

    fun selectedModel(providers: List<AiProviderSetting>? = null): AssistantModelOption? {
        val providerId = AiConfig.assistantProviderId
        val modelId = AiConfig.assistantModelId
        if (providerId.isBlank() || modelId.isBlank()) {
            return null
        }
        val provider = if (providers == null) AiProviderStore.provider(providerId)
            else providers.firstOrNull { it.id == providerId }
        if (provider == null || !provider.enabled) return null
        val model = provider.assistantModelChoice(modelId)?.model
            ?: return null
        return AssistantModelOption(provider, model)
    }

    fun selectedModelLabel(providers: List<AiProviderSetting>? = null): String {
        return selectedModel(providers)?.model?.displayName()
            ?: missingSelectedModelLabel(providers)
            ?: appCtx.getString(
                if (AiConfig.assistantModelId.isBlank()) R.string.ai_assistant_model_not_selected
                else R.string.ai_assistant_model_unavailable,
            )
    }

    internal fun missingSelectedModelLabel(providers: List<AiProviderSetting>? = null): String? {
        val providerId = AiConfig.assistantProviderId
        val provider = if (providers == null) AiProviderStore.provider(providerId)
            else providers.firstOrNull { it.id == providerId }
        val modelName = provider?.missingCatalogModelName(AiConfig.assistantModelId) ?: return null
        return appCtx.getString(R.string.ai_assistant_model_missing, modelName)
    }

    fun selectedModelIconRes(): Int {
        return selectedModel()?.let { selected ->
            selected.model.iconRes(selected.provider.iconRes())
        } ?: R.drawable.ic_ai_setting
    }

    fun showModelSelectSheet(
        context: Context,
        scope: CoroutineScope,
        onChanged: () -> Unit,
        onDismiss: () -> Unit,
    ) {
        val dialog = BottomSheetDialog(context)
        var sheetState by mutableStateOf(AiModelSelectionSheetState(
            title = context.getString(R.string.ai_model_select),
            emptyText = context.getString(R.string.ai_assistant_model_empty),
            providers = emptyList(),
            selectedProviderId = AiConfig.assistantProviderId,
            selectedModelId = AiConfig.assistantModelId,
        ))
        var loading by mutableStateOf(true)
        var refreshing by mutableStateOf(false)
        var loadJob: Job? = null
        var refreshJob: Job? = null
        dialog.setContentView(
            context.createNgBottomDrawerComposeHost(
                fillMaxHeight = true,
                contentCardStyle = NgDrawerContentCardStyle.ADAPTIVE,
            ) {
                AiModelSelectionSheet(
                    state = sheetState,
                    isLoading = loading,
                    isRefreshing = refreshing,
                    onRefresh = {
                        if (!refreshing) {
                            refreshing = true
                            loadJob?.cancel()
                            refreshJob = scope.launch(start = CoroutineStart.LAZY) {
                                try {
                                    delay(24L)
                                    val result = AiManager.refreshEnabledProviderModels()
                                    val providers = withContext(Dispatchers.IO) {
                                        assistantModelSelectionProviders()
                                    }
                                    if (dialog.isShowing) {
                                        sheetState = sheetState.copy(providers = providers)
                                        loading = false
                                        onChanged()
                                        Toast.makeText(
                                            context,
                                            context.getString(
                                                R.string.ai_refresh_models_result,
                                                result.refreshedProviderCount,
                                                result.refreshedModelCount,
                                                result.failedProviders.size,
                                                result.missingKeyProviders.size,
                                            ),
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Throwable) {
                                    if (dialog.isShowing) {
                                        Toast.makeText(
                                            context,
                                            R.string.ai_model_refresh_failed,
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                } finally {
                                    if (dialog.isShowing) loading = false
                                    refreshing = false
                                    refreshJob = null
                                }
                            }
                            refreshJob?.start()
                        }
                    },
                    onFetchProvider = { providerId ->
                        val provider = withContext(Dispatchers.IO) {
                            AiManager.ensureProviderModelCatalog(providerId)
                            assistantModelSelectionProviders().firstOrNull { it.id == providerId }
                        }
                        if (dialog.isShowing) {
                            sheetState = sheetState.withUpdatedProvider(providerId, provider)
                            onChanged()
                        }
                    },
                    onClear = {
                        AiConfig.clearAssistantModel()
                        onChanged()
                        dialog.dismiss()
                    },
                    onSelect = select@{ providerId, modelId ->
                        if (!AiConfig.saveAssistantModel(providerId, modelId)) {
                            Toast.makeText(context, R.string.ai_assistant_model_unavailable, Toast.LENGTH_SHORT).show()
                            sheetState = sheetState.copy(providers = assistantModelSelectionProviders())
                            return@select
                        }
                        onChanged()
                        dialog.dismiss()
                    },
                )
            }
        )
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(
                com.google.android.material.R.id.design_bottom_sheet
            ) ?: return@setOnShowListener
            sheet.setBackgroundColor(Color.TRANSPARENT)
            sheet.layoutParams = sheet.layoutParams.apply {
                height = (context.resources.displayMetrics.heightPixels * 0.88f).toInt()
            }
            BottomSheetBehavior.from(sheet).apply {
                skipCollapsed = true
                state = BottomSheetBehavior.STATE_EXPANDED
            }
        }
        dialog.setOnDismissListener {
            loadJob?.cancel()
            refreshJob?.cancel()
            onDismiss()
        }
        dialog.showWithAppNavigationBarVisibility()
        loadJob = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val providers = withContext(Dispatchers.IO) {
                    assistantModelSelectionProviders()
                }
                if (dialog.isShowing) sheetState = sheetState.copy(providers = providers)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (dialog.isShowing) {
                    Toast.makeText(
                        context,
                        "加载模型失败：${e.localizedMessage ?: e.javaClass.simpleName}",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            } finally {
                if (!refreshing) loading = false
                loadJob = null
            }
        }
        loadJob?.start()
    }

    fun showInternalMcpSheet(
        context: Context,
        onChanged: () -> Unit
    ) {
        val accentColor = context.accentColor
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24.dpToPx(context), 10.dpToPx(context), 24.dpToPx(context), 26.dpToPx(context))
        }
        root.addView(View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = 2.dpToPx(context).toFloat()
                setColor(ContextCompat.getColor(context, R.color.ng_on_surface_variant))
            }
        }, LinearLayout.LayoutParams(40.dpToPx(context), 4.dpToPx(context)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = 26.dpToPx(context)
        })
        root.addView(TextView(context).apply {
            NgThemeRuntimeAssets.applyAppTypeface(context, this)
            text = context.getString(R.string.ai_internal_mcp)
            setTextColor(ContextCompat.getColor(context, R.color.ng_on_surface))
            setTypeface(NgThemeRuntimeAssets.appTypeface(context) ?: Typeface.DEFAULT, Typeface.BOLD)
            textSize = 22f
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        root.addView(TextView(context).apply {
            NgThemeRuntimeAssets.applyAppTypeface(context, this)
            text = context.getString(
                if (AiConfig.internalMcpEnabled) {
                    R.string.ai_internal_mcp_summary_on
                } else {
                    R.string.ai_internal_mcp_summary_off
                }
            )
            tag = "summary"
            setTextColor(ContextCompat.getColor(context, R.color.ng_on_surface_variant))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 8.dpToPx(context), 0, 22.dpToPx(context))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        val summaryView = root.findViewWithTag<TextView>("summary")
        root.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                cornerRadius = 18.dpToPx(context).toFloat()
                setColor(NgDrawerDefaults.adaptiveContentCardColor(context))
            }
            setPadding(16.dpToPx(context), 14.dpToPx(context), 16.dpToPx(context), 14.dpToPx(context))
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_ai_capability_tool)
                imageTintList = ColorStateList.valueOf(accentColor)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ColorUtils.setAlphaComponent(accentColor, 24))
                }
                setPadding(10.dpToPx(context), 10.dpToPx(context), 10.dpToPx(context), 10.dpToPx(context))
            }, LinearLayout.LayoutParams(48.dpToPx(context), 48.dpToPx(context)).apply {
                marginEnd = 14.dpToPx(context)
            })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply {
                    NgThemeRuntimeAssets.applyAppTypeface(context, this)
                    text = context.getString(R.string.ai_internal_mcp)
                    setTextColor(ContextCompat.getColor(context, R.color.ng_on_surface))
                    setTypeface(NgThemeRuntimeAssets.appTypeface(context) ?: Typeface.DEFAULT, Typeface.BOLD)
                    textSize = 16f
                })
                addView(TextView(context).apply {
                    NgThemeRuntimeAssets.applyAppTypeface(context, this)
                    text = context.getString(
                        if (AiConfig.internalMcpEnabled) {
                            R.string.ai_internal_mcp_summary_on
                        } else {
                            R.string.ai_internal_mcp_summary_off
                        }
                    )
                    tag = "rowSummary"
                    setTextColor(ContextCompat.getColor(context, R.color.ng_on_surface_variant))
                    textSize = 13f
                    setPadding(0, 4.dpToPx(context), 0, 0)
                })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                weight = 1f
            })
            val rowSummaryView = findViewWithTag<TextView>("rowSummary")
            var ignoreSwitchChange = false
            val switchView = Switch(context).apply {
                isChecked = AiConfig.internalMcpEnabled
                applyTint(accentColor)
                setOnCheckedChangeListener { _, isChecked ->
                    if (ignoreSwitchChange) {
                        return@setOnCheckedChangeListener
                    }
                    AiConfig.internalMcpEnabled = isChecked
                    val summaryRes = if (isChecked) {
                        R.string.ai_internal_mcp_summary_on
                    } else {
                        R.string.ai_internal_mcp_summary_off
                    }
                    summaryView.text = context.getString(summaryRes)
                    rowSummaryView.text = context.getString(summaryRes)
                    onChanged()
                }
            }
            addView(switchView, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = 14.dpToPx(context)
            })
            setOnClickListener {
                ignoreSwitchChange = true
                switchView.isChecked = !switchView.isChecked
                ignoreSwitchChange = false
                AiConfig.internalMcpEnabled = switchView.isChecked
                val summaryRes = if (switchView.isChecked) {
                    R.string.ai_internal_mcp_summary_on
                } else {
                    R.string.ai_internal_mcp_summary_off
                }
                summaryView.text = context.getString(summaryRes)
                rowSummaryView.text = context.getString(summaryRes)
                onChanged()
            }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        val dialog = BottomSheetDialog(context)
        dialog.setContentView(
            context.createNgBottomDrawerViewHost(
                contentView = root,
                fillMaxHeight = false,
                contentCardStyle = NgDrawerContentCardStyle.ADAPTIVE,
            )
        )
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(
                com.google.android.material.R.id.design_bottom_sheet
            ) ?: return@setOnShowListener
            sheet.setBackgroundColor(Color.TRANSPARENT)
            BottomSheetBehavior.from(sheet).state = BottomSheetBehavior.STATE_EXPANDED
        }
        dialog.showWithAppNavigationBarVisibility()
    }

    private fun renderModelOptions(
        context: Context,
        container: LinearLayout,
        query: String,
        dialog: BottomSheetDialog,
        filters: AiModelSelectionFilters,
        onChanged: () -> Unit
    ) {
        container.removeAllViews()
        val groupedOptions = modelOptions(query.trim(), filters)
        if (groupedOptions.isEmpty()) {
            container.addView(TextView(context).apply {
                NgThemeRuntimeAssets.applyAppTypeface(context, this)
                text = context.getString(R.string.ai_assistant_model_empty)
                setTextColor(ContextCompat.getColor(context, R.color.ng_on_surface_variant))
                textSize = 15f
                gravity = Gravity.CENTER
                setPadding(0, 44.dpToPx(context), 0, 44.dpToPx(context))
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            return
        }
        groupedOptions.forEach { (provider, models) ->
            container.addView(createProviderHeader(context, provider))
            models.forEach { model ->
                container.addView(createModelCard(context, provider, model, dialog, onChanged))
            }
        }
    }

    private fun assistantModelProviders(): List<AiProviderSetting> {
        return AiProviderStore.providers().filter { provider ->
            provider.enabled && provider.assistantEligibleModels().isNotEmpty()
        }
    }

    private fun modelOptions(
        query: String,
        filters: AiModelSelectionFilters
    ): List<Pair<AiProviderSetting, List<AiModel>>> {
        return assistantModelProviders()
            .filter { filters.accepts(it.id) }
            .mapNotNull { provider ->
                val models = provider.assistantEligibleModels()
                    .filter { model ->
                        query.isBlank()
                            || provider.name.contains(query, ignoreCase = true)
                            || model.safeId().contains(query, ignoreCase = true)
                            || model.safeName().contains(query, ignoreCase = true)
                            || model.displayName().contains(query, ignoreCase = true)
                    }
                models.takeIf { it.isNotEmpty() }?.let { provider to it }
            }
    }

    private fun createProviderHeader(
        context: Context,
        provider: AiProviderSetting
    ): TextView {
        return TextView(context).apply {
            NgThemeRuntimeAssets.applyAppTypeface(context, this)
            text = provider.name
            setTextColor(context.accentColor)
            setTypeface(NgThemeRuntimeAssets.appTypeface(context) ?: Typeface.DEFAULT, Typeface.BOLD)
            textSize = 15f
            setPadding(2.dpToPx(context), 12.dpToPx(context), 2.dpToPx(context), 8.dpToPx(context))
        }
    }

    private fun createModelCard(
        context: Context,
        provider: AiProviderSetting,
        model: AiModel,
        dialog: BottomSheetDialog,
        onChanged: () -> Unit
    ): LinearLayout {
        val selected = AiConfig.assistantProviderId == provider.id &&
            AiConfig.assistantModelId == model.safeId()
        val accentColor = context.accentColor
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                cornerRadius = 18.dpToPx(context).toFloat()
                setColor(NgDrawerDefaults.adaptiveContentCardColor(context))
            }
            setPadding(14.dpToPx(context), 12.dpToPx(context), 14.dpToPx(context), 12.dpToPx(context))
            setOnClickListener {
                if (AiConfig.saveAssistantModel(provider.id, model.safeId())) {
                    onChanged()
                    dialog.dismiss()
                } else {
                    Toast.makeText(context, R.string.ai_assistant_model_unavailable, Toast.LENGTH_SHORT).show()
                }
            }
            addView(ImageView(context).apply {
                setImageResource(model.iconRes(provider.iconRes()))
                background = ContextCompat.getDrawable(context, R.drawable.ng_bg_icon_circle)
                setPadding(7.dpToPx(context), 7.dpToPx(context), 7.dpToPx(context), 7.dpToPx(context))
            }, LinearLayout.LayoutParams(46.dpToPx(context), 46.dpToPx(context)).apply {
                marginEnd = 12.dpToPx(context)
            })
            val info = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply {
                    NgThemeRuntimeAssets.applyAppTypeface(context, this)
                    text = model.displayName()
                    setTextColor(ContextCompat.getColor(context, R.color.ng_on_surface))
                    setTypeface(NgThemeRuntimeAssets.appTypeface(context) ?: Typeface.DEFAULT, Typeface.BOLD)
                    textSize = 16f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 6.dpToPx(context), 0, 0)
                    model.capabilityTags().forEach {
                        addView(createModelCapabilityTag(context, it))
                    }
                })
            }
            addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                weight = 1f
            })
            addView(ImageView(context).apply {
                if (selected) {
                    setImageResource(R.drawable.ic_check)
                    imageTintList = ColorStateList.valueOf(accentColor)
                } else {
                    imageTintList = null
                }
            }, LinearLayout.LayoutParams(32.dpToPx(context), 32.dpToPx(context)).apply {
                marginStart = 10.dpToPx(context)
            })
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = 12.dpToPx(context)
            }
        }
    }
}

internal enum class ModelCapabilityTag(
    val iconRes: Int,
    val labelRes: Int,
    val color: Int
) {
    TEXT(R.drawable.ic_ai_capability_text, R.string.ai_model_modality_text, 0xFF7C3AED.toInt()),
    IMAGE_INPUT(R.drawable.ic_ai_capability_vision, R.string.ai_model_capability_image_input, 0xFFF59E0B.toInt()),
    IMAGE_OUTPUT(R.drawable.ic_ai_model_image, R.string.ai_model_capability_image_output, 0xFF2563EB.toInt()),
    VIDEO(R.drawable.ic_ai_capability_video, R.string.ai_model_modality_video, 0xFFEA580C.toInt()),
    ASR(R.drawable.ic_ai_capability_asr, R.string.ai_model_ability_asr, 0xFFDB2777.toInt()),
    TTS(R.drawable.ic_ai_capability_tts, R.string.ai_model_ability_tts, 0xFF0891B2.toInt()),
    TOOL(R.drawable.ic_ai_capability_tool, R.string.ai_model_ability_tool, 0xFF2563EB.toInt()),
    REASONING(
        R.drawable.ic_ai_capability_reasoning,
        R.string.ai_model_ability_reasoning,
        0xFF16A34A.toInt()
    )
}

internal fun createModelCapabilityTag(
    context: Context,
    capability: ModelCapabilityTag
): ImageView {
    val view = ImageView(context)
    val tintColor = capability.color
    val backgroundColor = ColorUtils.setAlphaComponent(tintColor, 24)
    view.setImageResource(capability.iconRes)
    view.imageTintList = ColorStateList.valueOf(tintColor)
    view.background = GradientDrawable().apply {
        cornerRadius = 5.dpToPx(context).toFloat()
        setColor(backgroundColor)
        setStroke(1.dpToPx(context), tintColor)
    }
    view.contentDescription = context.getString(capability.labelRes)
    view.scaleType = ImageView.ScaleType.CENTER_INSIDE
    view.setPadding(3.dpToPx(context), 3.dpToPx(context), 3.dpToPx(context), 3.dpToPx(context))
    view.layoutParams = LinearLayout.LayoutParams(
        20.dpToPx(context),
        20.dpToPx(context)
    ).apply {
        marginEnd = 4.dpToPx(context)
    }
    return view
}

internal fun AiProviderSetting.assistantEligibleModels(): List<AiModel> =
    assistantModelChoices().map { it.model }

internal fun List<AiProviderSetting>.modelSelectionEligibleProviders(
    hasCredentials: (AiProviderSetting) -> Boolean = AiProviderSetting::hasRequestCredentials,
): List<AiProviderSetting> = filter { it.enabled && hasCredentials(it) }

internal fun assistantModelSelectionProviders(): List<AiModelSelectionProviderUiModel> {
    return AiProviderStore.providers().modelSelectionEligibleProviders()
        .map { it.toAssistantModelSelectionProviderUiModel() }
}

internal fun AiProviderSetting.toAssistantModelSelectionProviderUiModel(): AiModelSelectionProviderUiModel {
    val choices = assistantModelChoices()
    val textTrialIds = choices.filter { it.textTrial }.mapTo(mutableSetOf()) { it.model.id }
    return toModelSelectionProviderUiModel(
        choices.map { it.model },
        textTrialIds,
        showGenerationHints = true,
    )
}

internal fun AiProviderSetting.toModelSelectionProviderUiModel(
    eligibleModels: List<AiModel>,
    textTrialIds: Set<String> = emptySet(),
    showGenerationHints: Boolean = false,
): AiModelSelectionProviderUiModel {
    val modelSource = modelConfigurationKey()
    val presetProvider = modelPresetProviderId()
    return AiModelSelectionProviderUiModel(
        id = id,
        name = name,
        iconRes = iconRes(),
        models = eligibleModels.map { model ->
            val route = if (showGenerationHints) resolveModelGenerationRoute(model) else null
            val info = effectiveModelInfo(model, modelSource, presetProvider)
            AiModelSelectionItemUiModel(
                id = model.safeId(),
                name = model.displayName(),
                searchAliases = listOf(model.safeName()),
                iconRes = model.iconRes(iconRes()),
                tags = model.withCatalogCapabilities(info).toAiModelTagsUiModel(info),
                textTrial = model.id in textTrialIds,
                generationHintRes = when {
                    route?.issue == AiModelGenerationIssue.UNSUPPORTED_PROTOCOL -> R.string.ai_model_interface_unavailable
                    route?.requiresStreaming == true && !usesAccountLogin() -> R.string.ai_model_streaming_only
                    else -> null
                },
            )
        },
        needsFetch = eligibleModels.isEmpty() && hasRequestCredentials() && catalogFetchRequired(),
        noEnabledModels = models.isNotEmpty() && !catalogFetchRequired() && effectiveAvailableModelIds().isEmpty(),
    )
}

internal fun AiProviderSetting.displayModels(): List<AiModel> {
    val showCatalog = hasRequestCredentials() && !catalogRefreshRequired
    val configurationKey = modelConfigurationKey()
    return models
        .filter { model ->
            model.safeId().isNotBlank() && (model.manualModelEndpoint?.let { it == configurationKey } ?: showCatalog)
        }
        .distinctBy { it.safeId() }
}

internal fun AiProviderSetting.effectiveAvailableModelIds(): List<String> {
    val cachedIds = models.map { it.safeId() }.filter { it.isNotBlank() }
    return if (availableModelSelectionInitialized) {
        availableModelIds.filter { it in cachedIds }
    } else {
        cachedIds
    }
}

internal fun AiModel.supportsChatText(): Boolean = isTextChatModel()

internal fun AiModel.supportsReasoning(): Boolean {
    return AiModelAbility.REASONING in safeAbilities()
}

internal fun AiModel.capabilityTags(includeModalities: Boolean = true): List<ModelCapabilityTag> {
    val abilities = safeAbilities()
    if (AiModelAbility.ASR in abilities) {
        return listOf(ModelCapabilityTag.ASR)
    }
    if (AiModelAbility.TTS in abilities) {
        return listOf(ModelCapabilityTag.TTS)
    }
    return buildList {
        if (includeModalities) {
            val inputs = safeInputModalities()
            val outputs = safeOutputModalities()
            if (AiModelModality.TEXT in inputs || AiModelModality.TEXT in outputs) {
                add(ModelCapabilityTag.TEXT)
            }
            if (AiModelModality.IMAGE in inputs) {
                add(ModelCapabilityTag.IMAGE_INPUT)
            }
            if (AiModelModality.IMAGE in outputs) {
                add(ModelCapabilityTag.IMAGE_OUTPUT)
            }
            if (AiModelModality.VIDEO in inputs || AiModelModality.VIDEO in outputs) {
                add(ModelCapabilityTag.VIDEO)
            }
        }
        if (AiModelAbility.TOOL in abilities) {
            add(ModelCapabilityTag.TOOL)
        }
        if (AiModelAbility.REASONING in abilities) {
            add(ModelCapabilityTag.REASONING)
        }
    }
}

internal fun AiProviderSetting.iconRes(): Int {
    return when (id) {
        "openai" -> R.drawable.ic_provider_openai
        AiDefaultProviders.WORK_BUDDY_ID -> R.drawable.ic_provider_workbuddy
        AiDefaultProviders.OPENCODE_ID -> R.drawable.ic_provider_opencode
        "claude" -> R.drawable.ic_provider_claude
        "gemini" -> R.drawable.ic_provider_gemini
        "deepseek" -> R.drawable.ic_provider_deepseek
        "xiaomi_mimo" -> R.drawable.ic_provider_mimo
        "siliconflow" -> R.drawable.ic_provider_siliconflow
        "openrouter" -> R.drawable.ic_provider_openrouter
        AiDefaultProviders.AGNES_ID -> R.drawable.ic_provider_agnes
        "aliyun_bailian" -> R.drawable.ic_provider_aliyun
        "volcengine" -> R.drawable.ic_provider_volcengine
        "moonshot" -> R.drawable.ic_provider_moonshot
        "zhipu" -> R.drawable.ic_provider_zhipu
        "sensenova" -> R.drawable.ic_provider_sensenova
        else -> when (type) {
            AiProviderType.OPENAI -> R.drawable.ic_provider_openai
            AiProviderType.CLAUDE -> R.drawable.ic_provider_claude
            AiProviderType.GOOGLE -> R.drawable.ic_provider_gemini
        }
    }
}

internal fun AiModel.iconRes(defaultIconRes: Int): Int {
    val modelName = listOf(safeId(), safeName())
        .joinToString(" ")
        .lowercase()
    return resolveModelIconRes(modelName)
        ?: resolveModelIconRes(safeOwnedBy().lowercase())
        ?: defaultIconRes
}

private fun resolveModelIconRes(modelName: String): Int? {
    return when {
        Regex("(gpt|openai|o\\d)").containsMatchIn(modelName) -> R.drawable.ic_provider_openai
        Regex("(gemini|nano-banana)").containsMatchIn(modelName) -> R.drawable.ic_provider_gemini
        Regex("google").containsMatchIn(modelName) -> R.drawable.ic_model_google
        Regex("claude").containsMatchIn(modelName) -> R.drawable.ic_provider_claude
        Regex("anthropic").containsMatchIn(modelName) -> R.drawable.ic_model_anthropic
        Regex("deepseek").containsMatchIn(modelName) -> R.drawable.ic_provider_deepseek
        Regex("grok").containsMatchIn(modelName) -> R.drawable.ic_model_grok
        Regex("qwen|qwq|qvq").containsMatchIn(modelName) -> R.drawable.ic_model_qwen
        Regex("doubao").containsMatchIn(modelName) -> R.drawable.ic_model_doubao
        Regex("openrouter").containsMatchIn(modelName) -> R.drawable.ic_provider_openrouter
        Regex("\\bagnes\\b").containsMatchIn(modelName) -> R.drawable.ic_provider_agnes
        Regex("zhipu|智谱|glm").containsMatchIn(modelName) -> R.drawable.ic_provider_zhipu
        Regex("mistral").containsMatchIn(modelName) -> R.drawable.ic_model_mistral
        Regex("meta\\b|(?<!o)llama").containsMatchIn(modelName) -> R.drawable.ic_model_meta
        Regex("hunyuan|混元|tencent|\\bhy(?:\\b|\\d)").containsMatchIn(modelName) -> R.drawable.ic_model_hunyuan
        Regex("gemma").containsMatchIn(modelName) -> R.drawable.ic_model_gemma
        Regex("perplexity").containsMatchIn(modelName) -> R.drawable.ic_model_perplexity
        Regex("aliyun|阿里云|百炼").containsMatchIn(modelName) -> R.drawable.ic_provider_aliyun
        Regex("bytedance|火山|seed").containsMatchIn(modelName) -> R.drawable.ic_provider_volcengine
        Regex("silicon|硅基").containsMatchIn(modelName) -> R.drawable.ic_provider_siliconflow
        Regex("aihubmix").containsMatchIn(modelName) -> R.drawable.ic_model_aihubmix
        Regex("ollama").containsMatchIn(modelName) -> R.drawable.ic_model_ollama
        Regex("github").containsMatchIn(modelName) -> R.drawable.ic_model_github
        Regex("cloudflare").containsMatchIn(modelName) -> R.drawable.ic_model_cloudflare
        Regex("minimax").containsMatchIn(modelName) -> R.drawable.ic_model_minimax
        Regex("xai").containsMatchIn(modelName) -> R.drawable.ic_model_xai
        Regex("sensenova|商汤|sensetime").containsMatchIn(modelName) -> {
            R.drawable.ic_provider_sensenova
        }
        Regex("juhenext").containsMatchIn(modelName) -> R.drawable.ic_model_juhenext
        Regex("kimi").containsMatchIn(modelName) -> R.drawable.ic_model_kimi
        Regex("moonshot|月之暗面").containsMatchIn(modelName) -> R.drawable.ic_provider_moonshot
        Regex("302").containsMatchIn(modelName) -> R.drawable.ic_model_302ai
        Regex("step|阶跃").containsMatchIn(modelName) -> R.drawable.ic_model_stepfun
        Regex("intern|书生").containsMatchIn(modelName) -> R.drawable.ic_model_internlm
        Regex("cohere|command-.+").containsMatchIn(modelName) -> R.drawable.ic_model_cohere
        Regex("tavern").containsMatchIn(modelName) -> R.drawable.ic_model_tavern
        Regex("cerebras").containsMatchIn(modelName) -> R.drawable.ic_model_cerebras
        Regex("nvidia").containsMatchIn(modelName) -> R.drawable.ic_model_nvidia
        Regex("ppio|派欧").containsMatchIn(modelName) -> R.drawable.ic_model_ppio
        Regex("vercel").containsMatchIn(modelName) -> R.drawable.ic_model_vercel
        Regex("groq").containsMatchIn(modelName) -> R.drawable.ic_model_groq
        Regex("tokenpony|小马算力").containsMatchIn(modelName) -> R.drawable.ic_model_tokenpony
        Regex("ling|ring|百灵").containsMatchIn(modelName) -> R.drawable.ic_model_ling
        Regex("mimo|xiaomi|小米").containsMatchIn(modelName) -> R.drawable.ic_provider_mimo
        Regex("longcat").containsMatchIn(modelName) -> R.drawable.ic_model_longcat
        else -> null
    }
}

internal fun AiAssistantConfigUi.AssistantModelOption.assistantReasoning(): AiReasoningSelection =
    AiConfig.assistantModelReasoning(provider, model)

internal fun AiAssistantConfigUi.AssistantModelOption.reasoningPicker(): AiModelReasoningPicker {
    return AiModelReasoningPicker(assistantReasoning()) {
        AiConfig.saveAssistantModelReasoning(provider, model, it)
    }
}

internal fun AiModel.safeId(): String {
    return runCatching { id }.getOrNull().orEmpty()
}

internal fun AiModel.safeName(): String {
    return runCatching { name }.getOrNull().orEmpty()
}

internal fun AiModel.safeDisplayName(): String {
    return runCatching { displayName }.getOrNull().orEmpty()
}

internal fun AiModel.safeOwnedBy(): String {
    return runCatching { ownedBy }.getOrNull().orEmpty()
}

internal fun AiModel.safeType(): AiModelType {
    return runCatching { type }.getOrNull() ?: AiModelType.CHAT
}

internal fun AiModel.safeInputModalities(): List<AiModelModality> {
    return runCatching { inputModalities }.getOrNull().orEmpty()
}

internal fun AiModel.safeOutputModalities(): List<AiModelModality> {
    return runCatching { outputModalities }.getOrNull().orEmpty()
}

internal fun AiModel.safeAbilities(): List<AiModelAbility> {
    return runCatching { abilities }.getOrNull().orEmpty()
}

private fun Int.dpToPx(context: Context): Int {
    return (this * context.resources.displayMetrics.density + 0.5f).toInt()
}
