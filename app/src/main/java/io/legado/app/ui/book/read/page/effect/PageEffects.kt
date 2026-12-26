package io.legado.app.ui.book.read.page.effect

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * 翻页特效引擎。
 *
 * 所有特效都是纯 Canvas 绘制：底层画旧页，上层画新页，再用 [mask] 生成
 * 一张灰度遮罩（DST_IN）决定新页在当前进度下露出多少。
 *
 * progress 0 → 刚开始翻，1 → 完全翻到新页。
 * forward = true 表示向后翻（新页从右侧/下方进入）。
 */
/** 值噪声，移植自 ch6vip/novel-sound 的 reader_ink_dissolve.frag / reader_cloud_dissolve.frag。 */
private fun fxHash(x: Float, y: Float): Float {
    var px = x * 123.34f
    var py = y * 456.21f
    px -= floor(px)
    py -= floor(py)
    val dot = px * (px + 45.32f) + py * (py + 45.32f)
    px += dot
    py += dot
    val v = px * py
    return v - floor(v)
}

private fun fxNoise(x: Float, y: Float): Float {
    val ix = floor(x)
    val iy = floor(y)
    var fx = x - ix
    var fy = y - iy
    fx = fx * fx * (3f - 2f * fx)
    fy = fy * fy * (3f - 2f * fy)
    val a = fxHash(ix, iy)
    val b = fxHash(ix + 1f, iy)
    val c = fxHash(ix, iy + 1f)
    val d = fxHash(ix + 1f, iy + 1f)
    val top = a + (b - a) * fx
    val bottom = c + (d - c) * fx
    return top + (bottom - top) * fy
}

/** 预渲染的软边圆点，替代每帧新建 RadialGradient（水墨/云雾/雪花/点阵共用）。 */
private val dotBitmap: Bitmap by lazy(LazyThreadSafetyMode.NONE) {
    val size = 128
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader = RadialGradient(
        size / 2f, size / 2f, size / 2f,
        intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
        floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP
    )
    c.drawCircle(size / 2f, size / 2f, size / 2f, p)
    bmp
}

interface PageEffect {

    val name: String

    /** 动画时长倍率，不同特效节奏不同，避免用起来手感雷同 */
    val durationScale: Float get() = 1f

    fun draw(
        canvas: Canvas,
        progress: Float,
        forward: Boolean,
        width: Int,
        height: Int,
        bottom: Frame,
        top: Frame
    )

    fun interface Frame {
        fun draw(canvas: Canvas)
    }
}

