package io.legado.app.ui.main.bookshelf.style1.books

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import java.lang.ref.WeakReference
import kotlin.math.min
import kotlin.math.roundToInt

internal class GridSpineTone(val paint: Paint, val light: Boolean)

/** 一个网格共用一块 6 × 24 的取色缓冲。只在换图时同步采样，不保存 Glide 图片引用。 */
internal class GridSpineSampler {
    // 同一张图在 Glide 内存缓存中可以由多个 Drawable 包装。位图池改写像素后必须重新采样。
    private class CachedTone(bitmap: Bitmap, val tone: GridSpineTone) {
        private val source = WeakReference(bitmap)
        private val generation = bitmap.generationId
        private val width = bitmap.width
        private val height = bitmap.height

        fun matches(bitmap: Bitmap) = source.get() === bitmap && generation == bitmap.generationId &&
            width == bitmap.width && height == bitmap.height
    }

    private val tones = LruCache<Int, CachedTone>(64)
    private val sample = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(sample)
    private val filter = Paint(Paint.FILTER_BITMAP_FLAG)
    private val src = Rect()
    private val dst = Rect(0, 0, W, H)
    private val pixels = IntArray(W * H)
    private val byLight = IntArray(W * H)
    private val rows = IntArray(H)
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
        // 取与封面 centerCrop 相同的可见范围，再取左侧 6.7%，避免采到裁掉的边框。
        val w = min(bitmap.width, (bitmap.height * .75f).roundToInt()).coerceAtLeast(1)
        val h = min(bitmap.height, (bitmap.width * 4f / 3f).roundToInt()).coerceAtLeast(1)
        val x = (bitmap.width - w) / 2
        val y = (bitmap.height - h) / 2
        src.set(x, y, x + (w * .067f).roundToInt().coerceAtLeast(1), y + h)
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
        for (i in rows.indices) {
            val local = mean(pixels, (i - 2).coerceAtLeast(0) * W, (i + 3).coerceAtMost(H) * W)
            rows[i] = Color.rgb(
                (Color.red(local) + Color.red(base)) / 2,
                (Color.green(local) + Color.green(base)) / 2,
                (Color.blue(local) + Color.blue(base)) / 2,
            )
        }
        val paint = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, 1f, rows.copyOf(), null, Shader.TileMode.CLAMP)
        }
        return GridSpineTone(paint, brightness(base) > 153)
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
        const val W = 6
        const val H = 24
    }
}
