package io.legado.app.ui.book.read.aloud

import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import kotlin.math.ceil
import kotlin.math.roundToInt

/** 两种状态共用展开后的安全边界。整条台词放不下时只跟随正在读的那一行。 */
internal fun dialogueScrollOffset(
    viewport: Int,
    header: Int,
    footer: Int,
    padding: Int,
    rowHeight: Int,
    lineCenter: Int,
    reveal: Boolean,
): Int {
    val area = (viewport - header - footer).coerceAtLeast(0)
    val fade = (area * .10f).roundToInt()
    val long = rowHeight > area - 2 * fade
    val half = if (long) 0 else rowHeight / 2
    val focus = if (long) lineCenter.coerceIn(0, rowHeight) else half
    val center = (viewport * if (reveal) .61f else .49f).roundToInt().coerceIn(
        header + fade + half, header + area - fade - half,
    )
    return padding + focus - center
}

internal data class DialogueBubbleFit(val textWidth: Int, val endPadding: Int, val multiline: Boolean)

/** 在原文上断行，不改朗读游标。仅当末行剩一两个字才少排约一个字，最多让出行宽的 1/8。 */
internal fun dialogueWrapCandidate(width: Int, em: Float, lastWidth: Float): Int {
    if (lastWidth > em * 2.25f || width < em * 6f) return width
    return width - minOf(width / 8, (em * 1.3f).roundToInt())
}

/** 使用与 Text 相同的字体和宽度；不随逐字高亮重新量取。所有尺寸均为像素。 */
internal fun TextMeasurer.fitDialogueBubble(
    text: String,
    style: TextStyle,
    width: Int,
    em: Float,
    padding: Int,
): DialogueBubbleFit {
    fun layout(limit: Int) = measure(text, style, constraints = Constraints(maxWidth = limit))
    val full = layout(width)
    val fit = if (full.lineCount > 1) {
        val candidate = dialogueWrapCandidate(width, em, full.lineWidth(full.lineCount - 1))
        if (candidate < width) layout(candidate).takeIf { it.lineCount <= full.lineCount } ?: full else full
    } else full

    // 按最宽一行的实际落墨位置收尾，不让末行标点挤掉其他行的正常边距。
    var longest = 0f
    var ink = 0f
    for (row in 0 until fit.lineCount) {
        val advance = fit.lineWidth(row)
        val last = fit.getLineEnd(row, visibleEnd = true) - 1
        val blank = when (text.getOrNull(last)) {
            '。', '，', '、', '；', '：' -> .40f
            '？', '！', '”', '’', '」', '』', '）', '》' -> .25f
            else -> 0f
        }
        longest = maxOf(longest, advance)
        ink = maxOf(ink, advance - em * blank)
    }
    val trim = (longest - ink).roundToInt().coerceIn(0, padding * 2 / 3)
    return DialogueBubbleFit(
        textWidth = ceil(longest).toInt().coerceIn(1, width),
        endPadding = padding - trim,
        multiline = fit.lineCount > 1,
    )
}

private fun TextLayoutResult.lineWidth(row: Int) = (getLineRight(row) - getLineLeft(row)).coerceAtLeast(0f)
