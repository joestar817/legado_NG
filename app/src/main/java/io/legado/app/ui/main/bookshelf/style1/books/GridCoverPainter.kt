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
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// 正面不足半个物理像素时直接按书脊绘制，避免近乎退化的四点变换。
private fun GridCoverPose.hasFace(width: Float) = width - width * hinge >= .5f

/** 半圆柱沿书高方向为直线，只需两排顶点。轮廓、原图和投影共用同一组弧面坐标。 */
internal class GridSpineMesh {
    val outline = Path()
    val vertices = FloatArray((COLUMNS + 1) * 4)
    private val texture = FloatArray((TEXTURE_COLUMNS + 1) * 4)
    private var lastPortion = -1f
    var arcLength = 0f
        private set
    var radius = 0f
        private set
    var jointInset = 0f
        private set
    var titleInset = 0f
        private set

    fun update(pose: GridCoverPose, w: Float, h: Float, corner: Float, rise: Float) {
        val hasFace = pose.hasFace(w)
        val x = if (hasFace) w * pose.hinge else w
        val r = min(corner * w, x * .4f)
        val depth = h * maxOf(rise, pose.leftInset) + r
        val right = h * pose.rightInset
        val top = 1f - pose.tilt
        val bottom = 1f + pose.tilt
        // 正面可见时从左侧切线绕至封面，转到正侧面时露出完整的 180°。
        val turn = if (hasFace) atan2(right * x, depth * (w - x)) else HALF_PI
        radius = x / (1f + sin(turn))
        arcLength = radius * (HALF_PI + turn)
        lastPortion = -1f
        jointInset = if (hasFace) depth * (1f - cos(turn)) else depth
        val titleX = x * TITLE_CENTER / radius - 1f
        titleInset = depth * (1f - sqrt(1f - titleX * titleX))
        val step = (HALF_PI + turn) / COLUMNS
        val dx = cos(step)
        val dy = sin(step)
        var c = 1f
        var s = 0f
        outline.rewind()
        for (i in 0..COLUMNS) {
            // 在原图上等距取样，沿圆弧等角度排布。外沿压缩，弧面中央展开。
            val u = if (i == COLUMNS) x else radius * (1f - c)
            val inset = if (i == COLUMNS) jointInset else depth * (1f - s).coerceAtLeast(0f)
            val j = i * 2
            vertices[j] = u
            vertices[j + 1] = inset * top
            vertices[ROW + j] = u
            vertices[ROW + j + 1] = h - inset * bottom
            if (i == 0) outline.moveTo(u, vertices[j + 1]) else outline.lineTo(u, vertices[j + 1])
            val nextC = c * dx - s * dy
            s = s * dx + c * dy
            c = nextC
        }
        if (hasFace) {
            val outer = min(r, (w - x) * .4f)
            val nearCorner = right - (right - jointInset) * outer / (w - x)
            outline.lineTo(w - outer, nearCorner * top)
            outline.quadTo(w, right * top, w, right * top + outer)
            outline.lineTo(w, h - right * bottom - outer)
            outline.quadTo(w, h - right * bottom, w - outer, h - nearCorner * bottom)
        }
        for (i in COLUMNS downTo 0) {
            val j = ROW + i * 2
            outline.lineTo(vertices[j], vertices[j + 1])
        }
        outline.close()
    }

    /**
     * drawBitmapMesh 均分整张位图。只把当前可见的那段铺到弧面，剩余列收在裁剪线外。
     * 边界落在两列之间时沿最后一段延伸到整列，再由画布裁切，避免接缝按列跳动。
     */
    fun textureVertices(portion: Float): FloatArray {
        if (portion >= 1f) return vertices
        if (portion == lastPortion) return texture
        val visible = TEXTURE_COLUMNS * portion
        val end = ceil(visible).toInt()
        for (row in 0..1) {
            val src = row * ROW
            val dst = row * (TEXTURE_COLUMNS + 1) * 2
            for (i in 0 until end) {
                val u = i * COLUMNS / visible
                val k = minOf(u.toInt(), COLUMNS - 1)
                val a = src + k * 2
                val b = dst + i * 2
                texture[b] = vertices[a] + (vertices[a + 2] - vertices[a]) * (u - k)
                texture[b + 1] = vertices[a + 1] + (vertices[a + 3] - vertices[a + 1]) * (u - k)
            }
            val prev = dst + (end - 1) * 2
            val joint = src + COLUMNS * 2
            val t = (visible - (end - 1)).coerceAtLeast(.0001f)
            val x = texture[prev] + (vertices[joint] - texture[prev]) / t
            val y = texture[prev + 1] + (vertices[joint + 1] - texture[prev + 1]) / t
            for (i in end..TEXTURE_COLUMNS) {
                texture[dst + 2 * i] = x
                texture[dst + 2 * i + 1] = y
            }
        }
        lastPortion = portion
        return texture
    }

    companion object {
        const val COLUMNS = 24
        private const val TEXTURE_COLUMNS = 96
        const val TITLE_CENTER = .46f
        private const val ROW = (COLUMNS + 1) * 2
        private const val HALF_PI = 1.5707964f
    }
}

