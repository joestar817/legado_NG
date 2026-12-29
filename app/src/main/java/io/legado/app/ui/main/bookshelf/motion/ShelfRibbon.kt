package io.legado.app.ui.main.bookshelf.motion

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.core.graphics.withSave

/** Drawn only between the moving leaves during the transition. */
internal class ShelfRibbon {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private val silk = LinearGradient(
        0f, 0f, 1f, 0f,
        intArrayOf(0xff87291f.toInt(), 0xffcd4933.toInt(), 0xffa32d1e.toInt()),
        null, Shader.TileMode.CLAMP,
    )

    fun draw(canvas: Canvas, x: Float, y: Float, width: Float, height: Float) {
        if (width <= 0f || height < width * .4f) return
        canvas.withSave {
            translate(x, y)
            scale(width, width)
            val h = height / width
            shape.rewind()
            shape.lineTo(1f, 0f)
            shape.lineTo(1f, h)
            shape.lineTo(.5f, h - .36f)
            shape.lineTo(0f, h)
            shape.close()
            paint.shader = silk
            drawPath(shape, paint)
            paint.shader = null
            paint.color = 0xfff6c798.toInt()
            drawRect(.09f, 0f, .113f, h - .14f, paint)
            drawRect(.887f, 0f, .91f, h - .14f, paint)
            if (h >= 1.4f) {
                translate(.5f, h - .97f)
                rotate(45f)
                drawRect(-.135f, -.135f, .135f, .135f, paint)
            }
        }
    }
}
