package io.legado.app.ui.main.bookshelf.motion

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withSave
import io.legado.app.help.config.BookshelfOpenStyle
import io.legado.app.help.config.ReadBookConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Identical geometry in both directions. The caller supplies live reader children on entry,
 * or a transient image of the last visible page while the real shelf resumes underneath. */
internal class BookMotionRenderer(
    private val style: BookshelfOpenStyle,
    private val cover: Bitmap,
    private val dark: Boolean = ReadBookConfig.isNightTheme,
) {
    private val pose = BookMotionPose(style)
    private val paper = if (dark) 0xff232625.toInt() else 0xfff5f0e4.toInt()
    private val cloth = ColorUtils.blendARGB(
        cover.getPixel(cover.width / 10, cover.height / 3), 0xff181d1e.toInt(), .68f,
    )
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pageBounds = RectF()
    private val boardProjection = Matrix()
    private val texture = FloatArray(8)
    private val points = FloatArray(8)
    private val spineShade = LinearGradient(
        0f, 0f, 1f, 0f, 0x85000000.toInt(), Color.TRANSPARENT, Shader.TileMode.CLAMP,
    )
    private val foil = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (dark) 0xffa99b79.toInt() else 0xffdaba80.toInt()
        strokeWidth = .003f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.SERIF
    }
    private val waves = Path().apply {
        repeat(11) { i ->
            val v = i * .011f
            moveTo(.06f, .73f + v)
            cubicTo(.35f, .58f + v, .54f, 1f - v * .4f, .94f, .66f + v)
        }
    }
    private val leaves = if (style == BookshelfOpenStyle.LEAVES) TurningLeaves(paper, dark) else null

    fun draw(
        canvas: Canvas,
        origin: RectF,
        t: Float,
        drawPage: (Canvas) -> Unit,
    ) {
        val screenWidth = canvas.width.toFloat()
        val screenHeight = canvas.height.toFloat()
        if (t >= 1f) {
            drawPage(canvas)
            return
        }
        pose.update(t, screenWidth, screenHeight, origin.left, origin.top, origin.width(), origin.height())
        val dim = (if (dark) 183 else 125) * smooth(0f, .41f, t)
        canvas.drawColor(Color.argb(dim.toInt(), 12, 26, 25))
        val w = pose.width
        val h = pose.height
        val top = -h * .5f
        canvas.withSave {
            translate(pose.hinge, pose.centerY)
            rotate(pose.tilt, w * .5f, 0f)
            val left = minOf(0f, pose.edgeX)
            val lift = smooth(0f, .26f, t) * (1f - pose.zoom)
            if (lift > 0f) {
                for (i in 1..5) {
                    val d = h * .011f * i
                    paint.color = Color.argb((19 * lift).toInt(), 6, 14, 13)
                    drawRoundRect(left - d, top - d * .4f, w + d, -top + 1.5f * d, d, d, paint)
                }
            }
            paint.alpha = 255
            if (style == BookshelfOpenStyle.PUSH) {
                drawPush(this, t, drawPage)
                return@withSave
            }
            if (pose.turn > 0f) {
                // The page block stays fixed relative to the hinge, even edge-on.
                val inset = .019f * h * (1f - pose.zoom)
                paint.color = cloth
                drawRect(0f, top, w, -top, paint)
                paint.color = if (dark) 0xff48483f.toInt() else 0xffc7b99c.toInt()
                drawRect(0f, top + inset * .3f, w - inset * .28f, -top - inset * .3f, paint)
                paint.color = paper
                pageBounds.set(0f, top + inset, w - inset, -top - inset)
                drawRect(pageBounds, paint)
                withSave {
                    clipRect(pageBounds)
                    drawScaledPage(this, drawPage)
                    scale(w * (.15f + .4f * sin(PI * pose.turn).toFloat()), h)
                    paint.shader = spineShade
                    paint.alpha = (255 * (1f - pose.zoom)).toInt()
                    drawRect(0f, -.5f, 1f, .5f, paint)
                    paint.shader = null
                    paint.alpha = 255
                }
            }
            if (pose.turn >= .5f) drawBoard(this)
            if (pose.turn > 0f) leaves?.draw(this, w, h, t)
            if (pose.turn < .5f) drawBoard(this)
        }
    }

    private fun drawScaledPage(canvas: Canvas, drawPage: (Canvas) -> Unit) {
        canvas.withSave {
            translate(pose.width * .5f, 0f)
            scale(pose.pageScale, pose.pageScale)
            translate(-width * .5f, -height * .5f)
            drawPage(this)
        }
    }

    private fun drawPush(canvas: Canvas, t: Float, drawPage: (Canvas) -> Unit) {
        val w = pose.width
        val h = pose.height
        pageBounds.set(0f, -h * .5f, w, h * .5f)
        canvas.clipRect(pageBounds)
        paint.color = paper
        canvas.drawRect(pageBounds, paint)
        val reveal = smooth(.16f, .52f, t)
        if (reveal < 1f) {
            val factor = maxOf(w / cover.width, h / cover.height)
            canvas.withSave {
                translate(w * .5f, 0f)
                scale(factor, factor)
                paint.alpha = ((1f - reveal) * 255).toInt()
                drawBitmap(cover, -cover.width * .5f, -cover.height * .5f, paint)
                paint.alpha = 255
            }
        }
        val alpha = (255 * smooth(.455f, .817f, t)).toInt()
        if (alpha == 0) return
        if (alpha == 255) {
            drawScaledPage(canvas, drawPage)
        } else {
            val save = canvas.saveLayerAlpha(pageBounds, alpha)
            drawScaledPage(canvas, drawPage)
            canvas.restoreToCount(save)
        }
    }

    private fun drawBoard(canvas: Canvas) {
        val edge = pose.edgeX
        val outer = pose.edgeHeight * .5f
        val inner = pose.height * .5f
        if (abs(edge) < 1f) {
            paint.color = cloth
            canvas.drawRect(-1f, -outer, 1f, outer, paint)
            return
        }
        // A projective quad, with a separately drawn inside board beyond 90 degrees.
        val outside = edge > 0f
        val w = if (outside) cover.width.toFloat() else 1f
        val h = if (outside) cover.height.toFloat() else 1f
        texture[2] = w
        texture[4] = w
        texture[5] = h
        texture[7] = h
        val x1 = if (outside) 0f else edge
        val x2 = if (outside) edge else 0f
        val h1 = if (outside) inner else outer
        val h2 = if (outside) outer else inner
        points[0] = x1; points[1] = -h1
        points[2] = x2; points[3] = -h2
        points[4] = x2; points[5] = h2
        points[6] = x1; points[7] = h1
        if (!boardProjection.setPolyToPoly(texture, 0, points, 0, 4)) return
        canvas.withSave {
            concat(boardProjection)
            if (outside) {
                drawBitmap(cover, 0f, 0f, paint)
                paint.color = Color.argb((sin(PI * pose.turn) * 40).toInt(), 0, 0, 0)
                drawRect(0f, 0f, w, h, paint)
                paint.alpha = 255
            } else {
                paint.color = cloth
                drawRect(0f, 0f, 1f, 1f, paint)
                foil.style = Paint.Style.STROKE
                drawRect(.055f, .042f, .945f, .958f, foil)
                drawPath(waves, foil)
                translate(.5f, .38f)
                scale(.01f, .0075f)
                foil.strokeWidth = .24f
                drawCircle(0f, 0f, 12f, foil)
                foil.style = Paint.Style.FILL
                foil.textSize = 12f
                drawText("阅", 0f, 4.5f, foil)
                foil.textSize = 4.5f
                drawText("阅  读    N G", 0f, 31f, foil)
                foil.strokeWidth = .003f
            }
        }
    }
}
