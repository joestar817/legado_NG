package io.legado.app.ui.config

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.help.ai.AiModel
import io.legado.app.help.ai.AiModelInfo
import io.legado.app.help.ai.AiModelModality
import io.legado.app.help.ai.AiModelType
import io.legado.app.help.ai.assistantContextWindowLabel
import io.legado.app.help.ai.referenceContextWindow
import io.legado.app.ui.design.components.NgStatusTagStyle
import io.legado.app.ui.design.components.NgStatusTagVariant
import io.legado.app.ui.design.components.compose.NgStatusTag
import io.legado.app.ui.design.theme.NgTheme

private val tagHeight = 20.dp
private val tagShape = RoundedCornerShape(6.dp)

@Immutable
internal data class AiModelTagsUiModel(
    val type: AiModelType? = null,
    val inputModalities: List<AiModelModality> = emptyList(),
    val outputModalities: List<AiModelModality> = emptyList(),
    val abilityTags: List<ModelCapabilityTag> = emptyList(),
    val contextWindowLabel: String? = null,
    val creditMultiplierLabel: String? = null,
)

internal fun AiModel.toAiModelTagsUiModel(
    info: AiModelInfo,
    contextWindow: Int? = referenceContextWindow(info),
): AiModelTagsUiModel = AiModelTagsUiModel(
    type = providerListType(info.endpoint),
    inputModalities = safeInputModalities().filterNotNull().distinct(),
    outputModalities = safeOutputModalities().filterNotNull().distinct(),
    abilityTags = capabilityTags(includeModalities = false),
    contextWindowLabel = contextWindow?.takeIf { it > 0 }?.let(::assistantContextWindowLabel),
    creditMultiplierLabel = info.creditMultiplierLabel,
)

// 模型标签使用固定的语义色，夜间采用相同色系的深底。
private enum class ModelTagColors(
    private val lightSurface: Long,
    private val lightInk: Long,
    private val darkSurface: Long,
    private val darkInk: Long,
) {
    CHAT(0xFFE2EBFF, 0xFF405D9B, 0xFF263652, 0xFFADC2F4),
    IMAGE(0xFFFFEBD3, 0xFF8D5114, 0xFF453123, 0xFFF8C999),
    EMBEDDING(0xFFEDE7FB, 0xFF704DA5, 0xFF392D4F, 0xFFD8BDF5),
    VIDEO(0xFFFCE6E3, 0xFFA74636, 0xFF462D29, 0xFFFFAFA5),
    ASR(0xFFDFF3ED, 0xFF196E65, 0xFF203D36, 0xFF9FE3D2),
    TTS(0xFFFBE6F0, 0xFF974465, 0xFF452E3B, 0xFFF3B5D2),
    OCR(0xFFE7EEF4, 0xFF43637F, 0xFF293643, 0xFFBED6EB),
    OTHER(0xFFF0EBE7, 0xFF67564E, 0xFF3D332F, 0xFFD9C6BC),
    MODALITIES(0xFFF1EBFA, 0xFF62677D, 0xFF332C41, 0xFFBFC0D2),
    TOOL(0xFFDEF2FB, 0xFF13658C, 0xFF203B46, 0xFF9CDEF5),
    REASONING(0xFFE4F4E8, 0xFF29704A, 0xFF263C2F, 0xFFA7DEB8);

    fun surface(dark: Boolean): Color = Color(if (dark) darkSurface else lightSurface)

    fun ink(dark: Boolean): Color = Color(if (dark) darkInk else lightInk)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiModelTags(
    tags: AiModelTagsUiModel,
    modifier: Modifier = Modifier,
    showCapabilities: Boolean = true,
    showManualTag: Boolean = false,
    leadingTag: (@Composable (Modifier) -> Unit)? = null,
) {
    val dark = NgTheme.snapshot.isDark
    val type = tags.type ?: AiModelType.OTHER
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        val centered = Modifier.align(Alignment.CenterVertically)
        leadingTag?.invoke(centered)
        if (showCapabilities) {
            ModelTypeTag(type, dark, centered)
            if (tags.inputModalities.isNotEmpty() || tags.outputModalities.isNotEmpty()) {
                ModelModalityTag(tags.inputModalities, tags.outputModalities, dark, centered)
            }
            tags.abilityTags.forEach { capability ->
                ModelAbilityTag(capability, type, dark, centered)
            }
        }
        if (showManualTag) {
            NgStatusTag(
                text = stringResource(R.string.ai_model_manual),
                variant = NgStatusTagVariant.INFO,
                modifier = centered,
                style = NgStatusTagStyle.COMPACT,
            )
        }
        tags.contextWindowLabel?.let { value ->
            val description = stringResource(R.string.ai_catalog_context_badge, value)
            ModelInfoTag(
                text = value,
                modifier = centered.clearAndSetSemantics { contentDescription = description },
            )
        }
        tags.creditMultiplierLabel?.let { label ->
            ModelInfoTag(text = label, modifier = centered)
        }
    }
}

