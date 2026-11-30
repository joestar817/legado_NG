package io.legado.app.ui.book.read.page.entities.column

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import androidx.annotation.Keep
import androidx.core.graphics.withSave
import io.legado.app.help.book.ReaderSceneIllustrations
import io.legado.app.model.ImageProvider
import io.legado.app.model.ReadBook
import io.legado.app.model.ParagraphCommentIcon
import io.legado.app.model.ParagraphCommentIconRenderer
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.ui.book.read.page.ContentTextView
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextLine.Companion.emptyTextLine
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.utils.dpToPx
import io.legado.app.utils.toastOnUi
import splitties.init.appCtx

/**
 * 图片列
 */
@Keep
data class ImageColumn(
    override var start: Float,
    override var end: Float,
    var src: String,
    var click: String? = null,
    val paragraphCommentIcon: ParagraphCommentIcon? = null,
) : BaseColumn {

    internal var sceneIllustration: ReaderSceneIllustrations.Saved? = null
    private var sceneOutline: Path? = null
    override var textLine: TextLine = emptyTextLine
    override fun draw(view: ContentTextView, canvas: Canvas) {
        val book = ReadBook.book ?: return

        val height = textLine.height

        paragraphCommentIcon?.let { icon ->
            val textColor = ChapterProvider.contentPaint.color
            val color = icon.config.color(ReadBookConfig.isNightTheme, textColor)
            if (ParagraphCommentIconRenderer.draw(canvas, icon, start, end, height, color, view.imagePaint, textColor)) return
        }

        val image = sceneIllustration?.image
        val bitmap = if (image != null) ImageProvider.getSceneImage(
            image.file, image.id, (end - start).toInt(), height.toInt()
        ) else ImageProvider.getImage(
            book,
            src,
            (end - start).toInt(),
            height.toInt()
        )

        val rectF = if (textLine.isImage) {
            RectF(start, 0f, end, height)
        } else {
            /*以宽度为基准保持图片的原始比例叠加，当div为负数时，允许高度比字符更高*/
            val h = (end - start) / bitmap.width * bitmap.height
            val div = (height - h) / 2
            RectF(start, div, end, height - div)
        }
        kotlin.runCatching {
            if (image != null) {
                val outline = sceneOutline ?: Path().also { sceneOutline = it }
                val radius = 11.dpToPx().toFloat().coerceAtMost(minOf(rectF.width(), rectF.height()) / 2f)
                outline.rewind()
                outline.addRoundRect(rectF, radius, radius, Path.Direction.CW)
                canvas.withSave {
                    clipPath(outline)
                    drawBitmap(bitmap, null, rectF, view.imagePaint)
                }
            } else canvas.drawBitmap(bitmap, null, rectF, view.imagePaint)
        }.onFailure { e ->
            appCtx.toastOnUi(e.localizedMessage)
        }
    }
    override fun isTouch(x: Float): Boolean {
        if (sceneIllustration != null) return x in start..end
        return x > start && x < end + 20.dpToPx()
    }

}
