package io.legado.app.ui.book.read.page.provider

import android.graphics.Paint
import android.text.Layout
import android.text.Spanned
import android.text.SpannableString
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.ImageSpan
import android.text.style.RelativeSizeSpan
import android.text.style.ReplacementSpan
import android.text.style.URLSpan
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.PageAnim
import io.legado.app.data.entities.Book
import io.legado.app.help.book.isEpub
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.BookContent
import io.legado.app.help.ai.AiPurifyChapterPatch
import io.legado.app.help.ai.AiPurifyChapterSlice
import io.legado.app.help.book.ContentPositionMap
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.getBookSource
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ParagraphCommentIconSettings
import io.legado.app.help.config.ParagraphCommentIconSource
import io.legado.app.model.ParagraphCommentIcon
import io.legado.app.model.ParagraphCommentIconParser
import io.legado.app.model.ParagraphCommentIconRenderer
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.ImageProvider
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextPage
import io.legado.app.ui.book.read.page.entities.column.ImageColumn
import io.legado.app.ui.book.read.page.entities.column.SceneIllustrationColumn
import io.legado.app.help.book.ReaderSceneDrafts
import io.legado.app.help.book.ReaderScenePreferences
import io.legado.app.ui.book.read.readerSceneGap
import io.legado.app.help.book.ReaderSceneIllustrations
import io.legado.app.ui.book.read.page.entities.column.TextColumn
import io.legado.app.utils.dpToPx
import io.legado.app.utils.fastSum
import io.legado.app.utils.getTextWidthsCompat
import io.legado.app.utils.splitNotBlank
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import android.util.Size
import android.util.SparseArray
import androidx.core.text.HtmlCompat
import io.legado.app.data.appDb
import io.legado.app.ui.book.read.page.entities.TextLine.Companion.atLeastApi28
import io.legado.app.ui.book.read.page.entities.column.TextHtmlColumn
import io.legado.app.ui.book.read.page.provider.ChapterProvider.srcReplaceStr
import io.legado.app.ui.book.read.page.provider.ChapterProvider.srcReplaceChar
import io.legado.app.ui.book.read.page.provider.ChapterProvider.srcReplacementChar
import io.legado.app.utils.StringUtils
import androidx.core.text.parseAsHtml
import androidx.core.util.component1
import androidx.core.util.component2
import io.legado.app.help.TextViewTagHandler
import io.legado.app.help.TextViewTagHandler.Companion.HR_PLACE_CHAR
import io.legado.app.help.TextViewTagHandler.Companion.HR_PLACE_STR
import io.legado.app.model.analyzeRule.AnalyzeUrl.Companion.paramPattern
import io.legado.app.ui.book.read.page.entities.column.BaseColumn
import io.legado.app.ui.book.read.page.entities.column.TextBaseColumn
import io.legado.app.ui.book.read.page.provider.ChapterProvider.reviewChar
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject

/** Measures a display-only image slot without changing its source character range. */
private class ParagraphIconWidthSpan(private val width: Int) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int = width

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float,
                      top: Int, y: Int, bottom: Int, paint: Paint) = Unit
}

private data class InlineImage(val src: String, val click: String?, val icon: ParagraphCommentIcon?)