internal class GridCoverPainter(
    private val materials: GridCoverMaterials,
    private val projection: GridCoverProjection,
    coverRadius: Int,
    title: String?,
) {
    // 书角仍由圆角设置控制，书脊自身的弧度来自厚度与视角。
    private val corner = .012f * coverRadius / BookshelfLayoutProfile.DEFAULT_COVER_RADIUS
    private val spine = GridSpineMesh()
    private val front = Matrix()
    private val points = FloatArray(8)
    private val source = FloatArray(8)
    private val shadowRect = RectF()
    private var width = 0f
    private var height = 0f
    private var restWidth = 0f
    private var restInset = 0f
    private var restArc = 0f
    private var lastHinge = 0f
    private var lastTilt = 0f
    private var tone by mutableStateOf(materials.sampler.sample(null))
    private val lettering = title?.let(materials::letteringFor)
    val onArtworkChanged: (Drawable?) -> Unit = { tone = materials.sampler.sample(it) }

    private fun prepare(slotWidth: Float, w: Float, h: Float, pose: GridCoverPose): Boolean {
        val staticWidth = slotWidth * projection.rest.hinge
        val resized = staticWidth != restWidth || h != height
        if (!resized && w == width && pose.hinge == lastHinge && pose.tilt == lastTilt) return true
        // 首次入画可能已经侧转。排版和贴图密度始终从本列静止时的几何数据计算。
        if (resized) {
            spine.update(projection.rest, slotWidth, h, corner, projection.spineRise)
            restWidth = staticWidth
            restInset = spine.titleInset
            restArc = spine.arcLength
        }
        if (!resized || pose !== projection.rest) {
            spine.update(pose, w, h, corner, projection.spineRise)
        }
        val seam = w * pose.hinge
        val right = h * pose.rightInset
        val top = 1f - pose.tilt
        val bottom = 1f + pose.tilt
        source[5] = h
        source[7] = h
        if (pose.hasFace(w)) {
            // 转书时绘制槽位不变，缩窄的是投影后的正面。
            source[2] = slotWidth
            source[4] = slotWidth
            points[0] = seam
            points[1] = spine.jointInset * top
            points[2] = w
            points[3] = right * top
            points[4] = w
            points[5] = h - right * bottom
            points[6] = seam
            points[7] = h - spine.jointInset * bottom
            if (!front.setPolyToPoly(source, 0, points, 0, 4)) return false
        }
        val x = w * GridCoverMaterials.MARGIN / GridCoverMaterials.SHADOW_WIDTH
        val y = h * GridCoverMaterials.MARGIN / GridCoverMaterials.SHADOW_HEIGHT
        shadowRect.set(-x, -y, w + x, h + y)
        width = w
        height = h
        lastHinge = pose.hinge
        lastTilt = pose.tilt
        return true
    }

    fun ContentDrawScope.drawFrontArtwork() {
        val fraction = visibleFraction(tone)
        if (fraction == 0f) {
            drawContent()
            return
        }
        val w = size.width
        val h = size.height
        drawContext.canvas.nativeCanvas.withSave {
            clipRect(0f, 0f, w, h)
            scale(1f / (1f - fraction), 1f, w, 0f)
            this@drawFrontArtwork.drawContent()
        }
    }

    private fun visibleFraction(cloth: GridSpineTone): Float =
        if (restArc > 0f) cloth.visibleFraction(spine.arcLength / restArc) else cloth.fraction

    fun ContentDrawScope.drawBoundCover(pose: GridCoverPose, row: Float, inset: Float, pressure: Float) {
        val slotWidth = size.width
        val w = slotWidth * pose.widthFraction
        val h = size.height
        if (w < 2f || h < 2f || !prepare(slotWidth, w, h, pose)) {
            drawContent()
            return
        }
        val canvas = drawContext.canvas.nativeCanvas
        val scale = projection.scale(row, h, inset, pose)
        val seam = if (pose.hasFace(w)) w * pose.hinge else w
        canvas.withSave {
            translate((slotWidth - w * scale) * .5f, projection.offsetY(w, h, scale, inset, pressure))
            scale(scale, scale)
            drawBitmap(materials.shadow(projection, corner), null, shadowRect, materials.shadowPaint)
            clipPath(spine.outline)
            val cloth = tone
            // 给透明图和网格边缘留底色，接缝下搭一个像素。
            drawRect(0f, 0f, seam + 1f, h, cloth.paint)
            cloth.strip?.let { strip ->
                val portion = if (cloth.availableFraction > 0f) {
                    visibleFraction(cloth) / cloth.availableFraction
                } else 1f
                val mesh = spine.textureVertices(portion)
                val columns = mesh.size / 4 - 1
                withSave {
                    clipRect(0f, 0f, seam, h)
                    drawBitmapMesh(strip, columns, 1, mesh, 0, null, 0, materials.texture)
                    materials.inkPaint?.let { ink ->
                        drawBitmapMesh(strip, columns, 1, mesh, 0, null, 0, ink)
                    }
                }
            }
            if (pose.hasFace(w)) {
                withSave {
                    concat(front)
                    this@drawBoundCover.drawContent()
                }
            }
            withSave {
                // 光照按圆柱直径定位。转到侧面时弧顶移向中央，远端也逐渐进入暗部。
                clipRect(0f, 0f, seam, h)
                scale(2f * spine.radius, h)
                drawRect(0f, 0f, 1f, 1f, materials.clothShade)
                drawRect(0f, 0f, 1f, 1f, materials.turn)
            }
            if (lettering != null) withSave {
                translate((seam - restWidth) * GridSpineMesh.TITLE_CENTER, restInset - spine.titleInset * pose.tilt)
                lettering.draw(this, materials.lettering, restWidth, h - 2f * restInset, cloth.light)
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
            translate(w * GridSpineMesh.TITLE_CENTER, 0f)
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