/** 遮罩型特效基类：把上层内容画进图层，再用 mask 裁剪。 */
abstract class MaskEffect(override val name: String) : PageEffect {

    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    protected val softPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    /** 复用不透明画笔，避免每帧 new Paint（碎玻璃等）。 */
    protected val hardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.BLACK
    }
    private val dotPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val dotRect = RectF()

    final override fun draw(
        canvas: Canvas,
        progress: Float,
        forward: Boolean,
        width: Int,
        height: Int,
        bottom: PageEffect.Frame,
        top: PageEffect.Frame
    ) {
        val p = progress.coerceIn(0f, 1f)
        bottom.draw(canvas)
        if (p <= 0f) return
        if (p >= 1f) {
            top.draw(canvas)
            return
        }
        val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        top.draw(canvas)
        val maskLayer =
            canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), maskPaint)
        mask(canvas, p, forward, width, height)
        canvas.restoreToCount(maskLayer)
        canvas.restoreToCount(layer)
    }

    /** 在整块画布上画出遮罩：不透明=露出新页，透明=保留旧页。 */
    abstract fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int)

    protected fun solid(canvas: Canvas, color: Int = Color.BLACK) {
        softPaint.shader = null
        softPaint.alpha = 255
        softPaint.color = color
        canvas.drawRect(0f, 0f, canvas.width.toFloat(), canvas.height.toFloat(), softPaint)
    }

    protected fun fillRect(canvas: Canvas, l: Float, t: Float, r: Float, b: Float) {
        softPaint.shader = null
        softPaint.color = Color.BLACK
        canvas.drawRect(l, t, r, b, softPaint)
    }

    protected fun softCircle(canvas: Canvas, cx: Float, cy: Float, radius: Float, feather: Float) {
        if (radius <= 0f) return
        softSpot(canvas, cx - radius, cy - radius, cx + radius, cy + radius)
    }

    /** 把预渲染软点拉伸铺到指定矩形，成本远低于新建渐变。 */
    protected fun softSpot(canvas: Canvas, l: Float, t: Float, r: Float, b: Float) {
        if (r <= l || b <= t) return
        dotRect.set(l, t, r, b)
        canvas.drawBitmap(dotBitmap, null, dotRect, dotPaint)
    }

    /** 线性软边扫过，dirX/dirY 控制方向。 */
    private var lastShaderKey = Long.MIN_VALUE
    private var lastShader: Shader? = null

    /** 缓存渐变对象，拖动时边缘每帧都在变，但同尺寸同方向可复用，减少 GC 抖动。 */
    protected fun cachedLinear(vertical: Boolean, from: Float, to: Float, flip: Boolean): Shader {
        val f = from.toInt()
        val t = to.toInt()
        val key = (f.toLong() shl 34) or ((t.toLong() and 0xFFFFFFFFL) shl 2) or
            (if (vertical) 2L else 0L) or (if (flip) 1L else 0L)
        val cached = lastShader
        if (key == lastShaderKey && cached != null) return cached
        val colors = if (flip) {
            intArrayOf(Color.TRANSPARENT, Color.BLACK)
        } else {
            intArrayOf(Color.BLACK, Color.TRANSPARENT)
        }
        val shader = if (vertical) {
            LinearGradient(0f, from, 0f, to, colors, null, Shader.TileMode.CLAMP)
        } else {
            LinearGradient(from, 0f, to, 0f, colors, null, Shader.TileMode.CLAMP)
        }
        lastShaderKey = key
        lastShader = shader
        return shader
    }

    protected fun softWipe(
        canvas: Canvas,
        edge: Float,
        feather: Float,
        vertical: Boolean,
        reverse: Boolean
    ) {
        val len = if (vertical) canvas.height.toFloat() else canvas.width.toFloat()
        val from = if (reverse) edge + feather else edge - feather
        val to = if (reverse) edge - feather else edge + feather
        softPaint.shader = cachedLinear(vertical, from, to, flip = reverse)
        val rect = if (reverse) {
            if (vertical) RectF(0f, 0f, canvas.width.toFloat(), max(0f, edge))
            else RectF(0f, 0f, max(0f, edge), canvas.height.toFloat())
        } else {
            if (vertical) RectF(0f, min(len, edge), canvas.width.toFloat(), canvas.height.toFloat())
            else RectF(min(len, edge), 0f, canvas.width.toFloat(), canvas.height.toFloat())
        }
        canvas.drawRect(rect, softPaint)
        softPaint.shader = null
    }
}


/** 裁剪型特效：用 Path 裁剪后直接画新页，不创建整屏图层，性能最好。 */
abstract class ClipEffect(override val name: String) : PageEffect {

    private val clip = Path()

    final override fun draw(
        canvas: Canvas,
        progress: Float,
        forward: Boolean,
        width: Int,
        height: Int,
        bottom: PageEffect.Frame,
        top: PageEffect.Frame
    ) {
        val p = progress.coerceIn(0f, 1f)
        bottom.draw(canvas)
        if (p <= 0f) return
        if (p >= 1f) {
            top.draw(canvas)
            return
        }
        clip.reset()
        buildClip(clip, p, forward, width, height)
        val save = canvas.save()
        canvas.clipPath(clip)
        top.draw(canvas)
        canvas.restoreToCount(save)
    }

    abstract fun buildClip(path: Path, p: Float, forward: Boolean, w: Int, h: Int)
}

/** 无遮罩、靠整体变换完成的特效基类。 */
abstract class TransformEffect(override val name: String) : PageEffect {

