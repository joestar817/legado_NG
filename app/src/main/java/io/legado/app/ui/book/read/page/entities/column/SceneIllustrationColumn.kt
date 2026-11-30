package io.legado.app.ui.book.read.page.entities.column

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.withSave
import io.legado.app.R
import io.legado.app.help.book.ReaderSceneDraft
import io.legado.app.help.book.SceneDraftAction
import io.legado.app.help.config.AppConfig
import io.legado.app.model.ImageProvider
import io.legado.app.ui.book.read.ReaderScenePalette
import io.legado.app.ui.book.read.page.ContentTextView
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.readerScenePalette
import io.legado.app.utils.dpToPx
import java.util.Locale
import kotlin.math.sin

internal class SceneIllustrationColumn(
    override var start: Float,
    override var end: Float,
    val draft: ReaderSceneDraft,
) : BaseColumn {
    override var textLine = TextLine.emptyTextLine
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val box = RectF()
    private val actionBox = RectF()
    private val outline = Path()
    private var icons: List<Drawable?>? = null
    private val width get() = end - start
    private val height get() = textLine.height
    private val inset get() = minOf(8.dpToPx().toFloat(), width / 16f, height / 16f)
    private val actionHeight get() = minOf(44.dpToPx().toFloat(), height / 4f)
    private val actionWidth get() = minOf(66.dpToPx().toFloat(), (width - 2 * inset) / actions.size)
    private val actions = listOf(SceneDraftAction.REDRAW, SceneDraftAction.DISCARD, SceneDraftAction.CONFIRM)
    private val labels = intArrayOf(R.string.reader_scene_redraw, R.string.reader_scene_discard, R.string.confirm)

    override fun isTouch(x: Float): Boolean = x in start..end

    fun actionAt(x: Float, y: Float): SceneDraftAction? = when (val frame = draft.frame) {
        is ReaderSceneDraft.Frame.Picture -> {
            val area = layoutActionBox()
            if (frame.confirmed || !area.contains(x, y)) null
            else actions.getOrNull(((x - area.left) / actionWidth).toInt())
        }
        is ReaderSceneDraft.Frame.Failed -> {
            val area = layoutFailureBox()
            when {
                !area.contains(x, y) -> null
                x < area.centerX() -> SceneDraftAction.RETRY
                frame.canRestore -> SceneDraftAction.RESTORE
                else -> SceneDraftAction.DISCARD
            }
        }
        else -> null
    }

    override fun draw(view: ContentTextView, canvas: Canvas) {
        val frame = draft.frame ?: return
        box.set(start, 0f, end, height)
        val radius = 11.dpToPx().toFloat()
        val palette = readerScenePalette()
        paint.color = palette.background
        canvas.drawRoundRect(box, radius, radius, paint)
        when (frame) {
            is ReaderSceneDraft.Frame.Waiting -> drawWaiting(view, canvas, frame, palette)
            is ReaderSceneDraft.Frame.Failed -> {
                val area = layoutFailureBox()
                label(canvas, frame.label, area.centerX(), area.top - minOf(17.dpToPx().toFloat(), height * .14f),
                    palette.error, 13)
                paint.color = pictureOverlay
                canvas.drawRoundRect(area, radius, radius, paint)
                val cell = area.width() / 2f
                label(canvas, view.resources.getString(R.string.retry), area.left + cell / 2f,
                    area.centerY(), Color.WHITE, 13, widthLimit = cell)
                val secondary = if (frame.canRestore) R.string.reader_scene_restore else R.string.cancel
                label(canvas, view.resources.getString(secondary), area.right - cell / 2f,
                    area.centerY(), Color.WHITE, 13, widthLimit = cell)
            }
            is ReaderSceneDraft.Frame.Picture -> {
                val image = frame.image
                val bitmap = ImageProvider.getSceneImage(image.file, image.id, (end - start).toInt(), height.toInt())
                val scale = minOf((end - start) / bitmap.width, height / bitmap.height)
                val left = (start + end - bitmap.width * scale) / 2f
                val top = (height - bitmap.height * scale) / 2f
                box.set(left, top, left + bitmap.width * scale, top + bitmap.height * scale)
                outline.rewind()
                outline.addRoundRect(box, radius, radius, Path.Direction.CW)
                canvas.withSave {
                    clipPath(outline)
                    drawBitmap(bitmap, null, box, view.imagePaint)
                }
                if (!frame.confirmed) {
                    drawPictureActions(view, canvas, radius)
                }
            }
        }
    }

    private fun layoutActionBox(): RectF = actionBox.apply {
        val right = end - inset
        val bottom = height - inset
        set(right - actionWidth * actions.size, bottom - actionHeight, right, bottom)
    }

    private fun layoutFailureBox(): RectF = actionBox.apply {
        val panelWidth = minOf(width - 2 * inset, 202.dpToPx().toFloat()).coerceAtLeast(0f)
        val left = (start + end - panelWidth) / 2f
        set(left, height / 2f, left + panelWidth, height / 2f + actionHeight)
    }

    private fun drawPictureActions(view: ContentTextView, canvas: Canvas, radius: Float) {
        val area = layoutActionBox()
        if (area.isEmpty) return
        paint.color = pictureOverlay
        canvas.drawRoundRect(area, radius, radius, paint)
        val glyphs = icons ?: listOf(R.drawable.ic_refresh_white_24dp, R.drawable.ic_reader_scene_undo, R.drawable.ic_check)
            .map { res -> AppCompatResources.getDrawable(view.context, res)?.mutate()?.apply { setTint(Color.WHITE) } }
            .also { icons = it }
        val iconSize = minOf(17.dpToPx().toFloat(), actionHeight * .52f, actionWidth * .26f)
        val gap = minOf(4.dpToPx().toFloat(), actionWidth * .075f)
        paint.textSize = 13.dpToPx().toFloat()
        labels.forEachIndexed { index, resource ->
            val caption = TextUtils.ellipsize(
                view.resources.getText(resource), paint,
                (actionWidth - iconSize - 3 * gap).coerceAtLeast(0f), TextUtils.TruncateAt.END,
            ).toString()
            val left = area.left + actionWidth * (index + .5f) -
                (iconSize + gap + paint.measureText(caption)) / 2f
            val iconTop = area.centerY() - iconSize / 2f
            glyphs[index]?.apply {
                setBounds(left.toInt(), iconTop.toInt(), (left + iconSize).toInt(), (iconTop + iconSize).toInt())
                draw(canvas)
            }
            label(canvas, caption, left + iconSize + gap, area.centerY(), Color.WHITE, 13, Paint.Align.LEFT)
        }
        val badge = view.resources.getString(R.string.reader_scene_pending_confirm)
        paint.textSize = 11.dpToPx().toFloat()
        val badgePadding = 9.dpToPx().toFloat()
        val badgeWidth = minOf(width - 2 * inset, paint.measureText(badge) + 2 * badgePadding)
        box.set(start + inset, inset, start + inset + badgeWidth, inset + minOf(25.dpToPx().toFloat(), height / 4f))
        paint.color = pictureOverlay
        canvas.drawRoundRect(box, radius, radius, paint)
        val caption = TextUtils.ellipsize(
            badge, paint, (badgeWidth - 2 * badgePadding).coerceAtLeast(0f), TextUtils.TruncateAt.END,
        )
        label(canvas, caption.toString(), box.centerX(), box.centerY(), Color.WHITE, 11)
    }

    private fun drawWaiting(
        view: ContentTextView,
        canvas: Canvas,
        frame: ReaderSceneDraft.Frame.Waiting,
        palette: ReaderScenePalette,
    ) {
        val millis = (SystemClock.elapsedRealtime() - frame.startedAt).coerceAtLeast(0)
        val seconds = millis / 1000
        val stepX = (end - start) / 13f
        val top = minOf(39.dpToPx().toFloat(), height * .25f)
        val stepY = (height - top) / 16f
        val animate = !AppConfig.isEInkMode
        val clock = if (animate) millis / 382.0 else 0.0
        for (row in 1..15) for (column in 1..12) {
            val wave = (sin(clock - column * .51 + row * .32) + 1.0).toFloat() / 2f
            paint.color = palette.dots
            paint.alpha = (48 + wave * 112).toInt()
            canvas.drawCircle(start + column * stepX, top + row * stepY, (1f + wave) * 1.dpToPx(), paint)
        }
        val centerY = top * .51f
        val time = String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
        val padding = minOf(14.dpToPx().toFloat(), width * .1f)
        paint.textSize = 11.dpToPx().toFloat()
        val available = (width - 2 * padding - paint.measureText(time) - 6.dpToPx()).coerceAtLeast(0f)
        val stage = TextUtils.ellipsize(frame.label, paint, available, TextUtils.TruncateAt.END)
        label(canvas, stage.toString(), start + padding, centerY, palette.text, 11, Paint.Align.LEFT)
        label(canvas, time, end - padding, centerY, palette.text, 11, Paint.Align.RIGHT)
        view.postInvalidateDelayed(if (animate) 100 else 1000)
    }

    private fun label(
        canvas: Canvas, value: String, x: Float, y: Float, color: Int, size: Int,
        align: Paint.Align = Paint.Align.CENTER,
        widthLimit: Float? = null,
    ) {
        paint.color = color
        paint.textAlign = align
        paint.textSize = size.dpToPx().toFloat()
        val caption = if (widthLimit != null) {
            TextUtils.ellipsize(value, paint, (widthLimit - 6.dpToPx()).coerceAtLeast(0f), TextUtils.TruncateAt.END).toString()
        } else value
        canvas.drawText(caption, x, y - (paint.ascent() + paint.descent()) / 2f, paint)
    }

    private companion object {
        val pictureOverlay = 0xaa000000.toInt()
    }
}
