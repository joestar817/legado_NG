package io.legado.app.ui.book.read.page.effect

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.withSave
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** Sample the frozen image once. Never inspect book text, reflow paragraphs, or read pixels per frame. */
internal class PageInkSample(bitmap: Bitmap, private val inkOnly: Boolean, particles: Boolean) {
    private val w = bitmap.width.toFloat()
    private val h = bitmap.height.toFloat()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val breaks: IntArray
    private val sparks: FloatArray
    private val points: FloatArray
    private val random = Random(7711)

    init {
        val sw = minOf(192, bitmap.width)
        val sh = (sw * h / w).roundToInt().coerceIn(1, 520)
        val thumb = Bitmap.createScaledBitmap(bitmap, sw, sh, true)
        val pixels = IntArray(sw * sh)
        thumb.getPixels(pixels, 0, sw, 0, 0, sw, sh)
        if (thumb !== bitmap) thumb.recycle()
        val occupied = BooleanArray(sh)
        // Reservoir sampling also bounds work for illustrated pages.
        val data = if (particles) FloatArray(MAX_POINTS * STRIDE) else FloatArray(0)
        var count = 0
        for (y in 0 until sh) {
            var hits = 0
            for (x in 1 until sw) {
                val c = pixels[y * sw + x]
                val visible = if (inkOnly) Color.alpha(c) > 46 else {
                    // EPUB supplies an already composited, opaque page. Look for local stroke contrast.
                    val left = pixels[y * sw + x - 1]
                    abs(Color.green(c) - Color.green(left)) > 28
                }
                if (!visible) continue
                hits++
                if (!particles) continue
                val index = if (count < MAX_POINTS) count else random.nextInt(count + 1)
                count++
                if (index >= MAX_POINTS) continue
                val i = index * STRIDE
                data[i] = (x + random.nextFloat()) / sw
                data[i + 1] = (y + random.nextFloat()) / sh
                data[i + 2] = random.nextFloat()
                data[i + 3] = random.nextFloat()
                data[i + 4] = random.nextFloat()
            }
            occupied[y] = hits >= 2
        }
        sparks = data.copyOf(minOf(count, MAX_POINTS) * STRIDE)
        points = FloatArray(sparks.size / STRIDE * 2)
        breaks = if (particles) IntArray(0) else lineBounds(occupied, bitmap.height)
    }

    fun drawLines(canvas: Canvas, bitmap: Bitmap, p: Float, grab: Float, outgoing: Boolean) {
        val start = grab.coerceIn(.08f, .92f)
        val range = max(start, 1f - start)
        for (i in 0 until breaks.lastIndex) {
            val top = breaks[i]
            val bottom = breaks[i + 1]
            val y = (top + bottom) * .5f / h
            val delay = abs(start - y) / range * .735f
            val t = smooth(delay, delay + .265f, p)
            val alpha = if (outgoing) 1f - smooth(.072f, .475f, t) else smooth(.525f, .928f, t)
            if (alpha <= 0f) continue
            val offset = if (!inkOnly) 0f else .275f * w * ((if (outgoing) 0f else 1f) - smooth(0f, 1f, t))
            paint.alpha = (alpha * 255).roundToInt()
            canvas.withSave {
                clipRect(0f, top.toFloat(), w, bottom.toFloat())
                drawBitmap(bitmap, offset, 0f, paint)
            }
        }
    }

    fun drawLights(canvas: Canvas, p: Float, grab: Float, night: Boolean, direction: Float) {
        var n = 0
        for (i in sparks.indices step STRIDE) {
            val x = sparks[i]
            val y = sparks[i + 1]
            val life = ((x - lightEdge(p, y, grab)) * .84f * direction +
                .112f + (sparks[i + 2] - .5f) * .114f) / .248f
            if (life <= 0f || life >= 1f) continue
            val wave = sin(life * Math.PI.toFloat())
            val drift = .042f + .183f * sparks[i + 3]
            points[n++] = (x - direction * drift * smooth(0f, 1f, life)) * w
            points[n++] = (y + (.16f * sparks[i + 4] - .117f) * life +
                .018f * sin(6.283f * (sparks[i + 3] + life * .52f)) * wave) * h
        }
        if (n == 0) return
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = (w * .013f).coerceAtLeast(2f)
        paint.color = if (night) 0x29ffb349 else 0x18ef8b25
        canvas.drawPoints(points, 0, n, paint)
        paint.strokeWidth = (w * .0031f).coerceAtLeast(1.2f)
        paint.color = if (night) 0xeaffea9d.toInt() else 0xdba35412.toInt()
        canvas.drawPoints(points, 0, n, paint)
    }

    companion object {
        private const val MAX_POINTS = 1800
        private const val STRIDE = 5

        fun lightEdge(p: Float, y: Float, grab: Float): Float {
            val wind = .122f * sin(y * 7.6f + grab * 3.4f) +
                .27f * (y - .5f) * (grab - .42f) + .038f * sin(y * 18.7f)
            return 1f + (.215f - 1.27f * p + wind * .69f) / .84f
        }

        /** Cut only through gutters between runs of occupied scanlines. */
        fun lineBounds(occupied: BooleanArray, height: Int): IntArray {
            val cuts = mutableListOf(0)
            var last = -1
            for (i in occupied.indices) {
                if (!occupied[i]) continue
                if (last >= 0 && i - last > 2) {
                    val cut = ((last + i + 1) * .5f * height / occupied.size).roundToInt()
                    if (cut > cuts.last() && cut < height) cuts += cut
                }
                last = i
            }
            cuts += height
            return cuts.toIntArray()
        }
    }
}
