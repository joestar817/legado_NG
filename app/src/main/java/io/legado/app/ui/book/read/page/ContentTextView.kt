package io.legado.app.ui.book.read.page

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import androidx.core.graphics.drawable.DrawableCompat
import io.legado.app.data.entities.Bookmark
import io.legado.app.help.book.ReaderSceneDraft
import io.legado.app.help.book.SceneDraftAction
import io.legado.app.help.book.isOnLineTxt
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadCharacterMarkSettings
import io.legado.app.model.ReadBook
import io.legado.app.ui.association.OpenUrlConfirmActivity
import io.legado.app.ui.book.read.CharacterNameMarks
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.read.ReadDrawerStyle
import io.legado.app.ui.book.read.page.api.ReaderSelection
import io.legado.app.ui.book.read.page.provider.NativeSelectionPages
import io.legado.app.ui.book.read.page.delegate.PageDelegate
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextPage
import io.legado.app.ui.book.read.page.entities.TextPos
import io.legado.app.ui.book.read.page.entities.column.BaseColumn
import io.legado.app.ui.book.read.page.entities.column.ButtonColumn
import io.legado.app.ui.book.read.page.entities.column.TextHtmlColumn
import io.legado.app.ui.book.read.page.entities.column.ImageColumn
import io.legado.app.ui.book.read.page.entities.column.ReviewColumn
import io.legado.app.ui.book.read.page.entities.column.SceneIllustrationColumn
import io.legado.app.ui.book.read.page.entities.column.TextBaseColumn
import io.legado.app.ui.book.read.page.entities.column.TextColumn
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.ui.book.read.page.provider.NativeHighlightPositionMap
import io.legado.app.ui.book.read.page.provider.NativeTextHighlightResolver
import io.legado.app.ui.book.read.page.provider.ReadNoteMarkerStyle
import io.legado.app.ui.book.read.page.provider.TextPageFactory
import io.legado.app.ui.widget.dialog.PhotoDialog
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.activity
import io.legado.app.utils.dpToPx
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import java.util.concurrent.Executors
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.min

/**
 * 阅读内容视图
 */
