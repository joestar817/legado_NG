package io.legado.app.ui.book.read.page.effect

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.util.Log
import io.legado.app.help.config.ReadPageEffect
import kotlin.math.roundToInt

/** Borrows two snapshots in reading order. Returning to the previous page runs the same turn in reverse. */
internal class PageEffectRenderer(
    private val effect: ReadPageEffect,
    private val first: Bitmap,
    private val second: Bitmap,
    private val paper: Int,
    private val night: Boolean,
    private val inkOnly: Boolean,
) {
    private val brush = Paint(Paint.FILTER_BITMAP_FLAG)
    private val lines = effect == ReadPageEffect.LINES
    private val lights = effect == ReadPageEffect.FIREFLIES
    private val source = if (lights || lines) PageInkSample(first, inkOnly, lights) else null
    private val target = if (lights || lines) PageInkSample(second, inkOnly, lights) else null
    private var fallback: PageEffectCanvas? = null
    private var program: PageEffectShader? = null
    private var shaderFailed = false

    /** The host paints its own reading background first for the three ink effects. */
    fun draw(canvas: Canvas, fraction: Float, contactY: Float) {
        val p = fraction.coerceIn(0f, 1f)
        val grab = contactY.coerceIn(.015f, .985f)
        if (p <= 0f || p >= 1f) {
            canvas.drawBitmap(if (p <= 0f) first else second, 0f, 0f, brush)
            return
        }
        if (lines) {
            source!!.drawLines(canvas, first, p, grab, true)
            target!!.drawLines(canvas, second, p, grab, false)
            return
        }
        if (!drawShader(canvas, p, grab)) {
            val software = fallback ?: PageEffectCanvas(first, second, paper, night).also { fallback = it }
            software.draw(canvas, effect, p, grab)
        }
        if (lights) {
            source!!.drawLights(canvas, p, grab, night, 1f)
            target!!.drawLights(canvas, p, grab, night, -1f)
        }
    }

    private fun drawShader(canvas: Canvas, p: Float, grab: Float): Boolean {
        if (Build.VERSION.SDK_INT < 33 || !canvas.isHardwareAccelerated || shaderFailed) return false
        return try {
            val shader = program ?: PageEffectShader(effect).also {
                it.bind(first, second, paper, night)
                program = it
            }
            shader.draw(canvas, first.width, first.height, p, grab)
            true
        } catch (e: RuntimeException) {
            shaderFailed = true
            Log.w("ReadPageEffect", "Canvas fallback for $effect", e)
            false
        }
    }
}

internal fun smooth(from: Float, to: Float, value: Float): Float {
    val t = ((value - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun effectDuration(duration: Int, speed: Float): Int =
    (duration * (4f / 3f) / ReadPageEffect.speed(speed)).roundToInt().coerceAtLeast(1)
