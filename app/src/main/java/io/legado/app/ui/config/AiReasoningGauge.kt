package io.legado.app.ui.config

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import io.legado.app.help.ai.AiReasoningSelection
import io.legado.app.help.ai.DEFAULT_REASONING_CHOICE
import io.legado.app.help.ai.DISABLE_REASONING_CHOICE
import io.legado.app.help.ai.ENABLE_REASONING_CHOICE
import io.legado.app.help.ai.isReasoningBudgetChoice
import io.legado.app.ui.design.theme.NgTheme
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class AiDialMode { UNAVAILABLE, OFF, AUTO, ON, LEVEL }

@Immutable
internal data class AiReasoningDial(
    val mode: AiDialMode = AiDialMode.UNAVAILABLE,
    val active: Boolean = false,
    val levelIndex: Int = 0,
    val levelCount: Int = 0,
) {
    val fraction: Float get() = levelFraction(levelIndex)
    fun levelFraction(index: Int): Float = when (levelCount) {
        0 -> 0f
        1 -> 1f
        else -> index.toFloat() / (levelCount - 1)
    }
}

internal fun AiReasoningSelection.dial(choice: String = selected): AiReasoningDial {
    if (!hasControls || choice !in options) return AiReasoningDial()
    val mode = when (choice) {
        DISABLE_REASONING_CHOICE -> AiDialMode.OFF
        DEFAULT_REASONING_CHOICE -> AiDialMode.AUTO
        ENABLE_REASONING_CHOICE -> AiDialMode.ON
        else -> if (isReasoningBudgetChoice(choice)) AiDialMode.ON else AiDialMode.LEVEL
    }
    if (mode != AiDialMode.LEVEL) return AiReasoningDial(mode, isActive(choice))
    val levels = options.filterNot {
        it == DISABLE_REASONING_CHOICE || it == DEFAULT_REASONING_CHOICE ||
            it == ENABLE_REASONING_CHOICE || isReasoningBudgetChoice(it)
    }
    return AiReasoningDial(mode, isActive(choice), levels.indexOf(choice), levels.size)
}

@Composable
internal fun AiReasoningGauge(dial: AiReasoningDial, modifier: Modifier, large: Boolean = false) {
    val ink = Color(if (dial.active) NgTheme.colors.primary else NgTheme.colors.onSurfaceVariant)
    val progress = if (dial.mode == AiDialMode.LEVEL) {
        animateFloatAsState(dial.fraction, tween(if (NgTheme.snapshot.isEInk) 0 else 150), label = "reasoning dial")
    } else null
    Canvas(modifier) {
        val unit = minOf(size.width / 48f, size.height / 38f)
        if (unit <= 0f) return@Canvas
        withTransform({
            translate((size.width - 48f * unit) / 2, (size.height - 38f * unit) / 2)
            scale(unit, unit, Offset.Zero)
        }) {
            val pivot = Offset(24f, 24f)
            val stroke = if (large) 2.05f else 3.25f
            val arcStroke = Stroke(stroke, cap = StrokeCap.Round)
            val rimAlpha = when (dial.mode) {
                AiDialMode.LEVEL -> .24f
                AiDialMode.AUTO, AiDialMode.ON -> .85f
                else -> .56f
            }
            drawArc(ink.copy(alpha = rimAlpha), 158f, 224f, false, Offset(5.5f, 5.5f), Size(37f, 37f),
                style = if (dial.mode == AiDialMode.AUTO) Stroke(stroke, cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 3.3f))) else arcStroke)
            val markWidth = if (large) 1.8f else 2.5f
            fun line(x: Float, y: Float, toX: Float, toY: Float) {
                drawLine(ink, Offset(x, y), Offset(toX, toY), markWidth, StrokeCap.Round)
            }
            when (dial.mode) {
                AiDialMode.OFF, AiDialMode.UNAVAILABLE -> line(20.1f, 23.1f, 27.9f, 23.1f)
                AiDialMode.AUTO -> {
                    line(19.45f, 27.4f, 24f, 16.4f)
                    line(24f, 16.4f, 28.55f, 27.4f)
                    line(21.2f, 23.5f, 26.8f, 23.5f)
                }
                AiDialMode.ON -> {
                    line(18.7f, 23.3f, 22.3f, 27f)
                    line(22.3f, 27f, 29.4f, 18.7f)
                }
                AiDialMode.LEVEL -> {
                    val fraction = progress?.value ?: dial.fraction
                    drawArc(ink, 158f, 224f * fraction, false, Offset(5.5f, 5.5f), Size(37f, 37f), style = arcStroke)
                    val ticks = minOf(dial.levelCount, 7)
                    repeat(ticks) { tick ->
                        val index = if (ticks == 1) 0 else (tick.toFloat() * (dial.levelCount - 1) / (ticks - 1)).roundToInt()
                        val a = Math.toRadians((158 + 224 * dial.levelFraction(index)).toDouble())
                        val direction = Offset(cos(a).toFloat(), sin(a).toFloat())
                        drawLine(ink.copy(alpha = .7f), pivot + direction * 14.7f, pivot + direction * 12.6f,
                            if (large) 1.05f else 1.55f, StrokeCap.Round)
                    }
                    rotate(-112 + 224 * fraction, pivot) {
                        drawPath(Path().apply {
                            moveTo(22.35f, 24.8f)
                            lineTo(23.43f, 12f)
                            quadraticTo(24f, 10.9f, 24.57f, 12f)
                            lineTo(25.65f, 24.8f)
                            close()
                        }, ink)
                    }
                    drawCircle(ink, if (large) 2.05f else 2.8f, pivot)
                }
            }
        }
    }
}