class ContentTextView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    var selectAble = AppConfig.textSelectAble
    val selectedPaint by lazy {
        Paint().apply {
            // 普通选字使用弱化的强调色，进入划线后由会话状态清空。
            color = selectionHighlightColor(context)
            style = Paint.Style.FILL
        }
    }
    private var callBack: CallBack
    private var selectionHighlightTransparent = false

    fun setSelectionHighlightTransparent(transparent: Boolean) {
        val color = if (transparent) android.graphics.Color.TRANSPARENT
        else selectionHighlightColor(context)
        if (selectionHighlightTransparent == transparent && selectedPaint.color == color) return
        selectionHighlightTransparent = transparent
        selectedPaint.color = color
        // 选区底色参与行缓存；仅使含选中文字的行失效。
        pageFactory.run {
            listOf(prevPage, curPage, nextPage, nextPlusPage).forEach { page ->
                page.lines.forEach { line ->
                    if (line.columns.any { it is TextBaseColumn && it.selected }) line.invalidate()
                }
            }
        }
        invalidate()
    }
    private val visibleRect = ChapterProvider.visibleRect
    val selectStart = TextPos(0, -1, -1)
    private val selectEnd = TextPos(0, -1, -1)
    private var textHighlights: List<Bookmark> = emptyList()
    private var characterNames = CharacterNameMarks.empty
    private var characterMarkSettings = ReadCharacterMarkSettings.load(context)
    internal val fullLineWavePath by lazy { Path() }
    // 屏幕末行实时绘制时，预绘线程仍可能在录制相邻页的波浪线。
    internal val scrollLineWavePath by lazy { Path() }
    private val characterNamePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private data class ResolvedHighlight(val range: NativeHighlightPositionMap.Range?, val end: Int?)
    private val highlightRanges = WeakHashMap<NativeHighlightPositionMap, MutableMap<Long, ResolvedHighlight>>()
    private var textHighlightNotesByEndChapter: Map<Int, List<Bookmark>> = emptyMap()
    private val textHighlightNoteMarkers = mutableListOf<TextHighlightNoteMarker>()
    private val textHighlightNoteMarkerDrawable by lazy {
        ReadNoteMarkerStyle.drawable(context)
    }
    var textPage: TextPage = TextPage()
        private set
    var isMainView = false
    var longScreenshot = false
    var reverseStartCursor = false
    var reverseEndCursor = false

    //滚动参数
    private val pageFactory get() = callBack.pageFactory
    private val pageDelegate get() = callBack.pageDelegate
    private var pageOffset = 0
    internal val hasFixedPageBounds: Boolean
        get() = !callBack.isScroll && !longScreenshot && pageOffset == 0
    private var selectionPages: NativeSelectionPages<TextPage>? = null
    private data class SelectionTurn(
        val start: TextPos,
        val end: TextPos,
        val reverseStart: Boolean,
        val reverseEnd: Boolean,
    )
    private var selectionTurn: SelectionTurn? = null
    private var autoPager: AutoPager? = null
    private var isScroll = false
    private val renderRunnable by lazy { Runnable { preRenderPage() } }
    private var lastClickTime = 0L
    private var doubleClick = false

    //绘制图片的paint
    val imagePaint by lazy {
        Paint().apply {
            isAntiAlias = AppConfig.useAntiAlias
        }
    }

    init {
        callBack = activity as CallBack
    }

    /**
     * 设置内容
     */
    fun setContent(textPage: TextPage) {
        if (this.textPage !== textPage) {
            selectionPages?.let { pages ->
                val shift = pages.moveTo(textPage)
                if (shift == null) cancelSelect() else {
                    selectStart.relativePagePos -= shift
                    selectEnd.relativePagePos -= shift
                }
            }
        }
        this.textPage = textPage
        textHighlightNoteMarkers.clear()
        if (selectionPages != null) upSelectChars()
        // 非滑动翻页动画需要同步重绘，不然翻页可能会出现闪烁
        if (isScroll) {
            postInvalidate()
        } else {
            invalidate()
        }
    }

    internal fun setCharacterNames(marks: CharacterNameMarks) {
        if (characterNames === marks) return
        characterNames = marks
        postInvalidate()
    }

    internal fun setCharacterMarkSettings(settings: ReadCharacterMarkSettings) {
        if (characterMarkSettings == settings) return
        val night = ReadBookConfig.isNightTheme
        val repaint = characterMarkSettings.underlineStyle?.forTheme(night) != settings.underlineStyle?.forTheme(night)
        characterMarkSettings = settings
        if (repaint) postInvalidate()
    }

    fun setTextHighlights(bookmarks: List<Bookmark>) {
        textHighlights = bookmarks.filter(Bookmark::isTextHighlight)
        synchronized(highlightRanges) { highlightRanges.clear() }
        textHighlightNotesByEndChapter = ReadNoteMarkerStyle.notes(textHighlights)
            .groupBy(Bookmark::endChapterIndex)
        textHighlightNoteMarkers.clear()
        postInvalidate()
    }

    private fun highlightRange(page: TextPage, bookmark: Bookmark): NativeHighlightPositionMap.Range? {
        return resolvedHighlight(page, bookmark)?.range
    }

    private fun resolvedHighlight(page: TextPage, bookmark: Bookmark): ResolvedHighlight? {
        if (!bookmark.coversChapter(page.chapterIndex)) return null
        val map = page.getTextChapter().highlightPositionMap
        return synchronized(highlightRanges) {
            val ranges = highlightRanges.getOrPut(map) { HashMap() }
            if (!ranges.containsKey(bookmark.time)) {
                ranges[bookmark.time] = ResolvedHighlight(
                    NativeTextHighlightResolver.resolve(bookmark, page.chapterIndex, map),
                    NativeTextHighlightResolver.resolveEnd(bookmark, page.chapterIndex, map),
                )
            }
            ranges[bookmark.time]
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!isMainView) return
        ChapterProvider.upViewSize(w, h)
        textPage.format()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        autoPager?.onDraw(canvas)
        if (longScreenshot) {
            canvas.translate(0f, scrollY.toFloat())
        }
        check(!visibleRect.isEmpty) { "visibleRect 为空" }
        canvas.withSave {
            clipRect(visibleRect)
            drawPage(this)
        }
        drawTextHighlightNoteMarkerIcons(canvas)
    }

    /**
     * 绘制页面
     */
    private fun drawPage(canvas: Canvas) {
        textHighlightNoteMarkers.clear()
        var relativeOffset = relativeOffset(0)
        drawPageWithHighlights(canvas, textPage, relativeOffset)
        if (!callBack.isScroll) return
        //滚动翻页
        if (!pageFactory.hasNext()) return
        val textPage1 = relativePage(1)
        relativeOffset += textPage.height
        drawPageWithHighlights(canvas, textPage1, relativeOffset)
        if (!pageFactory.hasNextPlus()) return
        relativeOffset += textPage1.height
        if (relativeOffset < ChapterProvider.visibleHeight) {
            val textPage2 = relativePage(2)
            drawPageWithHighlights(canvas, textPage2, relativeOffset)
        }
    }

    private fun drawPageWithHighlights(
        canvas: Canvas,
        page: TextPage,
        relativeOffset: Float,
    ) {
        collectTextHighlightNoteMarkers(page, relativeOffset)
        drawTextHighlights(canvas, page, relativeOffset, backgroundPass = true)
        page.draw(this, canvas, relativeOffset, scrolling = callBack.isScroll && !longScreenshot)
        drawCharacterNames(canvas, page, relativeOffset)
        drawTextHighlights(canvas, page, relativeOffset, backgroundPass = false)
    }

    private fun drawTextHighlights(
        canvas: Canvas,
        page: TextPage,
        relativeOffset: Float,
        backgroundPass: Boolean,
    ) {
        val pageHighlights = textHighlights
            .filter { it.coversChapter(page.chapterIndex) }
            .filter {
                (it.highlightStyle == Bookmark.STYLE_BACKGROUND) == backgroundPass
            }
            .sortedBy(Bookmark::time)
            .mapNotNull { highlight -> highlightRange(page, highlight)?.let { highlight to it } }
        if (pageHighlights.isEmpty()) return
        canvas.withTranslation(0f, relativeOffset) {
            page.lines.forEach { line ->
                val columns = line.columns
                if (columns.isEmpty()) return@forEach
                pageHighlights.forEach { (highlight, range) ->
                    forMarkedSegments(line, range.start, range.endExclusive) { start, end ->
                        forUnbrokenSegments(line, start, end) { left, right ->
                            drawTextHighlightSegmentWithoutSpacers(canvas, line, left, right, highlight)
                        }
                    }
                }
            }
        }
    }

    private fun drawCharacterNames(canvas: Canvas, page: TextPage, relativeOffset: Float) {
        val underline = characterMarkSettings.underlineStyle ?: return
        if (page.lines.isEmpty()) return
        val marks = characterNames.ranges(page.getTextChapter())
        if (marks.isEmpty()) return
        characterNamePaint.color = underline.resolveUnderlineColor(ReadBookConfig.isNightTheme)
            ?: ReadBookConfig.textAccentColor
        characterNamePaint.strokeWidth = underline.underlineWidth.dpToPx()
        val offset = underline.underlineOffset.dpToPx() - 1.dpToPx()
        canvas.withTranslation(0f, relativeOffset) {
            page.lines.forEach { line ->
                val lineEnd = line.chapterPosition + line.charSize
                var index = CharacterNameMarks.firstEndingAfter(marks, line.chapterPosition)
                while (index < marks.size && marks[index].start < lineEnd) {
                    val mark = marks[index++]
                    forMarkedSegments(line, mark.start, mark.endExclusive) { start, end ->
                        forUnbrokenSegments(line, start, end) { left, right ->
                            val y = line.lineBottom + offset
                            line.drawStyledUnderline(
                                this, characterNamePaint, left, right, y, underline.underlineMode,
                            )
                        }
                    }
                }
            }
        }
    }

    private inline fun forMarkedSegments(
        line: TextLine,
        from: Int,
        to: Int,
        draw: (Float, Float) -> Unit,
    ) {
        var position = line.chapterPosition
        var segmentStart: Float? = null
        var segmentEnd = 0f
        line.columns.forEach { column ->
            val marked = column is TextBaseColumn && position >= from && position < to
            position += column.highlightTextLength()
            if (marked) {
                if (segmentStart == null) segmentStart = column.start
                segmentEnd = column.end
            } else if (segmentStart != null) {
                draw(segmentStart!!, segmentEnd)
                segmentStart = null
            }
        }
        segmentStart?.let { draw(it, segmentEnd) }
    }

    private inline fun forUnbrokenSegments(
        line: TextLine,
        start: Float,
        end: Float,
        draw: (Float, Float) -> Unit,
    ) {
        if (end <= start) return
        var segmentStart = start
        var inlineOffset = 0f
        textHighlightNoteSpacerPositions(line).forEach { spacerX ->
            if (spacerX <= segmentStart) {
                inlineOffset += textHighlightNoteSpacerWidthPx
            } else if (spacerX < end) {
                draw(segmentStart + inlineOffset, spacerX + inlineOffset)
                segmentStart = spacerX
                inlineOffset += textHighlightNoteSpacerWidthPx
            }
        }
        draw(segmentStart + inlineOffset, end + inlineOffset)
    }

    private fun drawTextHighlightSegmentWithoutSpacers(
        canvas: Canvas,
        line: TextLine,
        start: Float,
        end: Float,
        highlight: Bookmark,
    ) {
        if (end <= start) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = highlight.highlightColor
        }
        when (highlight.highlightStyle) {
            Bookmark.STYLE_UNDERLINE -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.dpToPx().toFloat()
                val y = line.lineBottom - line.lineTop - 1.dpToPx()
                canvas.drawLine(start, line.lineTop + y, end, line.lineTop + y, paint)
            }

            Bookmark.STYLE_WAVY_UNDERLINE -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.8f.dpToPx()
                val y = line.lineBottom - line.lineTop - 1.dpToPx()
                drawTextHighlightWave(canvas, paint, start, end, line.lineTop + y)
            }

            else -> {
                paint.style = Paint.Style.FILL
                paint.color = (highlight.highlightColor and 0x00FFFFFF) or (0x48 shl 24)
                val rect = RectF(
                    start,
                    line.lineTop + 1.dpToPx(),
                    end,
                    line.lineBottom - 1.dpToPx(),
                )
                canvas.drawRoundRect(rect, 2.dpToPx().toFloat(), 2.dpToPx().toFloat(), paint)
            }
        }
    }

    private fun collectTextHighlightNoteMarkers(
        page: TextPage,
        relativeOffset: Float,
    ) {
        val highlights = textHighlightNotesByEndChapter[page.chapterIndex].orEmpty()
        if (highlights.isEmpty()) return
        val markerSize = NOTE_MARKER_SIZE_DP.dpToPx().toFloat()
        val markerGap = NOTE_MARKER_GAP_DP.dpToPx().toFloat()
        val touchSize = NOTE_MARKER_TOUCH_SIZE_DP.dpToPx().toFloat()
        highlights.forEach { highlight ->
            val end = resolvedHighlight(page, highlight)?.end ?: return@forEach
            val endpoint = findTextHighlightEndpoint(page, end)
                ?: return@forEach
            // 备注标记属于划线终点装饰，不能为了避让正文被挪到整行末尾或页边。
            val inlineOffset = textHighlightNoteSpacerPositions(endpoint.line)
                .count { it < endpoint.x } * textHighlightNoteSpacerWidthPx
            val markerLeft = endpoint.x + inlineOffset + markerGap
            val markerTop = (endpoint.line.lineBottom - markerSize)
                .coerceAtLeast(endpoint.line.lineTop) + relativeOffset
            val markerRect = RectF(
                markerLeft,
                markerTop,
                markerLeft + markerSize,
                markerTop + markerSize,
            )
            val markerCenterX = markerRect.centerX()
            val markerCenterY = markerRect.centerY()
            val hitRect = RectF(
                markerCenterX - touchSize / 2,
                markerCenterY - touchSize / 2,
                markerCenterX + touchSize / 2,
                markerCenterY + touchSize / 2,
            )
            if (
                hitRect.intersect(
                    0f,
                    visibleRect.top.coerceAtLeast(0f),
                    width.toFloat(),
                    visibleRect.bottom.coerceAtMost(height.toFloat()),
                )
            ) {
                textHighlightNoteMarkers += TextHighlightNoteMarker(
                    bookmark = highlight,
                    markerRect = markerRect,
                    hitRect = hitRect,
                    anchorX = markerCenterX + callBack.imgBgPaddingStart,
                    anchorTop = endpoint.line.lineTop + relativeOffset + callBack.headerHeight,
                    anchorBottom = endpoint.line.lineBottom + relativeOffset + callBack.headerHeight,
                )
            }
        }
    }

    private fun drawTextHighlightNoteMarkerIcons(canvas: Canvas) {
        if (textHighlightNoteMarkers.isEmpty()) return
        val drawable = textHighlightNoteMarkerDrawable ?: return
        val markerColor = ReadNoteMarkerStyle.color()
        DrawableCompat.setTint(drawable, markerColor)
        canvas.withSave {
            clipRect(
                0f,
                visibleRect.top.coerceAtLeast(0f),
                width.toFloat(),
                visibleRect.bottom.coerceAtMost(height.toFloat()),
            )
            textHighlightNoteMarkers.forEach { marker ->
                val rect = marker.markerRect
                drawable.setBounds(
                    rect.left.toInt(),
                    rect.top.toInt(),
                    rect.right.toInt(),
                    rect.bottom.toInt(),
                )
                drawable.draw(this)
            }
        }
    }

    private fun findTextHighlightEndpoint(
        page: TextPage,
        endChapterPosition: Int,
    ): TextHighlightEndpoint? {
        for (line in page.lines) {
            val endpointX = textHighlightNoteEndpointX(line, endChapterPosition) ?: continue
            return TextHighlightEndpoint(line = line, x = endpointX)
        }
        return null
    }

    internal fun hasTextHighlightNoteSpacers(page: TextPage): Boolean {
        if (textHighlightNotesByEndChapter[page.chapterIndex].isNullOrEmpty()) return false
        return page.lines.any { textHighlightNoteSpacerPositions(it).isNotEmpty() }
    }

    internal fun textHighlightNoteSpacerPositions(line: TextLine): List<Float> {
        val highlights = textHighlightNotesByEndChapter[line.textPage.chapterIndex].orEmpty()
        if (highlights.isEmpty()) return emptyList()
        return highlights
            .mapNotNull { highlight ->
                resolvedHighlight(line.textPage, highlight)?.end?.let { textHighlightNoteEndpointX(line, it) }
            }
            .distinct()
            .sorted()
    }

    internal val textHighlightNoteSpacerWidthPx: Float
        get() = (
            NOTE_MARKER_GAP_DP + NOTE_MARKER_SIZE_DP + NOTE_MARKER_TRAILING_GAP_DP
        ).dpToPx().toFloat()

    private fun textHighlightNoteEndpointX(
        line: TextLine,
        endChapterPosition: Int,
    ): Float? {
        var chapterPosition = line.chapterPosition
        for (column in line.columns) {
            val columnEndPosition = chapterPosition + column.highlightTextLength()
            if (
                column is TextBaseColumn &&
                endChapterPosition > chapterPosition &&
                endChapterPosition <= columnEndPosition
            ) {
                return column.end
            }
            chapterPosition = columnEndPosition
        }
        return null
    }

    private fun drawTextHighlightWave(
        canvas: Canvas,
        paint: Paint,
        start: Float,
        end: Float,
        y: Float,
    ) {
        val waveLength = 6.dpToPx().toFloat()
        val amplitude = 1.8f.dpToPx()
        val path = Path().apply { moveTo(start, y) }
        var x = start
        var upwards = true
        while (x < end) {
            val next = (x + waveLength).coerceAtMost(end)
            path.quadTo(
                (x + next) / 2,
                y + if (upwards) -amplitude else amplitude,
                next,
                y,
            )
            upwards = !upwards
            x = next
        }
        canvas.drawPath(path, paint)
    }

    override fun computeScroll() {
        pageDelegate?.computeScroll()
        autoPager?.computeOffset()
    }

    /**
     * 滚动事件
     * pageOffset 向上滚动 减小 向下滚动 增大
     * pageOffset 范围 0 ~ -textPage.height 大于0为上一页，小于-textPage.height为下一页
     * 以内容显示区域顶端为界，pageOffset的绝对值为textPage上方的高度
     * pageOffset + textPage.height 为 textPage 下方的高度
     */
    fun scroll(mOffset: Int) {
        pageOffset += mOffset
        if (longScreenshot) {
            scrollY += -mOffset
        }
        if (!pageFactory.hasPrev() && pageOffset > 0) {
            pageOffset = 0
            pageDelegate?.abortAnim()
        } else if (!pageFactory.hasNext()
            && pageOffset < 0
            && pageOffset + textPage.height < ChapterProvider.visibleHeight
        ) {
            val offset = (ChapterProvider.visibleHeight - textPage.height).toInt()
            pageOffset = min(0, offset)
            pageDelegate?.abortAnim()
        } else if (pageOffset > 0) {
            if (pageFactory.moveToPrev(true)) {
                pageOffset -= textPage.height.toInt()
            } else {
                pageOffset = 0
                pageDelegate?.abortAnim()
            }
        } else if (pageOffset < -textPage.height) {
            val height = textPage.height
            if (pageFactory.moveToNext(upContent = true)) {
                pageOffset += height.toInt()
            } else {
                pageOffset = -height.toInt()
                pageDelegate?.abortAnim()
            }
        }
        postInvalidate()
    }

    fun submitRenderTask() {
        renderThread.submit(renderRunnable)
    }

    private fun preRenderPage() {
        val view = this
        var invalidate = false
        pageFactory.run {
            if (hasPrev() && prevPage.render(view)) {
                invalidate = true
            }
            if (curPage.render(view)) {
                invalidate = true
            }
            if (hasNext() && nextPage.render(view) && callBack.isScroll) {
                invalidate = true
            }
            if (hasNextPlus() && nextPlusPage.render(view) && callBack.isScroll
                && relativeOffset(2) < ChapterProvider.visibleHeight
            ) {
                invalidate = true
            }
            if (invalidate) {
                postInvalidate()
                pageDelegate?.postInvalidate()
            }
        }
    }

    /**
     * 重置滚动位置
     */
    fun resetPageOffset() {
        pageOffset = 0
    }

    /**
     * 长按
     */
    fun longPress(
        x: Float,
        y: Float,
        select: (textPos: TextPos) -> Unit,
    ) {
        touch(x, y) { _, textPos, _, _, column ->
            when (column) {
                is SceneIllustrationColumn -> {
                    if (column.draft.frame is ReaderSceneDraft.Frame.Picture) {
                        (activity as? ReadBookActivity)?.onSceneDraftAction(column.draft.id, SceneDraftAction.PREVIEW)
                    }
                }
                is ImageColumn -> {
                    val saved = column.sceneIllustration
                    if (saved != null) (activity as? ReadBookActivity)?.onSavedScenePreview(saved)
                    else callBack.onImageLongPress(x, y, column.src)
                }
                is TextColumn -> {
                    if (!selectAble) return@touch
                    column.selected = true
                    select(textPos)
                }
                is TextHtmlColumn -> {
                    if (!selectAble) return@touch
                    column.selected = true
                    select(textPos)
                }
            }
        }
    }

    /**
     * 单击
     * @return true:已处理, false:未处理
     */
    @Suppress("UNUSED_ANONYMOUS_PARAMETER")
    fun click(x: Float, y: Float): Boolean {
        val currentTime = System.currentTimeMillis()
        val debounceClick = currentTime - lastClickTime < 300L //300毫秒防抖和双击
        lastClickTime = currentTime
        doubleClick = if (debounceClick) {
            !doubleClick
        } else {
            false
        }
        findTextHighlightNoteMarker(x, y)?.let { marker ->
            callBack.onTextHighlightClick(
                marker.bookmark,
                marker.anchorX,
                marker.anchorTop,
                marker.anchorBottom,
            )
            return true
        }
        var handled = false
        touch(x, y) { relativeOffset, textPos, textPage, textLine, column ->
            if (column is ImageColumn && column.sceneIllustration != null) return@touch
            val chapterPosition = (column as? TextBaseColumn)?.let {
                columnChapterPosition(textLine, it)
            }
            if (chapterPosition != null) {
                val highlight = textHighlights
                    .asSequence()
                    .filter {
                        highlightRange(textPage, it)?.let { range ->
                            chapterPosition >= range.start && chapterPosition < range.endExclusive
                        } == true
                    }
                    .maxByOrNull(Bookmark::time)
                if (highlight != null) {
                    callBack.onTextHighlightClick(
                        highlight,
                        x + callBack.imgBgPaddingStart,
                        textLine.lineTop + relativeOffset + callBack.headerHeight,
                        textLine.lineBottom + relativeOffset + callBack.headerHeight,
                    )
                    handled = true
                    return@touch
                }
            }
            when (column) {
                is ButtonColumn -> {
                    context.toastOnUi("Button Pressed!")
                    handled = true
                }

                is ReviewColumn -> {
                    context.toastOnUi("Button Pressed!")
                    handled = true
                }

                is SceneIllustrationColumn -> {
                    val action = column.actionAt(x, y - textLine.lineTop - relativeOffset)
                    if (action != null) {
                        (activity as? ReadBookActivity)?.onSceneDraftAction(column.draft.id, action)
                        handled = true
                    }
                }

                is ImageColumn -> when (AppConfig.clickImgWay) {
                    "1" -> { //预览图片
                        activity?.showDialogFragment(PhotoDialog(column.src, isBook = true))
                        handled = true
                    }
                    "2" -> { //兼容处理
                        if (!debounceClick) {
                            if (ReadBook.book?.isOnLineTxt == true) {
                                val click = column.click
                                val src = column.src
                                if (!click.isNullOrBlank()) {
                                    callBack.clickImg(click, src)
                                    handled = true
                                } else {
                                    handled = callBack.oldClickImg(src)
                                }
                            }
                        }
                    }
                    "3" -> { //关闭
                        handled = false
                    }
                    "4" -> { //双击
                        if (doubleClick) {
                            val click = column.click
                            if (!click.isNullOrBlank()) {
                                callBack.clickImg(click, column.src)
                                handled = true
                            }
                        } else {
                            handled = true
                        }
                    }
                    else -> { //默认点击
                        if (!debounceClick) {
                            val click = column.click
                            if (!click.isNullOrBlank()) {
                                callBack.clickImg(click, column.src)
                                handled = true
                            }
                        }
                    }
                }
                is TextHtmlColumn -> {
                    column.linkUrl?.let {
                        activity?.startActivity<OpenUrlConfirmActivity> {
                            putExtra("uri", it)
                        }
                        handled = true
                    }
                }
            }
            if (!handled && characterMarkSettings.opensPortrait && chapterPosition != null &&
                textPos.columnIndex in textLine.columns.indices
            ) {
                characterNames.characterAt(textPage.getTextChapter(), chapterPosition)?.let {
                    callBack.onCharacterNameClick(it, textPage.chapterIndex, textLine.sourceParagraphIndex)
                    handled = true
                }
            }
        }
        return handled
    }

    private fun findTextHighlightNoteMarker(x: Float, y: Float): TextHighlightNoteMarker? {
        var match: TextHighlightNoteMarker? = null
        var nearestDistance = Float.MAX_VALUE
        textHighlightNoteMarkers.forEach { marker ->
            if (!marker.hitRect.contains(x, y)) return@forEach
            val deltaX = x - marker.markerRect.centerX()
            val deltaY = y - marker.markerRect.centerY()
            val distance = deltaX * deltaX + deltaY * deltaY
            if (
                distance < nearestDistance ||
                distance == nearestDistance && marker.bookmark.time > (match?.bookmark?.time ?: 0L)
            ) {
                match = marker
                nearestDistance = distance
            }
        }
        return match
    }

    private fun columnChapterPosition(textLine: TextLine, target: TextBaseColumn): Int {
        var position = textLine.chapterPosition
        textLine.columns.forEach { column ->
            if (column === target) return position
            position += column.highlightTextLength()
        }
        return position
    }

    // Inline images/review icons occupy one UTF-16 placeholder in line.text as well.
    private fun BaseColumn.highlightTextLength(): Int = when (this) {
        is TextBaseColumn -> charData.length
        is ImageColumn, is ReviewColumn -> 1
        else -> 0
    }

    /**
     * 选择文字
     */
    fun selectText(
        x: Float,
        y: Float,
        select: (textPos: TextPos) -> Unit,
    ) {
        touchRough(x, y) { _, textPos, _, _, column ->
            if (column is TextBaseColumn) {
                column.selected = true
                select(textPos)
            }
        }
    }

    /**
     * 开始选择符移动
     */
    fun selectStartMove(x: Float, y: Float) {
        touchRough(x, y) { _, textPos, _, _, _ ->
            if (selectStart.compare(textPos) == 0) {
                return@touchRough
            }
            if (textPos.compare(selectEnd) <= 0) {
                selectStartMoveIndex(textPos)
            } else {
                touchRough(x - 2 * cursorWidth, y) { _, textPos, _, _, _ ->
                    if (textPos.compare(selectEnd) > 0) {
                        reverseStartCursor = true
                        reverseEndCursor = false
                        selectEnd.columnIndex++
                        selectStartMoveIndex(selectEnd)
                        selectEndMoveIndex(textPos)
                    }
                }
            }
        }
    }

    /**
     * 结束选择符移动
     */
    fun selectEndMove(x: Float, y: Float) {
        touchRough(x, y) { _, textPos, _, _, _ ->
            if (textPos.compare(selectEnd) == 0) {
                return@touchRough
            }
            if (textPos.compare(selectStart) >= 0) {
                selectEndMoveIndex(textPos)
            } else {
                touchRough(x + 2 * cursorWidth, y) { _, textPos, _, _, _ ->
                    if (textPos.compare(selectStart) < 0) {
                        reverseEndCursor = true
                        reverseStartCursor = false
                        selectStart.columnIndex--
                        selectEndMoveIndex(selectStart)
                        selectStartMoveIndex(textPos)
                    }
                }
            }
        }
    }

    /**
     * 触碰位置信息
     * @param touched 回调
     */
    private fun touch(
        x: Float,
        y: Float,
        touched: (
            relativeOffset: Float,
            textPos: TextPos,
            textPage: TextPage,
            textLine: TextLine,
            column: BaseColumn
        ) -> Unit
    ) {
        if (!visibleRect.contains(x, y)) return
        var relativeOffset: Float
        for (relativePos in 0..2) {
            relativeOffset = relativeOffset(relativePos)
            if (relativePos > 0) {
                //滚动翻页
                if (!callBack.isScroll) return
                if (relativeOffset >= ChapterProvider.visibleHeight) return
            }
            val textPage = relativePage(relativePos)
            for ((lineIndex, textLine) in textPage.lines.withIndex()) {
                if (!textLine.isTouchY(y, relativeOffset)) continue
                val textX = sourceTextX(textLine, x) ?: return
                if (textLine.isTouch(textX, y, relativeOffset)) {
                    for ((charIndex, textColumn) in textLine.columns.withIndex()) {
                        if (textColumn.isTouch(textX)) {
                            touched.invoke(
                                relativeOffset,
                                TextPos(relativePos, lineIndex, charIndex),
                                textPage, textLine, textColumn
                            )
                            return
                        }
                    }
                    return
                }
            }
        }
    }

    /**
     * 触碰位置信息
     * 文本选择专用
     * @param touched 回调
     */
    private fun touchRough(
        x: Float,
        y: Float,
        touched: (
            relativeOffset: Float,
            textPos: TextPos,
            textPage: TextPage,
            textLine: TextLine,
            column: BaseColumn
        ) -> Unit
    ) {
        var relativeOffset: Float
        for (relativePos in 0..2) {
            relativeOffset = relativeOffset(relativePos)
            if (relativePos > 0) {
                //滚动翻页
                if (!callBack.isScroll) return
                if (relativeOffset >= ChapterProvider.visibleHeight) return
            }
            val textPage = relativePage(relativePos)
            for (lineIndex in textPage.lines.indices) {
                val textLine = textPage.getLine(lineIndex)
                if (textLine.isTouchY(y, relativeOffset)) {
                    if (textPage.doublePage) {
                        val halfWidth = width / 2
                        if (textLine.isLeftLine && x > halfWidth) {
                            continue
                        }
                        if (!textLine.isLeftLine && x < halfWidth) {
                            continue
                        }
                    }
                    val columns = textLine.columns
                    val textX = sourceTextX(textLine, x, snapSpacerToPrevious = true)
                        ?: continue
                    for (charIndex in columns.indices) {
                        val textColumn = columns[charIndex]
                        if (textColumn.isTouch(textX)) {
                            touched.invoke(
                                relativeOffset,
                                TextPos(relativePos, lineIndex, charIndex),
                                textPage, textLine, textColumn
                            )
                            return
                        }
                    }
                    val isLast = columns.first().start < textX
                    val charIndex = if (isLast) columns.lastIndex + 1 else -1
                    val textColumn = if (isLast) columns.last() else columns.first()
                    touched.invoke(
                        relativeOffset,
                        TextPos(relativePos, lineIndex, charIndex),
                        textPage, textLine, textColumn
                    )
                    return
                }
            }
        }
    }

    private fun sourceTextX(
        line: TextLine,
        visualX: Float,
        snapSpacerToPrevious: Boolean = false,
    ): Float? {
        var inlineOffset = 0f
        textHighlightNoteSpacerPositions(line).forEach { spacerX ->
            val spacerStart = spacerX + inlineOffset
            val spacerEnd = spacerStart + textHighlightNoteSpacerWidthPx
            when {
                visualX < spacerStart -> return visualX - inlineOffset
                visualX <= spacerEnd -> {
                    return if (snapSpacerToPrevious) spacerX - 0.5f else null
                }
            }
            inlineOffset += textHighlightNoteSpacerWidthPx
        }
        return visualX - inlineOffset
    }

    private fun decoratedTextX(
        line: TextLine,
        sourceX: Float,
        includeSpacerAtPosition: Boolean,
    ): Float {
        val spacerCount = textHighlightNoteSpacerPositions(line).count { spacerX ->
            spacerX < sourceX || includeSpacerAtPosition && spacerX == sourceX
        }
        return sourceX + spacerCount * textHighlightNoteSpacerWidthPx
    }

    fun getCurVisiblePage(): TextPage {
        val visiblePage = TextPage()
        var relativeOffset: Float
        for (relativePos in 0..2) {
            relativeOffset = relativeOffset(relativePos)
            if (relativePos > 0) {
                //滚动翻页
                if (!callBack.isScroll) break
                if (relativeOffset >= ChapterProvider.visibleHeight) break
            }
            val textPage = relativePage(relativePos)
            val lines = textPage.lines
            for (i in lines.indices) {
                val textLine = lines[i]
                if (textLine.isVisible(relativeOffset)) {
                    val visibleLine = textLine.copy().apply {
                        lineTop += relativeOffset
                        lineBottom += relativeOffset
                    }
                    visiblePage.addLine(visibleLine)
                }
            }
        }
        return visiblePage
    }

    fun getReadAloudPos(): Pair<Int, TextLine>? {
        var relativeOffset: Float
        for (relativePos in 0..2) {
            relativeOffset = relativeOffset(relativePos)
            if (relativePos > 0) {
                //滚动翻页
                if (!callBack.isScroll) break
                if (relativeOffset >= ChapterProvider.visibleHeight) break
            }
            val textPage = relativePage(relativePos)
            val lines = textPage.lines
            for (i in lines.indices) {
                val textLine = lines[i]
                if (textLine.isVisible(relativeOffset)) {
                    val visibleLine = textLine.copy().apply {
                        lineTop += relativeOffset
                        lineBottom += relativeOffset
                    }
                    return textPage.chapterIndex to visibleLine
                }
            }
        }
        return null
    }

    /**
     * 选择开始文字
     */
    fun selectStartMoveIndex(
        relativePagePos: Int,
        lineIndex: Int,
        charIndex: Int,
    ) {
        selectStart.relativePagePos = relativePagePos
        selectStart.lineIndex = lineIndex
        selectStart.columnIndex = max(0, charIndex)
        if (selectionPages != null) {
            refreshSelectionHandles()
            upSelectChars()
            return
        }
        val textLine = relativePage(relativePagePos).getLine(lineIndex)
        val textColumn = textLine.getColumn(charIndex)
        val sourceX = if (charIndex < textLine.columns.size) {
            textColumn.start
        } else {
            textColumn.end
        }
        upSelectedStart(
            decoratedTextX(
                line = textLine,
                sourceX = sourceX,
                includeSpacerAtPosition = true,
            ),
            textLine.lineBottom + relativeOffset(relativePagePos),
            textLine.lineTop + relativeOffset(relativePagePos)
        )
        upSelectChars()
    }

    fun selectStartMoveIndex(textPos: TextPos) = textPos.run {
        selectStartMoveIndex(relativePagePos, lineIndex, columnIndex)
    }

    /**
     * 选择结束文字
     */
    fun selectEndMoveIndex(
        relativePage: Int,
        lineIndex: Int,
        charIndex: Int,
    ) {
        selectEnd.relativePagePos = relativePage
        selectEnd.lineIndex = lineIndex
        val textLine = relativePage(relativePage).getLine(lineIndex)
        selectEnd.columnIndex = min(charIndex, textLine.columns.lastIndex)
        if (selectionPages != null) {
            refreshSelectionHandles()
            upSelectChars()
            return
        }
        val textColumn = textLine.getColumn(charIndex)
        val sourceX = if (charIndex > -1) textColumn.end else textColumn.start
        upSelectedEnd(
            decoratedTextX(
                line = textLine,
                sourceX = sourceX,
                includeSpacerAtPosition = false,
            ),
            textLine.lineBottom + relativeOffset(relativePage)
        )
        upSelectChars()
    }

    fun selectEndMoveIndex(textPos: TextPos) = textPos.run {
        selectEndMoveIndex(relativePagePos, lineIndex, columnIndex)
    }

    internal val hasRetainedSelection get() = selectionPages != null

    internal fun selectionEdge(y: Float, edgeSize: Float): Int = when {
        y >= visibleRect.bottom - edgeSize -> 1
        y <= visibleRect.top + edgeSize -> -1
        else -> 0
    }

    internal fun retainSelectionViewport(): Boolean {
        if (!selectStart.isSelected() || !selectEnd.isSelected() || !textPage.isCompleted) return false
        val pages = selectionPages ?: NativeSelectionPages(textPage).also { selectionPages = it }
        for (relative in -1..2) {
            val page = relativePage(relative)
            if (page.isCompleted && !page.isMsgPage) pages.remember(relative, page)
        }
        return true
    }

    internal fun extendSelectionToPage(direction: Int, movingStart: Boolean, x: Float): Boolean? {
        if (!retainSelectionViewport()) return null
        val page = selectionPages?.page(direction) ?: return null
        val target = edgeSelectionPosition(page, direction, direction, onlyVisible = false, x = x)
        selectionTurn = SelectionTurn(selectStart.copy(), selectEnd.copy(), reverseStartCursor, reverseEndCursor)
        return if (target != null) moveSelectionEndpoint(target, movingStart) else movingStart
    }

    internal fun finishSelectionTurn(moved: Boolean) {
        val turn = selectionTurn
        selectionTurn = null
        if (!moved && turn != null) {
            selectStart.upData(turn.start)
            selectEnd.upData(turn.end)
            reverseStartCursor = turn.reverseStart
            reverseEndCursor = turn.reverseEnd
            upSelectChars()
        }
        refreshSelectionHandles()
    }

    internal fun extendSelectionToVisibleEdge(direction: Int, movingStart: Boolean, x: Float): Boolean {
        val target = visibleSelectionEdge(direction, x) ?: return movingStart
        return moveSelectionEndpoint(target, movingStart)
    }

    private fun moveSelectionEndpoint(target: TextPos, movingStart: Boolean): Boolean {
        val fixed = (if (movingStart) selectEnd else selectStart).copy()
        val start = target.compare(fixed).let { it < 0 || it == 0 && movingStart }
        if (start == movingStart && target == (if (start) selectStart else selectEnd)) {
            refreshSelectionHandles()
            return start
        }
        val physicalStart = if (movingStart) !reverseEndCursor else reverseStartCursor
        reverseStartCursor = physicalStart && !start
        reverseEndCursor = !physicalStart && start
        selectStart.upData(if (start) target else fixed)
        selectEnd.upData(if (start) fixed else target)
        refreshSelectionHandles()
        upSelectChars()
        return start
    }

    private fun edgeSelectionPosition(
        page: TextPage,
        relative: Int,
        direction: Int,
        onlyVisible: Boolean,
        x: Float? = null,
    ): TextPos? {
        val indices = if (direction > 0) page.lines.indices.reversed() else page.lines.indices
        val offset = if (onlyVisible) relativeOffset(relative) else 0f
        for (index in indices) {
            val line = page.lines[index]
            if (onlyVisible && (line.lineTop + offset >= visibleRect.bottom || line.lineBottom + offset <= visibleRect.top)) continue
            if (x != null && page.doublePage && line.isLeftLine != (x < width / 2)) continue
            if (x != null) {
                val textX = sourceTextX(line, x, snapSpacerToPrevious = true) ?: x
                val nearest = line.columns.asSequence().withIndex()
                    .filter { it.value is TextBaseColumn }.minByOrNull { (_, column) ->
                    maxOf(column.start - textX, textX - column.end, 0f)
                }
                if (nearest != null) return TextPos(relative, index, nearest.index)
                continue
            }
            val column = if (direction > 0) line.columns.indexOfLast { it is TextBaseColumn }
            else line.columns.indexOfFirst { it is TextBaseColumn }
            if (column >= 0) return TextPos(relative, index, column)
        }
        return null
    }

    private fun visibleSelectionEdge(direction: Int, x: Float? = null): TextPos? {
        val last = if (callBack.isScroll) 2 else 0
        val pages = if (direction > 0) last downTo 0 else 0..last
        return pages.firstNotNullOfOrNull { relative ->
            edgeSelectionPosition(relativePage(relative), relative, direction, onlyVisible = true, x = x)
        }
    }

    internal fun refreshSelectionHandles() {
        if (selectionPages == null) return
        fun displayPosition(point: TextPos, direction: Int): TextPos? {
            val maxVisiblePage = if (callBack.isScroll) 2 else 0
            val line = if (point.relativePagePos in 0..maxVisiblePage) {
                relativePage(point.relativePagePos).lines.getOrNull(point.lineIndex)
            } else null
            if (line != null) {
                val offset = relativeOffset(point.relativePagePos)
                if (line.lineTop + offset < visibleRect.bottom && line.lineBottom + offset > visibleRect.top) return point
            }
            return visibleSelectionEdge(direction)?.takeIf { it.compare(selectStart) >= 0 && it.compare(selectEnd) <= 0 }
        }
        displayPosition(selectStart, -1)?.let { point ->
            val line = relativePage(point.relativePagePos).getLine(point.lineIndex)
            val column = line.getColumn(point.columnIndex)
            val x = if (point.columnIndex < line.columns.size) column.start else column.end
            val offset = relativeOffset(point.relativePagePos)
            upSelectedStart(decoratedTextX(line, x, true), line.lineBottom + offset, line.lineTop + offset)
        }
        displayPosition(selectEnd, 1)?.let { point ->
            val line = relativePage(point.relativePagePos).getLine(point.lineIndex)
            val column = line.getColumn(point.columnIndex)
            val x = if (point.columnIndex >= 0) column.end else column.start
            upSelectedEnd(decoratedTextX(line, x, false), line.lineBottom + relativeOffset(point.relativePagePos))
        }
    }

    private fun upSelectChars() {
        if (!selectStart.isSelected() && !selectEnd.isSelected()) {
            return
        }
        val first = if (selectionPages != null && !callBack.isScroll) -1 else 0
        val last = if (callBack.isScroll) 2 else if (selectionPages != null) 1 else 0
        val textPos = TextPos(0, 0, 0)
        for (relativePos in first..last) {
            textPos.relativePagePos = relativePos
            val textPage = relativePage(relativePos)
            for ((lineIndex, textLine) in textPage.lines.withIndex()) {
                textPos.lineIndex = lineIndex
                for ((charIndex, column) in textLine.columns.withIndex()) {
                    textPos.columnIndex = charIndex
                    if (column is TextBaseColumn) {
                        val compareStart = textPos.compare(selectStart)
                        val compareEnd = textPos.compare(selectEnd)
                        column.selected = compareStart >= 0 && compareEnd <= 0
                        column.isSearchResult =
                            column.selected && callBack.isSelectingSearchResult
                        if (column.isSearchResult) {
                            textPage.searchResult.add(column)
                        }
                    }
                }
            }
        }
        postInvalidate()
    }

    private fun upSelectedStart(x: Float, y: Float, top: Float) {
        callBack.run {
            upSelectedStart(x + imgBgPaddingStart, y + headerHeight, top + headerHeight)
        }
    }

    private fun upSelectedEnd(x: Float, y: Float) {
        callBack.run {
            upSelectedEnd(x + imgBgPaddingStart, y + headerHeight)
        }
    }

    fun resetReverseCursor() {
        reverseStartCursor = false
        reverseEndCursor = false
    }

    fun cancelSelect(clearSearchResult: Boolean = false) {
        fun clearPage(textPage: TextPage) {
            textPage.lines.forEach { textLine ->
                textLine.columns.forEach {
                    if (it is TextBaseColumn) {
                        it.selected = false
                        if (clearSearchResult) {
                            it.isSearchResult = false
                            textPage.searchResult.remove(it)
                        }
                    }
                }
            }
        }
        selectionPages?.forEach(::clearPage)
        selectionPages = null
        selectionTurn = null
        val last = if (callBack.isScroll) 2 else 0
        for (relativePos in 0..last) clearPage(relativePage(relativePos))
        selectStart.reset()
        selectEnd.reset()
        postInvalidate()
        callBack.onCancelSelect()
    }

    fun getSelectedText(): String {
        val textPos = TextPos(0, 0, 0)
        val builder = StringBuilder()
        for (relativePos in selectStart.relativePagePos..selectEnd.relativePagePos) {
            val textPage = selectionPage(relativePos)
            textPos.relativePagePos = relativePos
            textPage.lines.forEachIndexed { lineIndex, textLine ->
                textPos.lineIndex = lineIndex
                textLine.columns.forEachIndexed { charIndex, column ->
                    textPos.columnIndex = charIndex
                    val compareStart = textPos.compare(selectStart)
                    val compareEnd = textPos.compare(selectEnd)
                    if (column is TextBaseColumn) {
                        when {
                            compareStart == -1 -> if (
                                selectStart.columnIndex == textLine.columns.size
                                && charIndex == textLine.columns.lastIndex
                            ) {
                                builder.append("\n")
                            }

                            compareEnd == 1 -> if (selectEnd.columnIndex == -1 && charIndex == 0) {
                                builder.append("\n")
                            }

                            compareStart >= 0 && compareEnd <= 0 -> {
                                builder.append(column.charData)
                                if (
                                    textLine.isParagraphEnd
                                    && charIndex == textLine.columns.lastIndex
                                    && compareEnd != 0
                                ) {
                                    builder.append("\n")
                                }
                            }
                        }
                    }
                }
            }
        }
        return builder.toString()
    }

    fun bookmarkSelection(): ReaderSelection {
        val page = selectionPage(selectStart.relativePagePos)
        val chapter = page.getTextChapter()
        return ReaderSelection(
            chapterIndex = page.chapterIndex,
            chapterPosition = chapter.getReadLength(page.index) +
                    page.getPosByLineColumn(selectStart.lineIndex, selectStart.columnIndex),
            chapterTitle = chapter.title,
            text = getSelectedText(),
        )
    }

    fun highlightSelection(): ReaderSelection? {
        if (!selectStart.isSelected() || !selectEnd.isSelected()) return null
        val startPage = selectionPage(selectStart.relativePagePos)
        val endPage = selectionPage(selectEnd.relativePagePos)
        val startPosition = selectionChapterPosition(startPage, selectStart, includeColumnEnd = false)
        val endPosition = selectionChapterPosition(endPage, selectEnd, includeColumnEnd = true)
        if (
            endPage.chapterIndex < startPage.chapterIndex ||
            endPage.chapterIndex == startPage.chapterIndex && endPosition <= startPosition
        ) {
            return null
        }
        return ReaderSelection(
            chapterIndex = startPage.chapterIndex,
            chapterPosition = startPosition,
            chapterTitle = startPage.getTextChapter().title,
            text = getSelectedText(),
            endChapterIndex = endPage.chapterIndex,
            endChapterPosition = endPosition,
        )
    }

    private fun selectionChapterPosition(
        page: TextPage,
        textPos: TextPos,
        includeColumnEnd: Boolean,
    ): Int {
        val line = page.getLine(textPos.lineIndex)
        val targetIndex = textPos.columnIndex.coerceIn(0, line.columns.lastIndex)
        var position = line.chapterPosition
        line.columns.forEachIndexed { index, column ->
            if (index == targetIndex) {
                if (includeColumnEnd) {
                    position += column.highlightTextLength()
                }
                return position
            }
            position += column.highlightTextLength()
        }
        return position
    }

    private fun relativeOffset(relativePos: Int): Float {
        return when (relativePos) {
            0 -> pageOffset.toFloat()
            1 -> pageOffset + textPage.height
            else -> pageOffset + textPage.height + pageFactory.nextPage.height
        }
    }

    fun relativePage(relativePos: Int): TextPage {
        return when (relativePos) {
            -1 -> pageFactory.prevPage
            0 -> textPage
            1 -> pageFactory.nextPage
            else -> pageFactory.nextPlusPage
        }
    }

    internal fun selectionPage(relativePos: Int): TextPage =
        selectionPages?.page(relativePos) ?: relativePage(relativePos)

    internal fun selectionChapter(index: Int) =
        selectionPages?.find { it.chapterIndex == index }?.getTextChapter()

    fun setAutoPager(autoPager: AutoPager?) {
        this.autoPager = autoPager
    }

    fun setIsScroll(value: Boolean) {
        isScroll = value
    }

    override fun canScrollVertically(direction: Int): Boolean {
        return callBack.isScroll && pageFactory.hasNext()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                longScreenshot = true
                scrollY = 0
            }

            MotionEvent.ACTION_UP -> {
                longScreenshot = false
                scrollY = 0
            }
        }
        return callBack.onLongScreenshotTouchEvent(event)
    }

    companion object {
        internal fun selectionHighlightColor(context: Context): Int =
            ColorUtils.withAlpha(ReadDrawerStyle.indicatorColor(context), SELECTION_OVERLAY_ALPHA)

        private val renderThread by lazy {
            Executors.newSingleThreadExecutor {
                Thread(it, "TextPageRender")
            }
        }
        private const val SELECTION_OVERLAY_ALPHA = 0.20f
        private const val NOTE_MARKER_SIZE_DP = ReadNoteMarkerStyle.SIZE_DP
        private const val NOTE_MARKER_GAP_DP = ReadNoteMarkerStyle.GAP_DP
        private const val NOTE_MARKER_TRAILING_GAP_DP = ReadNoteMarkerStyle.TRAILING_GAP_DP
        private const val NOTE_MARKER_TOUCH_SIZE_DP = ReadNoteMarkerStyle.TOUCH_SIZE_DP
        private val cursorWidth = 24.dpToPx()
    }

    private data class TextHighlightEndpoint(
        val line: TextLine,
        val x: Float,
    )

    private data class TextHighlightNoteMarker(
        val bookmark: Bookmark,
        val markerRect: RectF,
        val hitRect: RectF,
        val anchorX: Float,
        val anchorTop: Float,
        val anchorBottom: Float,
    )

    interface CallBack {
        val headerHeight: Int
        val imgBgPaddingStart: Int
        val pageFactory: TextPageFactory
        val pageDelegate: PageDelegate?
        val isScroll: Boolean
        var isSelectingSearchResult: Boolean
        fun upSelectedStart(x: Float, y: Float, top: Float)
        fun upSelectedEnd(x: Float, y: Float)
        fun onImageLongPress(x: Float, y: Float, src: String)
        fun onCancelSelect()
        fun onLongScreenshotTouchEvent(event: MotionEvent): Boolean
        fun oldClickImg(src: String): Boolean
        fun clickImg(click: String, src: String)
        fun onCharacterNameClick(characterId: Long, chapterIndex: Int, paragraphIndex: Int)
        fun onTextHighlightClick(
            bookmark: Bookmark,
            anchorX: Float,
            top: Float,
            bottom: Float,
        )
    }
}
