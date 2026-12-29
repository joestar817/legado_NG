package io.legado.app.ui.book.read.page.effect

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import io.legado.app.help.config.ReadPageEffect
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class PageEffectRenderingTest {
    private fun page(right: Boolean, inkOnly: Boolean) =
        Bitmap.createBitmap(180, 400, Bitmap.Config.ARGB_8888).also { bitmap ->
            val canvas = Canvas(bitmap)
            if (!inkOnly) canvas.drawColor(Color.WHITE)
            val paint = Paint().apply { color = if (right) Color.BLUE else Color.BLACK }
            val x = if (right) 66f else 16f
            repeat(12) {
                val y = 24f + it * 30f
                canvas.drawRect(x, y, x + 97f, y + 9f, paint)
            }
        }

    @Test
    fun softwareFramesMatchBothPagesAndReverseToTheSameMidpoint() {
        for (effect in ReadPageEffect.entries) {
            val inkOnly = !effect.movesPaper
            val first = page(false, inkOnly)
            val second = page(true, inkOnly)
            val renderer = PageEffectRenderer(effect, first, second, Color.WHITE, false, inkOnly)
            fun frame(t: Float) = Bitmap.createBitmap(180, 400, Bitmap.Config.ARGB_8888).also {
                val canvas = Canvas(it)
                canvas.drawColor(Color.WHITE)
                renderer.draw(canvas, t, .83f)
            }
            val start = frame(0f)
            val middle = frame(.5f)
            val end = frame(1f)
            assertTrue(effect.key, start.sameAs(page(false, false)))
            assertTrue(effect.key, end.sameAs(page(true, false)))
            assertFalse(effect.key, middle.sameAs(start))
            assertFalse(effect.key, middle.sameAs(end))
            assertTrue(effect.key, middle.sameAs(frame(.5f)))
        }
    }

    @Test
    fun shaderProgramsAcceptPageTexturesAndUniforms() {
        for (effect in ReadPageEffect.entries) {
            if (effect == ReadPageEffect.LINES) continue
            PageEffectShader(effect).bind(
                page(false, !effect.movesPaper), page(true, !effect.movesPaper), Color.WHITE, false,
            )
        }
    }
}