class TextChapterLayout(
    scope: CoroutineScope,
    private val textChapter: TextChapter,
    private val textPages: ArrayList<TextPage>,
    private val book: Book,
    private val bookContent: BookContent,
) {

    @Volatile
    private var listener: LayoutProgressListener? = textChapter

    private val paddingLeft = ChapterProvider.paddingLeft
    private val paddingRight = ChapterProvider.paddingRight
    private val paddingTop = ChapterProvider.paddingTop

    private val titlePaint = ChapterProvider.titlePaint

    private val contentPaint = ChapterProvider.contentPaint
    private val reviewCharWidth by lazy { contentPaint.measureText(srcReplaceStr) * 1.5556f }
    private val paragraphIconConfig = ParagraphCommentIconSettings.load()
    private val paragraphIcons = HashMap<String, ParagraphCommentIcon?>()

    private suspend fun paragraphIcon(src: String): ParagraphCommentIcon? {
        if (paragraphIconConfig.source == ParagraphCommentIconSource.ORIGINAL) return null
        if (!paragraphIcons.containsKey(src)) {
            paragraphIcons[src] = ParagraphCommentIconParser.displayText(src) {
                ImageProvider.cacheImage(book, src, ReadBook.bookSource)
            }?.let { label ->
                // Check the selected template on the layout worker before reserving a custom
                // slot. A failed render then follows the source image's normal layout and cache.
                val textColor = contentPaint.color
                val color = paragraphIconConfig.color(ReadBookConfig.isNightTheme, textColor)
                val width = paragraphIconWidth(contentPaint)
                val height = ParagraphCommentIconRenderer.heightInLine(width, contentPaintTextHeight)
                ParagraphCommentIconRenderer.bitmap(paragraphIconConfig, label, color, width.roundToInt(), height.roundToInt(), textColor)
                    ?.let { ParagraphCommentIcon(label, paragraphIconConfig) }
            }
        }
        return paragraphIcons[src]
    }

    private fun paragraphIconWidth(paint: Paint): Float =
        paint.measureText(srcReplaceStr) * 1.5556f * paragraphIconConfig.size / 100f
    private val contentPaintTextHeight = ChapterProvider.contentPaintTextHeight
    private val contentPaintFontMetrics = ChapterProvider.contentPaintFontMetrics

    private val titleTopSpacing = ChapterProvider.titleTopSpacing
    private val titleBottomSpacing = ChapterProvider.titleBottomSpacing
    private val lineSpacingExtra = ChapterProvider.lineSpacingExtra
    private val titleLineSpacingExtra = ChapterProvider.titleLineSpacingExtra
    private val paragraphSpacing = ChapterProvider.paragraphSpacing

    private val visibleHeight = ChapterProvider.visibleHeight
    private val visibleWidth = ChapterProvider.visibleWidth

    private val viewWidth = ChapterProvider.viewWidth
    private val doublePage = ChapterProvider.doublePage
    private val indentCharWidth = ChapterProvider.indentCharWidth
    private val stringBuilder = StringBuilder()
    private var sourceParagraphIndex = -1

    private val paragraphIndent = ReadBookConfig.paragraphIndent
    private val titleMode = ReadBookConfig.titleMode
    private val useZhLayout = ReadBookConfig.useZhLayout
    private val isMiddleTitle = ReadBookConfig.isMiddleTitle
    private val textFullJustify = ReadBookConfig.textFullJustify
    private val adaptSpecialStyle = AppConfig.adaptSpecialStyle
    private val pageAnim = book.getPageAnim()
    private val highlightMatcher = ReadBook.highlightMatcher(book.bookUrl)
    // init 会立即启动后台排版，所需缓存必须在启动任务前完成初始化。
    private val nineSliceDimensions = mutableMapOf<String, Pair<Int, Int>?>()
    private val startupTiming = if (book.isEpub) io.legado.app.ui.book.read.epub.EpubStartupTiming("native-${textChapter.position}") else null

    private var pendingTextPage = TextPage()

    private val bookChapter inline get() = textChapter.chapter
    private val displayTitle inline get() = textChapter.title
    private val chaptersSize inline get() = textChapter.chaptersSize

    private var durY = 0f
    private var absStartX = paddingLeft
    private var floatArray = FloatArray(128)

    private var isCompleted = false
    private lateinit var highlightPositions: NativeHighlightPositionMap.Builder
    private lateinit var highlightParagraphs: List<HighlightParagraph>
    private var highlightDisplayLength = 0
    private var highlightBodyStart: Int? = null
    private val job: Coroutine<*>

    var exception: Throwable? = null

    var channel = Channel<TextPage>(Channel.UNLIMITED)


    init {
        job = Coroutine.async(
            scope,
            start = CoroutineStart.LAZY,
            executeContext = IO
        ) {
            launch {
                val bookSource = book.getBookSource() ?: return@launch
                BookHelp.saveImages(bookSource, book, bookChapter, bookContent.toString())
            }
            getTextChapter(book, bookChapter, displayTitle, bookContent)
        }.onError {
            exception = it
            onException(it)
        }.onCancel {
            channel.cancel()
        }.onFinally {
            isCompleted = true
        }
        job.start()
    }

    fun cancel() {
        job.cancel()
        listener = null
    }

    private fun onPageCompleted() {
        val textPage = pendingTextPage
        if (!shouldCommitPendingTextPage(textPage.lineSize)) return
        textPage.index = textPages.size
        textPage.chapterIndex = bookChapter.index
        textPage.chapterSize = chaptersSize
        textPage.title = displayTitle
        textPage.doublePage = doublePage
        textPage.paddingTop = paddingTop
        textPage.isCompleted = true
        textPage.textChapter = textChapter
        textPage.upLinesPosition()
        textPage.upRenderHeight()
        // A long title may publish a page before body layout has started.
        textChapter.highlightPositionMap = highlightPositions.snapshot(highlightBodyStart ?: highlightDisplayLength)
        textPages.add(textPage)
        channel.trySend(textPage)
        try {
            listener?.onLayoutPageCompleted(textPages.lastIndex, textPage)
        } catch (e: Exception) {
            e.printStackTrace()
            AppLog.put("调用布局进度监听回调出错\n${e.localizedMessage}", e)
        }
    }

    private fun onCompleted() {
        try {
            listener?.onLayoutCompleted()
        } catch (e: Exception) {
            e.printStackTrace()
            AppLog.put("调用布局进度监听回调出错\n${e.localizedMessage}", e)
        } finally {
            listener = null
            // Consumers may immediately publish the chapter after observing channel closure.
            // Its completed state must already be visible, or the EPUB renderer can wait forever.
            channel.close()
        }
    }

    private fun onException(e: Throwable) {
        channel.close(e)
        if (e is CancellationException) {
            listener = null
            return
        }
        try {
            listener?.onLayoutException(e)
        } catch (e: Exception) {
            e.printStackTrace()
            AppLog.put("调用布局进度监听回调出错\n${e.localizedMessage}", e)
        } finally {
            listener = null
        }
    }

    /**
     * 获取拆分完的章节数据
     */
    private suspend fun getTextChapter(
        book: Book,
        bookChapter: BookChapter,
        displayTitle: String,
        bookContent: BookContent,
    ) {
        startupTiming?.mark("layout-start")
        val contents = bookContent.textList
        prepareHighlightPositions(displayTitle, contents)
        val imageStyle = book.getImageStyle()
        val isSingleImageStyle = imageStyle.equals(Book.imgStyleSingle, true)

        if (titleMode != 2 || bookChapter.isVolume || contents.isEmpty()) {
            var firstLine = true
            val segmentType = ReadBookConfig.titleSegType
            val titleSegments = displayTitle.splitNotBlank("\n").flatMapIndexed { index, title ->
                val lineType = if (index > 0 && segmentType == ReadTitleSegmentType.CHAPTER_NUMBER) {
                    ReadTitleSegmentType.NONE
                } else {
                    segmentType
                }
                ReadTitleStyleParser.parse(
                    title,
                    lineType,
                    ReadBookConfig.titleSegDistance,
                    ReadBookConfig.titleSegFlag,
                    ReadBookConfig.titleSegScaling,
                )
            }
            //标题非隐藏
            var titleSourceCursor = 0
            titleSegments.forEachIndexed { segmentIndex, segment ->
                val text = segment.text
                val titleSourceStart = displayTitle.indexOf(text, titleSourceCursor)
                check(titleSourceStart >= 0) { "Title segment must belong to its source title" }
                titleSourceCursor = titleSourceStart + text.length
                val titlePositions = HighlightTextPositions().apply {
                    add(text.length, titleSourceStart, titleSourceCursor)
                }
                val segmentPaint: TextPaint
                val segmentMetrics: Paint.FontMetrics
                val segmentHeight: Float
                if (segment.main) {
                    // MD3 主标题沿用正文排版的有效字高；bottom - top 会额外增加字体留白，
                    // 在页底对齐开启时表现为标题和首段下移、后续正文逐步压缩。
                    segmentPaint = titlePaint
                    segmentMetrics = ChapterProvider.titlePaintFontMetrics
                    segmentHeight = ChapterProvider.titlePaintTextHeight
                } else {
                    segmentPaint = TextPaint(titlePaint).apply {
                        textSize = titlePaint.textSize * segment.scale
                    }
                    segmentMetrics = segmentPaint.fontMetrics
                    segmentHeight = segmentMetrics.bottom - segmentMetrics.top
                }
                val firstSegmentLine = pendingTextPage.lines.size
                val images = SparseArray<InlineImage>(1)
                val titleImg = if (firstLine) {
                    firstLine = false
                    bookChapter.imgUrl
                } else {
                    null
                }
                val imgText = if (titleImg.isNullOrEmpty()) {
                    null
                } else {
                    val urlMatcher = paramPattern.matcher(titleImg)
                    var click: String? = null
                    var style: String? = null
                    val paragraphIcon = paragraphIcon(titleImg)
                    var imgSize = if (paragraphIcon != null) Size(54, 39)
                        else ImageProvider.getImageSize(book, titleImg, ReadBook.bookSource)
                    if (urlMatcher.find()) {
                        var width: String? = null
                        val urlOptionStr = titleImg.substring(urlMatcher.end())
                        GSON.fromJsonObject<Map<String, String>>(urlOptionStr).getOrNull()
                            ?.let { map ->
                                map.forEach { (key, value) ->
                                    when (key) {
                                        "style" -> style = value
                                        "width" -> width = value
                                        "click" -> click = value
                                    }
                                }
                            }
                        width?.let {
                            if (width.endsWith("%")) {
                                width.dropLast(1).toIntOrNull()?.let { percentage ->
                                    val imgWidth = visibleWidth * percentage / 100
                                    val (sizeHeight, sizeWidth) = imgSize
                                    imgSize = Size(imgWidth, sizeHeight * imgWidth / sizeWidth)
                                }
                            } else {
                                width.toIntOrNull()?.let { width ->
                                    val (sizeHeight, sizeWidth) = imgSize
                                    imgSize = Size(width, sizeHeight * width / sizeWidth)
                                }
                            }
                        }
                    }
                    if (paragraphIcon != null) style = "TEXT"
                    if (style == null) {
                        style = if (imgSize.width < 80 && imgSize.height < 80) {
                            "text"
                        } else {
                            imageStyle
                        }
                    }
                    when (style) {
                        "text" -> {
                            images.append(text.length, InlineImage(titleImg, click, paragraphIcon))
                            srcReplaceChar
                        }
                        "TEXT" -> {
                            images.append(text.length, InlineImage(titleImg, click, paragraphIcon))
                            reviewChar
                        }
                        else -> {
                            setTypeImage(
                                book,
                                titleImg,
                                contentPaintTextHeight,
                                style,
                                imgSize,
                                click,
                                NativeHighlightPositionMap.Range(titleSourceStart, titleSourceStart),
                            )
                            null
                        }
                    }
                }
                if (imgText != null) titlePositions.add(1, titleSourceCursor, titleSourceCursor)
                setTypeText(
                    book,
                    if (imgText != null) text + imgText else text,
                    segmentPaint,
                    segmentHeight,
                    segmentMetrics,
                    imageStyle,
                    images = images,
                    isTitle = true,
                    emptyContent = contents.isEmpty(),
                    isVolumeTitle = bookChapter.isVolume,
                    positions = titlePositions,
                )
                if (!segment.main) {
                    pendingTextPage.lines.drop(firstSegmentLine).forEach { line ->
                        line.titleTextSize = segmentPaint.textSize
                    }
                }
                pendingTextPage.lines.last().isParagraphEnd = true
                stringBuilder.append("\n")
                if (segmentIndex == titleSegments.lastIndex) {
                    appendHighlightText("\n", displayTitle.length, displayTitle.length + 1)
                } else {
                    appendHighlightText("\n", titleSourceCursor, titleSourceCursor)
                }
                if (segmentIndex < titleSegments.lastIndex) {
                    durY += segmentHeight * ChapterProvider.titleLineSpacingSub
                }
            }
            durY += titleBottomSpacing

            // 如果是单图模式且当前页有内容，强制分页
            if (isSingleImageStyle && pendingTextPage.lines.isNotEmpty() && contents.isNotEmpty()) {
                prepareNextPageIfNeed()
            }
        }

        highlightBodyStart = highlightDisplayLength
        val isTextImageStyle = imageStyle.equals(Book.imgStyleText, true)

        // Match only continuous plain text. Media/HTML keep their existing local layout and
        // matching boundaries, including image-dependent whitespace and placeholder handling.
        // EPUB retains this input even without active cross-paragraph rules for style-only refresh.
        val highlightContexts = if (highlightMatcher.hasCrossParagraphRules || book.isEpub) {
            prepareReadHighlightContexts(contents.map { content ->
                val trimmed = content.trim()
                val specialBlock = adaptSpecialStyle && (trimmed == "[newpage]" ||
                    (trimmed.startsWith("<usehtml>") && trimmed.lastIndexOf('<') > 9))
                if (specialBlock || AppPattern.imgPattern.matcher(content).find()) {
                    null
                } else if (isTextImageStyle) {
                    content.replace(srcReplaceChar, srcReplacementChar)
                } else {
                    content
                }
            })
        } else {
            emptyList()
        }

        val sb = StringBuffer()
        var isSetTypedImage = false
        var wordCount = 0
        val scenePreferences = if (book.isEpub) ReaderScenePreferences() else ReaderScenePreferences.load(book.bookUrl)
        val sceneHeight = scenePreferences.heightFraction
        val illustrations = if (book.isEpub || scenePreferences.hideSavedInText) emptyMap()
            else ReaderSceneIllustrations.load(bookChapter, contents)
        val drafts = if (book.isEpub) emptyMap() else ReaderSceneDrafts.forChapter(bookChapter, contents)
        contents.forEachIndexed { contentIndex, content ->
            sourceParagraphIndex++
            val paragraphPositions = highlightParagraphs[contentIndex]
            val paragraphDisplayStart = highlightDisplayLength
            currentCoroutineContext().ensureActive()
            val highlightContext = highlightContexts.getOrNull(contentIndex)
            if (adaptSpecialStyle) {
                val text = content.trim()
                if (text == "[newpage]") {
                    prepareNextPageIfNeed()
                    return@forEachIndexed
                } else if (text.startsWith("<usehtml>")) {
                    val endInt = text.lastIndexOf("<")
                    if (endInt > 9) {
                        setTypeHtml(imageStyle, book, checkNotNull(paragraphPositions.html), paragraphPositions.start)
                        return@forEachIndexed
                    }
                }
            }
            // Count before images become layout placeholders, using the same rule as cached text.
            // The generated indent is presentation only, even when it contains non-space text.
            wordCount += StringUtils.contentWordCount(content.removePrefix(paragraphIndent))
            val textPositions = HighlightTextPositions()
            var text = content.replace(srcReplaceChar, srcReplacementChar)
            if (isTextImageStyle) {
                //图片样式为文字嵌入类型
                val images = SparseArray<InlineImage>(0)
                sb.setLength(0)
                val matcher = AppPattern.imgPattern.matcher(text)
                var sourceCursor = 0
                while (matcher.find()) {
                    matcher.group(1)?.let { src ->
                        textPositions.addSource(paragraphPositions, sourceCursor, matcher.start())
                        textPositions.addImage(paragraphPositions, matcher.start(), matcher.end())
                        sourceCursor = matcher.end()
                        matcher.appendReplacement(sb, srcReplaceStr)
                        val options = paramPattern.matcher(src)
                        val click = if (options.find()) {
                            GSON.fromJsonObject<Map<String, String>>(src.substring(options.end())).getOrNull()?.get("click")
                        } else null
                        images.append(sb.length - 1, InlineImage(src, click, paragraphIcon(src)))
                    }
                }
                matcher.appendTail(sb)
                textPositions.addSource(paragraphPositions, sourceCursor, text.length)
                text = sb.toString()
                setTypeText(
                    book,
                    text,
                    contentPaint,
                    contentPaintTextHeight,
                    contentPaintFontMetrics,
                    imageStyle,
                    images = images,
                    highlightContext = highlightContext?.context,
                    highlightContextOffset = highlightContext?.offset ?: 0,
                    positions = textPositions,
                )
            } else {
                if (isSingleImageStyle && isSetTypedImage) {
                    isSetTypedImage = false
                    prepareNextPageIfNeed()
                }
                var start = 0
                val images = SparseArray<InlineImage>(0)
                sb.setLength(0)
                var isFirstLine = true
                if (content.contains("<img")) {
                    val matcher = AppPattern.imgPattern.matcher(text)
                    while (matcher.find()) {
                        currentCoroutineContext().ensureActive()
                        val imgSrc = matcher.group(1)!!
                        var style: String? = null
                        var click: String? = null
                        val paragraphIcon = paragraphIcon(imgSrc)
                        var imgSize = if (paragraphIcon != null) Size(54, 39)
                            else ImageProvider.getImageSize(book, imgSrc, ReadBook.bookSource)
                        val urlMatcher = paramPattern.matcher(imgSrc)
                        if (urlMatcher.find()) {
                            var width: String? = null
                            val urlOptionStr = imgSrc.substring(urlMatcher.end())
                            GSON.fromJsonObject<Map<String, String>>(urlOptionStr).getOrNull()?.let { map ->
                                map.forEach { (key, value) ->
                                    when (key) {
                                        "style" -> style = value
                                        "width" -> width = value
                                        "click" -> click = value
                                    }
                                }
                            }
                            width?.let {
                                if (width.endsWith("%")) {
                                    width.dropLast(1).toIntOrNull()?.let { percentage ->
                                        val imgWidth = visibleWidth * percentage / 100
                                        val (sizeHeight, sizeWidth) = imgSize
                                        imgSize = Size(imgWidth, sizeHeight * imgWidth / sizeWidth)
                                    }
                                } else {
                                    width.toIntOrNull()?.let { width ->
                                        val (sizeHeight, sizeWidth) = imgSize
                                        imgSize = Size(width, sizeHeight * width / sizeWidth)
                                    }
                                }
                            }
                        }
                        if (paragraphIcon != null) style = "TEXT"
                        if (style == null) {
                            style = if (imgSize.width < 80 && imgSize.height < 80) {
                                "text"
                            } else {
                                imageStyle
                            }
                        }
                        if (start < matcher.start()) {
                            sb.append(text.subSequence(start, matcher.start()))
                            textPositions.addSource(paragraphPositions, start, matcher.start())
                        }
                        when (style) {
                            "TEXT" -> {
                                sb.append(reviewChar)
                                textPositions.addImage(paragraphPositions, matcher.start(), matcher.end())
                                images.append(sb.length - 1, InlineImage(imgSrc, click, paragraphIcon))
                            }
                            "text" -> {
                                sb.append(srcReplaceChar)
                                textPositions.addImage(paragraphPositions, matcher.start(), matcher.end())
                                images.append(sb.length - 1, InlineImage(imgSrc, click, paragraphIcon))
                            }
                            else -> {
                                val textBefore = sb.toString()
                                if (textBefore.isNotBlank()) {
                                    setTypeText(
                                        book,
                                        sb.toString(),
                                        contentPaint,
                                        contentPaintTextHeight,
                                        contentPaintFontMetrics,
                                        "TEXT",
                                        isFirstLine = isFirstLine,
                                        images = images,
                                        highlightContext = highlightContext?.context,
                                        highlightContextOffset = highlightContext?.offset ?: 0,
                                        positions = textPositions,
                                    )
                                    sb.setLength(0)
                                    images.clear()
                                    textPositions.clear()
                                    isFirstLine = false
                                }
                                setTypeImage(
                                    book,
                                    imgSrc,
                                    contentPaintTextHeight,
                                    style,
                                    imgSize,
                                    click,
                                    paragraphPositions.range(matcher.start(), matcher.end()),
                                )
                                isSetTypedImage = true
                            }
                        }
                        start = matcher.end()
                    }
                }
                if (start < content.length) {
                    if (isSingleImageStyle && isSetTypedImage) {
                        isSetTypedImage = false
                        prepareNextPageIfNeed()
                    }
                    val textAfter = content.subSequence(start, content.length)
                    sb.append(textAfter)
                    textPositions.addSource(paragraphPositions, start, content.length)
                }
                text = sb.toString()
                if (text.isNotBlank()) {
                    setTypeText(
                        book,
                        text,
                        contentPaint,
                        contentPaintTextHeight,
                        contentPaintFontMetrics,
                        "TEXT",
                        isFirstLine = isFirstLine,
                        images = images,
                        highlightContext = highlightContext?.context,
                        highlightContextOffset = highlightContext?.offset ?: 0,
                        positions = textPositions,
                    )
                }
            }
            pendingTextPage.lines.last().isParagraphEnd = true
            stringBuilder.append("\n")
            // An image-only paragraph may render no line. Defer its display gap until a later
            // actual line requests it; native pagination does not always retain extra tail breaks.
            if (highlightDisplayLength > paragraphDisplayStart) {
                appendHighlightText("\n", paragraphPositions.end, paragraphPositions.end + 1)
            }
            val draft = drafts[contentIndex]
            val saved = illustrations[contentIndex]
            if (draft != null) {
                val (width, height) = draft.dimensions
                insertIllustration(width, height, sceneHeight) { left, right -> SceneIllustrationColumn(left, right, draft) }
            } else if (saved != null) {
                insertIllustration(saved.image.width, saved.image.height, sceneHeight) { left, right ->
                    ImageColumn(left, right, "").apply { sceneIllustration = saved }
                }
            }
        }
        val chapterWordCount = StringUtils.wordCountFormat(wordCount.toString())
        bookChapter.wordCount = chapterWordCount
        startupTiming?.mark("before-word-count-save")
        appDb.bookChapterDao.upWordCount(bookChapter.bookUrl, bookChapter.url, chapterWordCount)
        startupTiming?.mark("after-word-count-save")
        val textPage = pendingTextPage
        val endPadding = 20.dpToPx()
        val durYPadding = durY + endPadding
        if (textPage.height < durYPadding) {
            textPage.height = durYPadding
        } else {
            textPage.height += endPadding
        }
        textPage.text = stringBuilder.toString()
        currentCoroutineContext().ensureActive()
        onPageCompleted()
        onCompleted()
        startupTiming?.mark("completed")
    }

    private suspend fun insertIllustration(
        imageWidth: Int,
        imageHeight: Int,
        heightFraction: Float,
        column: (Float, Float) -> io.legado.app.ui.book.read.page.entities.column.BaseColumn,
    ) {
        val gap = readerSceneGap(contentPaintTextHeight * paragraphSpacing / 10f)
        val maxHeight = visibleHeight * heightFraction - 2f * gap
        val scale = minOf(visibleWidth.toFloat() / imageWidth, maxHeight / imageHeight)
        if (scale <= 0f) return
        val width = imageWidth * scale
        val height = imageHeight * scale
        fun gapAbove(): Float = pendingTextPage.lines.lastOrNull()?.let { line ->
            (gap - (durY + paddingTop - line.lineBottom).coerceAtLeast(0f)).coerceAtLeast(0f)
        } ?: 0f
        prepareNextPageIfNeed(durY + gapAbove() + height)
        durY += gapAbove()
        val left = absStartX + (visibleWidth - width) / 2
        val line = TextLine(isImage = true)
        line.lineTop = durY + paddingTop
        durY += height
        line.lineBottom = durY + paddingTop
        calcTextLinePosition(textPages, line, stringBuilder.length)
        line.paragraphNum = 0
        line.sourceParagraphIndex = -1
        line.addColumn(column(left, left + width))
        pendingTextPage.addLine(line)
        durY += gap
    }

    /**
     * 排版图片
     */
    private suspend fun setTypeImage(
        book: Book,
        src: String,
        textHeight: Float,
        imageStyle: String?,
        size: Size,
        click: String?,
        positions: NativeHighlightPositionMap.Range,
    ) {
        if (size.width > 0 && size.height > 0) {
            prepareNextPageIfNeed(durY)
            var height = size.height
            var width = size.width
            when (imageStyle?.uppercase()) {
                Book.imgStyleFull -> {
                    width = visibleWidth
                    height = size.height * visibleWidth / size.width
                    if (pageAnim != PageAnim.scrollPageAnim && height > visibleHeight - durY) {
                        if (height > visibleHeight) {
                            width = width * visibleHeight / height
                            height = visibleHeight
                        }
                        prepareNextPageIfNeed(durY + height)
                    }
                }

                Book.imgStyleSingle -> {
                    width = visibleWidth
                    height = size.height * visibleWidth / size.width
                    if (height > visibleHeight) {
                        width = width * visibleHeight / height
                        height = visibleHeight
                    }
                    if (durY > 0f) {
                        prepareNextPageIfNeed()
                    }

                    // 图片竖直方向居中：调整 Y 坐标
                    if (height < visibleHeight) {
                        val adjustHeight = (visibleHeight - height) / 2f
                        durY = adjustHeight // 将 Y 坐标设置为居中位置
                    }
                }

                else -> {
                    if (size.width > visibleWidth) {
                        height = size.height * visibleWidth / size.width
                        width = visibleWidth
                    }
                    if (height > visibleHeight) {
                        width = width * visibleHeight / height
                        height = visibleHeight
                    }
                    prepareNextPageIfNeed(durY + height)
                }
            }
            val textLine = TextLine(isImage = true)
            textLine.text = " "
            textLine.lineTop = durY + paddingTop
            durY += height
            textLine.lineBottom = durY + paddingTop
            val (start, end) = if (visibleWidth > width) {
                when (imageStyle?.uppercase()) {
                    "RIGHT" -> Pair(visibleWidth - width, visibleWidth)
                    "LEFT" -> Pair(0f, width)
                    else -> {
                        val adjustWidth = (visibleWidth - width) / 2f
                        Pair(adjustWidth, adjustWidth + width)
                    }
                }
            } else {
                Pair(0f, width)
            }
            textLine.addColumn(
                ImageColumn(start = absStartX + start.toFloat(), end = absStartX + end.toFloat(), src = src, click = click)
            )
            calcTextLinePosition(textPages, textLine, stringBuilder.length)
            stringBuilder.append(" ") // 确保翻页时索引计算正确
            recordHighlightText(textLine.chapterPosition, " ", HighlightTextPositions().apply {
                add(1, positions.start, positions.endExclusive)
            }, 0)
            pendingTextPage.addLine(textLine)
        }
        durY += textHeight * paragraphSpacing / 10f
    }

    /**
     * 排版html样式
     */
    private suspend fun setTypeHtml(
        imageStyle: String?,
        book: Book,
        originalSpanned: Spanned,
        canonicalStart: Int,
    ) {
        val width = visibleWidth
        val textPaint = contentPaint
        var resized: SpannableString? = null
        if (paragraphIconConfig.source != ParagraphCommentIconSource.ORIGINAL) {
            for (span in originalSpanned.getSpans(0, originalSpanned.length, ImageSpan::class.java)) {
                val src = span.source ?: continue
                if (paragraphIcon(src) == null) continue
                val spans = resized ?: SpannableString(originalSpanned).also { resized = it }
                val boundsWidth = paragraphIconWidth(textPaint).roundToInt().coerceAtLeast(1)
                val drawable = ColorDrawable(android.graphics.Color.TRANSPARENT).apply {
                    setBounds(0, 0, boundsWidth, (boundsWidth * 39f / 54f).roundToInt())
                }
                spans.removeSpan(span)
                spans.setSpan(ImageSpan(drawable, src, span.verticalAlignment), originalSpanned.getSpanStart(span),
                    originalSpanned.getSpanEnd(span), originalSpanned.getSpanFlags(span))
            }
        }
        val spanned = resized ?: originalSpanned
        val textColor = ReadBookConfig.textColor
        if (textPaint.color != textColor) {
            textPaint.color = textColor
        }
        val staticLayout = if (atLeastApi28) {
            StaticLayout.Builder.obtain(spanned, 0, spanned.length, textPaint, width)
                .setIncludePad(true)
                .setUseLineSpacingFromFallbacks(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            StaticLayout(
                spanned,
                textPaint,
                width,
                Layout.Alignment.ALIGN_NORMAL,
                1f,
                0f,
                true
            )
        }
        val tempPaint = TextPaint(textPaint)
        for (lineIndex in 0 until staticLayout.lineCount) {
            val lineStart = staticLayout.getLineStart(lineIndex)
            val lineEnd = staticLayout.getLineEnd(lineIndex)
            if (lineStart == lineEnd) { //这一行没有内容，跳过
                continue
            }
            val textLine = TextLine(isHtml = true)
            val lineText = StringBuilder()
            val lineLeft = staticLayout.getLineLeft(lineIndex)
            textLine.startX = absStartX + lineLeft //x坐标
            val mLineTop = staticLayout.getLineTop(lineIndex).toFloat()
            val mLineBottom = staticLayout.getLineBottom(lineIndex).toFloat()
            val lineHeight = mLineBottom - mLineTop
            prepareNextPageIfNeed(durY + lineHeight)
            textLine.upTopBottom(durY, lineHeight, textPaint.fontMetrics) //y坐标

            val columns = mutableListOf<BaseColumn>()
            var charIndex = lineStart
            while (charIndex < lineEnd) {
                val char = spanned[charIndex].toString()
                lineText.append(char)
                if (char == "\n") {
                    textLine.isParagraphEnd = true
                    durY += lineHeight * paragraphSpacing / 10f //段距
                    charIndex++
                    continue
                }
                val charX = staticLayout.getPrimaryHorizontal(charIndex)
                val textSize = extractTextSize(spanned, charIndex, textPaint.textSize)
                val textColor = extractTextColor(spanned, charIndex)
                val linkUrl = extractLinkUrl(spanned, charIndex)
                val charRight = if (charIndex + 1 < lineEnd) {
                    staticLayout.getPrimaryHorizontal(charIndex + 1)
                } else {
                    tempPaint.textSize = textSize
                    val charWidth = tempPaint.measureText(char)
                    charX + charWidth
                }
                var needAddText = true
                spanned.getSpans(charIndex, charIndex + 1, ImageSpan::class.java).firstOrNull()?.let { span -> //处理图片
                    val source = span.source ?: return@let
                    val urlMatcher = paramPattern.matcher(source)
                    if (urlMatcher.find()) {
                        val urlOptionStr = source.substring(urlMatcher.end())
                        val urlOption = GSON.fromJsonObject<Map<String, String>>(urlOptionStr).getOrNull() ?: return@let
                        var iStyle = urlOption["style"]
                        val width = urlOption["width"]
                        val click = urlOption["click"]
                        val paragraphIcon = paragraphIcon(source)
                        if (paragraphIcon != null) iStyle = "TEXT"
                        var imgSize = if (paragraphIcon != null) Size(54, 39)
                            else ImageProvider.getImageSize(book, source, ReadBook.bookSource)
                        width?.let {
                            if (width.endsWith("%")) {
                                width.dropLast(1).toIntOrNull()?.let { percentage ->
                                    val imgWidth = visibleWidth * percentage / 100
                                    val (sizeHeight, sizeWidth) = imgSize
                                    imgSize = Size(imgWidth, sizeHeight * imgWidth / sizeWidth)
                                }
                            } else {
                                width.toIntOrNull()?.let { width ->
                                    val (sizeHeight, sizeWidth) = imgSize
                                    imgSize = Size(width, sizeHeight * width / sizeWidth)
                                }
                            }
                        }
                        if (iStyle == null) {
                            iStyle = if (imgSize.width < 80 && imgSize.height < 80) {
                                "text"
                            } else {
                                imageStyle
                            }
                        }
                        when (iStyle?.uppercase()) {
                            "TEXT" -> {
                                if (paragraphIcon == null) ImageProvider.cacheImage(book, source, ReadBook.bookSource)
                                val left: Float
                                val right: Float
                                if (paragraphIcon != null) {
                                    // At a line break the next caret is on another line. Use the measured
                                    // span width, not the font advance of the U+FFFC placeholder.
                                    val rtl = staticLayout.isRtlCharAt(charIndex)
                                    val origin = if (rtl == (staticLayout.getParagraphDirection(lineIndex) < 0)) charX
                                        else staticLayout.getSecondaryHorizontal(charIndex)
                                    val spanWidth = span.drawable.bounds.width()
                                    left = if (rtl) origin - spanWidth else origin
                                    right = left + spanWidth
                                } else {
                                    left = charX
                                    right = charRight
                                }
                                columns.add(
                                    ImageColumn(
                                        start = absStartX + left,
                                        end = absStartX + right,
                                        src = source,
                                        click = click,
                                        paragraphCommentIcon = paragraphIcon,
                                    )
                                )
                            }
                            else -> {
                                setTypeImage(
                                    book,
                                    source,
                                    contentPaintTextHeight,
                                    iStyle,
                                    imgSize,
                                    click,
                                    NativeHighlightPositionMap.Range(canonicalStart + charIndex, canonicalStart + charIndex + 1),
                                )
                            }
                        }
                    } else {
                        val imgSize = ImageProvider.getImageSize(book, source, ReadBook.bookSource)
                        setTypeImage(
                            book,
                            source,
                            contentPaintTextHeight,
                            imageStyle,
                            imgSize,
                            null,
                            NativeHighlightPositionMap.Range(canonicalStart + charIndex, canonicalStart + charIndex + 1),
                        )
                    }
                    needAddText = false
                }
                spanned.getSpans(charIndex, charIndex + 1, ReplacementSpan::class.java).firstOrNull()?.let { _ -> //自定义标签
                    if (char == HR_PLACE_CHAR) {
                        columns.add(
                            TextHtmlColumn(
                                absStartX.toFloat(),
                                (absStartX + width - paddingRight).toFloat(),
                                HR_PLACE_STR,
                                textSize,
                                textColor,
                                linkUrl
                            )
                        )
                        needAddText = false
                    }
                }
                if (needAddText) {
                    columns.add(
                        TextHtmlColumn(
                            absStartX + charX,
                            absStartX + charRight,
                            char,
                            textSize,
                            textColor,
                            linkUrl
                        )
                    )
                }
                charIndex++
                if (charIndex == lineEnd && lineIndex == staticLayout.lineCount - 1) {
                    textLine.isParagraphEnd = true
                    durY += lineHeight * paragraphSpacing / 10f //段距
                }
            }
            textLine.text = lineText.toString()
            if (textFullJustify && !textLine.isParagraphEnd) {
                justifyHtmlLine(columns, textLine, visibleWidth)
            } else {
                textLine.addColumns(columns)
            }
            calcTextLinePosition(textPages, textLine, stringBuilder.length)
            stringBuilder.append(lineText)
            recordHighlightText(textLine.chapterPosition, lineText.toString(), HighlightTextPositions().apply {
                add(lineText.length, canonicalStart + lineStart, canonicalStart + lineEnd)
            }, 0)
            val textPage = pendingTextPage
            textPage.addLine(textLine)
            durY += lineHeight * lineSpacingExtra //行距
            if (textPage.height < durY) {
                textPage.height = durY
            }
        }
    }

    /**
     * 对HTML行进行两端对齐
     */
    private fun justifyHtmlLine(
        columns: MutableList<BaseColumn>,
        textLine: TextLine,
        lineWidth: Int
    ) {
        if (columns.isEmpty()) return
        // 计算当前行的总宽度
        val firstCol = columns.first()
        val lastCol = columns.last()
        val currentWidth = lastCol.end - firstCol.start
        // 计算剩余空间
        val residualWidth = lineWidth - currentWidth

        if (residualWidth <= 0) {
            textLine.addColumns(columns)
            return
        }

        // 统计空格数量
        val spaceCount = columns.count {
            (it as? TextBaseColumn)?.charData == " "
        }

        if (spaceCount > 1) {
            // 多个空格：调整空格间距
            val spaceIncrement = residualWidth / spaceCount
            textLine.wordSpacing = spaceIncrement

            // 重新计算字符位置
            var currentX = firstCol.start
            for (i in columns.indices) {
                val col = columns[i]
                val width = col.end - col.start

                if ((col as? TextBaseColumn)?.charData == " " && i != columns.lastIndex) {
                    // 空格，增加额外的间距
                    col.start = currentX
                    col.end = currentX + width + spaceIncrement
                    currentX = col.end
                } else {
                    // 非空格或最后一个字符
                    col.start = currentX
                    col.end = currentX + width
                    currentX = col.end
                }

                textLine.addColumn(col)
            }
        } else {
            // 没有或只有一个空格：调整字符间距
            val gapCount = columns.lastIndex
            if (gapCount > 0) {
                val charIncrement = residualWidth / gapCount
                var currentX = firstCol.start
                for (i in columns.indices) {
                    val col = columns[i]
                    val width = col.end - col.start

                    if (i != columns.lastIndex) {
                        // 非最后一个字符，增加额外的间距
                        col.start = currentX
                        col.end = currentX + width + charIncrement
                        currentX = col.end
                    } else {
                        // 最后一个字符，不增加额外间距
                        col.start = currentX
                        col.end = currentX + width
                    }

                    textLine.addColumn(col)
                }
            } else {
                // 只有一个字符，不需要调整
                textLine.addColumns(columns)
            }
        }
    }

    private fun extractTextSize(spanned: Spanned, index: Int, defaultSize: Float): Float {
        val relativeSpans = spanned.getSpans(index, index + 1, RelativeSizeSpan::class.java)
        // 如果有 RelativeSizeSpan，基于基准大小计算
        relativeSpans.firstOrNull()?.let { span ->
            return defaultSize * span.sizeChange
        }
//        val sizeSpans = spanned.getSpans(index, index + 1, AbsoluteSizeSpan::class.java)
//        sizeSpans.firstOrNull()?.let { span ->
//            return span.size.toFloat()
//        }
        return defaultSize
    }

    private fun extractTextColor(spanned: Spanned, index: Int): Int? {
        val foregroundSpans = spanned.getSpans(index, index + 1, ForegroundColorSpan::class.java)
        return foregroundSpans.firstOrNull()?.foregroundColor
    }

    private fun extractLinkUrl(spanned: Spanned, index: Int): String? {
        // 检查URLSpan（超链接）
        val urlSpans = spanned.getSpans(index, index + 1, URLSpan::class.java)
        urlSpans.firstOrNull()?.let { span ->
            return span.url
        }
        return null
    }


    /**
     * 排版文字
     */
    @Suppress("DEPRECATION")
    private suspend fun setTypeText(
        book: Book,
        text: String,
        textPaint: TextPaint,
        textHeight: Float,
        fontMetrics: Paint.FontMetrics,
        imageStyle: String?,
        isTitle: Boolean = false,
        isFirstLine: Boolean = true,
        emptyContent: Boolean = false,
        isVolumeTitle: Boolean = false,
        images: SparseArray<InlineImage>,
        highlightContext: ReadHighlightContext? = null,
        highlightContextOffset: Int = 0,
        positions: HighlightTextPositions,
    ) {
        val charStyles = highlightMatcher.match(text, isTitle, highlightContext, highlightContextOffset)
        val widthsArray = allocateFloatArray(text.length)
        textPaint.getTextWidthsCompat(text, widthsArray, reviewCharWidth)
        remeasureHighlightFonts(text, charStyles, textPaint, widthsArray)
        var measuredText: CharSequence = text
        for (i in 0 until images.size()) {
            if (images.valueAt(i).icon == null) continue
            val index = images.keyAt(i)
            val iconWidth = paragraphIconWidth(textPaint)
            widthsArray[index] = iconWidth
            val spannable = measuredText as? SpannableString ?: SpannableString(text).also { measuredText = it }
            spannable.setSpan(ParagraphIconWidthSpan(iconWidth.roundToInt()), index, index + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val nineSliceBudget = charStyles?.takeIf { styles -> styles.any { it?.bgImageFit == 3 && it.bgImage.isNotBlank() } }
            ?.let { styles ->
                ReadNineSliceWidthBudget(styles, { style ->
                    highlightNineSliceGeometry(style)?.forLine(
                        textHeight, if (isTitle) titleLineSpacingExtra else lineSpacingExtra,
                    )
                }, 3.dpToPx().toFloat())
            }
        val layout = if (useZhLayout) {
            val (words, widths) = measureTextSplit(text, widthsArray)
            val indentSize = if (isFirstLine) paragraphIndent.length else 0
            ZhLayout(text, textPaint, visibleWidth, words, widths, indentSize, nineSliceBudget?.let { it::width })
        } else if (nineSliceBudget != null) {
            val (words, widths) = measureTextSplit(text, widthsArray)
            ReadNineSliceLayout(text, textPaint, visibleWidth, words, widths, nineSliceBudget)
        } else {
            StaticLayout(measuredText, textPaint, visibleWidth, Layout.Alignment.ALIGN_NORMAL, 0f, 0f, true)
        }
        durY = when {
            //标题y轴居中
            emptyContent && textPages.isEmpty() -> {
                val textPage = pendingTextPage
                if (textPage.lineSize == 0) {
                    val ty = (visibleHeight - layout.lineCount * textHeight) / 2
                    if (ty > titleTopSpacing) ty else titleTopSpacing.toFloat()
                } else {
                    var textLayoutHeight = layout.lineCount * textHeight
                    val fistLine = textPage.getLine(0)
                    if (fistLine.lineTop < textLayoutHeight + titleTopSpacing) {
                        textLayoutHeight = fistLine.lineTop - titleTopSpacing
                    }
                    textPage.lines.forEach {
                        it.lineTop -= textLayoutHeight
                        it.lineBase -= textLayoutHeight
                        it.lineBottom -= textLayoutHeight
                    }
                    durY - textLayoutHeight
                }
            }

            isTitle && textPages.isEmpty() && pendingTextPage.lines.isEmpty() -> {
                when (imageStyle?.uppercase()) {
                    Book.imgStyleSingle -> {
                        val ty = (visibleHeight - layout.lineCount * textHeight) / 2
                        if (ty > titleTopSpacing) ty else titleTopSpacing.toFloat()
                    }

                    else -> durY + titleTopSpacing
                }
            }

            else -> durY
        }
        for (lineIndex in 0 until layout.lineCount) {
            val textLine = TextLine(isTitle = isTitle)
            prepareNextPageIfNeed(durY + textHeight)
            // 边框预算需要本行真实高度；先设置几何再定位文字列。
            textLine.upTopBottom(durY, textHeight, fontMetrics)
            val lineStart = layout.getLineStart(lineIndex)
            val lineEnd = layout.getLineEnd(lineIndex)
            val lineText = text.substring(lineStart, lineEnd)
            val (words, widths) = measureTextSplit(lineText, widthsArray, lineStart)
            val desiredWidth = widths.fastSum() + (nineSliceBudget?.width(lineStart, lineEnd) ?: 0f)
            textLine.text = lineText
            when (lineIndex) {
                0 if layout.lineCount > 1 && !isTitle && isFirstLine -> {
                    //多行的第一行 非标题
                    addCharsToLineFirst(
                        book, absStartX, textLine, words, textPaint,
                        desiredWidth, widths, images, charStyles, lineStart
                    )
                }
                layout.lineCount - 1 -> {
                    //最后一行、单行
                    //标题x轴居中
                    val startX = if (
                        isTitle &&
                        (isMiddleTitle || emptyContent || isVolumeTitle
                                || imageStyle?.uppercase() == Book.imgStyleSingle)
                    ) {
                        (visibleWidth - desiredWidth) / 2
                    } else {
                        0f
                    }
                    addCharsToLineNatural(
                        book, absStartX, textLine, words,
                        startX, !isTitle && lineIndex == 0, widths, images, charStyles, lineStart
                    )
                }
                else -> {
                    if (
                        isTitle &&
                        (isMiddleTitle || emptyContent || isVolumeTitle
                                || imageStyle?.uppercase() == Book.imgStyleSingle)
                    ) {
                        //标题居中
                        val startX = (visibleWidth - desiredWidth) / 2
                        addCharsToLineNatural(
                            book, absStartX, textLine, words,
                            startX, false, widths, images, charStyles, lineStart
                        )
                    } else {
                        //中间行
                        addCharsToLineMiddle(
                            book, absStartX, textLine, words, textPaint,
                            desiredWidth, 0f, widths, images, charStyles, lineStart
                        )
                    }
                }
            }
            attachHighlightStyles(textLine, charStyles, lineStart)
            if (doublePage) {
                textLine.isLeftLine = absStartX < viewWidth / 2
            }
            calcTextLinePosition(textPages, textLine, stringBuilder.length)
            if (book.isEpub && lineIndex == 0) {
                textChapter.highlightInputs.add(ReadHighlightInput(
                    textLine.chapterPosition, text, isTitle, highlightContext, highlightContextOffset,
                ))
            }
            stringBuilder.append(lineText)
            recordHighlightText(textLine.chapterPosition, lineText, positions, lineStart)
            val textPage = pendingTextPage
            textPage.addLine(textLine)
            durY += textHeight * if (isTitle) titleLineSpacingExtra else lineSpacingExtra
            if (textPage.height < durY) {
                textPage.height = durY
            }
        }
        durY += textHeight * paragraphSpacing / 10f
    }

    private fun remeasureHighlightFonts(
        text: String,
        styles: Array<ReadCharStyle?>?,
        basePaint: TextPaint,
        widths: FloatArray,
    ) {
        if (styles == null || styles.none { it?.hasTypeface == true }) return
        val measurePaint = TextPaint(basePaint)
        var index = 0
        while (index < text.length) {
            val style = styles[index]
            if (style == null || !style.hasTypeface) {
                index++
                continue
            }
            val start = index
            index++
            while (index < text.length && styles[index]?.let {
                    it.fontPath == style.fontPath &&
                        it.fontWeight == style.fontWeight &&
                        it.isItalic == style.isItalic &&
                        it.explicitFontWeight == style.explicitFontWeight
                } == true
            ) {
                index++
            }
            val typeface = ChapterProvider.resolveStyledTypeface(style) ?: continue
            measurePaint.typeface = typeface
            val measured = FloatArray(index - start)
            measurePaint.getTextWidths(text, start, index, measured)
            measured.copyInto(widths, start)
        }
    }

    private fun attachHighlightStyles(
        line: TextLine,
        styles: Array<ReadCharStyle?>?,
        lineStart: Int,
    ) {
        if (styles == null) return
        var sourceIndex = lineStart
        line.columns.forEach { column ->
            if (column is TextBaseColumn) {
                if (column is TextColumn) {
                    column.readStyle = styles.getOrNull(sourceIndex)
                    if (column.readStyle != null) line.hasReadStyle = true
                }
                sourceIndex += column.charData.length
            }
        }
    }

    private fun calcTextLinePosition(
        textPages: ArrayList<TextPage>,
        textLine: TextLine,
        sbLength: Int
    ) {
        val lastLine = pendingTextPage.lines.lastOrNull { it.paragraphNum > 0 }
            ?: textPages.lastOrNull()?.lines?.lastOrNull { it.paragraphNum > 0 }
        val paragraphNum = when {
            lastLine == null -> 1
            lastLine.isParagraphEnd -> lastLine.paragraphNum + 1
            else -> lastLine.paragraphNum
        }
        textLine.paragraphNum = paragraphNum
        textLine.sourceParagraphIndex = sourceParagraphIndex
        textLine.chapterPosition =
            (textPages.lastOrNull()?.lines?.lastOrNull()?.run {
                chapterPosition + charSize + if (isParagraphEnd) 1 else 0
            } ?: 0) + sbLength
        textLine.pagePosition = sbLength
    }

    /**
     * 有缩进,两端对齐
     */
    private suspend fun addCharsToLineFirst(
        book: Book,
        absStartX: Int,
        textLine: TextLine,
        words: List<String>,
        textPaint: TextPaint,
        /**自然排版长度**/
        desiredWidth: Float,
        textWidths: List<Float>,
        images: SparseArray<InlineImage>,
        charStyles: Array<ReadCharStyle?>?,
        lineStart: Int,
    ) {
        var x = 0f
        if (!textFullJustify) {
            addCharsToLineNatural(
                book, absStartX, textLine, words,
                x, true, textWidths, images, charStyles, lineStart
            )
            return
        }
        val bodyIndent = paragraphIndent
        repeat(bodyIndent.length) {
            val x1 = x + indentCharWidth
            textLine.addColumn(
                TextColumn(
                    charData = ChapterProvider.indentChar,
                    start = absStartX + x,
                    end = absStartX + x1
                )
            )
            x = x1
            textLine.indentWidth = x
        }
        textLine.indentSize = bodyIndent.length
        if (words.size > bodyIndent.length) {
            val text1 = words.subList(bodyIndent.length, words.size)
            val textWidths1 = textWidths.subList(bodyIndent.length, textWidths.size)
            addCharsToLineMiddle(
                book, absStartX, textLine, text1, textPaint,
                desiredWidth, x, textWidths1, images, charStyles,
                lineStart + bodyIndent.length
            )
        }
    }

    /**
     * 无缩进,两端对齐
     */
    private suspend fun addCharsToLineMiddle(
        book: Book,
        absStartX: Int,
        textLine: TextLine,
        words: List<String>,
        textPaint: TextPaint,
        /**自然排版长度**/
        desiredWidth: Float,
        /**起始x坐标**/
        startX: Float,
        textWidths: List<Float>,
        images: SparseArray<InlineImage>,
        charStyles: Array<ReadCharStyle?>?,
        lineStart: Int,
    ) {
        if (!textFullJustify) {
            addCharsToLineNatural(
                book, absStartX, textLine, words,
                startX, false, textWidths, images, charStyles, lineStart
            )
            return
        }
        val insets = highlightNineSliceInsets(words, charStyles, lineStart, textLine)
        val residualWidth = visibleWidth - desiredWidth
        val spaceSize = words.count { it == " " }
        var offset = lineStart
        textLine.startX = absStartX + startX
        if (spaceSize > 1) {
            val d = residualWidth / spaceSize
            textLine.wordSpacing = d
            var x = startX
            for (index in words.indices) {
                x += insets.before[index]
                val char = words[index]
                val cw = textWidths[index]
                val x1 = if (char == " ") {
                    if (index != words.lastIndex) (x + cw + d) else (x + cw)
                } else {
                    (x + cw)
                }
                addCharToLine(
                    book, absStartX, textLine, char,
                    x, x1, images[offset]
                )
                offset += char.length
                x = x1
            }
        } else {
            val gapCount: Int = words.lastIndex
            val d = if (gapCount > 0) residualWidth / gapCount else 0f
            textLine.extraLetterSpacingOffsetX = -d / 2
            textLine.extraLetterSpacing = d / textPaint.textSize
            var x = startX
            for (index in words.indices) {
                x += insets.before[index]
                val char = words[index]
                val cw = textWidths[index]
                val x1 = if (index != words.lastIndex) (x + cw + d) else (x + cw)
                addCharToLine(
                    book, absStartX, textLine, char,
                    x, x1, images[offset]
                )
                offset += char.length
                x = x1
            }
        }
        exceed(absStartX, textLine, words, insets.after)
    }

    /**
     * 自然排列
     */
    private suspend fun addCharsToLineNatural(
        book: Book,
        absStartX: Int,
        textLine: TextLine,
        words: List<String>,
        startX: Float,
        hasIndent: Boolean,
        textWidths: List<Float>,
        images: SparseArray<InlineImage>,
        charStyles: Array<ReadCharStyle?>?,
        lineStart: Int,
    ) {
        val insets = highlightNineSliceInsets(words, charStyles, lineStart, textLine)
        val indentLength = paragraphIndent.length
        var offset = lineStart
        var x = startX
        textLine.startX = absStartX + startX
        for (index in words.indices) {
            x += insets.before[index]
            val char = words[index]
            val cw = textWidths[index]
            val x1 = x + cw
            addCharToLine(book, absStartX, textLine, char, x, x1, images[offset])
            offset += char.length
            x = x1
            if (hasIndent && index == indentLength - 1) {
                textLine.indentWidth = x
            }
        }
        exceed(absStartX, textLine, words, insets.after)
    }

    private fun highlightNineSliceGeometry(style: ReadCharStyle): ReadNineSliceGeometry? {
        if (!nineSliceDimensions.containsKey(style.bgImage)) {
            nineSliceDimensions[style.bgImage] = ReadHighlightImageRenderer.loadBitmap(style.bgImage)
                ?.let { it.width to it.height }
        }
        return nineSliceDimensions[style.bgImage]?.let { (width, height) ->
            ReadNineSliceGeometry.from(width, height, style)
        }
    }

    private fun highlightNineSliceInsets(
        words: List<String>,
        styles: Array<ReadCharStyle?>?,
        lineStart: Int,
        line: TextLine,
    ): ReadNineSliceLineInsets = nineSliceLineInsets(
        words, styles, lineStart, 3.dpToPx().toFloat(),
    ) { style ->
        highlightNineSliceGeometry(style)?.forLine(
            line.height, if (line.isTitle) titleLineSpacingExtra else lineSpacingExtra,
        )
    }

    /**
     * 添加字符
     */
    private suspend fun addCharToLine(
        book: Book,
        absStartX: Int,
        textLine: TextLine,
        char: String,
        xStart: Float,
        xEnd: Float,
        image: InlineImage?,
    ) {
        val column = if (image != null) {
            if (image.icon == null) ImageProvider.cacheImage(book, image.src, ReadBook.bookSource)
            ImageColumn(start = absStartX + xStart, end = absStartX + xEnd,
                src = image.src, click = image.click, paragraphCommentIcon = image.icon)
        } else {
            TextColumn(start = absStartX + xStart, end = absStartX + xEnd, charData = char)
        }
        textLine.addColumn(column)
    }

    /**
     * 超出边界处理
     */
    private fun exceed(absStartX: Int, textLine: TextLine, words: List<String>, extraRightMargin: Float = 0f) {
        var size = words.size
        if (size < 2) return
        val visibleEnd = absStartX + visibleWidth
        val columns = textLine.columns
        var offset = 0
        val endColumn = if (words.last() == " ") {
            size--
            offset++
            columns[columns.lastIndex - 1]
        } else {
            columns.last()
        }
        val endX = endColumn.end.roundToInt() + extraRightMargin.roundToInt()
        if (endX > visibleEnd) {
            textLine.exceed = true
            val cc = (endX - visibleEnd) / size
            for (i in 0..<size) {
                textLine.getColumnReverseAt(i, offset).let {
                    val py = cc * (size - i)
                    it.start -= py
                    it.end -= py
                }
            }
        }
    }

    private suspend fun prepareNextPageIfNeed(requestHeight: Float = -1f) {
        if (requestHeight > visibleHeight || requestHeight == -1f) {
            val textPage = pendingTextPage
            // 双页的 durY 不正确，可能会小于实际高度
            if (textPage.height < durY) {
                textPage.height = durY
            }
            if (doublePage && absStartX < viewWidth / 2) {
                //当前页面左列结束
                textPage.leftLineSize = textPage.lineSize
                absStartX = viewWidth / 2 + paddingLeft
            } else {
                //当前页面结束,设置各种值
                if (textPage.leftLineSize == 0) {
                    textPage.leftLineSize = textPage.lineSize
                }
                textPage.text = stringBuilder.toString()
                currentCoroutineContext().ensureActive()
                onPageCompleted()
                //新建页面
                pendingTextPage = TextPage()
                stringBuilder.clear()
                absStartX = paddingLeft
            }
            durY = 0f
        }
    }

    internal fun aiPurifySlices(from: Int?, to: Int?): List<AiPurifyChapterSlice> {
        val map = textChapter.highlightPositionMap
        if (!::highlightParagraphs.isInitialized) return emptyList()
        val start = if (from == null) 0 else map.toCanonical(from) ?: return emptyList()
        val end = if (to == null) map.canonicalText.length else map.toCanonical(to, end = true) ?: return emptyList()
        return highlightParagraphs.mapIndexedNotNull { index, paragraph ->
            val projection = paragraph.projection ?: return@mapIndexedNotNull null
            val left = maxOf(start, paragraph.start)
            val right = minOf(end, paragraph.end)
            if (left >= right) return@mapIndexedNotNull null
            val visible = AiPurifyChapterPatch.paragraph(projection.source)
            if (visible.isEmpty()) return@mapIndexedNotNull null
            val padding = projection.source.indexOf(visible)
            val source = projection.sourceRange(left - paragraph.start, right - paragraph.start)
            val selectedStart = (source.start - padding).coerceIn(0, visible.length)
            val selectedEnd = (source.end - padding).coerceIn(0, visible.length)
            if (selectedStart < selectedEnd) {
                AiPurifyChapterSlice(index + 1, selectedStart, selectedEnd)
            } else null
        }
    }

    /** Canonical content is independent of this layout's indent, wrapping and title visibility. */
    private fun prepareHighlightPositions(title: String, paragraphs: List<String>) {
        val canonical = StringBuilder().append(title).append('\n')
        highlightParagraphs = paragraphs.map { paragraph ->
            val trimmed = paragraph.trim()
            val htmlEnd = if (adaptSpecialStyle && trimmed.startsWith("<usehtml>")) trimmed.lastIndexOf('<') else -1
            val html = if (htmlEnd > 9) {
                trimmed.substring(9, htmlEnd).parseAsHtml(
                    HtmlCompat.FROM_HTML_MODE_COMPACT, tagHandler = TextViewTagHandler(),
                )
            } else null
            val indentLength = if (paragraph.startsWith(paragraphIndent)) paragraphIndent.length else 0
            val projection = if (html == null) ContentPositionMap(paragraph).apply {
                slice(text, indentLength, display = false)
                regex(text, AppPattern.imgPattern.toRegex(), "\uFFFC")
            } else null
            val canonicalParagraph = html?.toString() ?: checkNotNull(projection).text
            HighlightParagraph(canonical.length, canonicalParagraph.length, indentLength, projection, html).also {
                canonical.append(canonicalParagraph).append('\n')
            }
        }
        highlightPositions = NativeHighlightPositionMap.Builder(canonical.toString())
        textChapter.highlightPositionMap = highlightPositions.snapshot()
    }

    private data class HighlightParagraph(
        val start: Int,
        val length: Int,
        val indentLength: Int,
        val projection: ContentPositionMap?,
        val html: Spanned?,
    ) {
        val end: Int get() = start + length

        fun position(sourcePosition: Int, end: Boolean = false): Int = start +
            checkNotNull(projection).outputPosition(sourcePosition, if (end) {
                ContentPositionMap.Affinity.AFTER
            } else {
                ContentPositionMap.Affinity.BEFORE
            })

        fun range(start: Int, end: Int) = NativeHighlightPositionMap.Range(position(start), position(end, true))
    }

    private data class HighlightTextRun(
        val start: Int,
        val end: Int,
        val canonicalStart: Int,
        val canonicalEnd: Int,
    )

    /** Coordinates follow the same append operations as the existing paragraph buffer. */
    private class HighlightTextPositions {
        val runs = ArrayList<HighlightTextRun>()
        private var length = 0

        fun add(size: Int, canonicalStart: Int, canonicalEnd: Int) {
            if (size == 0) return
            runs.add(HighlightTextRun(length, length + size, canonicalStart, canonicalEnd))
            length += size
        }

        fun addSource(paragraph: HighlightParagraph, start: Int, end: Int) {
            // The injected prefix may be rendered after a full image; remove it by source range,
            // not by deleting the first N columns of the eventual displayed paragraph.
            val prefixEnd = minOf(end, paragraph.indentLength)
            if (start < prefixEnd) add(prefixEnd - start, paragraph.start, paragraph.start)
            val textStart = maxOf(start, paragraph.indentLength)
            if (textStart < end) add(end - textStart, paragraph.position(textStart), paragraph.position(end, true))
        }

        fun addImage(paragraph: HighlightParagraph, start: Int, end: Int) {
            val range = paragraph.range(start, end)
            add(1, range.start, range.endExclusive)
        }

        fun clear() {
            runs.clear()
            length = 0
        }
    }

    private fun appendHighlightText(text: String, canonicalStart: Int, canonicalEnd: Int) {
        highlightPositions.append(text, canonicalStart, canonicalEnd)
        highlightDisplayLength += text.length
    }

    private fun recordHighlightText(displayStart: Int, text: String, positions: HighlightTextPositions, textStart: Int) {
        // Existing HTML pagination can reserve an implicit paragraph break outside line.text.
        // Keep the manual-highlight map in the exact existing chapterPosition domain.
        if (displayStart > highlightDisplayLength) {
            val anchor = positions.runs.firstOrNull()?.canonicalStart ?: 0
            appendHighlightText("\n".repeat(displayStart - highlightDisplayLength), anchor, anchor)
        }
        check(displayStart == highlightDisplayLength) { "Highlight positions must follow display order" }
        val textEnd = textStart + text.length
        positions.runs.forEach { run ->
            val start = maxOf(textStart, run.start)
            val end = minOf(textEnd, run.end)
            if (start < end) {
                val linear = run.end - run.start == run.canonicalEnd - run.canonicalStart
                val canonicalStart = if (linear) run.canonicalStart + start - run.start else run.canonicalStart
                val canonicalEnd = if (linear) run.canonicalStart + end - run.start else run.canonicalEnd
                appendHighlightText(text.substring(start - textStart, end - textStart), canonicalStart, canonicalEnd)
            }
        }
        check(highlightDisplayLength == displayStart + text.length) { "Highlight text provenance has a gap" }
    }

    private fun allocateFloatArray(size: Int): FloatArray {
        if (size > floatArray.size) {
            floatArray = FloatArray(size)
        }
        return floatArray
    }

    private fun measureTextSplit(
        text: String,
        widthsArray: FloatArray,
        start: Int = 0
    ): Pair<ArrayList<String>, ArrayList<Float>> {
        val length = text.length
        var clusterCount = 0
        for (i in start..<start + length) {
            if (widthsArray[i] > 0) clusterCount++
        }
        val widths = ArrayList<Float>(clusterCount)
        val stringList = ArrayList<String>(clusterCount)
        var i = 0
        while (i < length) {
            val clusterBaseIndex = i++
            widths.add(widthsArray[start + clusterBaseIndex])
            while (i < length && widthsArray[start + i] == 0f && !isZeroWidthChar(text[i])) {
                i++
            }
            stringList.add(text.substring(clusterBaseIndex, i))
        }
        return stringList to widths
    }

    private fun isZeroWidthChar(char: Char): Boolean {
        val code = char.code
        return code == 8203 || code == 8204 || code == 8205 || code == 8288
    }

}

internal fun shouldCommitPendingTextPage(lineCount: Int): Boolean {
    // 章节末尾的 [newpage] 会留下一个没有后续内容的待分页对象。
    return lineCount > 0
}