    final override fun draw(
        canvas: Canvas,
        progress: Float,
        forward: Boolean,
        width: Int,
        height: Int,
        bottom: PageEffect.Frame,
        top: PageEffect.Frame
    ) {
        val p = progress.coerceIn(0f, 1f)
        bottom.draw(canvas)
        if (p >= 1f) {
            top.draw(canvas)
            return
        }
        transform(canvas, p, forward, width, height, top)
    }

    abstract fun transform(
        canvas: Canvas,
        p: Float,
        forward: Boolean,
        w: Int,
        h: Int,
        top: PageEffect.Frame
    )
}

// ───────────────────────── 第一批 ─────────────────────────

/** 0 无：硬切 */
object FxNone : PageEffect {
    override val name = "无"
    override fun draw(
        canvas: Canvas, progress: Float, forward: Boolean,
        width: Int, height: Int, bottom: PageEffect.Frame, top: PageEffect.Frame
    ) {
        if (progress < 0.5f) bottom.draw(canvas) else top.draw(canvas)
    }
}

/** 1 淡入淡出 */
object FxFade : PageEffect {
    override val name = "淡入淡出"
    private val paint = Paint()
    override fun draw(
        canvas: Canvas, progress: Float, forward: Boolean,
        width: Int, height: Int, bottom: PageEffect.Frame, top: PageEffect.Frame
    ) {
        bottom.draw(canvas)
        val layer = canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(),
            (progress.coerceIn(0f, 1f) * 255).toInt())
        top.draw(canvas)
        canvas.restoreToCount(layer)
    }
}

/** 2 水墨消散：不规则墨块由中心向四周晕开 */
object FxInk : MaskEffect("水墨消散") {
    private val inkPath = Path()
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }

    override fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int) {
        // 照 reader_ink_dissolve.frag：边界 = 1.12 - 1.24p，叠加 uv.y*13 的噪声撕裂
        val envelope = sin((p * PI).toFloat()).coerceAtLeast(0f)
        val t = p * 1.6f
        val baseX = (1.12f - 1.24f * p) * w
        val amplitude = 0.052f * envelope * w
        val anchored = fxNoise(0.5f * 13f, t)
        val steps = 44
        for (pass in 0 until 3) {
            inkPath.reset()
            val grow = when (pass) {
                0 -> 0f
                1 -> w * 0.012f
                else -> w * 0.024f
            }
            var first = true
            for (i in 0..steps) {
                val y = h.toFloat() * i / steps
                val ragged = fxNoise((y / h) * 13f, t) - anchored
                val edge = baseX + ragged * amplitude
                val x = if (forward) edge - grow else w - edge + grow
                if (first) {
                    inkPath.moveTo(x, y)
                    first = false
                } else {
                    inkPath.lineTo(x, y)
                }
            }
            if (forward) {
                inkPath.lineTo(w.toFloat(), h.toFloat())
                inkPath.lineTo(w.toFloat(), 0f)
            } else {
                inkPath.lineTo(0f, h.toFloat())
                inkPath.lineTo(0f, 0f)
            }
            inkPath.close()
            inkPaint.alpha = when (pass) {
                0 -> 255
                1 -> 110
                else -> 70
            }
            canvas.drawPath(inkPath, inkPaint)
        }
        inkPaint.alpha = 255
    }
}

/** 3 柔边扫过 */
object FxSoftWipe : MaskEffect("柔边扫过") {
    override fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int) {
        // 照 reader_soft_wipe.frag：d = x - (1.12 - 1.24 * progress)，软边 ±0.020
        val edge = (1.12f - 1.24f * p) * w
        val feather = w * 0.020f
        val x0 = if (forward) edge else w - edge
        softPaint.color = Color.BLACK
        softPaint.shader = null
        if (forward) {
            canvas.drawRect(x0, 0f, w.toFloat(), h.toFloat(), softPaint)
            if (x0 - feather < w) {
                softPaint.shader = cachedLinear(false, x0 - feather, x0 + feather, true)
                canvas.drawRect(x0 - feather, 0f, min(w.toFloat(), x0 + feather), h.toFloat(), softPaint)
                softPaint.shader = null
            }
        } else {
            canvas.drawRect(0f, 0f, x0, h.toFloat(), softPaint)
            softPaint.shader = cachedLinear(false, x0 - feather, x0 + feather, false)
            canvas.drawRect(max(0f, x0 - feather), 0f, x0 + feather, h.toFloat(), softPaint)
            softPaint.shader = null
        }
    }
}

