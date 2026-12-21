package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.design.components.NgStatusTagSpec
import io.legado.app.ui.design.components.NgStatusTagStyle
import io.legado.app.ui.design.components.NgStatusTagVariant
import io.legado.app.ui.design.theme.NgColorMath
import io.legado.app.ui.design.theme.NgTheme

/** 与 View 版 NgStatusTagView 共用尺寸和语义的 Compose 状态标签。 */
@Composable
fun NgStatusTag(
    spec: NgStatusTagSpec,
    modifier: Modifier = Modifier,
) {
    NgStatusTag(
        text = spec.text.toString(),
        variant = spec.variant,
        style = spec.style,
        modifier = modifier,
        highContrastTextAtNight = spec.highContrastTextAtNight,
    )
}

/** 用同一套状态色表达空间受限场景，并保留完整的无障碍状态文案。 */
@Composable
fun NgStatusDot(
    spec: NgStatusTagSpec,
    modifier: Modifier = Modifier
) {
    val (_, contentColor) = tagColors(spec.variant)
    Box(
        modifier = modifier
            .semantics { contentDescription = spec.text.toString() }
            .size(8.dp)
            .clip(CircleShape)
            .background(contentColor)
    )
}

@Composable
fun NgStatusTag(
    text: String,
    variant: NgStatusTagVariant,
    modifier: Modifier = Modifier,
    style: NgStatusTagStyle = NgStatusTagStyle.REGULAR,
    wrapText: Boolean = false,
    highContrastText: Boolean = false,
    highContrastTextAtNight: Boolean = false,
) {
    val metrics = when (style) {
        NgStatusTagStyle.REGULAR -> TagMetrics(
            minWidth = 44,
            height = 24,
            horizontalPadding = 10,
            cornerRadius = 12,
            textSize = 12,
            lineHeight = 15
        )

        NgStatusTagStyle.COMPACT -> TagMetrics(
            minWidth = 42,
            height = 20,
            horizontalPadding = 8,
            cornerRadius = 7,
            textSize = 11,
            lineHeight = 13
        )

        NgStatusTagStyle.TTS_ROLE -> TagMetrics(
            minWidth = 0,
            height = 24,
            horizontalPadding = 8,
            cornerRadius = 12,
            textSize = 12,
            lineHeight = 15
        )

        NgStatusTagStyle.INLINE -> TagMetrics(
            minWidth = 0,
            height = 18,
            horizontalPadding = 5,
            cornerRadius = 6,
            textSize = 10,
            lineHeight = 12
        )
    }
    val (containerColor, labelColor) = tagColors(variant)
    // 仅在调用方指定时增强标签文字，保留原有状态色相和底色。
    val enhanceText = highContrastText || (highContrastTextAtNight && useStandardNightColors())
    val contentColor = if (enhanceText) remember(containerColor, labelColor) {
        val background = containerColor.toArgb()
        val ink = labelColor.compositeOver(containerColor).toArgb()
        if (NgColorMath.contrastRatio(ink, background) >= 4.5) {
            labelColor
        } else {
            val amount = if (NgColorMath.isLight(background)) 0.30f else 0.60f
            val stronger = NgColorMath.blend(ink, NgColorMath.contentColorFor(background), amount)
            Color(NgColorMath.readableContentColor(background, stronger))
        }
    } else labelColor
    // 单行标签也可以随字体增高。是否允许换行仍由 wrapText 决定。
    Box(
        modifier = modifier
            .heightIn(min = metrics.height.dp)
            .defaultMinSize(minWidth = metrics.minWidth.dp)
            .clip(RoundedCornerShape(metrics.cornerRadius.dp))
            .background(containerColor)
            .padding(horizontal = metrics.horizontalPadding.dp, vertical = if (wrapText) 2.dp else 0.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = contentColor,
            fontSize = metrics.textSize.sp,
            fontWeight = FontWeight.Normal,
            lineHeight = metrics.lineHeight.sp,
            maxLines = if (wrapText) Int.MAX_VALUE else 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun tagColors(variant: NgStatusTagVariant): Pair<Color, Color> {
    return when (variant) {
        NgStatusTagVariant.PRIMARY ->
            Color(NgTheme.colors.selectedContainer) to Color(NgTheme.colors.onPrimaryContainer)
        NgStatusTagVariant.INFO ->
            colorResource(R.color.ng_info_container) to colorResource(R.color.ng_info)
        NgStatusTagVariant.SUCCESS ->
            colorResource(R.color.ng_success_container) to colorResource(R.color.ng_success)
        NgStatusTagVariant.WARNING ->
            colorResource(R.color.ng_warning_container) to colorResource(R.color.ng_warning)
        NgStatusTagVariant.ERROR ->
            colorResource(R.color.ng_error_container) to colorResource(R.color.ng_error)
        NgStatusTagVariant.NEUTRAL ->
            colorResource(R.color.ng_neutral_container) to
                colorResource(R.color.ng_on_surface_variant)
    }
}

private data class TagMetrics(
    val minWidth: Int,
    val height: Int,
    val horizontalPadding: Int,
    val cornerRadius: Int,
    val textSize: Int,
    val lineHeight: Int
)
