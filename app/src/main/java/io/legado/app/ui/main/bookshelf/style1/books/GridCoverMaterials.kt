package io.legado.app.ui.main.bookshelf.style1.books

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.util.LruCache
import android.widget.ImageView
import androidx.core.graphics.withSave

/** 每个网格共用材质和各列的轮廓阴影。渐变使用单位坐标，滚动时不创建 Shader。 */
internal class GridCoverMaterials(
    lighting: Boolean,
    val sampler: GridSpineSampler = GridSpineSampler(),
) {
    private val titles by lazy(LazyThreadSafetyMode.NONE) { LruCache<String, GridSpineLettering>(64) }

    fun letteringFor(title: String): GridSpineLettering =
        titles.get(title) ?: GridSpineLettering(title).also { titles.put(title, it) }

    val shadowPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        color = Color.argb(52, 23, 34, 30)
    }
    private val shadows = mutableMapOf<GridCoverProjection, Bitmap>()
    private var shadowCorner = -1f

    val texture = Paint(Paint.FILTER_BITMAP_FLAG)
    // 以半圆柱的完整投影为单位，中心是朝向观察者的弧顶，左右都是切线。
    val clothShade = gradient(
        intArrayOf(
            dark(.60f), dark(.42f), dark(.26f), dark(.13f), dark(.045f), dark(0f),
            dark(0f), dark(.055f), dark(.19f), dark(.42f), dark(.61f),
        ),
        floatArrayOf(0f, .04f, .13f, .25f, .36f, .48f, .60f, .73f, .86f, .96f, 1f),
    )
    val turn = gradient(
        intArrayOf(white(0f), white(.03f), white(.10f), white(.21f), white(.14f), white(.035f), white(0f)),
        floatArrayOf(.08f, .22f, .315f, .385f, .415f, .46f, .50f),
    )
    val falloff = gradient(
        intArrayOf(white(.055f), white(0f), dark(0f), dark(.055f)),
        floatArrayOf(0f, .14f, .78f, 1f),
        vertical = true,
    )
    val edges = gradient(
        intArrayOf(white(.46f), white(.06f), dark(.03f), dark(.38f)),
        floatArrayOf(0f, .12f, .80f, 1f),
        vertical = true,
    ).apply { style = Paint.Style.STROKE }
    val lettering = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.SERIF
        textAlign = Paint.Align.CENTER
    }
    val reflection = if (!lighting) null else Paint().apply {
        shader = LinearGradient(
            -.54f, -.37f, .54f, .37f,
            intArrayOf(
                Color.TRANSPARENT, 0x09a1d0ff, 0x16ffffff, 0x26e8f4ff, 0x4affefd3,
                0x6bfff7dc, 0x7dfffcea, 0x59fff7e2, 0x30feedd8, 0x14dbedff, Color.TRANSPARENT,
            ),
            floatArrayOf(0f, .14f, .30f, .403f, .47f, .494f, .507f, .52f, .546f, .625f, .77f),
            Shader.TileMode.CLAMP,
        )
        alpha = (255 * .62f).toInt()
    }

    // 开启光影时用原 Drawable 的当前位图再画一层暖色油墨。颜色矩阵在绘制时
    // 根据红绿与蓝的差值确定透明度，灰阶不变。无需像素回读、复制原图或持有 Glide 位图。
    private val warmInk = if (lighting) WarmInk() else null
    val foil: ((Canvas, ImageView) -> Unit)? = warmInk
    val inkPaint: Paint? = warmInk?.paint

    private class WarmInk : (Canvas, ImageView) -> Unit {
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(floatArrayOf(
                0f, 0f, 0f, 0f, 255f,
                0f, 0f, 0f, 0f, 232f,
                0f, 0f, 0f, 0f, 141f,
                .19f, .23f, -.42f, 0f, -10f,
            ))
        }

        override fun invoke(canvas: Canvas, image: ImageView) {
            val drawable = image.drawable as? BitmapDrawable ?: return
            val bitmap = drawable.bitmap ?: return
            if (bitmap.isRecycled || drawable.bounds.isEmpty) return
            if (Build.VERSION.SDK_INT >= 26 && !canvas.isHardwareAccelerated &&
                bitmap.config == Bitmap.Config.HARDWARE
            ) return
            canvas.withSave {
                translate(image.paddingLeft.toFloat(), image.paddingTop.toFloat())
                concat(image.imageMatrix)
                drawBitmap(bitmap, null, drawable.bounds, paint)
            }
        }
    }

    /** 每列只为静止轮廓模糊一次，转动时按投影宽度缩放这张蒙版。 */
    fun shadow(projection: GridCoverProjection, corner: Float): Bitmap {
        if (shadowCorner != corner) {
            shadows.clear()
            shadowCorner = corner
        }
        return shadows.getOrPut(projection) {
            val bitmap = Bitmap.createBitmap(
                SHADOW_WIDTH + 2 * MARGIN, SHADOW_HEIGHT + 2 * MARGIN, Bitmap.Config.ALPHA_8,
            )
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val shape = GridSpineMesh()
            shape.update(projection.rest, SHADOW_WIDTH.toFloat(), SHADOW_HEIGHT.toFloat(), corner, projection.spineRise)
            fun layer(blur: Float, alpha: Int, x: Float, y: Float) {
                paint.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
                paint.alpha = alpha
                canvas.withSave {
                    translate(MARGIN + x, MARGIN + y)
                    drawPath(shape.outline, paint)
                }
            }
            layer(9.2f, 255, -2.94f, 6.66f)
            layer(2.8f, 178, -.77f, 1.54f)
            bitmap
        }
    }

    companion object {
        private fun dark(a: Float) = Color.argb((a * 255).toInt(), 13, 20, 21)
        private fun white(a: Float) = Color.argb((a * 255).toInt(), 255, 255, 255)

        private fun gradient(
            colors: IntArray,
            stops: FloatArray,
            vertical: Boolean = false,
        ) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, if (vertical) 0f else 1f, if (vertical) 1f else 0f,
                colors, stops, Shader.TileMode.CLAMP,
            )
        }

        const val SHADOW_WIDTH = 128
        const val SHADOW_HEIGHT = 171
        const val MARGIN = 32
    }
}