/** 4 云雾消散：圆弧雾边向翻页方向散开 */
object FxMist : MaskEffect("云雾消散") {
    private val mistPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int) {
        // 照 reader_cloud_dissolve.frag：以 (1.12, 0.82) 为圆心的椭圆前沿
        val origin = 0.82f + (0.5f - 0.82f) * 0.35f
        val curvature = h.toFloat() / w * 0.55f
        val vertical = max(origin, 1f - origin) * curvature
        val reach = sqrt(1.12f * 1.12f + vertical * vertical) + 0.08f
        val radius = (0.04f + (reach - 0.04f) * p) * w
        val cx = (if (forward) 1.12f else -0.12f) * w
        val cy = origin * h
        val save = canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(1f, curvature)
        mistPaint.shader = RadialGradient(
            0f, 0f, max(radius, 1f),
            intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
            floatArrayOf(0f, 0.90f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(0f, 0f, radius, mistPaint)
        mistPaint.shader = null
        canvas.restoreToCount(save)
    }
}

/** 5 百叶窗 */
object FxBlinds : ClipEffect("百叶窗") {
    override fun buildClip(path: Path, p: Float, forward: Boolean, w: Int, h: Int) {
        val bars = 12
        val step = h.toFloat() / bars
        for (i in 0 until bars) {
            val open = (p * 1.25f - i * 0.05f).coerceIn(0f, 1f)
            if (open <= 0f) continue
            val top = i * step
            path.addRect(0f, top, w.toFloat(), top + step * open, Path.Direction.CW)
        }
    }
}

/** 6 卷边阴影：斜向软边 + 阴影带 */
object FxCurlShadow : MaskEffect("卷边阴影") {
    override fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int) {
        val edge = p * (w * 1.15f)
        val feather = w * 0.18f
        softWipe(canvas, edge, feather, vertical = false, reverse = false)
        // 阴影带跟随边沿
        softPaint.shader = LinearGradient(
            edge - feather * 2f, 0f, edge, 0f,
            intArrayOf(Color.TRANSPARENT, Color.BLACK), null, Shader.TileMode.CLAMP
        )
        canvas.drawRect(RectF(0f, 0f, edge, h.toFloat()), softPaint)
        softPaint.shader = null
    }
}

/** 7 纸纹灼边：锯齿灼烧边缘 */
object FxBurnEdge : MaskEffect("纸纹灼边") {
    private val jag by lazy { List(40) { Random(11 + it).nextFloat() } }

    override fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int) {
        val edge = p * (w + w * 0.1f)
        val path = Path()
        path.moveTo(0f, 0f)
        var y = 0f
        var i = 0
        val step = h / 40f
        while (y <= h) {
            val jitter = (jag[i % jag.size] - 0.5f) * w * 0.05f
            path.lineTo(edge + jitter, y)
            y += step
            i++
        }
        path.lineTo(0f, h.toFloat())
        path.close()
        canvas.drawPath(path, hardPaint)
        // 灼边暖色渐隐
        softPaint.shader = LinearGradient(
            edge - w * 0.08f, 0f, edge, 0f,
            intArrayOf(Color.TRANSPARENT, Color.BLACK), null, Shader.TileMode.CLAMP
        )
        canvas.drawRect(RectF(max(0f, edge - w * 0.08f), 0f, edge, h.toFloat()), softPaint)
        softPaint.shader = null
    }
}

