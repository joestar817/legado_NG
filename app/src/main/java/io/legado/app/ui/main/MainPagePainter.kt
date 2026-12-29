package io.legado.app.ui.main

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import io.legado.app.help.config.MainPageSwipeStyle
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** A draw pass on the live page (or the sample inside Settings). All coordinates are in the
 * scroll parent's canvas. The temporary clip, depth and projection never become View properties. */
internal class MainPagePainter(private val cameraDistanceInPages: Float = 2.31f) {
    private val pose = MainPagePose()
    private val bounds = RectF()
    private val clip = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val projection = Matrix()
    private val matrix = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    private val shadow = LinearGradient(0f, 0f, 1f, 0f, Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP)
    var surfaceColor = Color.WHITE

    inline fun <T> draw(
        canvas: Canvas, style: MainPageSwipeStyle, offset: Float, fromLeft: Boolean,
        left: Float, top: Float, width: Float, height: Float, content: () -> T,
    ): T {
        if (style == MainPageSwipeStyle.CLASSIC || style == MainPageSwipeStyle.PARALLAX ||
            offset == 0f || abs(offset) >= 1f
        ) return content()
        val save = canvas.save()
        try {
            bounds.set(left, top, left + width, top + height)
            pose.update(style, offset, fromLeft)
            // Clip before moving the back page. The foreground is often transparent glass.
            if (pose.reveal) canvas.clipRect(bounds)
            transform(canvas)
            val result = content()
            if (pose.shade > 0f) {
                paint.color = Color.argb((255 * pose.shade).toInt(), 0, 0, 0)
                canvas.drawRect(bounds, paint)
            }
            return result
        } finally {
            canvas.restoreToCount(save)
            if (pose.reveal) drawShadow(canvas, offset)
        }
    }

    private fun transform(canvas: Canvas) {
        val w = bounds.width()
        val cy = bounds.centerY()
        if (pose.rotation != 0f) {
            // Project around the shared edge. The far edge recedes on both sides of the hinge.
            val hinge = if (pose.rotation < 0f) bounds.right else bounds.left
            val radians = Math.toRadians(pose.rotation.toDouble())
            matrix[0] = cos(radians).toFloat()
            matrix[6] = sin(radians).toFloat() / (cameraDistanceInPages * w)
            projection.setValues(matrix)
            canvas.translate(hinge, cy)
            canvas.concat(projection)
            canvas.translate(-hinge, -cy)
        }
        canvas.translate(w * pose.shift, 0f)
        canvas.scale(pose.scale, pose.scale, bounds.centerX(), cy)
        if (pose.rounding > 0f) {
            val radius = minOf(w * .062f, bounds.height() * .10f) * pose.rounding
            clip.rewind()
            clip.addRoundRect(bounds, radius, radius, Path.Direction.CW)
            canvas.clipPath(clip)
            paint.color = surfaceColor
            paint.alpha = (38 * pose.rounding).toInt()
            canvas.drawRect(bounds, paint)
        }
    }

    private fun drawShadow(canvas: Canvas, offset: Float) {
        val save = canvas.save()
        val side = if (offset > 0f) 1f else -1f
        canvas.translate(if (side > 0f) bounds.left else bounds.right, bounds.top)
        canvas.scale(side * bounds.width() * .055f, bounds.height())
        paint.shader = shadow
        paint.alpha = (56 * sin(Math.PI * abs(offset))).toInt().coerceIn(0, 56)
        canvas.drawRect(0f, 0f, 1f, 1f, paint)
        paint.shader = null
        canvas.restoreToCount(save)
    }
}
