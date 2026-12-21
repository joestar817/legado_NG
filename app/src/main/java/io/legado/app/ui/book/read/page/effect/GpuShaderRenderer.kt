package io.legado.app.ui.book.read.page.effect

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.annotation.RequiresApi

/**
 * AGSL 着色器渲染器（Android 13 / API 33 起可用）。
 *
 * 与 ch6vip/novel-sound 的做法一致：两张页面纹理在翻页开始时各截一次，
 * 之后每帧只更新 uProgress 并绘制一个整屏矩形，所有像素计算交给 GPU。
 * 这样没有 saveLayer、没有逐帧位图分配，翻页才不会卡。
 */
@RequiresApi(33)
internal class GpuShaderRenderer(private val agsl: String) {

    private val shader = RuntimeShader(agsl)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }

    private var cachedOld: Bitmap? = null
    private var cachedNew: Bitmap? = null
    private var oldShader: BitmapShader? = null
    private var newShader: BitmapShader? = null

    fun draw(
        canvas: Canvas,
        progress: Float,
        forward: Boolean,
        old: Bitmap,
        new: Bitmap,
        color: Int
    ) {
        if (cachedOld !== old) {
            oldShader = BitmapShader(old, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            cachedOld = old
        }
        if (cachedNew !== new) {
            newShader = BitmapShader(new, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            cachedNew = new
        }
        val w = canvas.width.toFloat()
        val h = canvas.height.toFloat()
        shader.setFloatUniform("uSize", w, h)
        shader.setFloatUniform("uProgress", progress)
        shader.setFloatUniform("uForward", if (forward) 1f else 0f)
        shader.setFloatUniform("uOriginY", 0.5f)
        shader.setFloatUniform("uPaperColor", 1f, 1f, 1f)
        shader.setFloatUniform(
            "uTint",
            android.graphics.Color.red(color) / 255f,
            android.graphics.Color.green(color) / 255f,
            android.graphics.Color.blue(color) / 255f,
            0.85f
        )
        shader.setInputShader("uOutgoing", oldShader!!)
        shader.setInputShader("uIncoming", newShader!!)
        paint.shader = shader
        canvas.drawRect(0f, 0f, w, h, paint)
    }
}