/** 8 雨滴滑落 */
object FxRaindrops : MaskEffect("雨滴滑落") {
    private val drops by lazy {
        val r = Random(23)
        List(26) { Quad(r.nextFloat(), r.nextFloat(), 0.6f + r.nextFloat(), r.nextFloat()) }
    }
    private data class Quad(val x: Float, val y: Float, val speed: Float, val width: Float)

    override fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int) {
        drops.forEach { d ->
            val local = ((p * d.speed * 1.6f) - 0.15f).coerceIn(0f, 1f)
            if (local <= 0f) return@forEach
            val stripW = (0.03f + d.width * 0.05f) * w
            val x = d.x * w
            val top = d.y * h - h * 0.2f
            val len = (local * h * 1.4f)
            softSpot(canvas, x - stripW, top, x + stripW, top + len)
        }
    }
}

/** 9 点阵扩散 */
object FxDots : MaskEffect("点阵扩散") {
    override fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int) {
        val cols = 6
        val rows = 9
        val cw = w.toFloat() / cols
        val ch = h.toFloat() / rows
        val cell = min(cw, ch)
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val delay = (c.toFloat() / cols) * 0.5f + (r.toFloat() / rows) * 0.3f
                val local = ((p - delay) / 0.35f).coerceIn(0f, 1f)
                if (local <= 0f) continue
                val cx = c * cw + cw / 2f
                val cy = r * ch + ch / 2f
                softCircle(canvas, cx, cy, cell * 0.78f * local, cell * 0.25f)
            }
        }
    }
}

/** 10 直线擦除 */
object FxWipe : ClipEffect("直线擦除") {
    override fun buildClip(path: Path, p: Float, forward: Boolean, w: Int, h: Int) {
        path.addRect(p * w, 0f, w.toFloat(), h.toFloat(), Path.Direction.CW)
    }
}

/** 11 缩放推进 */
object FxZoomIn : TransformEffect("缩放推进") {
    override fun transform(
        canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int, top: PageEffect.Frame
    ) {
        val scale = 0.82f + 0.18f * p
        val alpha = (p * 1.4f).coerceIn(0f, 1f)
        val layer = canvas.saveLayerAlpha(0f, 0f, w.toFloat(), h.toFloat(), (alpha * 255).toInt())
        canvas.scale(scale, scale, w / 2f, h / 2f)
        top.draw(canvas)
        canvas.restoreToCount(layer)
    }
}

// ───────────────────────── 第二批 ─────────────────────────

/** 12 撕纸 */
object FxTear : MaskEffect("撕纸") {
    private val teeth by lazy { List(30) { Random(31 + it).nextFloat() } }

    override fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int) {
        val edge = p * (w * 1.1f)
        val path = Path()
        path.moveTo(0f, 0f)
        var y = 0f
        var i = 0
        val step = h / 30f
        while (y <= h) {
            val t = teeth[i % teeth.size]
            val jitter = (if (i % 2 == 0) t else -t) * w * 0.045f
            path.lineTo(edge + jitter, y)
            y += step
            i++
        }
        path.lineTo(0f, h.toFloat())
        path.close()
        canvas.drawPath(path, hardPaint)
    }
}

/** 13 胶片 */
object FxFilm : ClipEffect("胶片") {
    override fun buildClip(path: Path, p: Float, forward: Boolean, w: Int, h: Int) {
        val frames = 8
        val fh = h.toFloat() / frames
        for (i in 0 until frames) {
            val local = (p * 1.3f - i * 0.05f).coerceIn(0f, 1f)
            if (local <= 0f) continue
            val top = i * fh
            path.addRect(0f, top, w.toFloat(), top + fh * local, Path.Direction.CW)
        }
        val hole = h * 0.02f
        val gap = h * 0.06f
        var y = 0f
        while (y < h) {
            path.addRect(w * 0.01f, y, w * 0.01f + hole, y + gap * 0.5f, Path.Direction.CW)
            path.addRect(w - w * 0.01f - hole, y, w - w * 0.01f, y + gap * 0.5f, Path.Direction.CW)
            y += gap
        }
    }
}

