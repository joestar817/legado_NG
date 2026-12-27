package io.legado.app.ui.main.bookshelf.style1.books

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import io.legado.app.help.config.BookshelfScrollEffect
import java.lang.ref.WeakReference
import kotlin.math.min
import kotlin.math.roundToInt

internal class GridSpineTone(
    val paint: Paint,
    val light: Boolean,
    val strip: Bitmap? = null,
    val fraction: Float = 0f,
    val availableFraction: Float = fraction,
) {
    /** 正面裁切和弧面贴图共用同一条边界，随可见弧长增加取图范围。 */
    fun visibleFraction(arcScale: Float): Float = min(fraction * arcScale, availableFraction)
}

/** 换图时从可见封面左沿取一条独立纹理。缓存只弱引用 Glide 原图，不能把池里的图直接交给网格。 */
internal class GridSpineSampler(
    spineWidth: Int = 10,
    effect: BookshelfScrollEffect = BookshelfScrollEffect.OFF,
) {
    // 静止时按原厚度包边。预留转书时会露出的相邻图案，不在滚动中重新取图。
    private val wrap = min(.12f, spineWidth * .009f)
    // 当前厚度和视角范围内，聚焦及展书的最大可见弧长分别约为静止的 1.73 和 7.48 倍。
    private val reserve = when (effect) {
        BookshelfScrollEffect.OFF -> 1
        BookshelfScrollEffect.FOCUS -> 2
        BookshelfScrollEffect.TURN -> 8
    }
    // 同一张图在 Glide 内存缓存中可以由多个 Drawable 包装。位图池改写像素后必须重新采样。
    private class CachedTone(bitmap: Bitmap, val tone: GridSpineTone) {
        private val source = WeakReference(bitmap)
        private val generation = bitmap.generationId
        private val width = bitmap.width
        private val height = bitmap.height

        fun matches(bitmap: Bitmap) = source.get() === bitmap && generation == bitmap.generationId &&
            width == bitmap.width && height == bitmap.height
    }

    // 静态封面最多缓存 64 册。滚动纹理较宽，仍保持约 6 MiB 的总预算。
    private val tones = object : LruCache<Int, CachedTone>(64 * STATIC_BYTES) {
        override fun sizeOf(key: Int, value: CachedTone) =
            maxOf(STATIC_BYTES, value.tone.strip?.byteCount ?: 0)
    }
    private val sample = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(sample)
    private val filter = Paint(Paint.FILTER_BITMAP_FLAG)
    private val src = Rect()
    private val dst = Rect(0, 0, W, H)
    private val pixels = IntArray(W * H)
    private val byLight = IntArray(W * H)
    private val neutral = GridSpineTone(Paint().apply { color = 0xff726e66.toInt() }, false)

    fun sample(drawable: Drawable?): GridSpineTone {
        val bitmap = (drawable as? BitmapDrawable)?.bitmap ?: return neutral
        if (bitmap.isRecycled ||
            (Build.VERSION.SDK_INT >= 26 && bitmap.config == Bitmap.Config.HARDWARE)
        ) return neutral
        val key = System.identityHashCode(bitmap)
        val cached = tones.get(key)
        if (cached != null && cached.matches(bitmap)) return cached.tone
        val tone = sampleBitmap(bitmap)
        tones.put(key, CachedTone(bitmap, tone))
        return tone
    }

    private fun sampleBitmap(bitmap: Bitmap): GridSpineTone {
        // 与 NgBookCover 的 centerCrop 取相同的可见范围，正面从同一条像素边界开始。
        val w = min(bitmap.width, (bitmap.height * .75f).roundToInt()).coerceAtLeast(1)
        val h = min(bitmap.height, (bitmap.width * 4f / 3f).roundToInt()).coerceAtLeast(1)
        val x = (bitmap.width - w) / 2
        val y = (bitmap.height - h) / 2
        val span = (w * wrap).roundToInt().coerceIn(1, maxOf(1, w - 1))
        src.set(x, y, x + span, y + h)
        sample.eraseColor(Color.LTGRAY)
        canvas.drawBitmap(bitmap, src, dst, filter)
        sample.getPixels(pixels, 0, W, 0, 0, W, H)
        for (i in pixels.indices) {
            val color = pixels[i]
            // 用亮度作高位，一次整数排序去掉局部白字和黑边。RGB 保持在同一像素上。
            byLight[i] = ((brightness(color) - 128) shl 24) or (color and 0x00ffffff)
        }
        byLight.sort()
        val base = mean(byLight, pixels.size * 22 / 100, pixels.size * 71 / 100)
        // 题字颜色只取决于常态书脊，不能受还没露出的图案影响。
        val available = min(span * reserve, maxOf(1, w - 1))
        src.right = x + available
        val strip = Bitmap.createBitmap(
            min(available, if (reserve == 1) 48 else 192), min(h, 512), Bitmap.Config.ARGB_8888,
        )
        Canvas(strip).drawBitmap(bitmap, src, Rect(0, 0, strip.width, strip.height), filter)
        return GridSpineTone(
            Paint().apply { color = base }, brightness(base) > 153, strip,
            if (w > 1) span.toFloat() / w else 0f,
            if (w > 1) available.toFloat() / w else 0f,
        )
    }

    private fun brightness(c: Int) = (Color.red(c) * 25 + Color.green(c) * 63 + Color.blue(c) * 12) / 100

    private fun mean(colors: IntArray, start: Int, end: Int): Int {
        var red = 0
        var green = 0
        var blue = 0
        for (i in start until end) {
            val color = colors[i]
            red += Color.red(color)
            green += Color.green(color)
            blue += Color.blue(color)
        }
        val count = end - start
        return Color.rgb(red / count, green / count, blue / count)
    }

    private companion object {
        const val STATIC_BYTES = 48 * 512 * 4
        const val W = 6
        const val H = 24
    }
}
