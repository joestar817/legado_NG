package io.legado.app.ui.design.components.compose

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.legado.app.ui.design.theme.NgTheme

/** 下拉刷新和单本书更新共用的轻量单圆弧。 */
@Composable
internal fun NgRefreshRing(
    modifier: Modifier = Modifier,
    refreshing: Boolean = true,
    pullProgress: () -> Float = { 0f },
) {
    val loadingColor = Color(NgTheme.colors.primary)
    val rotation = if (refreshing) {
        val transition = rememberInfiniteTransition(label = "refresh_indicator")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1050, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "refresh_rotation",
        )
    } else null
    Canvas(
        modifier = modifier.semantics {
            if (refreshing) progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
        },
    ) {
        val strokeWidth = 1.8.dp.toPx()
        val diameter = (size.minDimension - 6.dp.toPx()).coerceAtLeast(0f)
        val arcSize = Size(diameter, diameter)
        val arcTopLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round)
        drawCircle(
            color = loadingColor.copy(alpha = 0.20f),
            radius = diameter / 2f,
            style = stroke,
        )
        val progress = if (refreshing) 1f else pullProgress().coerceIn(0f, 1f)
        drawArc(
            color = loadingColor,
            startAngle = -90f + (rotation?.value ?: 0f),
            sweepAngle = if (refreshing) 115f else 35f + 270f * progress,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = stroke,
        )
    }
}
