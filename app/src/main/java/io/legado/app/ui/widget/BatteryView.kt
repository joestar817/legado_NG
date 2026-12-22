package io.legado.app.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.util.AttributeSet
import androidx.annotation.ColorInt
import androidx.appcompat.widget.AppCompatTextView
import io.legado.app.help.config.AppConfig
import io.legado.app.utils.canvasrecorder.CanvasRecorderFactory
import io.legado.app.utils.canvasrecorder.recordIfNeededThenDraw
import io.legado.app.utils.dpToPx
import kotlin.math.ceil

class BatteryView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : AppCompatTextView(context, attrs) {
    private val batteryTypeface by lazy {
        Typeface.createFromAsset(context.assets, "font/number.ttf")
    }
    private val canvasRecorder = CanvasRecorderFactory.create()
    private var tipTypeface: Typeface? = null
    var isBattery = false
        set(value) {
            field = value
            if (value && !isInEditMode) {
                super.setTypeface(batteryTypeface)
            }
            invalidate()
        }

    init {
        setPadding(4.dpToPx(), 3.dpToPx(), 6.dpToPx(), 3.dpToPx())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isFallbackLineSpacing = false
        }
    }

    override fun setTypeface(tf: Typeface?) {
        tipTypeface = tf
        if (!isBattery) {
            super.setTypeface(tf)
        }
    }

    fun setColor(@ColorInt color: Int) {
        setTextColor(color)
        invalidate()
    }

    fun setBattery(battery: Int, text: String? = null) {
        val number = battery.toString()
        val label = if (text.isNullOrEmpty()) number else "$text  $number"
        setText(SpannableString(label).apply {
            if (isBattery) {
                if (!text.isNullOrEmpty()) {
                    setSpan(ClockSpan(text, tipTypeface), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                setSpan(
                    BatterySpan(), label.length - number.length, label.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        })
        invalidate()
    }

    // 时间使用所在栏的字体。保留电池模式原有的行高，避免改变正文可用高度。
    private class ClockSpan(private val time: String, private val typeface: Typeface?) : ReplacementSpan() {
        private val clockPaint = Paint()
        private val bounds = Rect()
        private val colon = time.indexOf(':')

        private fun prepare(paint: Paint) {
            clockPaint.set(paint)
            clockPaint.typeface = typeface
        }

        override fun getSize(
            paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?
        ): Int {
            if (fm != null) paint.getFontMetricsInt(fm)
            prepare(paint)
            return ceil(clockPaint.measureText(time)).toInt()
        }

        override fun draw(
            canvas: Canvas, text: CharSequence, start: Int, end: Int,
            x: Float, top: Int, y: Int, bottom: Int, paint: Paint
        ) {
            prepare(paint)
            val centerY = y + paint.glyphCenter("0", bounds)
            val baseline = centerY - clockPaint.glyphCenter("0", bounds)
            if (colon < 0) {
                canvas.drawText(time, x, baseline, clockPaint)
                return
            }
            // 部分字体的冒号按小写字母高度设计，按字形中心与时间数字对齐。
            val colonX = x + clockPaint.measureText(time, 0, colon)
            val minuteX = x + clockPaint.measureText(time, 0, colon + 1)
            canvas.drawText(time, 0, colon, x, baseline, clockPaint)
            canvas.drawText(":", colonX, centerY - clockPaint.glyphCenter(":", bounds), clockPaint)
            canvas.drawText(time, colon + 1, time.length, minuteX, baseline, clockPaint)
        }
    }

    private class BatterySpan : ReplacementSpan() {
        private val batteryPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val frame = RectF()
        private val numberBounds = Rect()

        override fun getSize(
            paint: Paint,
            text: CharSequence,
            start: Int,
            end: Int,
            fm: Paint.FontMetricsInt?
        ): Int {
            // Preserve the original line height, including when the battery is the only text.
            if (fm != null) paint.getFontMetricsInt(fm)
            return ceil(paint.textSize * (BODY_WIDTH + TERMINAL_GAP + TERMINAL_WIDTH)).toInt()
        }

        override fun draw(
            canvas: Canvas,
            text: CharSequence,
            start: Int,
            end: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            paint: Paint
        ) {
            val size = paint.textSize
            val bodyWidth = size * BODY_WIDTH
            val bodyHeight = size * 0.95f
            val stroke = (size * 0.065f).coerceAtLeast(0.6f.dpToPx())
            // Align the shell optically with the adjacent time digits, not the TextView bounds.
            val centerY = y + paint.glyphCenter("0", numberBounds)
            frame.set(
                x + stroke / 2f,
                centerY - bodyHeight / 2f + stroke / 2f,
                x + bodyWidth - stroke / 2f,
                centerY + bodyHeight / 2f - stroke / 2f
            )
            batteryPaint.set(paint)
            batteryPaint.isAntiAlias = true
            batteryPaint.style = Paint.Style.STROKE
            batteryPaint.strokeWidth = stroke
            val radius = bodyHeight * 0.24f
            canvas.drawRoundRect(frame, radius, radius, batteryPaint)

            batteryPaint.style = Paint.Style.FILL
            val terminalLeft = x + bodyWidth + size * TERMINAL_GAP
            val terminalWidth = size * TERMINAL_WIDTH
            frame.set(
                terminalLeft, centerY - bodyHeight * 0.2f,
                terminalLeft + terminalWidth, centerY + bodyHeight * 0.2f
            )
            canvas.drawRoundRect(frame, terminalWidth / 2f, terminalWidth / 2f, batteryPaint)

            batteryPaint.textSize = size * 0.78f
            batteryPaint.textAlign = Paint.Align.CENTER
            val numberBaseline = centerY - batteryPaint.glyphCenter("0", numberBounds)
            canvas.drawText(text, start, end, x + bodyWidth / 2f, numberBaseline, batteryPaint)
        }

        private companion object {
            const val BODY_WIDTH = 1.8f
            const val TERMINAL_GAP = 0.08f
            const val TERMINAL_WIDTH = 0.12f
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        canvasRecorder.invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (AppConfig.optimizeRender) {
            canvasRecorder.recordIfNeededThenDraw(canvas, width, height) {
                super.onDraw(this)
            }
        } else {
            super.onDraw(canvas)
        }
    }

    @Suppress("UNNECESSARY_SAFE_CALL")
    override fun invalidate() {
        super.invalidate()
        canvasRecorder?.invalidate()
    }

}

private fun Paint.glyphCenter(glyph: String, bounds: Rect): Float {
    getTextBounds(glyph, 0, glyph.length, bounds)
    return bounds.exactCenterY()
}