/** 14 沙漏 */
object FxHourglass : MaskEffect("沙漏") {
    override fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int) {
        val cx = w / 2f
        val half = w * (0.5f - 0.45f * p) + w * 0.05f
        val path = Path()
        path.moveTo(cx - half, 0f)
        path.lineTo(cx + half, 0f)
        path.lineTo(cx + half * 0.15f, h / 2f)
        path.lineTo(cx + half, h.toFloat())
        path.lineTo(cx - half, h.toFloat())
        path.lineTo(cx - half * 0.15f, h / 2f)
        path.close()
        canvas.drawPath(path, hardPaint)
    }
}

/** 15 雪花 */
object FxSnow : MaskEffect("雪花") {
    private val flakes by lazy {
        val r = Random(47)
        List(34) { Triple(r.nextFloat(), r.nextFloat(), 0.5f + r.nextFloat()) }
    }

    override fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int) {
        flakes.forEach { (fx, fy, s) ->
            val local = ((p * 1.4f - fy * 0.35f) / 0.65f).coerceIn(0f, 1f)
            if (local <= 0f) return@forEach
            val radius = w * 0.035f * s * local
            softCircle(canvas, fx * w, fy * h, radius, radius * 0.4f)
        }
    }
}

/** 16 竖百叶 */
object FxVerticalBlinds : ClipEffect("竖百叶") {
    override fun buildClip(path: Path, p: Float, forward: Boolean, w: Int, h: Int) {
        val bars = 9
        val step = w.toFloat() / bars
        for (i in 0 until bars) {
            val open = (p * 1.25f - i * 0.06f).coerceIn(0f, 1f)
            if (open <= 0f) continue
            val left = i * step
            path.addRect(left, 0f, left + step * open, h.toFloat(), Path.Direction.CW)
        }
    }
}

/** 17 波纹 */
object FxRipple : MaskEffect("波纹") {
    override fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int) {
        val baseX = p * (w * 1.1f)
        val path = Path()
        path.moveTo(0f, 0f)
        var y = 0f
        while (y <= h) {
            path.lineTo(baseX + sin(y / h * 7f + p * 8f) * w * 0.05f, y)
            y += h / 32f
        }
        path.lineTo(0f, h.toFloat())
        path.close()
        canvas.drawPath(path, hardPaint)
    }
}

/** 18 翻牌 */
object FxFlipCard : TransformEffect("翻牌") {
    override fun transform(
        canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int, top: PageEffect.Frame
    ) {
        val angle = (p * 180f)
        val scaleY = abs(cos(Math.toRadians(angle.toDouble()))).toFloat()
        val front = p < 0.5f
        val layer = canvas.saveLayerAlpha(0f, 0f, w.toFloat(), h.toFloat(), 255)
        canvas.scale(1f, max(0.02f, scaleY), w / 2f, h / 2f)
        if (front) {
            canvas.restoreToCount(layer)
            return
        }
        top.draw(canvas)
        canvas.restoreToCount(layer)
    }
}

/** 19 光晕 */
object FxGlow : MaskEffect("光晕") {
    override fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int) {
        val cx = w / 2f
        val cy = h / 2f
        val radius = max(w, h) * (0.15f + p * 1.1f)
        softSpot(canvas, cx - radius, cy - radius, cx + radius, cy + radius)
    }
}

/** 20 圆擦 */
object FxCircleWipe : MaskEffect("圆擦") {
    override fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int) {
        val cx = if (forward) w * 0.25f else w * 0.75f
        val cy = h * 0.5f
        val radius = Math.hypot(w.toDouble(), h.toDouble()).toFloat() * p
        softPaint.shader = null
        softPaint.color = Color.BLACK
        canvas.drawCircle(cx, cy, radius, softPaint)
    }
}