@Composable
private fun ModelTypeTag(type: AiModelType, dark: Boolean, modifier: Modifier) {
    val labelRes = when (type) {
        AiModelType.ASR -> R.string.ai_model_card_type_asr
        AiModelType.TTS -> R.string.ai_model_card_type_tts
        else -> modelTypeLabelRes(type)
    }
    val colors = when (type) {
        AiModelType.CHAT -> ModelTagColors.CHAT
        AiModelType.IMAGE -> ModelTagColors.IMAGE
        AiModelType.EMBEDDING -> ModelTagColors.EMBEDDING
        AiModelType.VIDEO -> ModelTagColors.VIDEO
        AiModelType.ASR -> ModelTagColors.ASR
        AiModelType.TTS -> ModelTagColors.TTS
        AiModelType.OCR -> ModelTagColors.OCR
        AiModelType.OTHER -> ModelTagColors.OTHER
    }
    ModelTextTag(
        text = stringResource(labelRes),
        surface = colors.surface(dark),
        ink = colors.ink(dark),
        horizontalPadding = 6.dp,
        modifier = modifier,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun ModelInfoTag(text: String, modifier: Modifier) {
    ModelTextTag(
        text = text,
        surface = colorResource(R.color.ng_info_container),
        ink = colorResource(R.color.ng_info),
        horizontalPadding = 5.dp,
        modifier = modifier,
        fontWeight = FontWeight.Normal,
    )
}

@Composable
private fun ModelTextTag(
    text: String,
    surface: Color,
    ink: Color,
    horizontalPadding: Dp,
    modifier: Modifier,
    fontWeight: FontWeight,
) {
    Box(
        modifier = modifier.modelTagSurface(surface).padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = ink,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = fontWeight,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ModelModalityTag(
    inputs: List<AiModelModality>,
    outputs: List<AiModelModality>,
    dark: Boolean,
    modifier: Modifier,
) {
    val separator = stringResource(R.string.ai_model_modality_separator)
    val unknown = stringResource(R.string.ai_model_specification_unknown)
    val inputLabel = stringResource(R.string.ai_model_capability_input)
    val outputLabel = stringResource(R.string.ai_model_capability_output)
    val inputNames = inputs.map { modalityLabel(it) }.joinToString(separator).ifEmpty { unknown }
    val outputNames = outputs.map { modalityLabel(it) }.joinToString(separator).ifEmpty { unknown }
    val colors = ModelTagColors.MODALITIES
    val iconModifier = Modifier.size(12.dp)
    Row(
        modifier = modifier
            .modelTagSurface(colors.surface(dark))
            .padding(horizontal = 4.dp)
            .clearAndSetSemantics { contentDescription = "$inputLabel $inputNames. $outputLabel $outputNames" },
        horizontalArrangement = Arrangement.spacedBy(1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ModalityIcons(inputs, dark, iconModifier)
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
            contentDescription = null,
            modifier = iconModifier,
            tint = colors.ink(dark),
        )
        ModalityIcons(outputs, dark, iconModifier)
    }
}

@Composable
private fun ModalityIcons(modalities: List<AiModelModality>, dark: Boolean, modifier: Modifier) {
    if (modalities.isEmpty()) {
        Icon(Icons.Rounded.Remove, null, modifier, tint = ModelTagColors.MODALITIES.ink(dark))
        return
    }
    modalities.forEach { modality ->
        val painter = when (modality) {
            AiModelModality.TEXT -> painterResource(R.drawable.ic_ai_capability_text)
            AiModelModality.IMAGE -> painterResource(R.drawable.ic_ai_model_image)
            AiModelModality.AUDIO -> painterResource(R.drawable.ic_ai_capability_tts)
            AiModelModality.VIDEO -> painterResource(R.drawable.ic_ai_capability_video)
            AiModelModality.FILE -> rememberVectorPainter(Icons.Outlined.Description)
        }
        val ink = when (modality) {
            AiModelModality.TEXT -> if (dark) 0xFFD6B5F8 else 0xFF7443AE
            AiModelModality.IMAGE -> if (dark) 0xFFFFC78F else 0xFF965510
            AiModelModality.AUDIO -> if (dark) 0xFF99DFE3 else 0xFF126B73
            AiModelModality.VIDEO -> if (dark) 0xFFFFAEA0 else 0xFFA74636
            AiModelModality.FILE -> if (dark) 0xFFB8CDEA else 0xFF49658A
        }
        Icon(painter, contentDescription = null, modifier = modifier, tint = Color(ink))
    }
}

@Composable
private fun ModelAbilityTag(
    capability: ModelCapabilityTag,
    modelType: AiModelType,
    dark: Boolean,
    modifier: Modifier,
) {
    val colors = when (capability) {
        ModelCapabilityTag.TOOL -> ModelTagColors.TOOL
        ModelCapabilityTag.REASONING -> ModelTagColors.REASONING
        ModelCapabilityTag.ASR -> if (modelType == AiModelType.ASR) return else ModelTagColors.ASR
        ModelCapabilityTag.TTS -> if (modelType == AiModelType.TTS) return else ModelTagColors.TTS
        else -> return
    }
    Box(
        modifier = modifier.size(tagHeight).modelTagSurface(colors.surface(dark)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(capability.iconRes),
            contentDescription = stringResource(capability.labelRes),
            modifier = Modifier.size(13.dp),
            tint = colors.ink(dark),
        )
    }
}

private fun Modifier.modelTagSurface(color: Color): Modifier =
    heightIn(min = tagHeight).clip(tagShape).background(color)
