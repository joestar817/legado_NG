package io.legado.app.ui.config

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import io.legado.app.R
import io.legado.app.help.config.MainPageSwipeStyle
import io.legado.app.ui.design.theme.NgColorScheme
import io.legado.app.ui.main.MainPageIds
import io.legado.app.ui.main.MainPagePainter
import io.legado.app.ui.main.mainPageHeaderShift
import io.legado.app.ui.main.mainWallpaperOffset
import io.legado.app.ui.main.mainWallpaperScale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.sin

/** A small, self-contained scene. No live fragments, book covers or wallpaper bitmaps in Settings. */
internal class MainPageSwipeSample(
    context: Context,
    private val pages: Array<Int>,
    private val colors: NgColorScheme,
) {
    companion object {
        private const val WIDTH = 320f
        private const val HEIGHT = 190f
        const val ASPECT_RATIO = WIDTH / HEIGHT
        private const val LANDSCAPE_TRAVEL = 2.4f
    }

    // A short, wide preview needs a nearer camera to show the slant of a portrait page.
    private val painter = MainPagePainter(cameraDistanceInPages = .86f).apply {
        surfaceColor = colors.surface
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hint = context.getString(R.string.main_page_swipe_preview)
    private val panel = ColorUtils.setAlphaComponent(colors.surface, 204)
    private val line = ColorUtils.setAlphaComponent(colors.onSurface, 112)
    private val covers = intArrayOf(
        0xFF436F87.toInt(), 0xFFBE795C.toInt(), 0xFF3E8278.toInt(),
        0xFF706484.toInt(), 0xFF9A724A.toInt(),
    )
    private val sky = LinearGradient(
        0f, 0f, 0f, 110f,
        ColorUtils.blendARGB(colors.surface, colors.primary, .30f),
        ColorUtils.blendARGB(colors.surface, 0xFFF0BA84.toInt(), .28f),
        Shader.TileMode.CLAMP,
    )
    private val hills = Path().apply {
        moveTo(0f, 49f)
        cubicTo(58f, 6f, 115f, 81f, 187f, 48f)
        cubicTo(253f, 20f, 270f, 64f, WIDTH, 32f)
        lineTo(WIDTH, HEIGHT)
        lineTo(0f, HEIGHT)
        close()
    }
    private val ridge = Path().apply {
        moveTo(0f, 46f)
        quadTo(9f, 32f, 18f, 37f)
        lineTo(31f, 24f)
        lineTo(40f, 32f)
        lineTo(40f, 53f)
        lineTo(0f, 53f)
        close()
    }
    private val fold = LinearGradient(
        0f, 0f, WIDTH, 0f,
        intArrayOf(0x60182336, 0x20182336, 0x00FFFFFF, 0x72FFFFFF),
        floatArrayOf(0f, .45f, .92f, 1f), Shader.TileMode.CLAMP,
    )

    private val tabs = pages.map { id ->
        val (title, icon) = when (id) {
            MainPageIds.HOME -> R.string.home_title to R.drawable.ic_bottom_home
            MainPageIds.BOOKSHELF -> R.string.bookshelf to R.drawable.ic_bottom_books
            MainPageIds.EXPLORE -> R.string.discovery to R.drawable.ic_bottom_explore
            MainPageIds.RSS -> R.string.rss to R.drawable.ic_bottom_rss_feed
            else -> R.string.my to R.drawable.ic_bottom_person
        }
        fun image(selected: Boolean) = requireNotNull(context.getDrawable(icon)).mutate().apply {
            state = if (selected) intArrayOf(android.R.attr.state_checked) else intArrayOf()
            setTint(if (selected) colors.primary else colors.onSurface)
            setBounds(-8, -8, 8, 8)
        }
        Triple(context.getString(title), image(false), image(true))
    }

    fun draw(
        canvas: Canvas, width: Float, height: Float, style: MainPageSwipeStyle, position: Float,
        fromLeft: Boolean, tabPosition: Float, floating: Boolean,
    ) {
        val save = canvas.save()
        canvas.scale(width / WIDTH, height / HEIGHT)
        canvas.clipRect(0f, 0f, WIDTH, HEIGHT)
        val parallax = style == MainPageSwipeStyle.PARALLAX
        canvas.landscape(position, parallax)

        val left = position.toInt()
        for (index in left..minOf(left + 1, pages.lastIndex)) {
            val offset = index - position
            if (abs(offset) >= 1f) continue
            val x = WIDTH * offset
            painter.draw(canvas, style, offset, fromLeft, x, 0f, WIDTH, HEIGHT) {
                val page = canvas.save()
                canvas.translate(x, 0f)
                canvas.clipRect(0f, 0f, WIDTH, HEIGHT)
                val shift = if (parallax) WIDTH * mainPageHeaderShift(offset) else 0f
                val emphasis = sin(PI * abs(offset)).toFloat()
                // Give the small sample a visible page edge without changing the pager's pose.
                if (style == MainPageSwipeStyle.FLOAT || style == MainPageSwipeStyle.ROTATE) {
                    paint.color = colors.surface
                    paint.alpha = (100 * emphasis).toInt()
                    canvas.drawRect(0f, 0f, WIDTH, HEIGHT, paint)
                }
                paint.color = colors.onSurface
                paint.textSize = 15f
                canvas.drawText(tabs[index].first, 15f + shift, 28f, paint)
                when (pages[index]) {
                    MainPageIds.BOOKSHELF -> canvas.bookshelf()
                    MainPageIds.EXPLORE -> canvas.rows(2, 2, shift = 0f)
                    MainPageIds.RSS -> canvas.rows(4, 1, shift = 0f)
                    MainPageIds.HOME -> canvas.rows(2, 1, shift)
                    else -> canvas.rows(1, 3, shift * .6f)
                }
                if (style == MainPageSwipeStyle.ROTATE && emphasis > 0f) {
                    if (offset > 0f) {
                        paint.color = 0xFF1B2D45.toInt()
                        paint.alpha = (38 * emphasis).toInt()
                        canvas.drawRect(0f, 0f, WIDTH, HEIGHT, paint)
                        canvas.scale(-1f, 1f, WIDTH / 2, 0f)
                    }
                    paint.shader = fold
                    paint.alpha = (255 * emphasis).toInt()
                    canvas.drawRect(0f, 0f, WIDTH, HEIGHT, paint)
                    paint.shader = null
                }
                canvas.restoreToCount(page)
            }
        }
        // Keep one stationary gesture hint and fade it out during the transition.
        val hintAlpha = 1f - 7f * abs(position - round(position))
        if (hintAlpha > 0f) {
            paint.color = colors.onSurface
            paint.alpha = (205 * hintAlpha).toInt()
            paint.textSize = 11f
            canvas.drawText(hint, WIDTH - 15f - paint.measureText(hint), 27f, paint)
        }
        canvas.navigation(tabPosition, floating)
        canvas.restoreToCount(save)
    }

    private fun Canvas.landscape(position: Float, parallax: Boolean) {
        val save = save()
        paint.shader = sky
        paint.alpha = 255
        drawRect(0f, 0f, WIDTH, HEIGHT, paint)
        paint.shader = null
        // Keep the sun round and the horizon at the same height in every style. Only the
        // panorama needs extra width to cover the larger demonstration travel at both ends.
        if (parallax) {
            translate(WIDTH * LANDSCAPE_TRAVEL * mainWallpaperOffset(position, pages.size), 0f)
        }
        paint.color = 0x44FFEDBE
        drawCircle(152f, 33f, 22f, paint)
        paint.color = 0xFFFFE5AA.toInt()
        drawCircle(152f, 33f, 16f, paint)
        if (parallax) {
            val scaleX = 1f + LANDSCAPE_TRAVEL * (mainWallpaperScale(pages.size) - 1f)
            scale(scaleX, 1f, WIDTH / 2, HEIGHT / 2)
        }
        paint.color = ColorUtils.setAlphaComponent(colors.primary, 84)
        drawPath(hills, paint)
        translate(WIDTH, 21f)
        scale(-1f, 1f)
        drawPath(hills, paint)
        restoreToCount(save)
    }

    private fun Canvas.box(x: Float, y: Float, w: Float, h: Float, radius: Float, color: Int) {
        paint.color = color
        drawRoundRect(x, y, x + w, y + h, radius, radius, paint)
    }

    private fun Canvas.bookshelf() {
        box(12f, 49f, 296f, 98f, 10f, panel)
        for (index in covers.indices) {
            val x = 24f + index * 58f
            val saved = save()
            translate(x, 62f)
            box(0f, 0f, 40f, 56f, 3f, covers[index])
            paint.color = 0xD8FFF3C8.toInt()
            drawCircle(14f + index * 3f, 23f - index * 2f, 7f + index % 3, paint)
            if (index % 2 == 0) scale(-1f, 1f, 20f, 0f)
            paint.color = 0x3C101636
            drawPath(ridge, paint)
            restoreToCount(saved)
            box(x + 3f, 62f, 1.5f, 56f, 1f, 0x42FFFFFF)
            box(x + 11f, 101f, 21f, 2f, 1f, 0xBCFFFFFF.toInt())
            box(x + 16f, 106f, 11f, 1.5f, 1f, 0x88FFFFFF.toInt())
            box(x + 3f, 127f, 34f, 4f, 2f, line)
        }
    }

    private fun Canvas.rows(columns: Int, rows: Int, shift: Float) {
        val w = 304f / columns - 8f
        val h = 105f / rows - 7f
        for (row in 0 until rows) {
            for (col in 0 until columns) {
                val x = 12f + col * (w + 8f) + if (row == 0) shift else 0f
                val y = 49f + row * (h + 7f)
                val accent = covers[row * columns + col]
                box(x, y, w, h, 9f, panel)
                if (rows == 1) {
                    box(x + 9f, y + 9f, w - 18f, h - 36f, 6f, accent)
                    box(x + 12f, y + h - 16f, w * .54f, 4f, 2f, line)
                } else {
                    paint.color = accent
                    drawCircle(x + 19f, y + h * .5f, minOf(10f, h * .25f), paint)
                    box(x + 37f, y + h * .5f - 2.5f, w * (.42f - .065f * row), 5f, 2.5f, line)
                }
            }
        }
    }

    private fun Canvas.navigation(position: Float, floating: Boolean) {
        val width = if (floating) 42f * tabs.size + 16f else WIDTH
        val left = (WIDTH - width) * .5f
        box(left, 156f, width, if (floating) 26f else 34f, if (floating) 8f else 0f, panel)
        tabs.forEachIndexed { index, (_, normal, selected) ->
            val weight = 1f - abs(index - position).coerceAtMost(1f)
            val save = save()
            translate(left + (index + .5f) * width / tabs.size, if (floating) 169f else 173f)
            if (floating) {
                val scale = 1f + .08f * weight
                scale(scale, scale)
            }
            normal.alpha = (178f * (1f - weight)).toInt()
            selected.alpha = (255f * weight).toInt()
            if (weight < 1f) normal.draw(this)
            if (weight > 0f) selected.draw(this)
            restoreToCount(save)
        }
    }
}
