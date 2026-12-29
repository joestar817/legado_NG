package io.legado.app.ui.main.bookshelf.motion

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.withSave
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Temporary flyleaves. Their angle varies along the paper, not just at the binding. */
internal class TurningLeaves(paper: Int, dark: Boolean) {
    private val ribbon = ShelfRibbon()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val page = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888).also { image ->
        val c = Canvas(image)
        c.drawColor(paper)
        paint.color = if (dark) 0x40e0dac5 else 0x38604b37
        c.drawRect(28f, 33f, 272f, 34f, paint)
        c.drawRect(28f, 367f, 272f, 368f, paint)
        // A faint print pattern, no additional pagination or chapter access.
        paint.alpha = 36
        for (i in 0 until 21) {
            val y = 52f + i * 14.7f
            val end = if (i % 5 == 4) 17 + i % 9 else 32
            for (j in (if (i % 5 == 0) 2 else 0) until end) {
                val x = 29f + j * 7.6f
                c.drawRect(x, y, x + 5f, y + 4f + (i + j) % 3, paint)
            }
        }
        paint.alpha = 255
    }
    private val positions = FloatArray(3)
    private val vertices = FloatArray((SEGMENTS + 1) * 4)
    private val colors = IntArray((SEGMENTS + 1) * 2)
    private val flat = RectF()

    fun draw(canvas: Canvas, w: Float, h: Float, t: Float) {
        val lift = smooth(.63f, .884f, t)
        ribbon.draw(canvas, w * (.795f - .045f * lift), -h * .492f, w * .072f, h * .495f * (1f - lift))
        positions[0] = smooth(.258f, .588f, t)
        positions[1] = smooth(.337f, .674f, t)
        positions[2] = smooth(.405f, .756f, t)
        canvas.withSave {
            scale(w * .97f, h * .953f)
            // Identical flat leaves are drawn once on each side of the spine.
            for (i in 0..2) {
                val p = positions[i]
                if (p > .5f && (p < 1f || i == 0)) drawLeaf(this, p)
            }
            for (i in 2 downTo 0) {
                val p = positions[i]
                if (p <= .5f && (p > 0f || i == 2)) drawLeaf(this, p)
            }
        }
    }

    private fun drawLeaf(canvas: Canvas, progress: Float) {
        if (progress == 0f || progress == 1f) {
            val x = -progress
            flat.set(x, -.5f, x + 1f, .5f)
            canvas.drawBitmap(page, null, flat, paint)
            return
        }
        val angle = progress * PI
        val bend = sin(angle)
        var x = 0.0
        var z = 0.0
        for (i in 0..SEGMENTS) {
            val u = (i - .5) / SEGMENTS
            val tangent = angle + bend * (.62 - 1.08 * u)
            if (i > 0) {
                x += cos(tangent) / SEGMENTS
                z += sin(tangent) / SEGMENTS
            }
            val perspective = 1.0 / (1.0 - .27 * z)
            val column = if (progress > .5f) SEGMENTS - i else i
            val bottom = column + SEGMENTS + 1
            vertices[column * 2] = (x * perspective).toFloat()
            vertices[bottom * 2] = vertices[column * 2]
            vertices[column * 2 + 1] = (-.5 * perspective).toFloat()
            vertices[bottom * 2 + 1] = -vertices[column * 2 + 1]
            val light = (255 - 36 * sin(tangent) - 48f / (i + 1)).toInt().coerceIn(0, 255)
            colors[column] = Color.rgb(light, light, light)
            colors[bottom] = colors[column]
        }
        canvas.drawBitmapMesh(page, SEGMENTS, 1, vertices, 0, colors, 0, paint)
    }

    private companion object {
        const val SEGMENTS = 32
    }
}
