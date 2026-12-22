package io.legado.app.ui.book.read.page.entities

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Paint.FontMetrics
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.text.TextPaint
import androidx.annotation.Keep
import androidx.core.graphics.PathParser
import androidx.core.graphics.withSave
import io.legado.app.help.PaintPool
import io.legado.app.help.book.isImage
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.FullLineUnderlineStyle
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.page.ContentTextView
import io.legado.app.ui.book.read.page.entities.TextPage.Companion.emptyTextPage
import io.legado.app.ui.book.read.page.entities.column.BaseColumn
import io.legado.app.ui.book.read.page.entities.column.TextColumn
import io.legado.app.ui.book.read.page.entities.column.SceneIllustrationColumn
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.ui.book.read.page.provider.ReadCharStyle
import io.legado.app.ui.book.read.page.provider.sameImageAs
import io.legado.app.ui.book.read.page.provider.ReadHighlightImageRenderer
import io.legado.app.utils.canvasrecorder.CanvasRecorderFactory
import io.legado.app.utils.canvasrecorder.recordIfNeededThenDraw
import io.legado.app.utils.dpToPx

/**
 * 行信息
 */
@Keep
@Suppress("unused", "MemberVisibilityCanBePrivate")
data class TextLine(
    var text: String = "",
    private val textColumns: ArrayList<BaseColumn> = arrayListOf(),
    var lineTop: Float = 0f,
    var lineBase: Float = 0f,
    var lineBottom: Float = 0f,
    var indentWidth: Float = 0f,
    var paragraphNum: Int = 0,
    var chapterPosition: Int = 0,
    var pagePosition: Int = 0,
    val isTitle: Boolean = false,
    var titleTextSize: Float? = null,
    var isParagraphEnd: Boolean = false,
    var isImage: Boolean = false,
    var isHtml: Boolean = false,
    var startX: Float = 0f,
    var indentSize: Int = 0,
    var extraLetterSpacing: Float = 0f,
    var extraLetterSpacingOffsetX: Float = 0f,
    var wordSpacing: Float = 0f,
    var exceed: Boolean = false,
    var onlyTextColumn: Boolean = true,
) {

    val columns: List<BaseColumn> get() = textColumns
    internal val hasLiveScene: Boolean get() = columns.firstOrNull() is SceneIllustrationColumn
    /** ContentProcessor 正文段落索引；标题不占正文段落。仅用于当前排版的定位。 */
    @Transient
    var sourceParagraphIndex: Int = -1
    val charSize: Int get() = text.length
    val lineStart: Float get() = textColumns.firstOrNull()?.start ?: 0f
    val lineEnd: Float get() = textColumns.lastOrNull()?.end ?: 0f
    val chapterIndices: IntRange get() = chapterPosition..chapterPosition + charSize
    val height: Float inline get() = lineBottom - lineTop
    val canvasRecorder = CanvasRecorderFactory.create()
    var searchResultColumnCount = 0
    var hasReadStyle = false
    private var nineSliceFrames: List<Pair<RectF, ReadCharStyle>> = emptyList()
    var isReadAloud: Boolean = false
        set(value) {
            if (field != value) {
                invalidate()
            }
            if (value) {
                textPage.hasReadAloudSpan = true
            }
            field = value
        }
    var textPage: TextPage = emptyTextPage
    var isLeftLine = true

    fun addColumn(column: BaseColumn) {
        if (column !is TextColumn) {
            onlyTextColumn = false
        }
        column.textLine = this
        textColumns.add(column)
    }

    fun addColumns(columns: Collection<BaseColumn>) {
        onlyTextColumn = false
        columns.forEach { column ->
            column.textLine = this
        }
        textColumns.addAll(columns)
    }

    fun getColumn(index: Int): BaseColumn {
        return textColumns.getOrElse(index) {
            textColumns.last()
        }
    }

    fun getColumnReverseAt(index: Int, offset: Int = 0): BaseColumn {
        return textColumns[textColumns.lastIndex - offset - index]
    }

    fun getColumnsCount(): Int {
        return textColumns.size
    }

    fun upTopBottom(durY: Float, textHeight: Float, fontMetrics: FontMetrics) {
        lineTop = ChapterProvider.paddingTop + durY
        lineBottom = lineTop + textHeight
        lineBase = lineBottom - fontMetrics.descent
    }

    fun isTouch(x: Float, y: Float, relativeOffset: Float): Boolean {
        return y > lineTop + relativeOffset
                && y < lineBottom + relativeOffset
                && x >= lineStart
                && x <= lineEnd + 20.dpToPx()
    }

    fun isTouchY(y: Float, relativeOffset: Float): Boolean {
        return y > lineTop + relativeOffset
                && y < lineBottom + relativeOffset
    }

    fun isVisible(relativeOffset: Float): Boolean {
        val top = lineTop + relativeOffset
        val bottom = lineBottom + relativeOffset
        val width = bottom - top
        val visibleTop = ChapterProvider.paddingTop
        val visibleBottom = ChapterProvider.visibleBottom
        val visible = when {
            // 完全可视
            top >= visibleTop && bottom <= visibleBottom -> true
            top <= visibleTop && bottom >= visibleBottom -> true
            // 上方第一行部分可视
            top < visibleTop && bottom > visibleTop && bottom < visibleBottom -> {
                if (isImage) {
                    true
                } else {
                    val visibleRate = (bottom - visibleTop) / width
                    visibleRate > 0.6
                }
            }
            // 下方第一行部分可视
            top > visibleTop && top < visibleBottom && bottom > visibleBottom -> {
                if (isImage) {
                    true
                } else {
                    val visibleRate = (visibleBottom - top) / width
                    visibleRate > 0.6
                }
            }
            // 不可视
            else -> false
        }
        return visible
    }

    internal fun draw(view: ContentTextView, canvas: Canvas, scrollFit: FittedUnderline? = null) {
        val inlineNoteSpacers = view.textHighlightNoteSpacerPositions(this)
        if (inlineNoteSpacers.isNotEmpty()) {
            drawTextLineWithInlineNoteSpacers(view, canvas, inlineNoteSpacers, scrollFit)
        } else if (scrollFit == null && AppConfig.optimizeRender && !hasLiveScene) {
            canvasRecorder.recordIfNeededThenDraw(canvas, view.width, height.toInt()) {
                drawTextLine(view, this)
            }
        } else {
            drawTextLine(view, canvas, scrollFit)
        }
        if (inlineNoteSpacers.isEmpty()) drawNineSliceFrames(canvas)
    }

    private fun drawNineSliceFrames(canvas: Canvas) {
        nineSliceFrames.forEach { (destination, style) ->
            val bitmap = ReadHighlightImageRenderer.loadBitmap(style.bgImage) ?: return@forEach
            ReadHighlightImageRenderer.drawNineSliceFrame(
                canvas, bitmap, destination, style,
                if (isTitle) ChapterProvider.titleLineSpacingExtra else ChapterProvider.lineSpacingExtra,
            )
        }
    }

    private fun drawTextLine(view: ContentTextView, canvas: Canvas, scrollFit: FittedUnderline? = null) {
        drawHighlightBackgrounds(canvas)
        if (checkFastDraw()) {
            fastDrawTextLine(view, canvas)
        } else {
            for (i in columns.indices) {
                columns[i].draw(view, canvas)
            }
        }

        // 墨水屏模式下的朗读和搜索下划线
        if (AppConfig.isEInkMode && (isReadAloud || searchResultColumnCount > 0)) {
            val underlinePaint = PaintPool.obtain()
            underlinePaint.set(ChapterProvider.contentPaint)
            underlinePaint.strokeWidth = 1.dpToPx().toFloat()
            val lineY = height - 1.dpToPx()
            canvas.drawLine(lineStart + indentWidth, lineY, lineEnd, lineY, underlinePaint)
            PaintPool.recycle(underlinePaint)
        }

        drawHighlightUnderlines(canvas)
        if (!isImage && !isHtml && ReadBook.book?.isImage != true &&
            ReadBookConfig.fullLineUnderlineEnabled
        ) {
            drawFullLineUnderline(view, canvas, scrollFit)
        }
    }

    private fun drawTextLineWithInlineNoteSpacers(
        view: ContentTextView,
        canvas: Canvas,
        spacerPositions: List<Float>,
        scrollFit: FittedUnderline?,
    ) {
        var sourceStart = 0f
        var inlineOffset = 0f
        spacerPositions.forEach { spacerX ->
            drawTextLineSegment(
                view = view,
                canvas = canvas,
                clipStart = sourceStart + inlineOffset,
                clipEnd = spacerX + inlineOffset,
                inlineOffset = inlineOffset,
                scrollFit = scrollFit,
            )
            sourceStart = spacerX
            inlineOffset += view.textHighlightNoteSpacerWidthPx
        }
        drawTextLineSegment(
            view = view,
            canvas = canvas,
            clipStart = sourceStart + inlineOffset,
            clipEnd = view.width.toFloat(),
            inlineOffset = inlineOffset,
            scrollFit = scrollFit,
        )
    }

    private fun drawTextLineSegment(
        view: ContentTextView,
        canvas: Canvas,
        clipStart: Float,
        clipEnd: Float,
        inlineOffset: Float,
        scrollFit: FittedUnderline?,
    ) {
        if (clipEnd <= clipStart) return
        val underlineOverflow = maxOf(10.dpToPx().toFloat(),
            ((if (isTitle) ChapterProvider.titleLineSpacingExtra else ChapterProvider.lineSpacingExtra) - 1f)
                .coerceAtLeast(0f) * height * 0.5f)
        canvas.withSave {
            clipRect(clipStart, -underlineOverflow, clipEnd, height + underlineOverflow)
            translate(inlineOffset, 0f)
            drawTextLine(view, this, scrollFit)
            drawNineSliceFrames(this)
        }
    }

    private fun drawHighlightBackgrounds(canvas: Canvas) {
        nineSliceFrames = emptyList()
        if (!hasReadStyle) return
        val frames = mutableListOf<Pair<RectF, ReadCharStyle>>()
        val columns = textColumns.filterIsInstance<TextColumn>()
        var index = 0
        while (index < columns.size) {
            val column = columns[index]
            val color = column.readStyle?.resolveBackgroundColor(ReadBookConfig.isNightTheme)
            if (color == null) {
                index++
                continue
            }
            var end = column.end
            var next = index + 1
            while (
                next < columns.size &&
                columns[next].readStyle?.resolveBackgroundColor(ReadBookConfig.isNightTheme) == color
            ) {
                end = columns[next].end
                next++
            }
            val paint = PaintPool.obtain()
            paint.style = Paint.Style.FILL
            paint.color = color
            canvas.drawRect(column.start, 0f, end, height, paint)
            PaintPool.recycle(paint)
            index = next
        }
        index = 0
        while (index < columns.size) {
            val column = columns[index]
            val style = column.readStyle
            if (style != null && style.bgImage.isNotBlank()) {
                var end = column.end
                var next = index + 1
                while (next < columns.size && columns[next].readStyle?.let {
                        it.sameImageAs(style)
                    } == true
                ) {
                    end = columns[next].end
                    next++
                }
                if (style.bgImageFit == 3) frames.add(RectF(column.start - 3.dpToPx(), 0f, end + 3.dpToPx(), height) to style)
                drawHighlightImage(canvas, column.start, end, style)
                index = next
            } else {
                index++
            }
        }
        nineSliceFrames = frames
    }

    private fun drawHighlightImage(
        canvas: Canvas,
        start: Float,
        end: Float,
        style: io.legado.app.ui.book.read.page.provider.ReadCharStyle,
    ) {
        val bitmap = ReadHighlightImageRenderer.loadBitmap(style.bgImage) ?: return
        ReadHighlightImageRenderer.draw(
            canvas,
            bitmap,
            if (style.bgImageFit == 3) RectF(start - 3.dpToPx(), 0f, end + 3.dpToPx(), height)
            else RectF(start, ReadHighlightImageRenderer.CONTENT_INSET_DP.dpToPx().toFloat(),
                end, height - ReadHighlightImageRenderer.CONTENT_INSET_DP.dpToPx()),
            style,
        )
    }

    private fun drawHighlightUnderlines(canvas: Canvas) {
        if (!hasReadStyle) return
        val isNight = ReadBookConfig.isNightTheme
        val columns = textColumns.filterIsInstance<TextColumn>()
        var index = 0
        while (index < columns.size) {
            val column = columns[index]
            val style = column.readStyle?.forTheme(isNight)
            if (style == null || style.underlineMode == 0) {
                index++
                continue
            }
            var end = column.end
            var next = index + 1
            while (next < columns.size && columns[next].readStyle?.forTheme(isNight) == style) {
                end = columns[next].end
                next++
            }
            val paint = PaintPool.obtain()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = style.underlineWidth.dpToPx()
            paint.color = style.resolveUnderlineColor(ReadBookConfig.isNightTheme)
                ?: style.resolveTextColor(ReadBookConfig.isNightTheme)
                ?: ReadBookConfig.textColor
            val lineY = height + style.underlineOffset.dpToPx()
            drawStyledUnderline(canvas, paint, column.start, end, lineY, style.underlineMode, style.underlineSvgPath)
            PaintPool.recycle(paint)
            index = next
        }
    }

    internal fun drawStyledUnderline(
        canvas: Canvas,
        paint: Paint,
        start: Float,
        end: Float,
        y: Float,
        mode: Int,
        svgPath: String = "",
    ) {
        when (mode) {
            1 -> canvas.drawLine(start, y, end, y, paint)
            2 -> {
                paint.pathEffect = DashPathEffect(floatArrayOf(8.dpToPx().toFloat(), 5.dpToPx().toFloat()), 0f)
                canvas.drawLine(start, y, end, y, paint)
                paint.pathEffect = null
            }
            3 -> drawWavyUnderline(canvas, paint, start, end, y)
            4 -> {
                canvas.drawLine(start, y, end, y, paint)
                canvas.drawLine(start, y + 3.dpToPx(), end, y + 3.dpToPx(), paint)
            }
            5 -> drawSvgUnderline(canvas, paint, start, end, y, svgPath)
        }
    }

    private fun drawWavyUnderline(
        canvas: Canvas,
        paint: Paint,
        start: Float,
        end: Float,
        y: Float,
        path: Path = Path(),
        waveHeight: Float = 3.dpToPx().toFloat(),
    ) {
        path.rewind()
        path.moveTo(start, y)
        var x = start
        var upwards = true
        val length = 6.dpToPx().toFloat()
        while (x < end) {
            val next = (x + length).coerceAtMost(end)
            path.quadTo((x + next) / 2, y + if (upwards) -waveHeight else waveHeight, next, y)
            upwards = !upwards
            x = next
        }
        canvas.drawPath(path, paint)
    }

    private fun drawSvgUnderline(
        canvas: Canvas,
        paint: Paint,
        start: Float,
        end: Float,
        y: Float,
        pathData: String,
    ) {
        val path = runCatching { PathParser.createPathFromPathData(pathData) }.getOrNull() ?: return
        canvas.save()
        canvas.translate(start, y - 50f)
        canvas.scale((end - start) / 100f, 1f)
        canvas.drawPath(path, paint)
        canvas.restore()
    }

    private fun drawFullLineUnderline(view: ContentTextView, canvas: Canvas, scrollFit: FittedUnderline?) {
        val paint = PaintPool.obtain()
        paint.set(ChapterProvider.contentPaint)
        paint.clearShadowLayer()
        paint.color = ReadBookConfig.resolvedUnderlineColor
        paint.strokeWidth = ReadBookConfig.underlineHeight.toFloat()
        paint.style = Paint.Style.STROKE
        val style = ReadBookConfig.fullLineUnderlineStyle
        paint.pathEffect = if (style == FullLineUnderlineStyle.DASHED && !AppConfig.isEInkMode) {
            DashPathEffect(floatArrayOf(ReadBookConfig.dottedBase, ReadBookConfig.dottedRatio), 0f)
        } else {
            null
        }
        val requestedY = height + (ReadBookConfig.underlinePadding - 10).dpToPx()
        // 二次曲线的波峰、波谷距中心各为控制点偏移的一半。
        val requestedWaveHeight = if (style == FullLineUnderlineStyle.WAVY) 3.dpToPx().toFloat() else 0f
        val fit = scrollFit ?: if (view.hasFixedPageBounds) {
            fitPageUnderline(requestedY, paint.strokeWidth, view.height, ChapterProvider.visibleRect, requestedWaveHeight)
        } else null
        if (fit != null) paint.strokeWidth = fit.width
        val lineY = fit?.y ?: requestedY
        val waveHeight = fit?.waveHeight ?: requestedWaveHeight
        fun drawSegment(start: Float, end: Float) {
            if (waveHeight > 0f) {
                paint.strokeJoin = Paint.Join.ROUND
                val path = if (scrollFit == null) view.fullLineWavePath else view.scrollLineWavePath
                drawWavyUnderline(canvas, paint, start, end, lineY, path, waveHeight)
            } else {
                canvas.drawLine(start, lineY, end, lineY, paint)
            }
        }
        val pageOffset = if (textPage.doublePage && !isLeftLine) {
            ChapterProvider.viewWidth / 2f
        } else {
            0f
        }
        val startX = if (ReadBookConfig.underlineExtend) {
            pageOffset + ChapterProvider.paddingLeft
        } else {
            lineStart + indentWidth
        }
        val endX = if (ReadBookConfig.underlineExtend) {
            pageOffset + ChapterProvider.paddingLeft + ChapterProvider.visibleWidth
        } else {
            lineEnd
        }
        var segmentStart = startX
        highlightUnderlineRanges().forEach { (highlightStart, highlightEnd) ->
            val blockedStart = highlightStart.coerceIn(startX, endX)
            val blockedEnd = highlightEnd.coerceIn(startX, endX)
            if (blockedEnd <= segmentStart) return@forEach
            if (blockedStart > segmentStart) {
                drawSegment(segmentStart, blockedStart)
            }
            segmentStart = maxOf(segmentStart, blockedEnd)
        }
        if (segmentStart < endX) {
            drawSegment(segmentStart, endX)
        }
        PaintPool.recycle(paint)
    }

    internal class FittedUnderline(val line: TextLine, val y: Float, val width: Float, val waveHeight: Float)

    // 只收回越界的栏末下划线。使用正文视图的固定边界，避免翻页时跟随动画裁切区域移动。
    internal fun fitPageUnderline(
        y: Float,
        width: Float,
        viewHeight: Int,
        visibleRect: RectF,
        waveHeight: Float = 0f,
    ): FittedUnderline? {
        if (y <= height && waveHeight == 0f) return null
        val bottom = minOf(viewHeight.toFloat(), visibleRect.bottom)
        if (lineTop + y + (width + waveHeight) / 2f <= bottom) return null
        if (lineTop < maxOf(0f, visibleRect.top) || lineBottom > bottom) return null
        val lines = textPage.lines
        val isColumnEnd = lines.lastOrNull() === this ||
            (textPage.doublePage && lines.getOrNull(textPage.leftLineSize - 1) === this)
        if (!isColumnEnd) return null
        return fitUnderline(bottom, width, waveHeight)
    }

    internal fun fitUnderline(bottom: Float, width: Float, waveHeight: Float): FittedUnderline {
        // 优先保留线宽，留白不足时降低波幅，零边距只占行底的最后一个像素。
        val space = (bottom - lineBottom).coerceAtLeast(1f)
        val fittedWidth = minOf(width, space)
        val fittedWave = minOf(waveHeight, space - fittedWidth)
        val total = fittedWidth + fittedWave
        val gap = minOf(space - total, 1f.dpToPx())
        return FittedUnderline(this, bottom - lineTop - gap - total / 2f, fittedWidth, fittedWave)
    }

    private fun highlightUnderlineRanges(): List<Pair<Float, Float>> {
        if (!hasReadStyle) return emptyList()
        val ranges = textColumns.filterIsInstance<TextColumn>()
            .filter { it.readStyle?.underlineMode?.let { mode -> mode != 0 } == true }
            .map { it.start to it.end }
            .sortedBy(Pair<Float, Float>::first)
        if (ranges.isEmpty()) return emptyList()
        return buildList {
            var start = ranges.first().first
            var end = ranges.first().second
            ranges.drop(1).forEach { (nextStart, nextEnd) ->
                if (nextStart <= end) {
                    end = maxOf(end, nextEnd)
                } else {
                    add(start to end)
                    start = nextStart
                    end = nextEnd
                }
            }
            add(start to end)
        }
    }

    @SuppressLint("NewApi")
    private fun fastDrawTextLine(view: ContentTextView, canvas: Canvas) {
        val textPaint = if (isTitle) {
            ChapterProvider.titlePaint
        } else {
            ChapterProvider.contentPaint
        }
        val textColor = if (isReadAloud) {
            ReadBookConfig.textAccentColor
        } else if (isTitle) {
            ReadBookConfig.resolvedTitleColor
        } else {
            ReadBookConfig.textColor
        }
        if (textPaint.color != textColor) {
            textPaint.color = textColor
        }
        val paint = PaintPool.obtain()
        paint.set(textPaint)
        val letterSpacing = paint.letterSpacing * paint.textSize
        val letterSpacingHalf = letterSpacing * 0.5f
        if (extraLetterSpacing != 0f) {
            paint.letterSpacing += extraLetterSpacing
        }
        if (wordSpacing != 0f) {
            paint.wordSpacing = wordSpacing
        }
        val offsetX = if (atLeastApi35) letterSpacingHalf else extraLetterSpacingOffsetX
        canvas.drawText(text, indentSize, text.length, startX + offsetX, lineBase - lineTop, paint)
        PaintPool.recycle(paint)
        for (i in columns.indices) {
            val column = columns[i] as TextColumn
            if (column.selected) {
                canvas.drawRect(column.start, 0f, column.end, height, view.selectedPaint)
            }
        }
    }

    fun checkFastDraw(): Boolean {
        if (!AppConfig.optimizeRender || exceed || !onlyTextColumn || textPage.isMsgPage) {
            return false
        }
        if (wordSpacing != 0f && (!atLeastApi26 || !wordSpacingWorking)) {
            return false
        }
        if (hasReadStyle) return false
        if (titleTextSize != null) return false
        return searchResultColumnCount == 0
    }

    fun invalidate() {
        invalidateSelf()
        textPage.invalidate()
    }

    fun invalidateSelf() {
        canvasRecorder.invalidate()
    }

    fun recycleRecorder() {
        canvasRecorder.recycle()
    }

    @SuppressLint("NewApi")
    companion object {
        val emptyTextLine = TextLine()
        private val atLeastApi26 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        val atLeastApi28 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        private val atLeastApi35 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
        private val wordSpacingWorking by lazy {
            // issue 3785 3846
            val paint = PaintPool.obtain()
            val text = "一二 三"
            val width1 = paint.measureText(text)
            try {
                paint.wordSpacing = 10f
                val width2 = paint.measureText(text)
                width2 - width1 == 10f
            } catch (e: NoSuchMethodError) {
                false
            } finally {
                PaintPool.recycle(paint)
            }
        }
    }

}
