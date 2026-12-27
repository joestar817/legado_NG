package io.legado.app.ui.main.bookshelf.style1.books

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.core.graphics.withSave
import io.legado.app.help.config.BookshelfLayoutProfile
import kotlin.math.min

// 正面不足半个物理像素时直接按书脊绘制，避免近乎退化的四点变换。
private fun GridCoverPose.hasFace(width: Float) = width - width * hinge >= .5f

/** 从左上角沿书脊、封面到右端，两个面在转角处没有各自的圆角或空隙。 */
internal fun GridCoverPose.outline(path: Path, w: Float, h: Float, corner: Float) {
    val x = w * hinge
    val r = min(corner * w, x * .4f)
    path.rewind()
    if (!hasFace(w)) {
        path.addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW)
        return
    }
    val left = h * leftInset
    val right = h * rightInset
    val top = 1f - tilt
    val bottom = 1f + tilt
    val seamRadius = min(r, (w - x) * .4f)
    val a = left / x
    val b = right / (w - x)
    path.moveTo(0f, left * top + r)
    path.quadTo(0f, left * top, r, (left - r * a) * top)
    path.lineTo(x - seamRadius, seamRadius * a * top)
    path.quadTo(x, 0f, x + seamRadius, seamRadius * b * top)
    path.lineTo(w - seamRadius, (right - seamRadius * b) * top)
    path.quadTo(w, right * top, w, right * top + seamRadius)
    path.lineTo(w, h - right * bottom - seamRadius)
    path.quadTo(w, h - right * bottom, w - seamRadius, h - (right - seamRadius * b) * bottom)
    path.lineTo(x + seamRadius, h - seamRadius * b * bottom)
    path.quadTo(x, h, x - seamRadius, h - seamRadius * a * bottom)
    path.lineTo(r, h - (left - r * a) * bottom)
    path.quadTo(0f, h - left * bottom, 0f, h - left * bottom - r)
    path.close()
}

internal class GridCoverPainter(
    private val materials: GridCoverMaterials,
    private val projection: GridCoverProjection,
    coverRadius: Int,
    title: String?,
) {
    // 保留原圆角设置。厚书默认值对应预览的 1.2% 书角，零仍为直角。
    private val corner = .012f * coverRadius / BookshelfLayoutProfile.DEFAULT_COVER_RADIUS
    private val outline = Path()
    private val front = Matrix()
    private val side = Matrix()
    private val points = FloatArray(8)
    private val source = FloatArray(8)
    private val shadowRect = RectF()
    private var width = 0f
    private var height = 0f
    private var lastHinge = 0f
    private var lastTilt = 0f
    private var tone by mutableStateOf(materials.sampler.sample(null))
    private val lettering = title?.let(materials::letteringFor)
    val onArtworkChanged: (Drawable?) -> Unit = { tone = materials.sampler.sample(it) }

    private fun prepare(w: Float, h: Float, pose: GridCoverPose): Boolean {
        if (w == width && h == height && pose.hinge == lastHinge && pose.tilt == lastTilt) return true
        val seam = w * pose.hinge
        val left = h * pose.leftInset
        val right = h * pose.rightInset
        val top = 1f - pose.tilt
        val bottom = 1f + pose.tilt
        source[5] = h
        source[7] = h
        if (pose.hasFace(w)) {
            source[2] = w
            source[4] = w
            points[0] = seam
            points[1] = 0f
            points[2] = w
            points[3] = right * top
            points[4] = w
            points[5] = h - right * bottom
            points[6] = seam
            points[7] = h
            if (!front.setPolyToPoly(source, 0, points, 0, 4)) return false
        }
        source[2] = seam
        source[4] = seam
        points[0] = 0f
        points[1] = left * top
        points[2] = seam
        points[3] = 0f
        points[4] = seam
        points[5] = h
        points[6] = 0f
        points[7] = h - left * bottom
        if (!side.setPolyToPoly(source, 0, points, 0, 4)) return false
        pose.outline(outline, w, h, corner)
        val x = w * GridCoverMaterials.MARGIN / GridCoverMaterials.SHADOW_WIDTH
        val y = h * GridCoverMaterials.MARGIN / GridCoverMaterials.SHADOW_HEIGHT
        shadowRect.set(-x, -y, w + x, h + y)
        width = w
        height = h
        lastHinge = pose.hinge
        lastTilt = pose.tilt
        return true
    }

    fun ContentDrawScope.drawBoundCover(pose: GridCoverPose, row: Float, inset: Float, pressure: Float) {
        val slotWidth = size.width
        val w = slotWidth * pose.widthFraction
        val h = size.height
        if (w < 2f || h < 2f || !prepare(w, h, pose)) {
            drawContent()
            return
        }
        val canvas = drawContext.canvas.nativeCanvas
        val scale = projection.scale(row, h, inset, pose)
        val seam = w * pose.hinge
        canvas.withSave {
            translate((slotWidth - w * scale) * .5f, projection.offsetY(w, h, scale, inset, pressure))
            scale(scale, scale)
            drawBitmap(materials.shadow(projection, corner), null, shadowRect, materials.shadowPaint)
            clipPath(outline)
            withSave {
                concat(side)
                val cloth = tone
                withSave {
                    scale(seam, h)
                    // 在接合处留一个物理像素的覆盖量，消除两个抗锯齿边界的透底。
                    drawRect(0f, 0f, 1f + 1f / seam, 1f, cloth.paint)
                    drawRect(0f, 0f, 1f + 1f / seam, 1f, materials.clothShade)
                }
                lettering?.draw(this, materials.lettering, seam, h, cloth.light)
            }
            if (pose.hasFace(w)) {
                withSave {
                    concat(front)
                    this@drawBoundCover.drawContent()
                }
                withSave {
                    val bend = w * .026f
                    translate(seam - bend, 0f)
                    scale(2f * bend, h)
                    drawRect(0f, 0f, 1f, 1f, materials.turn)
                }
            }
            scale(w, h)
            drawRect(0f, 0f, 1f, 1f, materials.falloff)
            val edge = materials.edges
            edge.strokeWidth = .005f
            drawRect(0f, 0f, 1f, 1f, edge)
        }
    }

    /** 封面覆膜画在竖排标题和错误图标下面，不影响书脊。 */
    fun drawFinish(canvas: Canvas, width: Float, height: Float, center: Float) {
        if (width < 2f || height < 2f) return
        val reflection = materials.reflection ?: return
        val y = height / width * .44f
        canvas.withSave {
            scale(width, width)
            translate(center, y)
            drawRect(-center, -y, 1f - center, height / width - y, reflection)
        }
    }
}

