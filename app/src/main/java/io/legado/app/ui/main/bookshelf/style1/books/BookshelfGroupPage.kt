package io.legado.app.ui.main.bookshelf.style1.books

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import io.legado.app.help.config.MainPageSwipeStyle
import io.legado.app.ui.main.MainPagePainter
import io.legado.app.ui.main.mainPageHeaderShift

/** Fragment translation owns the travel. Only draw phases observe the extra page effects. */
internal class BookshelfGroupPage {
    private var offset by mutableFloatStateOf(0f)
    private var fromLeft = true
    private var style by mutableStateOf(MainPageSwipeStyle.CLASSIC)
    private var painter: MainPagePainter? = null

    fun begin(style: MainPageSwipeStyle, fromLeft: Boolean, painter: MainPagePainter) {
        this.style = style
        this.fromLeft = fromLeft
        this.painter = painter
    }

    fun move(pageOffset: Float) {
        if (style != MainPageSwipeStyle.CLASSIC) offset = pageOffset
    }

    fun clear() {
        offset = 0f
        painter = null
        style = MainPageSwipeStyle.CLASSIC
    }

    val page = Modifier.drawWithContent {
        val effect = painter
        if (style == MainPageSwipeStyle.CLASSIC || style == MainPageSwipeStyle.PARALLAX ||
            effect == null || offset == 0f || size.width <= 0f || size.height <= 0f
        ) {
            drawContent()
        } else {
            effect.draw(
                drawContext.canvas.nativeCanvas, style, offset, fromLeft,
                0f, 0f, size.width, size.height,
            ) { drawContent() }
        }
    }

    // The group toolbar belongs to the shelf. Move books relative to their glass panel instead.
    val foreground = Modifier.drawWithContent {
        if (style == MainPageSwipeStyle.PARALLAX && offset != 0f) {
            translate(left = mainPageHeaderShift(offset) * size.width) {
                this@drawWithContent.drawContent()
            }
        } else {
            drawContent()
        }
    }
}
