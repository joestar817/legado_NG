package io.legado.app.ui.book.read.aloud

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.ResolvedTextDirection
import kotlin.math.ceil

// 朗读游标只报发音字。把紧随其后的停顿标点和闭合引号算入已读范围，不带出下一句的开头。
private const val TrailingMarks = "，。！？、；：…—,.!?;:）】》〉」』”’)]}"

internal fun dialoguePaintEnd(text: String, end: Int): Int {
    if (end <= 0) return 0
    var through = end.coerceAtMost(text.length)
    while (through < text.length && text[through] in TrailingMarks) through++
    if (through == text.lastIndex && text[through] in "\"'") through++
    return through
}

/** 旁白和角色共用完整原文排版。颜色随语音游标移动，不参与测量和换行。 */
@Composable
internal fun DialogueText(
    text: String,
    style: TextStyle,
    modifier: Modifier,
    current: Boolean,
    advancing: Boolean,
    reveal: Boolean,
    end: Int,
    seek: Int,
    alpha: Float,
    transitionMs: Int = 100,
    onCurrentLine: (TextLayoutResult, Int) -> Unit,
) {
    val paintEnd = dialoguePaintEnd(text, end)
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    if (current) {
        layout?.let { result ->
            val row = result.getLineForOffset((paintEnd - 1).coerceAtLeast(0))
            LaunchedEffect(result, row) { onCurrentLine(result, row) }
        }
    }

    // 仅插值相邻的实际进度。换句、拖动和回退立即定位，停顿时不会继续向前猜字。
    val target = paintEnd.toFloat()
    val cursor = remember(text, seek) { Animatable(if (current) target else 0f) }
    LaunchedEffect(cursor, current, advancing, target, transitionMs) {
        if (!current) return@LaunchedEffect
        val delta = target - cursor.value
        if (advancing && transitionMs > 0 && cursor.value > 0f && delta > 0f && delta <= 4f) {
            cursor.animateTo(target, tween(transitionMs, easing = LinearEasing))
        } else {
            cursor.snapTo(target)
        }
    }
    val emphasis = animateFloatAsState(
        targetValue = if (current) 1f else 0f,
        animationSpec = if (current) snap() else tween(220),
        label = "dialogueTextFade",
    )
    val normal = ReadAloudPlayerColors.text.copy(alpha = alpha)
    val spoken = if (current && reveal) text.substring(0, paintEnd) else text
    Text(
        text = text, style = style, color = normal,
        modifier = modifier.clearAndSetSemantics { contentDescription = spoken }
            .drawWithContent {
                val result = layout
                val strength = if (current) 1f else emphasis.value
                if (result == null || strength == 0f || text.isEmpty()) {
                    if (!current || !reveal) drawContent()
                    return@drawWithContent
                }
                val position = cursor.value
                val progress = if (current && (!advancing || position <= 0f || position > target || target - position > 4f)) {
                    target
                } else position
                when {
                    progress <= 0f -> if (!reveal) drawText(result, color = UnreadColor)
                    // 换句可能打断最后一字的动画。整句先统一为已读色，再一起淡出。
                    !current || progress >= text.length -> drawText(
                        result, color = lerp(normal, ReadAloudPlayerColors.accent, strength),
                    )
                    else -> drawDialogueProgress(result, progress, reveal)
                }
            },
        onTextLayout = { layout = it },
    )
}

private val ReadingColor = Color(0xFFD9F9FF)
private val UnreadColor = ReadAloudPlayerColors.text.copy(alpha = .65f)

/** 已读行和未读行各画一次，只有正在读的那一行有移动的亮色边缘。 */
private fun DrawScope.drawDialogueProgress(
    layout: TextLayoutResult,
    progress: Float,
    reveal: Boolean,
) {
    val text = layout.layoutInput.text.text
    val last = (ceil(progress).toInt() - 1).coerceIn(text.indices)
    val start = if (last > 0 && text[last].isLowSurrogate() && text[last - 1].isHighSurrogate()) last - 1 else last
    val units = Character.charCount(text.codePointAt(start))
    val fraction = ((progress - start) / units).coerceIn(0f, 1f)
    val row = layout.getLineForOffset(start)
    val top = layout.getLineTop(row)
    val bottom = layout.getLineBottom(row)
    val read = ReadAloudPlayerColors.accent
    // 句末没有下一拍带走亮边，随末字扫完收成蓝色，停顿标点本身不再单独发亮。
    val peak = when {
        text[start] in TrailingMarks -> read
        start + units == text.length || text[start + units] in TrailingMarks -> lerp(ReadingColor, read, fraction)
        else -> ReadingColor
    }
    val unread = if (reveal) Color.Transparent else UnreadColor
    if (row > 0) clipRect(bottom = top) { drawText(layout, color = read) }
    if (!reveal && row < layout.lineCount - 1) {
        clipRect(top = bottom) { drawText(layout, color = unread) }
    }

    val box = layout.getBoundingBox(start)
    val rtl = layout.getBidiRunDirection(start) == ResolvedTextDirection.Rtl
    val width = box.width.coerceAtLeast(1f) * if (rtl) -1f else 1f
    val edge = (if (rtl) box.right else box.left) + width * fraction
    val brush = Brush.horizontalGradient(
        0f to read, .32f to peak, .94f to peak, 1f to unread,
        startX = edge - width * 1.25f, endX = edge,
    )
    // 同一段文字的各行共用 TextPaint。渐变已包含未读色的透明度，不能再沿用上一笔的 65%。
    clipRect(top = top, bottom = bottom) { drawText(layout, brush = brush, alpha = 1f) }
}