/** 网格内按书名复用排版。保留真实字号和逐字绘制，书脊变宽时文字不跟着横向拉伸。 */
internal class GridSpineLettering(title: String) {
    private val text = title.substringBefore("作者：").replace(punctuation, "")
    private val count = text.codePointCount(0, text.length)
    private val offsets = IntArray(count + 1).apply {
        for (i in 0 until count) this[i + 1] = this[i] + Character.charCount(text.codePointAt(this[i]))
    }
    private val baselines = FloatArray(count)
    private var lastHeight = 0f
    private var lastEm = 0f
    private var lastRadius = 0f
    private val mark = Path()

    fun draw(canvas: Canvas, paint: Paint, w: Float, h: Float, light: Boolean) {
        if (count == 0) return
        val em = minOf(w * .63f, h * .071f, h * .62f / (count * 1.2f))
        paint.textSize = em
        if (lastEm != em || lastHeight != h) {
            var y = .212f * h - (paint.ascent() + paint.descent()) * .5f
            for (i in baselines.indices) {
                baselines[i] = y
                y += em * 1.2f
            }
            lastEm = em
            lastHeight = h
        }
        val r = min(w * .158f, h * .014f)
        if (lastRadius != r) {
            mark.rewind()
            mark.moveTo(-r, 0f)
            mark.quadTo(0f, -.2f * r, 0f, -1.32f * r)
            mark.quadTo(.18f * r, -.1f * r, r, 0f)
            mark.quadTo(.18f * r, .1f * r, 0f, 1.32f * r)
            mark.quadTo(-.1f * r, .18f * r, -r, 0f)
            lastRadius = r
        }
        paint.color = if (light) 0xe6283036.toInt() else 0xf0f2dba4.toInt()
        canvas.withSave {
            translate(w * .46f, 0f)
            scale(.87f, 1f)
            for (i in baselines.indices) {
                drawText(text, offsets[i], offsets[i + 1], 0f, baselines[i], paint)
            }
            paint.alpha = 173
            drawRect(-.30f * w, h * .118f, .30f * w, h * .118f + maxOf(.75f, h * .003f), paint)
            translate(0f, h * .875f)
            drawPath(mark, paint)
        }
    }

    private companion object {
        val punctuation = Regex("[\\s\\p{P}]+")
    }
}
