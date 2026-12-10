package io.legado.app.ui.config

import android.animation.ValueAnimator
import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.ui.design.components.compose.ngDrawerContentCardColor
import io.legado.app.ui.design.theme.NgTheme
import kotlin.math.roundToInt

@Composable
internal fun AiReasoningScale(
    title: String,
    picker: AiModelReasoningPicker,
    onSelect: (Int) -> Unit,
    footer: (@Composable () -> Unit)?,
) {
    val context = LocalContext.current
    val labels = picker.currentLabels(context)
    var index by remember(picker.options, picker.selectedIndex) { mutableIntStateOf(picker.selectedIndex) }
    val dial = remember(picker, index) { picker.dialAt(index) }
    val colors = NgTheme.colors
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(ngDrawerContentCardColor())) {
        val railWidth = maxWidth * .814f
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 26.dp, bottom = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, modifier = Modifier.padding(horizontal = 16.dp), color = Color(colors.onSurface),
                fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
            picker.description(context)?.let {
                Text(it, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    fontSize = 14.sp, color = Color(colors.onSurfaceVariant), textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(10.dp))
            // The painted arc takes 39.05 of the 48 units in the gauge viewport.
            AiReasoningGauge(dial, Modifier.width(railWidth * .407f).aspectRatio(48f / 38f), large = true)
            Text(labels[index], modifier = Modifier.padding(horizontal = 12.dp), color = Color(colors.onSurface),
                fontSize = 18.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
            if (labels.size > 1) {
                Spacer(Modifier.height(8.dp))
                AiReasoningSlider(
                    title, labels, index, railWidth, dial,
                    onPreview = { index = it },
                    onCommit = { if (index != picker.selectedIndex) onSelect(index) },
                    onReselect = if (picker.allowReselect) ({ onSelect(picker.selectedIndex) }) else null,
                )
            }
            footer?.invoke()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiReasoningSlider(
    title: String, labels: List<String>, index: Int, width: Dp, dial: AiReasoningDial,
    onPreview: (Int) -> Unit, onCommit: () -> Unit, onReselect: (() -> Unit)?,
) {
    val colors = NgTheme.colors
    val primary = Color(if (dial.active) colors.primary else colors.onSurfaceVariant)
    val track = lerp(Color(colors.surfaceVariant), primary, .09f)
    val knob = (width * .119f).coerceIn(24.dp, 36.dp)
    val height = knob * .845f
    val flowing = dial.active && index > 0 && !NgTheme.snapshot.isEInk &&
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled())
    val phase = if (flowing) rememberInfiniteTransition(label = "reasoning flow").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4_000, easing = LinearEasing)), label = "flow position",
    ) else null
    val last = labels.lastIndex
    val reselect by rememberUpdatedState(onReselect)
    // Material's slider only reports a changed value. A tap on a temporary
    // automatic stop is also a choice, even though the thumb stays put.
    val sameStopTap = if (onReselect == null) Modifier else Modifier.pointerInput(last, knob, index) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val radius = knob.toPx() / 2
            val fraction = ((down.position.x - radius) / (size.width - 2 * radius).coerceAtLeast(1f))
                .coerceIn(0f, 1f)
            if ((fraction * last).roundToInt() == index) {
                val up = waitForUpOrCancellation(PointerEventPass.Initial)
                if (up != null && (up.position - down.position).getDistance() <= viewConfiguration.touchSlop) {
                    reselect?.invoke()
                }
            }
        }
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Slider(
            value = index.toFloat(), valueRange = 0f..last.toFloat(), steps = last - 1,
            onValueChange = { onPreview(it.roundToInt().coerceIn(0, last)) },
            onValueChangeFinished = onCommit,
            modifier = Modifier.width(width).height(48.dp).then(sameStopTap).semantics {
                contentDescription = title
                stateDescription = labels[index]
                if (onReselect != null) onClick(labels[index]) {
                    onReselect()
                    true
                }
            },
            thumb = {
                Box(Modifier.size(knob).shadow(2.dp, CircleShape).background(Color.White, CircleShape)
                    .border(0.75.dp, Color(0xFFB8BEC4), CircleShape))
            },
            track = {
                Spacer(Modifier.fillMaxWidth().height(height).drawWithCache {
                    val radius = size.height / 2f
                    val left = -radius
                    val right = size.width + radius
                    val bounds = Rect(left, 0f, right, size.height)
                    val mask = Path().apply { addRoundRect(RoundRect(bounds, CornerRadius(radius))) }
                    val period = ((right - left) * .425f).coerceAtLeast(1f)
                    val glow = Brush.horizontalGradient(
                        0f to primary, .19f to lerp(primary, Color.Black, .07f), .42f to primary,
                        .64f to lerp(primary, Color.White, .27f), .88f to primary, 1f to primary,
                        endX = period, tileMode = TileMode.Repeated,
                    )
                    val dot = size.height * .04f
                    val tick = lerp(track, primary, .32f)
                    val thumbX = size.width * index / last
                    onDrawBehind {
                        clipPath(mask) {
                            drawRect(track, bounds.topLeft, bounds.size)
                            if (index > 0 && dial.mode != AiDialMode.OFF) {
                                clipRect(left, 0f, if (index == last) right else thumbX, size.height) {
                                    translate(left - (phase?.value ?: 0f) * period, 0f) {
                                        drawRect(glow, Offset.Zero, Size(bounds.width + period, bounds.height))
                                        var x = 0f
                                        while (x < bounds.width + period) {
                                            drawCircle(Color.White.copy(alpha = .48f), dot, Offset(x + period * .13f, radius * 1.28f))
                                            drawCircle(Color.White.copy(alpha = .40f), dot * .7f, Offset(x + period * .39f, radius * .6f))
                                            drawCircle(Color.White.copy(alpha = .42f), dot, Offset(x + period * .68f, radius * 1.48f))
                                            x += period
                                        }
                                    }
                                }
                            }
                            for (step in index + 1..last) {
                                drawCircle(tick, radius * .12f, Offset(size.width * step / last, radius))
                            }
                        }
                    }
                })
            },
        )
    }
}
