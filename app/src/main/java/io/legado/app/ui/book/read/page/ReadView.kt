package io.legado.app.ui.book.read.page

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.widget.FrameLayout
import io.legado.app.R
import io.legado.app.constant.PageAnim
import io.legado.app.data.entities.BookProgress
import io.legado.app.data.entities.Bookmark
import io.legado.app.help.ai.AiPurifyChapterSlice
import io.legado.app.help.book.ReaderSceneDraft
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.EpubLayoutPreferences
import io.legado.app.help.book.isEpub
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadCharacterMarkSettings
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.book.read.ContentEditDialog
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.read.epub.EpubLayoutController
import io.legado.app.ui.book.read.epub.EpubAnimationFrames
import io.legado.app.ui.book.read.epub.EpubStartupTiming
import io.legado.app.ui.book.read.createBookmark
import io.legado.app.ui.book.read.CharacterNameMarks
import io.legado.app.ui.book.read.createTextHighlight
import io.legado.app.ui.book.read.page.api.DataSource
import io.legado.app.ui.book.read.page.api.ReaderContentEditTarget
import io.legado.app.ui.book.read.page.api.ReaderSelection
import io.legado.app.ui.book.read.page.api.ReaderSelectionSource
import io.legado.app.ui.book.read.page.api.IllustrationParagraph
import io.legado.app.ui.book.read.page.api.illustrationSelection
import io.legado.app.ui.book.read.page.api.SelectionEdgeHold
import io.legado.app.ui.book.read.page.api.readerWordBoundary
import io.legado.app.ui.book.read.page.delegate.CoverPageDelegate
import io.legado.app.ui.book.read.page.delegate.EffectPageDelegate
import io.legado.app.ui.book.read.page.delegate.HorizontalPageDelegate
import io.legado.app.ui.book.read.page.delegate.NoAnimPageDelegate
import io.legado.app.ui.book.read.page.delegate.PageDelegate
import io.legado.app.ui.book.read.page.delegate.ScrollPageDelegate
import io.legado.app.ui.book.read.page.delegate.SimulationPageDelegate
import io.legado.app.ui.book.read.page.delegate.SlidePageDelegate
import io.legado.app.ui.book.read.page.entities.PageDirection
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextPage
import io.legado.app.ui.book.read.page.entities.TextPos
import io.legado.app.ui.book.read.page.entities.column.ImageColumn
import io.legado.app.ui.book.read.page.entities.column.SceneIllustrationColumn
import io.legado.app.ui.book.read.page.entities.column.TextBaseColumn
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.ui.book.read.page.provider.LayoutProgressListener
import io.legado.app.ui.book.read.page.provider.NativeReaderSelectionSource
import io.legado.app.ui.book.read.page.provider.NativeTextHighlightResolver
import io.legado.app.ui.book.read.page.provider.TextPageFactory
import io.legado.app.ui.design.components.view.NgBackdropSourceLayout
import io.legado.app.utils.activity
import io.legado.app.utils.invisible
import io.legado.app.utils.longToastOnUi
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.throttle
import io.legado.app.utils.getPrefBoolean
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * 阅读视图
 */