/** 21 卷轴 */
object FxScroll : MaskEffect("卷轴") {
    override fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int) {
        val edge = p * (w + w * 0.08f)
        softPaint.shader = null
        softPaint.color = Color.BLACK
        canvas.drawRect(0f, 0f, edge, h.toFloat(), softPaint)
        // 卷轴圆边
        val rollR = w * 0.02f + h * 0.006f
        softSpot(canvas, edge - rollR * 2.2f, h / 2f - rollR * 2.2f, edge + rollR * 2.2f, h / 2f + rollR * 2.2f)
    }
}

/** 22 碎玻璃 */
object FxShatter : MaskEffect("碎玻璃") {
    private val cells by lazy {
        val r = Random(61)
        List(20) {
            val cx = r.nextFloat()
            val cy = r.nextFloat()
            val rad = 0.05f + r.nextFloat() * 0.14f
            val del = r.nextFloat()
            Triple(cx, cy, rad to del)
        }
    }

    override fun mask(canvas: Canvas, p: Float, forward: Boolean, w: Int, h: Int) {
        val shardPaint = hardPaint
        cells.forEach { (fx, fy, rd) ->
            val (rad, delay) = rd
            val local = ((p - delay * 0.5f) / 0.5f).coerceIn(0f, 1f)
            if (local <= 0f) return@forEach
            val cx = fx * w
            val cy = fy * h
            val r = rad * w * local
            val path = Path()
            val sides = 5
            for (i in 0 until sides) {
                val angle = (i.toFloat() / sides) * Math.PI * 2 + delay * 2
                val jitter = 0.75f + ((i * 37 + (delay * 100).toInt()) % 25) / 100f
                val px = cx + cos(angle).toFloat() * r * jitter
                val py = cy + sin(angle).toFloat() * r * jitter
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
            canvas.drawPath(path, shardPaint)
        }
    }
}

/** 23 扫描线 */
object FxScanline : ClipEffect("扫描线") {
    override fun buildClip(path: Path, p: Float, forward: Boolean, w: Int, h: Int) {
        val base = p * (h + h * 0.1f)
        path.addRect(0f, 0f, w.toFloat(), base, Path.Direction.CW)
        val lineH = h * 0.012f
        val gap = h * 0.03f
        var y = base - h * 0.35f
        while (y < base) {
            if (y > 0) path.addRect(0f, y, w.toFloat(), min(y + lineH, base), Path.Direction.CW)
            y += gap
        }
    }
}

object PageEffects {

    /** 24 种特效，顺序即设置里的顺序 */
    val all: List<PageEffect> by lazy {
        listOf(
            FxNone,
            GpuPageEffect(FxFade, GpuMaskShaders.FADE, 1.00f),
            GpuPageEffect(FxInk, GpuShaders.INK, 1.15f),
            GpuPageEffect(FxSoftWipe, GpuShaders.SOFT_WIPE, 0.95f),
            GpuPageEffect(FxMist, GpuShaders.CLOUD, 1.10f),
            GpuPageEffect(FxBlinds, GpuMaskShaders.BLINDS, 1.45f),
            GpuPageEffect(FxCurlShadow, GpuMaskShaders.CURL, 1.35f),
            GpuPageEffect(FxBurnEdge, GpuMaskShaders.BURN, 1.60f),
            GpuPageEffect(FxRaindrops, GpuMaskShaders.RAIN, 1.50f),
            GpuPageEffect(FxZoomIn, GpuMaskShaders.ZOOM, 1.10f),
            GpuPageEffect(FxTear, GpuMaskShaders.TEAR, 1.20f),
            GpuPageEffect(FxHourglass, GpuMaskShaders.HOURGLASS, 1.35f),
            GpuPageEffect(FxSnow, GpuMaskShaders.SNOW, 1.45f),
            GpuPageEffect(FxFlipCard, GpuMaskShaders.FLIP, 1.25f),
        )
    }

    val names: List<String> by lazy { all.map { it.name } }

    /** 默认云雾消散 */
    const val DEFAULT_INDEX = 4

    fun of(index: Int): PageEffect = all.getOrElse(index) { all[DEFAULT_INDEX] }
}
