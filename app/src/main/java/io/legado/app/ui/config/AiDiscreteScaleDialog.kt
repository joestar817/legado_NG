package io.legado.app.ui.config

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.assistantContextWindowLabel
import io.legado.app.help.ai.assistantContextWindowPosition
import io.legado.app.ui.design.components.compose.NgSlider
import io.legado.app.ui.design.components.compose.NgSliderVariant
import io.legado.app.ui.design.components.compose.ngDrawerContentCardColor
import io.legado.app.ui.design.theme.NgTheme
import kotlin.math.roundToInt

@Composable
internal fun AiAssistantContextWindowDialogContent(
    options: List<Int>,
    initialWindow: Int,
    selectedModel: AiAssistantConfigUi.AssistantModelOption?,
    onWindowSelected: (Int) -> Unit,
) {
    var selectedWindow by remember(options, initialWindow) { mutableIntStateOf(initialWindow) }
    var committedWindow by remember(options, initialWindow) { mutableIntStateOf(initialWindow) }
    val labels = remember(options) { options.map(::assistantContextWindowLabel) }
    val currentLabel = assistantContextWindowLabel(selectedWindow)

    AiScaleDialogFrame(
        title = stringResource(R.string.ai_assistant_context_window_dialog_title),
        description = stringResource(R.string.ai_assistant_context_window_dialog_desc),
        iconRes = R.drawable.ic_ai_context_menu,
        iconTint = Color(NgTheme.colors.primary),
        currentLabel = currentLabel,
        descriptionOverlay = {
            if (selectedModel != null) {
                val modelIconRes = remember(selectedModel) {
                    selectedModel.model.iconRes(selectedModel.provider.iconRes())
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(modelIconRes),
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                        tint = Color.Unspecified,
                    )
                    Text(
                        text = selectedModel.model.displayName(),
                        color = colorResource(R.color.ng_on_surface_variant),
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        letterSpacing = 0.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
    ) {
        AiNgStepScale(
            labels = labels,
            currentLabel = currentLabel,
            position = assistantContextWindowPosition(options, selectedWindow),
            onPositionChange = { position ->
                selectedWindow = options[position.roundToInt().coerceIn(options.indices)]
            },
            onPositionChangeFinished = {
                if (selectedWindow != committedWindow) {
                    committedWindow = selectedWindow
                    onWindowSelected(selectedWindow)
                }
            },
        )
    }
}

@Composable
internal fun AiCompactionThresholdDialogContent(
    initialPercent: Int,
    onThresholdSelected: (Int) -> Unit,
) {
    val options = AiConfig.CONTEXT_COMPACTION_THRESHOLD_OPTIONS
    val labels = remember(options) { options.map(Int::toString) }
    val initialIndex = options.indexOf(initialPercent).coerceAtLeast(0)
    var selectedIndex by remember(initialIndex) { mutableIntStateOf(initialIndex) }
    var committedIndex by remember(initialIndex) { mutableIntStateOf(initialIndex) }
    val selectedPercent = options[selectedIndex]
    val currentLabel = if (selectedPercent == 0) {
        stringResource(R.string.ai_context_compaction_off)
    } else {
        "$selectedPercent%"
    }
    AiScaleDialogFrame(
        title = stringResource(R.string.ai_context_compaction_threshold_dialog_title),
        description = stringResource(R.string.ai_context_compaction_threshold_dialog_desc),
        iconRes = R.drawable.ic_read_aloud_speed,
        iconTint = if (selectedPercent == 0) Color.Unspecified else Color(NgTheme.colors.primary),
        currentLabel = currentLabel,
    ) {
        AiNgStepScale(
            labels = labels,
            currentLabel = currentLabel,
            position = selectedIndex.toFloat(),
            onPositionChange = { position ->
                selectedIndex = position.roundToInt().coerceIn(options.indices)
            },
            onPositionChangeFinished = {
                if (selectedIndex != committedIndex) {
                    committedIndex = selectedIndex
                    onThresholdSelected(options[selectedIndex])
                }
            },
        )
    }
}

@Composable
private fun AiNgStepScale(
    labels: List<String>,
    currentLabel: String,
    position: Float,
    onPositionChange: (Float) -> Unit,
    onPositionChangeFinished: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val thumbInset = 12.dp
        val endpointInset = (maxWidth / 14).coerceAtLeast(thumbInset)
        Column {
            NgSlider(
                value = position,
                onValueChange = onPositionChange,
                valueRange = 0f..labels.lastIndex.coerceAtLeast(1).toFloat(),
                modifier = Modifier
                    .height(42.dp)
                    .padding(horizontal = endpointInset - thumbInset)
                    .semantics { stateDescription = currentLabel },
                steps = (labels.size - 2).coerceAtLeast(0),
                variant = if (labels.size > 1) NgSliderVariant.DISCRETE else NgSliderVariant.CONTINUOUS,
                onValueChangeFinished = onPositionChangeFinished,
            )
            AiNgStepTickLabels(labels, endpointInset)
        }
    }
}

@Composable
private fun AiNgStepTickLabels(labels: List<String>, endpointInset: Dp) {
    Layout(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        content = {
            labels.forEach { label ->
                Text(
                    text = label,
                    color = colorResource(R.color.ng_on_surface_variant),
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    letterSpacing = 0.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val inset = endpointInset.roundToPx().coerceAtMost(width / 2)
        val trackWidth = width - inset * 2
        val centers = labels.indices.map { index ->
            if (labels.size == 1) width - inset
            else inset + (trackWidth.toFloat() * index / labels.lastIndex).roundToInt()
        }
        val boundaries = buildList {
            add(0)
            addAll(centers.zipWithNext { left, right -> (left + right) / 2 })
            add(width)
        }.toMutableList()
        if (labels.size > 1) {
            val lastLabelWidth = measurables.last().maxIntrinsicWidth(constraints.maxHeight)
            boundaries[labels.lastIndex] = minOf(
                boundaries[labels.lastIndex],
                maxOf(centers[labels.lastIndex - 1], width - lastLabelWidth),
            )
        }
        val placeables = measurables.mapIndexed { index, measurable ->
            measurable.measure(Constraints(maxWidth = boundaries[index + 1] - boundaries[index]))
        }
        layout(width, placeables.maxOf { it.height }) {
            placeables.forEachIndexed { index, placeable ->
                val x = (centers[index] - placeable.width / 2)
                    .coerceIn(boundaries[index], boundaries[index + 1] - placeable.width)
                placeable.place(x, 0)
            }
        }
    }
}

@Composable
private fun AiScaleDialogFrame(
    title: String,
    description: String?,
    @DrawableRes iconRes: Int,
    iconTint: Color,
    currentLabel: String,
    horizontalPadding: Dp = 24.dp,
    descriptionOverlay: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(ngDrawerContentCardColor())
            .padding(start = horizontalPadding, top = 26.dp, end = horizontalPadding, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            modifier = Modifier.fillMaxWidth(),
            color = colorResource(R.color.ng_on_surface),
            fontSize = 20.sp,
            lineHeight = 25.sp,
            letterSpacing = 0.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        if (description.isNullOrBlank()) {
            Spacer(Modifier.height(22.dp))
        } else {
            // Keep the original description footprint at the current width and text scale.
            val descriptionVisibility = if (descriptionOverlay != null) {
                Modifier.alpha(0f).clearAndSetSemantics {}
            } else {
                Modifier
            }
            Box {
                Text(
                    text = description,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 22.dp)
                        .then(descriptionVisibility),
                    color = colorResource(R.color.ng_on_surface_variant),
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    letterSpacing = 0.sp,
                    textAlign = TextAlign.Center,
                )
                if (descriptionOverlay != null) {
                    Box(
                        modifier = Modifier.matchParentSize().padding(top = 8.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        descriptionOverlay()
                    }
                }
            }
        }
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            modifier = Modifier.size(42.dp),
            tint = iconTint,
        )
        Text(
            text = currentLabel,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, bottom = 22.dp),
            color = colorResource(R.color.ng_on_surface),
            fontSize = 18.sp,
            lineHeight = 22.sp,
            letterSpacing = 0.sp,
            textAlign = TextAlign.Center,
        )
        content()
    }
}