class ReadView(context: Context, attrs: AttributeSet) :
    FrameLayout(context, attrs),
    DataSource, LayoutProgressListener {

    val callBack: CallBack get() = activity as CallBack
    var pageFactory: TextPageFactory = TextPageFactory(this)
    var pageDelegate: PageDelegate? = null
        private set(value) {
            field?.onDestroy()
            field = null
            field = value
            upContent()
        }
    override var isScroll = false
    private class SceneDraftFollow(
        val draft: ReaderSceneDraft,
        val viewport: ReadBook.ProgressSyncToken,
        val chapterIndex: Int,
        val position: Int,
    )
    @Volatile private var pendingSceneDraftFollow: SceneDraftFollow? = null
    private var appliedPageAnim: Int? = null
    internal val pendingConfiguredPageAnim: Int?
        get() = if (isAutoPage) null else ReadBook.pageAnim().takeUnless { it == appliedPageAnim }

    val prevPage by lazy { PageView(context) }
    val curPage by lazy { PageView(context) }
    val nextPage by lazy { PageView(context) }
    // Anchor the glass to the page without drawing titles, text, or reader chrome into it.
    internal val liquidGlassBackdropSource: View = object : NgBackdropSourceLayout(context) {
        override fun drawForBackdrop(canvas: Canvas) {
            curPage.drawPageBackground(canvas)
        }
    }.apply {
        id = R.id.ng_liquid_glass_backdrop_source
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val nativeSelectionSource: ReaderSelectionSource by lazy { NativeReaderSelectionSource(this) }
    private val selectionSource: ReaderSelectionSource
        get() = epubLayout?.takeIf { it.active } ?: nativeSelectionSource
    private var epubLayout: EpubLayoutController? = null
    private var openingTiming = if (io.legado.app.BuildConfig.DEBUG) EpubStartupTiming("reader").also { it.mark("created") } else null
    private var textSelectAble = AppConfig.textSelectAble
    private var textHighlights: List<Bookmark> = emptyList()
    private var characterNames = CharacterNameMarks.empty
    private val epubViewport = Rect()
    private var epubPointerSequence = false
    private var epubCover = false
    internal var externalPageFrames: EpubAnimationFrames? = null
        private set
    internal val externalPageSnapshots: Pair<Bitmap, Bitmap>? get() = externalPageFrames?.snapshots
    private var externalAnimationCommit: (() -> Unit)? = null
    private var externalAnimationFinishing = false
    private var pendingExternalFramePreparation: EpubAnimationFrames? = null
    private var pendingExternalFrameRendering: AtomicBoolean? = null
    private var nativeTapReceivedAt: Long? = null
    private var nativeTurnTiming: io.legado.app.ui.book.read.epub.EpubStartupTiming? = null
    private val retiredExternalFrames = mutableSetOf<EpubAnimationFrames>()
    private val frameReleaseHandler = Handler(Looper.getMainLooper())

    private fun captureNativeFrame(): Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        // Information is composed after the authored canvas, never underneath a translucent one.
        curPage.drawPageBackground(Canvas(it))
    }

    private fun animateLayoutFrames(prepared: EpubAnimationFrames, direction: Int, started: () -> Unit, commit: () -> Unit) {
        finishLayoutFrames()
        val delegate = pageDelegate as? HorizontalPageDelegate
        if (delegate == null) {
            prepared.close(); started(); commit()
            return
        }
        delegate.abortAnim()
        if (delegate is SimulationPageDelegate && prepared.recorded && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            pendingExternalFramePreparation = prepared
            val rendering = AtomicBoolean(true)
            pendingExternalFrameRendering = rendering
            // Freeze the existing source immediately, as cover/slide already do. The live
            // move can now overlap bitmap preparation without exposing an intermediate DOM.
            externalPageFrames = prepared
            externalAnimationCommit = commit
            externalAnimationFinishing = false
            invalidate()
            val timing = EpubStartupTiming("curl-flatten")
            val content = curPage.contentViewport
            val bounds = Rect(0, 0, content.width, content.height)
            offsetDescendantRectToMyCoords(content, bounds)
            prepared.flattenForCurlAsync(rendering::get, submitted = {
                if (pendingExternalFramePreparation === prepared && !externalAnimationFinishing) started()
            }, headerHeight = bounds.top, footerHeight = height - bounds.bottom, foldedFirst = direction > 0) { result ->
                if (pendingExternalFramePreparation !== prepared) {
                    result.fold(onSuccess = ::retireLayoutFrames, onFailure = { retireLayoutFrames(prepared) })
                    return@flattenForCurlAsync
                }
                pendingExternalFramePreparation = null
                pendingExternalFrameRendering = null
                if (externalAnimationFinishing) {
                    // A repeated tap has already completed this turn using its recorded
                    // target. Keep that handoff; a late raster must never restart the curl.
                    result.onSuccess { frames ->
                        frames.first.prepareToDraw()
                        frames.second.prepareToDraw()
                        externalPageFrames = frames
                    }
                    invalidate()
                    return@flattenForCurlAsync
                }
                val frames = result.getOrElse { timing.mark("worker-unavailable"); prepared.flattenForCurl() }
                timing.mark("ready shader=${frames.curlPages} hardware=${frames.first.bitmap?.config == Bitmap.Config.HARDWARE &&
                    frames.second.bitmap?.config == Bitmap.Config.HARDWARE}")
                startLayoutFrames(frames, delegate, direction, {}, commit)
            }
            return
        }
        val frames = if (delegate is SimulationPageDelegate && prepared.recorded) {
            val timing = io.legado.app.ui.book.read.epub.EpubStartupTiming("curl-flatten")
            prepared.flattenForCurl().also {
                timing.mark("ready hardware=${it.first.bitmap?.config == Bitmap.Config.HARDWARE &&
                    it.second.bitmap?.config == Bitmap.Config.HARDWARE}")
            }
        } else prepared
        startLayoutFrames(frames, delegate, direction, started, commit)
    }

    private fun startLayoutFrames(frames: EpubAnimationFrames, delegate: HorizontalPageDelegate,
                                  direction: Int, started: () -> Unit, commit: () -> Unit) {
        frames.first.prepareToDraw()
        frames.second.prepareToDraw()
        externalPageFrames = frames
        externalAnimationCommit = commit
        externalAnimationFinishing = false
        // The controller may move the live WebView only after both frozen frames are installed.
        started()
        if (delegate is NoAnimPageDelegate && !autoPager.isRunning) { completeLayoutFrames(); return }
        if (autoPager.isRunning && !AppConfig.isEInkMode) { invalidate(); return }
        delegate.startExternalAnimation(if (direction > 0) PageDirection.NEXT else PageDirection.PREV, defaultAnimationSpeed)
        invalidate()
    }

    private fun finishLayoutFrames() {
        // The asynchronous producer retains its input until both GPU fences complete.
        val preparing = pendingExternalFramePreparation
        pendingExternalFrameRendering?.set(false)
        pendingExternalFrameRendering = null
        pendingExternalFramePreparation = null
        val frames = externalPageFrames ?: return
        externalAnimationCommit = null
        // Abort while the external-frame guard is still installed; never advance native pages.
        (pageDelegate as? HorizontalPageDelegate)?.abortAnim()
        externalPageFrames = null
        externalAnimationCommit = null
        externalAnimationFinishing = false
        (pageDelegate as? HorizontalPageDelegate)?.upRecorder()
        if (frames !== preparing) retireLayoutFrames(frames)
        invalidate()
    }

    private fun retireLayoutFrames(frames: EpubAnimationFrames) {
        if (frames.needsFrameCommit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            isHardwareAccelerated && isAttachedToWindow && isShown && viewTreeObserver.isAlive) {
            // A pooled RenderNode must survive until the live handoff frame is submitted.
            retiredExternalFrames.add(frames)
            viewTreeObserver.registerFrameCommitCallback {
                frameReleaseHandler.post { retiredExternalFrames.remove(frames); frames.close() }
            }
        } else frameReleaseHandler.post { frames.close() }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        stopNativeSelectionEdge()
        cancelSceneDraftFollow()
        if (pendingExternalFramePreparation != null) finishLayoutFrames()
        super.onDetachedFromWindow()
        retiredExternalFrames.forEach { it.close() }
        retiredExternalFrames.clear()
    }

    private fun completeLayoutFrames() {
        val commit = externalAnimationCommit ?: return
        pendingExternalFrameRendering?.set(false)
        externalAnimationCommit = null
        externalAnimationFinishing = true
        // Like native repeated taps, complete the current turn before accepting the next one.
        (pageDelegate as? HorizontalPageDelegate)?.abortAnim()
        commit()
        invalidate()
    }

    private fun bindEpubLayout() {
        if (ReadBook.book?.isEpub == true && epubLayout == null) {
            epubLayout = EpubLayoutController(this,
                blankTap = { x, y -> startX = x; startY = y; onSingleTapUp() },
                chapterTurn = turn@{ direction ->
                    val preview = pageFactory.scrollPreview
                    if (preview != null && direction in -1..1) {
                        if (!preview.moveToChapterPosition(preview.currentChapter.position + direction, 0)) return@turn false
                        upContent(resetPageOffset = false)
                        return@turn true
                    }
                    when (direction) {
                        1 -> ReadBook.moveToNextChapter(true)
                        -1 -> ReadBook.moveToPrevChapter(upContent = true, toLast = false)
                        else -> {
                            val target = (preview?.currentChapter?.position ?: ReadBook.durChapterIndex) + direction
                            if (target in 0 until ReadBook.chapterSize) ReadBook.openChapter(target)
                        }
                    }
                    true
                },
                reportPage = { index, count, cover ->
                    curPage.setLayoutPageLabel(index, count)
                    setEpubViewportFull(cover)
                    if (count > 0) { openingTiming?.mark("epub-ready"); openingTiming = null }
                },
                requestViewport = ::setEpubViewportFull,
                reportError = { message -> context.longToastOnUi(message) },
                nativeFrame = ::captureNativeFrame,
                nativeBackground = { canvas -> curPage.drawPageBackground(canvas) },
                recordAnimationFrames = { Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    isHardwareAccelerated && !autoPager.isRunning &&
                    (pageDelegate is CoverPageDelegate || pageDelegate is SlidePageDelegate ||
                        pageDelegate is SimulationPageDelegate || pageDelegate is NoAnimPageDelegate) },
                nativeChrome = { canvas, hideHeader, hideFooter ->
                    curPage.drawInformation(canvas, hideHeader, hideFooter)
                },
                animate = ::animateLayoutFrames,
                finishAnimation = ::finishLayoutFrames,
                completeAnimation = ::completeLayoutFrames,
                animationsEnabled = { autoPager.isRunning && !AppConfig.isEInkMode ||
                    pageDelegate is HorizontalPageDelegate && pageDelegate !is NoAnimPageDelegate },
                autoPaging = { autoPager.isRunning },
                isScroll = { isScroll },
                manualScroll = ::onManualScroll,
                scrollAloudLine = { pageFactory.scrollAloudLine },
                scrollAnimationStart = ::onScrollAnimStart,
                scrollAnimationStop = ::onScrollAnimStop,
                publisherStyle = { EpubLayoutPreferences.read(ReadBook.book?.bookUrl).getValue(EpubLayoutPreferences.PUBLISHER) },
                position = { pageFactory.scrollPreview?.position ?: ReadBook.durChapterPos },
                neighboringChapters = {
                    pageFactory.scrollPreview?.let { listOfNotNull(it.prevChapter, it.currentChapter, it.nextChapter) }
                        ?: listOfNotNull(ReadBook.prevTextChapter, ReadBook.curTextChapter, ReadBook.nextTextChapter)
                },
                commitPosition = { chapter, position ->
                    val preview = pageFactory.scrollPreview
                    if (preview != null) {
                        val changed = preview.currentChapter.position != chapter
                        if (preview.moveToChapterPosition(chapter, position) && changed) {
                            post { if (pageFactory.scrollPreview === preview) upContent(resetPageOffset = false) }
                        }
                    } else when (chapter - ReadBook.durChapterIndex) {
                        0 -> if (position != ReadBook.durChapterPos) ReadBook.commitContentPosition(position)
                        1 -> ReadBook.moveToNextChapter(true, restartReadAloud = !isScroll, startPosition = position)
                        -1 -> ReadBook.moveToPrevChapter(true, restartReadAloud = !isScroll, startPosition = position)
                    }
                    upProgress()
                },
                selectionChanged = { value, finished ->
                    isTextSelected = value != null
                    if (value == null) callBack.onCancelSelect()
                    else {
                        val scale = resources.displayMetrics.density
                        val left = value.getInt("leftPx")
                        val top = value.getInt("topPx")
                        val start = value.getJSONObject("start")
                        val end = value.getJSONObject("end")
                        callBack.upSelectedStart(left + start.getDouble("left").toFloat() * scale,
                            top + start.getDouble("bottom").toFloat() * scale, top + start.getDouble("top").toFloat() * scale)
                        callBack.upSelectedEnd(left + end.getDouble("right").toFloat() * scale,
                            top + end.getDouble("bottom").toFloat() * scale)
                        if (finished) callBack.showTextActionMenu()
                    }
                },
                highlightClick = { bookmark, x, top, bottom ->
                    callBack.onTextHighlightClick(bookmark, x, top, bottom)
                },
                characterClick = callBack::onCharacterNameClick,
                imageLongPress = { x, y, src -> (activity as? ReadBookActivity)?.onImageLongPress(x, y, src) },
                sceneDraftAction = { id, action -> (activity as? ReadBookActivity)?.onSceneDraftAction(id, action) },
                savedScenePreview = { saved -> (activity as? ReadBookActivity)?.onSavedScenePreview(saved) },
                openingPreparation = { (activity as? ReadBookActivity)?.epubOpeningPreparation },
                openingPreview = { (activity as? ReadBookActivity)?.epubOpeningPreview },
            )
        }
        epubLayout?.bind(ReadBook.book, pageFactory.scrollPreview?.currentChapter ?: currentChapter)
        epubLayout?.setSelectionEnabled(textSelectAble)
        epubLayout?.setTextHighlights(textHighlights)
        epubLayout?.setCharacterNames(characterNames)
        epubLayout?.syncAloudHighlight()
        if (epubLayout?.active != true) { epubCover = false; curPage.setLayoutPageLabel(0, 0) }
        curPage.contentViewport.visibility = if (epubLayout?.active == true) INVISIBLE else VISIBLE
        post { updateEpubViewport() }
    }

    private fun setEpubViewportFull(full: Boolean) {
        if (epubCover == full) return
        epubCover = full
        post { updateEpubViewport() }
    }

    private fun updateEpubViewport() {
        val viewport = curPage.contentViewport
        val normal = Rect(0, 0, viewport.width, viewport.height)
        offsetDescendantRectToMyCoords(viewport, normal)
        val chromeTop = normal.top
        val chromeBottom = normal.bottom
        // TextView bounds exclude the information bars, but native text padding lives in
        // ChapterProvider rather than View.padding. EPUB must include that same padding.
        normal.left += ChapterProvider.paddingLeft
        normal.top += ChapterProvider.paddingTop
        normal.right -= ChapterProvider.paddingRight
        normal.bottom -= ChapterProvider.paddingBottom
        if (normal.width() <= 0 || normal.height() <= 0) return
        epubLayout?.insets(normal.left, normal.top, width - normal.right, height - normal.bottom,
            chromeTop, height - chromeBottom)
        // The browser canvas covers the page; the document retains this same safe rectangle
        // inside its frame via readerInsets, without changing text pagination dimensions.
        epubViewport.set(0, 0, width, height)
        epubLayout?.viewport(0, 0, width, height, true)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        updateEpubViewport()
    }
    val defaultAnimationSpeed = 300
    private var pressDown = false
    private var isMove = false

    //起始点
    var startX: Float = 0f
    var startY: Float = 0f

    //上一个触碰点
    var lastX: Float = 0f
    var lastY: Float = 0f

    //触碰点
    var touchX: Float = 0f
    var touchY: Float = 0f

    //是否停止动画动作
    var isAbortAnim = false

    //长按
    private var longPressed = false
    private val longPressTimeout = 600L
    private val longPressRunnable = Runnable {
        longPressed = true
        onLongPress()
    }
    var isTextSelected = false
    private var pressOnTextSelected = false
    private val initialTextPos = TextPos(0, 0, 0)
    private val nativeSelectionEdge = SelectionEdgeHold()
    private var nativeSelectionDragging = false
    private var nativeMovingStart = false
    private var nativeSelectionX = 0f
    private var nativeSelectionTurn = false
    private var nativeSelectionMenuPending = false
    private var nativeSelectionFramePosted = false
    private var lastSelectionScrollFrame = 0L
    private var selectionScrollRemainder = 0f
    private val selectionScreenPosition = IntArray(2)
    private val nativeSelectionFrame = Runnable {
        nativeSelectionFramePosted = false
        advanceNativeSelection()
    }

    private val slopSquare by lazy { ViewConfiguration.get(context).scaledTouchSlop }
    private var pageSlopSquare: Int = slopSquare
    var pageSlopSquare2: Int = pageSlopSquare * pageSlopSquare
    private var pageTouchClick: Int = 0
    private val tlRect = RectF()
    private val tcRect = RectF()
    private val trRect = RectF()
    private val mlRect = RectF()
    private val mcRect = RectF()
    private val mrRect = RectF()
    private val blRect = RectF()
    private val bcRect = RectF()
    private val brRect = RectF()
    private val upProgressThrottle = throttle(200) { post { upProgress() } }
    val autoPager = AutoPager(this)
    val isAutoPage get() = autoPager.isRunning

    init {
        if (!isInEditMode) {
            upBg()
            setWillNotDraw(false)
            upPageAnim()
            upPageSlopSquare()
        }
        addView(
            liquidGlassBackdropSource,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        addView(nextPage)
        addView(curPage)
        addView(prevPage)
        prevPage.invisible()
        nextPage.invisible()
        curPage.markAsMainView()
        upPageTouchClick()
        if (openingTiming != null) viewTreeObserver.addOnDrawListener(object : android.view.ViewTreeObserver.OnDrawListener {
            override fun onDraw() {
                if (openingTiming != null && ReadBook.book?.isEpub == false && currentChapter != null &&
                    curPage.textPage.textChapter === currentChapter && curPage.textPage.lineSize > 0 &&
                    !curPage.textPage.isMsgPage && curPage.contentViewport.visibility == VISIBLE) {
                    openingTiming?.mark("native-ready")
                    openingTiming = null
                }
                if (openingTiming == null) post { if (viewTreeObserver.isAlive) viewTreeObserver.removeOnDrawListener(this) }
            }
        })
    }

    private fun setRect9x() {
        tlRect.set(0f + pageTouchClick, 0f, width * 0.33f, height * 0.33f)
        tcRect.set(width * 0.33f, 0f, width * 0.66f, height * 0.33f)
        trRect.set(width * 0.36f, 0f, width.toFloat() - pageTouchClick, height * 0.33f)
        mlRect.set(0f + pageTouchClick, height * 0.33f, width * 0.33f, height * 0.66f)
        mcRect.set(width * 0.33f, height * 0.33f, width * 0.66f, height * 0.66f)
        mrRect.set(width * 0.66f, height * 0.33f, width.toFloat() - pageTouchClick, height * 0.66f)
        blRect.set(0f + pageTouchClick, height * 0.66f, width * 0.33f, height.toFloat())
        bcRect.set(width * 0.33f, height * 0.66f, width * 0.66f, height.toFloat())
        brRect.set(width * 0.66f, height * 0.66f, width.toFloat() - pageTouchClick, height.toFloat())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        setRect9x()
        prevPage.x = -w.toFloat()
        pageDelegate?.setViewSize(w, h)
        if (w > 0 && h > 0) {
            upBg()
            callBack.upSystemUiVisibility()
        }
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (child === curPage && epubLayout?.active == true) {
            val saved = canvas.save()
            canvas.translate(child.x, child.y)
            curPage.drawPageBackground(canvas)
            canvas.restoreToCount(saved)
            return true
        }
        return super.drawChild(canvas, child, drawingTime)
    }

    override fun dispatchDraw(canvas: Canvas) {
        val frames = externalPageFrames
        // The animation frames already contain the complete page and chrome.
        // Resume the live document for its existing visual commit at handoff.
        if (frames == null || externalAnimationFinishing) super.dispatchDraw(canvas)
        if (frames != null) {
            (if (externalAnimationFinishing) frames.second else frames.first).draw(canvas)
            if (!externalAnimationFinishing && pendingExternalFramePreparation == null && !autoPager.isRunning) {
                pageDelegate?.onDraw(canvas)
                epubLayout?.onAnimationFrame()
            }
        } else if (epubLayout?.active != true) {
            pageDelegate?.onDraw(canvas)
            nativeTurnTiming?.mark("animation-draw")
            nativeTurnTiming = null
        } else {
            epubLayout?.drawInformation(canvas)
        }
        autoPager.onDraw(canvas)
    }

    override fun computeScroll() {
        pageDelegate?.computeScroll()
        autoPager.computeOffset()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean {
        return true
    }

    /**
     * 触摸事件
     */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_UP) {
            callBack.screenOffTimerStart()
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            epubPointerSequence = epubLayout?.active == true && epubViewport.contains(event.x.toInt(), event.y.toInt()) &&
                epubLayout?.containsVisibleDocument(event.x, event.y) == true
        }
        if (epubPointerSequence) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                // Match the native path before handing the gesture to the EPUB layout.
                callBack.dismissTextActionMenu()
            }
            val handled = epubLayout?.touch(event) ?: true
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) epubPointerSequence = false
            return handled
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insets = this.rootWindowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.mandatorySystemGestures()
            )
            val height = activity?.windowManager?.currentWindowMetrics?.bounds?.height()
            if (height != null) {
                if (event.y > height.minus(insets.bottom)
                    && event.action != MotionEvent.ACTION_UP
                    && event.action != MotionEvent.ACTION_CANCEL
                ) {
                    return true
                }
            }
        }

        //在多点触控时，事件不走ACTION_DOWN分支而产生的特殊事件处理
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN || event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
            pageDelegate?.onTouch(event)
        }
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                stopNativeSelectionEdge()
                if (isTextSelected) {
                    curPage.cancelSelect()
                    isTextSelected = false
                    pressOnTextSelected = true
                } else {
                    pressOnTextSelected = false
                    callBack.dismissTextActionMenu()
                }
                longPressed = false
                postDelayed(longPressRunnable, longPressTimeout)
                pressDown = true
                isMove = false
                pageDelegate?.onTouch(event)
                pageDelegate?.onDown()
                setStartPoint(event.x, event.y, false)
            }

            MotionEvent.ACTION_MOVE -> {
                if (!pressDown) return true
                val absX = abs(startX - event.x)
                val absY = abs(startY - event.y)
                if (!isMove) {
                    isMove = absX > slopSquare || absY > slopSquare
                }
                if (isMove) {
                    longPressed = false
                    removeCallbacks(longPressRunnable)
                    if (isTextSelected) {
                        selectText(event.x, event.y)
                        updateNativeSelectionEdge(event.x, event.y)
                    } else {
                        pageDelegate?.onTouch(event)
                    }
                }
            }

            MotionEvent.ACTION_UP -> {
                val receivedAt = android.os.SystemClock.elapsedRealtime() -
                    (android.os.SystemClock.uptimeMillis() - event.eventTime).coerceAtLeast(0)
                if (io.legado.app.BuildConfig.DEBUG) EpubStartupTiming("txt-pointer", receivedAt).mark("up")
                removeCallbacks(longPressRunnable)
                if (!pressDown) return true
                pressDown = false
                if (!pageDelegate!!.isMoved && !isMove) {
                    if (!longPressed && !pressOnTextSelected) {
                        if (!curPage.onClick(startX, startY, event.x, event.y)) {
                            nativeTapReceivedAt = receivedAt
                            try { onSingleTapUp() } finally { nativeTapReceivedAt = null }
                        }
                        return true
                    }
                }
                if (isTextSelected) {
                    if (!finishNativeSelectionDrag()) callBack.showTextActionMenu()
                } else if (pageDelegate!!.isMoved) {
                    pageDelegate?.onTouch(event)
                }
                pressOnTextSelected = false
            }

            MotionEvent.ACTION_CANCEL -> {
                stopNativeSelectionEdge()
                removeCallbacks(longPressRunnable)
                if (!pressDown) return true
                pressDown = false
                if (isTextSelected) {
                    callBack.showTextActionMenu()
                } else if (pageDelegate!!.isMoved) {
                    pageDelegate?.onTouch(event)
                }
                pressOnTextSelected = false
                autoPager.resume()
            }
        }
        return true
    }

    /** Dispatch the existing search match to the active layout; matching stays in the view model. */
    fun showSearchResult(chapter: TextChapter, positions: Array<Int>, selecting: (Boolean) -> Unit) {
        if (ReadBook.book?.isEpub == true) {
            bindEpubLayout()
            ReadBook.commitContentPosition(positions[6])
            epubLayout?.showSearchResult(chapter, positions[6], positions[5])
            return
        }
        val (pageIndex, lineIndex, charIndex, addLine, charIndex2) = positions
        ReadBook.skipToPage(pageIndex) {
            selecting(true)
            curPage.selectStartMoveIndex(0, lineIndex, charIndex)
            when (addLine) {
                0 -> curPage.selectEndMoveIndex(
                    0,
                    lineIndex,
                    charIndex + positions[5] - 1
                )

                1 -> curPage.selectEndMoveIndex(
                    0, lineIndex + 1, charIndex2
                )
                //consider change page, jump to scroll position
                -1 -> curPage.selectEndMoveIndex(1, 0, charIndex2)
            }
            isTextSelected = true
            selecting(false)
        }
    }

    internal fun revealSceneIllustration(
        chapter: TextChapter,
        imageId: String,
        alignInScroll: Boolean = false,
        onUnavailable: () -> Unit = {},
    ) {
        if (ReadBook.curTextChapter !== chapter) return
        if (ReadBook.book?.isEpub == true) {
            bindEpubLayout()
            epubLayout?.revealSceneIllustration(chapter, imageId, onUnavailable) ?: onUnavailable()
            return
        }
        for (page in chapter.pages) {
            val line = page.lines.firstOrNull { line ->
                line.columns.any { column -> (column as? ImageColumn)?.sceneIllustration?.image?.id == imageId }
            } ?: continue
            ReadBook.skipToPage(page.index) {
                if (alignInScroll && isScroll && ReadBook.curTextChapter === chapter && ReadBook.durPageIndex == page.index) {
                    curPage.scroll(-line.lineTop.toInt())
                }
            }
            return
        }
        onUnavailable()
    }

    fun cancelSelect(clearSearchResult: Boolean = false) {
        stopNativeSelectionEdge()
        nativeSelectionMenuPending = false
        if (epubLayout?.active == true && clearSearchResult) {
            epubLayout?.clearSelection()
            isTextSelected = false
            return
        }
        if (isTextSelected) {
            if (epubLayout?.active == true) epubLayout?.clearSelection()
            else curPage.cancelSelect(clearSearchResult)
            isTextSelected = false
        }
    }

    fun moveSelectionHandle(start: Boolean, x: Float, y: Float) {
        if (epubLayout?.active == true) {
            epubLayout?.moveSelection(start, x, y)
            return
        }
        if (!nativeSelectionDragging) return
        val localX = x - selectionScreenPosition[0]
        val localY = y - selectionScreenPosition[1]
        nativeMovingStart = start
        if (!nativeSelectionTurn) {
            val leftHandle = if (start) !curPage.getReverseEndCursor() else curPage.getReverseStartCursor()
            moveNativeSelectionEndpoint(localX, localY)
            nativeMovingStart = if (leftHandle) !curPage.getReverseStartCursor() else curPage.getReverseEndCursor()
        }
        updateNativeSelectionEdge(localX, localY)
    }

    fun beginSelectionHandleDrag(start: Boolean) {
        val layout = epubLayout?.takeIf { it.active }
        if (layout != null) layout.beginSelectionHandleDrag(start)
        else {
            getLocationOnScreen(selectionScreenPosition)
            nativeMovingStart = start
            nativeSelectionDragging = true
        }
    }

    fun cancelSelectionHandleDrag() {
        epubLayout?.takeIf { it.active }?.cancelSelectionHandleDrag()
        stopNativeSelectionEdge()
        nativeSelectionMenuPending = false
    }

    /** EPUB publishes its menu after the final endpoint is ready. */
    fun finishSelectionHandleDrag(): Boolean {
        val layout = epubLayout?.takeIf { it.active } ?: return finishNativeSelectionDrag()
        layout.finishSelectionDrag()
        return true
    }

    private fun moveNativeSelectionEndpoint(x: Float, y: Float) {
        if (nativeMovingStart) curPage.selectStartMove(x, y) else curPage.selectEndMove(x, y)
    }

    private fun updateNativeSelectionEdge(x: Float, y: Float) {
        if (!nativeSelectionDragging) return
        nativeSelectionX = x
        val direction = curPage.selectionEdge(y, 32f * resources.displayMetrics.density)
        if (direction != nativeSelectionEdge.direction) {
            lastSelectionScrollFrame = 0L
            selectionScrollRemainder = 0f
        }
        nativeSelectionEdge.update(direction, SystemClock.uptimeMillis())
        if (direction != 0) scheduleNativeSelectionFrame()
    }

    private fun scheduleNativeSelectionFrame() {
        if (nativeSelectionFramePosted || !nativeSelectionDragging || nativeSelectionEdge.direction == 0) return
        nativeSelectionFramePosted = true
        postOnAnimation(nativeSelectionFrame)
    }

    private fun advanceNativeSelection() {
        if (!nativeSelectionDragging || !isTextSelected || !isAttachedToWindow) return
        val now = SystemClock.uptimeMillis()
        val direction = nativeSelectionEdge.direction
        val delegate = pageDelegate
        if (nativeSelectionEdge.canAdvance(now) && !nativeSelectionTurn && delegate != null && !delegate.isRunning) {
            if (isScroll) {
                if (curPage.retainSelectionViewport()) {
                    val elapsed = if (lastSelectionScrollFrame == 0L) 16L else (now - lastSelectionScrollFrame).coerceIn(1L, 32L)
                    lastSelectionScrollFrame = now
                    val distance = elapsed * resources.displayMetrics.density * 0.40f + selectionScrollRemainder
                    val pixels = distance.toInt()
                    selectionScrollRemainder = distance - pixels
                    if (pixels > 0) {
                        onManualScroll()
                        curPage.scroll(-direction * pixels)
                        nativeMovingStart = curPage.extendSelectionToVisibleEdge(direction, nativeMovingStart, nativeSelectionX)
                    }
                }
            } else {
                curPage.extendSelectionToPage(direction, nativeMovingStart, nativeSelectionX)?.let { start ->
                    nativeMovingStart = start
                    nativeSelectionEdge.advanced(now, continuous = false)
                    nativeSelectionTurn = true
                    if (direction > 0) delegate.nextPageByAnim(defaultAnimationSpeed)
                    else delegate.prevPageByAnim(defaultAnimationSpeed)
                    if (!delegate.isRunning && nativeSelectionTurn) finishNativeSelectionTurn(turnSucceeded = false)
                }
            }
        }
        scheduleNativeSelectionFrame()
    }

    private fun stopNativeSelectionEdge() {
        removeCallbacks(nativeSelectionFrame)
        nativeSelectionFramePosted = false
        nativeSelectionDragging = false
        nativeSelectionEdge.update(0, SystemClock.uptimeMillis())
        lastSelectionScrollFrame = 0L
        selectionScrollRemainder = 0f
    }

    private fun finishNativeSelectionDrag(): Boolean {
        stopNativeSelectionEdge()
        if (nativeSelectionTurn) nativeSelectionMenuPending = true
        return nativeSelectionTurn
    }

    private fun finishNativeSelectionTurn(turnSucceeded: Boolean) {
        nativeSelectionTurn = false
        curPage.finishSelectionTurn(turnSucceeded)
        if (!turnSucceeded) nativeSelectionEdge.update(0, SystemClock.uptimeMillis())
        if (nativeSelectionMenuPending) {
            nativeSelectionMenuPending = false
            if (isTextSelected) callBack.showTextActionMenu()
        }
    }

    fun setSelectionHighlightTransparent(transparent: Boolean) {
        epubLayout?.setSelectionHighlightTransparent(transparent)
        curPage.setSelectionHighlightTransparent(transparent)
        prevPage.setSelectionHighlightTransparent(transparent)
        nextPage.setSelectionHighlightTransparent(transparent)
    }

    fun upSelectAble(enabled: Boolean) {
        textSelectAble = enabled
        curPage.upSelectAble(enabled)
        epubLayout?.setSelectionEnabled(enabled)
    }

    /**
     * 更新状态栏
     */
    fun upStatusBar() {
        curPage.upStatusBar()
        prevPage.upStatusBar()
        nextPage.upStatusBar()
    }

    internal fun setCharacterNames(marks: CharacterNameMarks) {
        if (characterNames.sameEntriesAs(marks)) return
        characterNames = marks
        epubLayout?.setCharacterNames(marks)
        curPage.setCharacterNames(marks)
        prevPage.setCharacterNames(marks)
        nextPage.setCharacterNames(marks)
    }

    internal fun setCharacterMarkSettings(settings: ReadCharacterMarkSettings) {
        epubLayout?.setCharacterMarkSettings(settings)
        curPage.setCharacterMarkSettings(settings)
        prevPage.setCharacterMarkSettings(settings)
        nextPage.setCharacterMarkSettings(settings)
    }

    fun setTextHighlights(bookmarks: List<Bookmark>) {
        textHighlights = bookmarks
        epubLayout?.setTextHighlights(bookmarks)
        curPage.setTextHighlights(bookmarks)
        prevPage.setTextHighlights(bookmarks)
        nextPage.setTextHighlights(bookmarks)
    }

    fun upTipVisibility(readerOverlayVisible: Boolean) {
        curPage.upTipVisibility(readerOverlayVisible)
        prevPage.upTipVisibility(readerOverlayVisible)
        nextPage.upTipVisibility(readerOverlayVisible)
        // EPUB 的页眉页脚由本层 dispatchDraw 手动绘制，只刷新子控件会留下浮层期间的旧画面。
        if (epubLayout?.active == true) invalidate()
    }

    /**
     * 保存开始位置
     */
    fun setStartPoint(x: Float, y: Float, invalidate: Boolean = true) {
        startX = x
        startY = y
        lastX = x
        lastY = y
        touchX = x
        touchY = y

        if (invalidate) {
            invalidate()
        }
    }

    /**
     * 保存当前位置
     */
    fun setTouchPoint(x: Float, y: Float, invalidate: Boolean = true) {
        lastX = touchX
        lastY = touchY
        touchX = x
        touchY = y
        if (invalidate) {
            invalidate()
        }
        pageDelegate?.onScroll()
        val offset = touchY - lastY
        touchY -= offset - offset.toInt()
    }

    /**
     * 长按选择
     */
    private fun onLongPress() {
        kotlin.runCatching {
            curPage.longPress(startX, startY) { textPos: TextPos ->
                isTextSelected = true
                pressOnTextSelected = true
                nativeSelectionDragging = true
                nativeMovingStart = false
                initialTextPos.upData(textPos)
                val startPos = textPos.copy()
                val endPos = textPos.copy()
                val page = curPage.relativePage(textPos.relativePagePos)
                val stringBuilder = StringBuilder()
                var cIndex = textPos.columnIndex
                var lineStart = textPos.lineIndex
                var lineEnd = textPos.lineIndex
                for (index in textPos.lineIndex - 1 downTo 0) {
                    val textLine = page.getLine(index)
                    if (textLine.isParagraphEnd) {
                        break
                    } else {
                        stringBuilder.insert(0, textLine.text)
                        lineStart -= 1
                        cIndex += textLine.charSize
                    }
                }
                for (index in textPos.lineIndex until page.lineSize) {
                    val textLine = page.getLine(index)
                    stringBuilder.append(textLine.text)
                    lineEnd += 1
                    if (textLine.isParagraphEnd) {
                        break
                    }
                }
                val word = readerWordBoundary(stringBuilder.toString(), cIndex) ?: return@longPress
                val start = word.first
                val end = word.last + 1
                kotlin.run {
                    var ci = 0
                    for (index in lineStart..lineEnd) {
                        val textLine = page.getLine(index)
                        for (j in textLine.columns.indices) {
                            if (ci == start) {
                                startPos.lineIndex = index
                                startPos.columnIndex = j
                            } else if (ci == end - 1) {
                                endPos.lineIndex = index
                                endPos.columnIndex = j
                                return@run
                            }
                            val column = textLine.getColumn(j)
                            if (column is TextBaseColumn) {
                                ci += column.charData.length
                            } else {
                                ci++
                            }
                        }
                    }
                }
                curPage.selectStartMoveIndex(startPos)
                curPage.selectEndMoveIndex(endPos)
            }
        }
    }

    /**
     * 单击
     */
    private fun onSingleTapUp() {
        when {
            isTextSelected -> Unit
            mcRect.contains(startX, startY) -> if (!isAbortAnim) {
                click(AppConfig.clickActionMC)
            }

            bcRect.contains(startX, startY) -> {
                click(AppConfig.clickActionBC)
            }

            blRect.contains(startX, startY) -> {
                click(AppConfig.clickActionBL)
            }

            brRect.contains(startX, startY) -> {
                click(AppConfig.clickActionBR)
            }

            mlRect.contains(startX, startY) -> {
                click(AppConfig.clickActionML)
            }

            mrRect.contains(startX, startY) -> {
                click(AppConfig.clickActionMR)
            }

            tlRect.contains(startX, startY) -> {
                click(AppConfig.clickActionTL)
            }

            tcRect.contains(startX, startY) -> {
                click(AppConfig.clickActionTC)
            }

            trRect.contains(startX, startY) -> {
                click(AppConfig.clickActionTR)
            }
        }
    }

    /**
     * 点击
     */
    private fun click(action: Int) {
        when (action) {
            0 -> {
                pageDelegate?.dismissSnackBar()
                callBack.showActionMenu()
            }

            1 -> turnPage(1)
            2 -> turnPage(-1)
            3 -> pageFactory.scrollPreview?.openAdjacentChapter(1) ?: ReadBook.moveToNextChapter(true)
            4 -> pageFactory.scrollPreview?.openAdjacentChapter(-1)
                ?: ReadBook.moveToPrevChapter(upContent = true, toLast = false)
            5 -> ReadAloud.prevParagraph(context)
            6 -> ReadAloud.nextParagraph(context)
            7 -> callBack.addBookmark()
            8 -> activity?.showDialogFragment(ContentEditDialog())
            9 -> callBack.changeReplaceRuleState()
            10 -> callBack.openChapterList()
            11 -> callBack.openSearchDrawer(null)
            12 -> ReadBook.syncProgress(
                { progress -> callBack.sureNewProgress(progress) },
                { context.longToastOnUi(context.getString(R.string.upload_book_success)) },
                { context.longToastOnUi(context.getString(R.string.sync_book_progress_success)) })

            13 -> {
                if (BaseReadAloudService.isPlay()) {
                    ReadAloud.pause(context)
                } else {
                    ReadAloud.resume(context)
                }
            }
        }
    }

    /**
     * 选择文本
     */
    private fun selectText(x: Float, y: Float) {
        if (nativeSelectionTurn) return
        if (curPage.hasRetainedSelection) {
            val start = nativeMovingStart
            val leftHandle = if (start) !curPage.getReverseEndCursor() else curPage.getReverseStartCursor()
            moveNativeSelectionEndpoint(x, y)
            nativeMovingStart = if (leftHandle) !curPage.getReverseStartCursor() else curPage.getReverseEndCursor()
            return
        }
        curPage.selectText(x, y) { textPos ->
            val compare = initialTextPos.compare(textPos)
            nativeMovingStart = compare > 0
            when {
                compare > 0 -> {
                    curPage.selectStartMoveIndex(textPos)
                    curPage.selectEndMoveIndex(
                        initialTextPos.relativePagePos,
                        initialTextPos.lineIndex,
                        initialTextPos.columnIndex - 1
                    )
                }

                else -> {
                    curPage.selectStartMoveIndex(initialTextPos)
                    curPage.selectEndMoveIndex(textPos)
                }
            }
        }
    }

    fun stopEpubScroll() { epubLayout?.stopScroll() }

    /**
     * 销毁事件
     */
    fun onDestroy() {
        pageFactory.endScrollPreview()
        pageFactory.clearScrollHighlight()
        stopNativeSelectionEdge()
        cancelSceneDraftFollow()
        nativeSelectionTurn = false
        nativeSelectionMenuPending = false
        finishLayoutFrames()
        epubLayout?.close()
        epubLayout = null
        pageDelegate?.onDestroy()
        curPage.cancelSelect()
        invalidateTextPage()
        setPageBackground(null)
    }

    /**
     * 翻页动画完成后事件
     * @param direction 翻页方向
     */
    fun fillPage(direction: PageDirection): Boolean {
        if (externalPageFrames != null) {
            externalAnimationFinishing = true
            val commit = externalAnimationCommit
            externalAnimationCommit = null
            commit?.invoke()
            return true
        }
        if (autoPager.isRunning && epubLayout?.active == true) {
            if (epubLayout?.readyForAutoPage() != true) return true
            if (epubLayout?.hasNextPage() != true) return false
            epubLayout?.turn(if (direction == PageDirection.PREV) -1 else 1)
            return true
        }
        if (direction != PageDirection.NONE) pendingSceneDraftFollow = null
        val moved = when (direction) {
            PageDirection.PREV -> {
                pageFactory.moveToPrev(true)
            }

            PageDirection.NEXT -> {
                pageFactory.moveToNext(true)
            }

            else -> false
        }
        if (nativeSelectionTurn) finishNativeSelectionTurn(moved)
        return moved
    }

    /**
     * 更新翻页动画
     */
    fun upPageAnim(upRecorder: Boolean = false) {
        upPageAnim(ReadBook.pageAnim(), upRecorder)
    }

    /**
     * 临时应用指定翻页动画，不修改阅读配置
     */
    fun upPageAnim(@PageAnim.Anim pageAnim: Int, upRecorder: Boolean = false) {
        ChapterProvider.upLayout()
        applyPageAnim(pageAnim, upRecorder)
        bindEpubLayout()
        epubLayout?.restyle()
    }


    /** 切换翻页特效后立即生效，不受 upPageAnim 的守卫条件影响。 */
    fun refreshPageEffect() {
        (pageDelegate as? EffectPageDelegate)?.refreshEffect()
        invalidate()
    }

    private fun applyPageAnim(@PageAnim.Anim pageAnim: Int, upRecorder: Boolean = false) {
        if (appliedPageAnim != pageAnim) finishLayoutFrames()
        appliedPageAnim = pageAnim
        isScroll = pageAnim == PageAnim.scrollPageAnim
        if (!isScroll || isAutoPage) {
            pageFactory.endScrollPreview()
            pageFactory.clearScrollHighlight()
        }
        curPage.setAutoPager(autoPager.takeIf { isScroll })
        curPage.setIsScroll(isScroll)
        when (pageAnim) {
            PageAnim.coverPageAnim -> if (pageDelegate !is CoverPageDelegate) {
                pageDelegate = CoverPageDelegate(this)
            }

            PageAnim.slidePageAnim -> if (pageDelegate !is SlidePageDelegate) {
                pageDelegate = SlidePageDelegate(this)
            }

            PageAnim.simulationPageAnim -> if (pageDelegate !is SimulationPageDelegate) {
                pageDelegate = SimulationPageDelegate(this)
            }

            PageAnim.effectPageAnim -> if (pageDelegate !is EffectPageDelegate) {
                pageDelegate = EffectPageDelegate(this)
            } else {
                (pageDelegate as EffectPageDelegate).refreshEffect()
            }

            PageAnim.scrollPageAnim -> if (pageDelegate !is ScrollPageDelegate) {
                pageDelegate = ScrollPageDelegate(this)
            }

            else -> if (pageDelegate !is NoAnimPageDelegate) {
                pageDelegate = NoAnimPageDelegate(this)
            }
        }
        if (upRecorder) {
            (pageDelegate as? HorizontalPageDelegate)?.upRecorder()
            autoPager.upRecorder()
        }
        pageDelegate?.setViewSize(width, height)
    }

    /**
     * 更新阅读内容
     * @param relativePosition 相对位置 -1 上一页 0 当前页 1 下一页
     * @param resetPageOffset 滚动阅读是是否重置位置
     */
    override fun upContent(relativePosition: Int, resetPageOffset: Boolean) {
        if (isScrollReading) syncScrollHighlight()
        bindEpubLayout()
        post {
            curPage.setContentDescription(pageFactory.curPage.text)
        }
        if (isScroll && !isAutoPage) {
            if (relativePosition == 0) {
                curPage.setContent(pageFactory.curPage, resetPageOffset && pageFactory.scrollPreview == null)
            } else {
                curPage.invalidateContentView()
            }
        } else {
            when (relativePosition) {
                -1 -> prevPage.setContent(pageFactory.prevPage)
                1 -> nextPage.setContent(pageFactory.nextPage)
                else -> {
                    curPage.setContent(pageFactory.curPage, resetPageOffset)
                    nextPage.setContent(pageFactory.nextPage)
                    prevPage.setContent(pageFactory.prevPage)
                }
            }
        }
        callBack.screenOffTimerStart()
        checkSceneDraftFollow()
    }

    private fun upProgress() {
        curPage.setProgress(pageFactory.curPage)
    }

    /**
     * 更新滑动距离
     */
    fun upPageSlopSquare() {
        val pageTouchSlop = AppConfig.pageTouchSlop
        this.pageSlopSquare = if (pageTouchSlop == 0) slopSquare else pageTouchSlop
        pageSlopSquare2 = this.pageSlopSquare * this.pageSlopSquare
    }

    /**
     * 更新边缘点击阈值
     */
    fun upPageTouchClick() {
        this.pageTouchClick = AppConfig.pageTouchClick
        setRect9x()
    }

    /**
     * 更新样式
     */
    fun upStyle() {
        ChapterProvider.upStyle()
        pendingConfiguredPageAnim?.let { applyPageAnim(it) }
        curPage.upStyle()
        prevPage.upStyle()
        nextPage.upStyle()
        bindEpubLayout()
        epubLayout?.restyle()
        if (ReadBookConfig.isNineBgImg) {
            upBg()
        }
    }

    /**
     * 更新背景
     */
    fun refreshHighlightRules(): Boolean = epubLayout?.takeIf { it.active }?.refreshHighlightRules() ?: false

    /** Apply existing reading-style changes to the active EPUB document. */
    fun refreshEpubStyle() {
        epubLayout?.takeIf { it.active }?.restyle()
    }

    fun upBg() {
        setPageBackground(ReadBookConfig.createPageBackground(width, height))
        liquidGlassBackdropSource.invalidate()
        // EPUB draws the background in this view's drawChild, outside the PageView display list.
        invalidate()
    }

    private fun setPageBackground(drawable: Drawable?) {
        curPage.setPageBackground(drawable)
        prevPage.setPageBackground(drawable)
        nextPage.setPageBackground(drawable)
    }

    /**
     * 更新背景透明度
     */
    fun upBgAlpha() {
        curPage.upBgAlpha()
        prevPage.upBgAlpha()
        nextPage.upBgAlpha()
        liquidGlassBackdropSource.invalidate()
        invalidate()
    }

    /**
     * 更新时间信息
     */
    fun upTime() {
        curPage.upTime()
        prevPage.upTime()
        nextPage.upTime()
    }

    /**
     * 更新电量信息
     */
    fun upBattery(battery: Int) {
        curPage.upBattery(battery)
        prevPage.upBattery(battery)
        nextPage.upBattery(battery)
    }

    /**
     * 从选择位置开始朗读
     */
    suspend fun aloudStartSelect() {
        val preview = pageFactory.scrollPreview
        if (epubLayout?.active == true || preview != null) {
            val selected = selectionSource.highlightSelection() ?: return
            val bookUrl = ReadBook.book?.bookUrl ?: return
            if (preview != null) {
                val target = preview.chapterForSelection(selected.chapterIndex) ?: return
                if (pageFactory.scrollPreview !== preview) return
                pageFactory.endScrollPreview()
                if (!ReadBook.commitScrollPosition(target, selected.chapterPosition)) return
            }
            val play = {
                ReadBook.curTextChapter?.takeIf {
                    ReadBook.book?.bookUrl == bookUrl && it.chapter.index == selected.chapterIndex && it.isCompleted
                }?.let { chapter ->
                    val pageIndex = chapter.getPageIndexByCharIndex(selected.chapterPosition)
                    ReadAloud.play(context, pageIndex = pageIndex,
                        startPos = selected.chapterPosition - chapter.getReadLength(pageIndex),
                        contentPosition = selected.chapterPosition)
                }
                Unit
            }
            val start = {
                val layout = epubLayout?.takeIf { it.active }
                if (layout == null) play() else layout.whenChapterReady(selected.chapterIndex) {
                    if (context.getPrefBoolean(io.legado.app.constant.PreferKey.readAloudByPage)) layout.prepareReadAloudPages(play)
                    else play()
                }
                Unit
            }
            if (selected.chapterIndex == ReadBook.durChapterIndex) start()
            else ReadBook.openChapter(selected.chapterIndex, selected.chapterPosition, success = start)
            return
        }
        if (curPage.hasRetainedSelection) {
            val selected = curPage.highlightSelection() ?: return
            ReadBook.openChapter(selected.chapterIndex, selected.chapterPosition) {
                val pageStart = ReadBook.curTextChapter?.getReadLength(ReadBook.durPageIndex) ?: return@openChapter
                ReadBook.readAloud(startPos = (selected.chapterPosition - pageStart).coerceAtLeast(0))
            }
            return
        }
        val selectStartPos = curPage.selectStartPos
        var pagePos = selectStartPos.relativePagePos
        val line = selectStartPos.lineIndex
        val column = selectStartPos.columnIndex
        while (pagePos > 0) {
            if (!ReadBook.moveToNextPage()) {
                ReadBook.moveToNextChapterAwait(false)
            }
            pagePos--
        }
        val startPos = curPage.textPage.getPosByLineColumn(line, column)
        ReadBook.readAloud(startPos = startPos)
    }

    /**
     * @return 选择的文本
     */
    fun getSelectText(): String {
        return selectionSource.selectedText
    }

    internal fun sceneIllustrationSelection(): List<IllustrationParagraph> {
        if (epubLayout?.let { it.active && !it.supportsSceneIllustration() } == true) return emptyList()
        val selection = selectionSource.highlightSelection() ?: return emptyList()
        val chapters = (selection.chapterIndex..selection.endChapterIndex).mapNotNull(::highlightChapter)
        return illustrationSelection(selection, chapters)
    }

    internal fun refreshSceneDrafts() {
        if (epubLayout?.active == true) epubLayout?.refreshSceneDrafts()
        else {
            prevPage.refreshSceneDrafts()
            curPage.refreshSceneDrafts()
            nextPage.refreshSceneDrafts()
        }
    }

    internal fun followNewSceneDraft(draft: ReaderSceneDraft) {
        cancelSceneDraftFollow()
        val book = ReadBook.book?.takeIf { it.bookUrl == draft.chapter.bookUrl } ?: return
        if (isScroll || isAutoPage || draft.chapter.index !in ReadBook.durChapterIndex..ReadBook.durChapterIndex + 1) return
        val viewport = ReadBook.captureProgressSync(book) ?: return
        if (book.isEpub) {
            epubLayout?.followNewSceneDraft(draft, viewport)
        } else if (curPage.textPage.textChapter === ReadBook.curTextChapter && ReadBook.durPageIndex >= 0) {
            pendingSceneDraftFollow = SceneDraftFollow(draft, viewport, ReadBook.durChapterIndex, ReadBook.durChapterPos)
        }
    }

    internal fun finishSceneDraftLayout(draft: ReaderSceneDraft) {
        if (pendingSceneDraftFollow?.draft === draft) {
            checkSceneDraftFollow()
            if (pendingSceneDraftFollow?.draft === draft) pendingSceneDraftFollow = null
        }
    }

    internal fun cancelSceneDraftFollow() {
        pendingSceneDraftFollow = null
        epubLayout?.cancelSceneDraftFollow()
    }

    private fun TextPage.containsSceneDraft(draft: ReaderSceneDraft): Boolean = lines.any { line ->
        line.columns.any { (it as? SceneIllustrationColumn)?.draft === draft }
    }

    private fun checkSceneDraftFollow() {
        val request = pendingSceneDraftFollow ?: return
        if (isScroll || isAutoPage || !ReadBook.isProgressSyncCurrent(request.viewport) ||
            ReadBook.durChapterIndex != request.chapterIndex || ReadBook.durChapterPos != request.position ||
            request.draft.frame == null) {
            pendingSceneDraftFollow = null
            return
        }
        val current = currentChapter ?: return
        val pageIndex = ReadBook.durPageIndex
        val page = current.getPage(pageIndex) ?: return
        if (page.containsSceneDraft(request.draft)) {
            pendingSceneDraftFollow = null
            return
        }
        val next = if (current.isLastIndex(pageIndex)) nextChapter?.getPage(0) else current.getPage(pageIndex + 1)
        if (next?.containsSceneDraft(request.draft) == true) {
            pendingSceneDraftFollow = null
            if (!pressDown && !isTextSelected && pageDelegate?.isRunning != true && isShown) pageFactory.moveToNext(true)
        }
    }

    private fun turnPage(direction: Int) {
        pendingSceneDraftFollow = null
        val layout = epubLayout
        if (layout?.active == true) layout.turn(direction)
        else {
            if (io.legado.app.BuildConfig.DEBUG && nativeTapReceivedAt != null) {
                nativeTurnTiming = io.legado.app.ui.book.read.epub.EpubStartupTiming("txt-turn", nativeTapReceivedAt!!)
            }
            if (direction > 0) pageDelegate?.nextPageByAnim(defaultAnimationSpeed)
            else pageDelegate?.prevPageByAnim(defaultAnimationSpeed)
            nativeTurnTiming?.mark("animation-request")
        }
    }

    internal fun turnLayoutPage(direction: Int): Boolean {
        val layout = epubLayout ?: return false
        if (!layout.active) return false
        layout.turn(direction)
        return true
    }

    fun createBookmark(): Bookmark? {
        val book = ReadBook.book ?: return null
        return selectionSource.bookmarkSelection()?.createBookmark(book)
    }

    fun createTextHighlight(): Bookmark? {
        val book = ReadBook.book ?: return null
        val selection = selectionSource.highlightSelection() ?: return null
        val start = highlightChapter(selection.chapterIndex)?.highlightPositionMap
            ?.toCanonical(selection.chapterPosition) ?: return null
        val end = highlightChapter(selection.endChapterIndex)?.highlightPositionMap
            ?.toCanonical(selection.endChapterPosition, end = true) ?: return null
        return selection.copy(chapterPosition = start, endChapterPosition = end)
            .createTextHighlight(book)?.apply { bookmarkType = Bookmark.TYPE_TEXT_HIGHLIGHT_CANONICAL }
    }

    private fun highlightChapter(index: Int): TextChapter? {
        epubLayout?.takeIf { it.active }?.let { return it.highlightChapter(index) }
        return listOfNotNull(ReadBook.curTextChapter, ReadBook.prevTextChapter, ReadBook.nextTextChapter)
            .firstOrNull { it.chapter.index == index }
            ?: curPage.selectionChapter(index)
    }

    private fun selectionForHighlight(highlight: Bookmark, requireEnd: Boolean): ReaderSelection? {
        val startMap = highlightChapter(highlight.chapterIndex)?.highlightPositionMap ?: return null
        val start = NativeTextHighlightResolver.resolve(highlight, highlight.chapterIndex, startMap)?.start ?: return null
        val endMap = highlightChapter(highlight.endChapterIndex)?.highlightPositionMap
        val end = endMap?.let { NativeTextHighlightResolver.resolve(highlight, highlight.endChapterIndex, it)?.endExclusive }
        if (requireEnd && end == null) return null
        return ReaderSelection(
            chapterIndex = highlight.chapterIndex,
            chapterPosition = start,
            chapterTitle = highlight.chapterName,
            text = highlight.bookText,
            endChapterIndex = highlight.endChapterIndex,
            endChapterPosition = end ?: start,
        )
    }

    fun getContentEditTarget(highlight: Bookmark?): ReaderContentEditTarget? {
        val selection = highlight?.let { selectionForHighlight(it, requireEnd = false) ?: return null }
        return selectionSource.contentEditTarget(selection)
    }

    internal fun aiPurifySelection(highlight: Bookmark?): List<Pair<TextChapter, List<AiPurifyChapterSlice>>> {
        val selection = if (highlight == null) selectionSource.highlightSelection()
        else selectionForHighlight(highlight, requireEnd = true)
        if (selection == null || selection.endChapterIndex < selection.chapterIndex) return emptyList()
        return (selection.chapterIndex..selection.endChapterIndex).mapNotNull { index ->
            val chapter = highlightChapter(index) ?: return emptyList()
            val from = selection.chapterPosition.takeIf { index == selection.chapterIndex }
            val to = selection.endChapterPosition.takeIf { index == selection.endChapterIndex }
            val slices = chapter.aiPurifySlices(from, to)
            if (slices.isEmpty()) null else chapter to slices
        }
    }

    fun getCurVisiblePage(): TextPage {
        return curPage.getCurVisiblePage()
    }

    fun getReadAloudPos(): Pair<Int, TextLine>? {
        return curPage.getReadAloudPos()
    }

    internal val isScrollReading get() = isScroll && !isAutoPage && ReadBook.book != null

    internal fun onManualScroll() {
        if (!isScrollReading || pageFactory.scrollPreview != null || !BaseReadAloudService.isRun ||
            BaseReadAloudService.activeBookUrl != ReadBook.book?.bookUrl
        ) return
        pageFactory.startScrollPreview(curPage.textPage)
        val preview = pageFactory.scrollPreview ?: return
        epubLayout?.let { layout ->
            layout.stopFollowingReadAloud()
            layout.visiblePosition()?.let { (index, position) -> preview.moveToChapterPosition(index, position) }
        }
    }

    private fun syncScrollHighlight() {
        val chapter = ReadBook.curTextChapter?.takeIf {
            BaseReadAloudService.isPlay() && BaseReadAloudService.activeBookUrl == it.chapter.bookUrl &&
                it.chapter.bookUrl == ReadBook.book?.bookUrl && it.position == ReadBook.durChapterIndex
        }
        pageFactory.updateScrollHighlight(chapter, ReadBook.durChapterPos)
    }

    internal fun refreshScrollReadAloud() {
        if (!BaseReadAloudService.isPlay() || BaseReadAloudService.activeBookUrl != ReadBook.book?.bookUrl) return
        if (pageFactory.scrollPreview == null) {
            epubLayout?.followReadAloud(ReadBook.durChapterPos)
            upContent()
        } else {
            syncScrollHighlight()
            epubLayout?.syncAloudHighlight()
            curPage.invalidateContentView()
        }
    }

    internal fun returnToReadAloud() {
        pageDelegate?.abortAnim()
        epubLayout?.stopScroll()
        pageFactory.endScrollPreview()
        upContent()
        if (BaseReadAloudService.isPlay()) epubLayout?.followReadAloud(ReadBook.durChapterPos)
    }

    internal fun clearScrollReadAloud(stopped: Boolean) {
        pageFactory.clearScrollHighlight()
        epubLayout?.syncAloudHighlight()
        curPage.invalidateContentView()
        if (!stopped) return
        val preview = pageFactory.scrollPreview
        pageFactory.endScrollPreview()
        // 停止后从正在浏览的页继续阅读。暂停时保留两个位置，恢复播放不需要重新起读。
        if (preview != null && !BaseReadAloudService.isRun &&
            (preview.currentChapter.position != ReadBook.durChapterIndex || preview.pageIndex != ReadBook.durPageIndex ||
                ReadBook.book?.isEpub == true && preview.position != ReadBook.durChapterPos)
        ) {
            if (!ReadBook.commitScrollPosition(preview.currentChapter, preview.position)) {
                ReadBook.openChapter(preview.currentChapter.position, preview.position, upContent = false)
            }
        }
    }

    fun followReadAloud(position: Int) { epubLayout?.followReadAloud(position) }
    fun stopFollowingReadAloud() {
        epubLayout?.stopFollowingReadAloud()
        // STOP/PAUSE must also clear the DOM paint when manual browsing skips a native repaint.
        epubLayout?.syncAloudHighlight()
    }

    internal fun prepareAutoPage(): Boolean {
        val layout = epubLayout?.takeIf { it.active } ?: return true
        if (externalPageFrames != null) return !externalAnimationFinishing
        if (!layout.readyForAutoPage()) return false
        if (!layout.hasNextPage()) { callBack.autoPageStop(); return false }
        if (isScroll) return layout.readyForAutoPage()
        if (externalPageFrames == null) layout.prepareAutoPage()
        return externalPageFrames != null && !externalAnimationFinishing
    }

    internal fun drawAutoPage(canvas: Canvas): Boolean {
        if (epubLayout?.active != true) return false
        externalPageFrames?.let { it.second.draw(canvas) }
        return true
    }

    internal fun scrollAutoPage(amount: Int) {
        val layout = epubLayout?.takeIf { it.active }
        if (layout != null) layout.scrollAutoPage(amount.toFloat()) else curPage.scroll(-amount)
    }

    internal fun cancelAutoPage() {
        epubLayout?.cancelAutoPage()
        finishLayoutFrames()
    }

    /** Returns true when the visible layout owns the request, including while it is loading. */
    fun aloudStartVisible(): Boolean {
        if (ReadBook.book?.isEpub != true) return false
        val (index, position) = epubLayout?.visiblePosition() ?: return true
        val bookUrl = ReadBook.book?.bookUrl ?: return true
        val play = {
            ReadBook.curTextChapter?.takeIf {
                ReadBook.book?.bookUrl == bookUrl && it.chapter.index == index && it.isCompleted
            }?.let { chapter ->
                val page = chapter.getPageIndexByCharIndex(position)
                ReadAloud.play(context, pageIndex = page, startPos = position - chapter.getReadLength(page),
                    contentPosition = position)
            }
            Unit
        }
        val start = {
            epubLayout?.whenChapterReady(index) {
                if (context.getPrefBoolean(io.legado.app.constant.PreferKey.readAloudByPage)) epubLayout?.prepareReadAloudPages(play)
                else play()
            }
            Unit
        }
        if (index == ReadBook.durChapterIndex) start() else ReadBook.openChapter(index, position, success = start)
        return true
    }

    fun invalidateTextPage() {
        if (!AppConfig.optimizeRender) {
            return
        }
        pageFactory.run {
            prevPage.invalidateAll()
            curPage.invalidateAll()
            nextPage.invalidateAll()
            nextPlusPage.invalidateAll()
        }
    }

    fun onScrollAnimStart() {
        autoPager.pause()
    }

    fun onScrollAnimStop() {
        autoPager.resume()
    }

    fun onPageChange() {
        autoPager.reset()
        submitRenderTask()
    }

    fun submitRenderTask() {
        if (!AppConfig.optimizeRender) {
            return
        }
        curPage.submitRenderTask()
    }

    fun isLongScreenShot(): Boolean {
        return curPage.isLongScreenShot()
    }

    override fun onLayoutPageCompleted(index: Int, page: TextPage) {
        upProgressThrottle.invoke()
        val request = pendingSceneDraftFollow ?: return
        if (page.containsSceneDraft(request.draft)) post { checkSceneDraftFollow() }
    }

    override fun onLayoutCompleted() {
        post { bindEpubLayout() }
    }

    override val currentChapter: TextChapter?
        get() {
            return if (callBack.isInitFinish) ReadBook.textChapter(0) else null
        }

    override val nextChapter: TextChapter?
        get() {
            return if (callBack.isInitFinish) ReadBook.textChapter(1) else null
        }

    override val prevChapter: TextChapter?
        get() {
            return if (callBack.isInitFinish) ReadBook.textChapter(-1) else null
        }

    override fun hasNextChapter(): Boolean {
        return ReadBook.durChapterIndex < ReadBook.simulatedChapterSize - 1
    }

    override fun hasPrevChapter(): Boolean {
        return ReadBook.durChapterIndex > 0
    }

    interface CallBack {
        val isInitFinish: Boolean
        fun showActionMenu()
        fun screenOffTimerStart()
        fun showTextActionMenu()
        fun autoPageStop()
        fun openChapterList()
        fun addBookmark()
        fun changeReplaceRuleState()
        fun openSearchDrawer(searchWord: String?)
        fun dismissTextActionMenu()
        fun upSystemUiVisibility()
        fun sureNewProgress(progress: BookProgress)
        fun upSelectedStart(x: Float, y: Float, top: Float)
        fun upSelectedEnd(x: Float, y: Float)
        fun onCancelSelect()
        fun onCharacterNameClick(characterId: Long)
        fun onTextHighlightClick(bookmark: Bookmark, anchorX: Float, top: Float, bottom: Float)
    }
}
