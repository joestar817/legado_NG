package io.legado.app.ui.book.read

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.Window
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.get
import androidx.core.view.size
import androidx.lifecycle.lifecycleScope
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.constant.PageAnim
import io.legado.app.constant.PreferKey
import io.legado.app.constant.Status
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookProgress
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.Bookmark
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppWebDav
import io.legado.app.help.TTS
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.AiPurifyBookWatermarks
import io.legado.app.help.ai.AiPurifyChapterPatch
import io.legado.app.help.ai.AiPurifyChapterSlice
import io.legado.app.help.ai.AiPurifyEdit
import io.legado.app.help.ai.AiPurifyEdits
import io.legado.app.help.ai.AiPurifyInput
import io.legado.app.help.ai.AiPurifyStore
import io.legado.app.help.ai.AiPurifyHelper
import io.legado.app.help.ai.generationFailureMessage
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.withChapterCachePublication
import io.legado.app.help.book.ReaderSceneDraft
import io.legado.app.help.book.ReaderSceneIllustrations
import io.legado.app.help.book.ReaderScenePreferences
import io.legado.app.help.book.SceneDraftAction
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isEpub
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.menuCapabilities
import io.legado.app.help.book.isMobi
import io.legado.app.help.book.removeType
import io.legado.app.help.book.update
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadCharacterMarkSettings
import io.legado.app.help.resource.ResourceRepository
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.source.getSourceType
import io.legado.app.help.storage.Backup
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.model.ReadAloud
import io.legado.app.model.BookCacheManager
import io.legado.app.model.ReadBook
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setChapter
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.model.jsSource.JsSourceEngine
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.isJsonObject
import io.legado.app.model.localBook.EpubFile
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.localBook.MobiFile
import io.legado.app.receiver.NetworkChangedListener
import io.legado.app.receiver.TimeBatteryReceiver
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.ui.about.NetworkLogDialog
import io.legado.app.ui.book.bookmark.BookmarkDialog
import io.legado.app.ui.book.character.BookCharacterActivity
import io.legado.app.ui.book.character.BookCharacterDetailActivity
import io.legado.app.ui.book.character.automaticCharacterSilhouetteStyle
import io.legado.app.ui.book.character.putAutomaticCharacterSilhouetteStyle
import io.legado.app.ui.book.changesource.ChangeBookSourceDialog
import io.legado.app.ui.book.changesource.ChangeChapterSourceDialog
import io.legado.app.ui.book.group.TrialShelfPrompt
import io.legado.app.ui.book.group.showReadTrialShelfDialog
import io.legado.app.ui.book.info.BookInfoActivity
import io.legado.app.ui.book.read.aloud.ReadAloudLauncher
import io.legado.app.ui.book.read.aloud.ReadAloudMiniPlayer
import io.legado.app.ui.book.read.config.AutoReadDialog
import io.legado.app.ui.book.read.config.AiPurifyParagraphUi
import io.legado.app.ui.book.read.config.AiPurifyRangeOptions
import io.legado.app.ui.book.read.config.AiPurifyResultUi
import io.legado.app.ui.book.read.config.AiPurifyRuleHit
import io.legado.app.ui.book.read.config.AiPurifyRuleUi
import io.legado.app.ui.book.read.config.aiPurifyTextDiff
import io.legado.app.ui.book.read.config.MoreConfigDialog
import io.legado.app.ui.book.read.config.ReadAiFeatureSettingsDialog
import io.legado.app.ui.book.read.config.ReadCharacterSettingsDialog
import io.legado.app.ui.book.read.config.ReadContentSettingsDialog
import io.legado.app.ui.book.read.config.ReadStyleDialog
import io.legado.app.ui.font.FontSelectDialog
import io.legado.app.ui.resource.ResourceFontDestination
import io.legado.app.ui.resource.ResourceReaderFontRequest
import io.legado.app.ui.resource.ResourceReaderStyleRequest
import io.legado.app.ui.book.read.config.showReadConfirmDialog
import io.legado.app.ui.book.read.page.ContentTextView
import io.legado.app.ui.book.read.page.ReadView
import io.legado.app.ui.book.read.page.delegate.ScrollPageDelegate
import io.legado.app.ui.book.read.page.entities.PageDirection
import io.legado.app.ui.book.read.page.entities.TextPage
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.ui.book.read.page.provider.LayoutProgressListener
import io.legado.app.ui.book.searchContent.ReadSearchDialog
import io.legado.app.ui.book.searchContent.SearchResult
import io.legado.app.model.SourceCallBack
import io.legado.app.ui.book.source.edit.BookSourceEditActivity
import io.legado.app.ui.book.toc.rule.TxtTocRuleResult
import io.legado.app.ui.browser.WebViewActivity
import io.legado.app.ui.config.AiConfigFragment
import io.legado.app.ui.config.ConfigActivity
import io.legado.app.ui.config.ConfigTag
import io.legado.app.ui.dict.DictDialog
import io.legado.app.utils.SelectDirectoryContract
import io.legado.app.ui.login.SourceLoginActivity
import io.legado.app.ui.replace.ReplaceRuleActivity
import io.legado.app.ui.replace.edit.ReplaceRuleEditDialog
import io.legado.app.ui.widget.NgActionPopupItem
import io.legado.app.ui.widget.NgActionPopup
import io.legado.app.ui.widget.NgMenuPopup
import io.legado.app.ui.widget.PopupAction
import io.legado.app.ui.widget.TitleBar
import io.legado.app.ui.widget.dialog.PhotoDialog
import io.legado.app.utils.ACache
import io.legado.app.utils.Debounce
import io.legado.app.utils.LogUtils
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.StartActivityContract
import io.legado.app.utils.buildMainHandler
import io.legado.app.utils.dismissDialogFragment
import io.legado.app.utils.dpToPx
import io.legado.app.utils.getPrefString
import io.legado.app.utils.invisible
import io.legado.app.utils.isTrue
import io.legado.app.utils.navigationBarGravity
import io.legado.app.utils.observeEvent
import io.legado.app.utils.observeEventSticky
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.showHelp
import io.legado.app.utils.startActivity
import io.legado.app.utils.startActivityForBook
import io.legado.app.utils.sysScreenOffTime
import io.legado.app.utils.throttle
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.longSnackbar
import io.legado.app.utils.visible
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import com.script.rhino.runScriptWithContext
import io.legado.app.model.analyzeRule.AnalyzeUrl.Companion.paramPattern
import io.legado.app.ui.login.SourceLoginJsExtensions
import kotlin.coroutines.CoroutineContext

/**
 * 阅读界面
 */
class ReadBookActivity : BaseReadBookActivity(),
    View.OnTouchListener,
    ReadView.CallBack,
    TextActionMenu.CallBack,
    ContentTextView.CallBack,
    ReadMenu.CallBack,
    SearchMenu.CallBack,
    ChangeBookSourceDialog.CallBack,
    ChangeChapterSourceDialog.CallBack,
    ReadBook.CallBack,
    AutoReadDialog.CallBack,
    ReplaceRuleEditDialog.Callback,
    LayoutProgressListener {

    protected override val bindNgToolbarMenu: Boolean = false

    private val sourceEditActivity =
        registerForActivityResult(StartActivityContract(BookSourceEditActivity::class.java)) {
            if (it.resultCode == RESULT_OK) {
                viewModel.upBookSource {
                    upMenuView()
                }
            }
        }
    private val replaceActivity =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == RESULT_OK) {
                viewModel.replaceRuleChanged()
            }
        }
    private val bookInfoActivity =
        registerForActivityResult(StartActivityContract(BookInfoActivity::class.java)) {
            if (it.resultCode == RESULT_OK) {
                setResult(RESULT_DELETED)
                super.finish()
            } else {
                ReadBook.loadOrUpContent()
            }
        }
    private val selectImageDir = registerForActivityResult(SelectDirectoryContract()) {
        it.uri?.let { uri ->
            ACache.get().put(AppConst.imagePathKey, uri.toString())
            viewModel.saveImage(it.value, uri)
        }
    }
    private var menu: Menu? = null
    // 首次初始化可能访问网络。只复用初始化任务，每次打开仍读取当前授权状态。
    private val menuWebDav by lazy { lifecycleScope.async(IO) { AppWebDav } }
    private var backupJob: Job? = null
    private var aiPurifySession: ReaderAiPurifySession? = null
    private var sceneIllustrationSession: ReaderManualIllustrationSession? = null
    private var sceneNavigationJob: Job? = null
    private val inlineIllustrations = ReaderInlineIllustration(
        this, ::relayoutSceneDraft,
        onStarted = { binding.readView.followNewSceneDraft(it) },
        redraw = { binding.readView.refreshSceneDrafts() },
    )
    private var textHighlightObserveJob: Job? = null
    private var characterNamesObserveJob: Job? = null
    private var characterStyleRefreshJob: Job? = null
    private var observedCharacterBook: Pair<String, String>? = null
    private var observedTextHighlightBook: Pair<String, String>? = null
    private var activeTextHighlight: Bookmark? = null
    private val textHighlightWriteMutex = Mutex()
    private var characterCardLookupJob: Job? = null
    private var characterCardLookupGeneration = 0L
    private var tts: TTS? = null
    val textActionMenu: TextActionMenu by lazy {
        TextActionMenu(this, this)
    }
    private val popupAction: PopupAction by lazy {
        PopupAction(this)
    }
    override val isInitFinish: Boolean get() = viewModel.isInitFinish

    internal val readingRecordBookKey: String?
        get() = viewModel.readingRecordBookKey ?: intent.getStringExtra("bookUrl")
    override val isScroll: Boolean get() = binding.readView.isScroll
    private val isAutoPage get() = binding.readView.isAutoPage
    var isShowingSearchResult = false
    override var isSelectingSearchResult = false
        set(value) {
            field = value && isShowingSearchResult
        }
    private val timeBatteryReceiver = TimeBatteryReceiver()
    private var screenTimeOut: Long = 0
    private var loadStates: Boolean = false
    private var resourceFontReady = false
    private var resourceFontOpenJob: Job? = null
    private var resourceStyleReady = false
    private var replaceRuleRenderBatchDepth = 0
    private var replaceRuleRenderPending = false
    private var replaceRuleRenderResetPageOffset = false
    private var replaceRuleRenderFlushScheduled = false
    private val replaceRuleRenderSuccessActions = arrayListOf<() -> Unit>()
    private val replaceRuleRenderFlushRunnable = Runnable { flushReplaceRuleRender() }
    override val pageFactory get() = binding.readView.pageFactory
    override val pageDelegate get() = binding.readView.pageDelegate
    override val headerHeight: Int get() = binding.readView.curPage.headerHeight
    override val imgBgPaddingStart: Int get() = binding.readView.curPage.imgBgPaddingStart
    private val nextPageDebounce by lazy { Debounce { keyPage(PageDirection.NEXT) } }
    private val prevPageDebounce by lazy { Debounce { keyPage(PageDirection.PREV) } }
    private var bookChanged = false
    private var pageChanged = false
    private val handler by lazy { buildMainHandler() }
    private val screenOffRunnable by lazy { Runnable { keepScreenOn(false) } }
    private val executor = ReadBook.executor
    private val upSeekBarThrottle = throttle(200) {
        runOnUiThread {
            upSeekBarProgress()
            binding.readMenu.upSeekBar()
        }
    }

    //恢复跳转前进度对话框的交互结果
    private var confirmRestoreProcess: Boolean? = null
    private val networkChangedListener by lazy {
        NetworkChangedListener(this)
    }
    private var justInitData: Boolean = false
    private var shelfDialog: Dialog? = null
    private var syncDialog: Dialog? = null
    @Volatile
    internal var epubOpeningPreparation: io.legado.app.ui.book.read.epub.EpubOpeningPreparation? = null
        private set
    internal var epubOpeningPreview: io.legado.app.ui.book.read.epub.EpubOpeningPreview? = null
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        epubOpeningPreparation = io.legado.app.ui.book.read.epub.EpubOpeningPreparation(applicationContext, intent.getStringExtra("bookUrl"), ReadBook.curTextChapter)
        try {
            super.onCreate(savedInstanceState)
        } catch (error: Exception) {
            epubOpeningPreparation?.close()
            throw error
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        binding.cursorLeft.setOnTouchListener(this)
        binding.cursorRight.setOnTouchListener(this)
        window.setBackgroundDrawable(null)
        if (savedInstanceState == null) binding.root.openFrom(intent, window, binding.readView.curPage)
        upScreenTimeOut()
        ReadBook.register(this)
        onBackPressedDispatcher.addCallback(this) {
            if (isShowingSearchResult) {
                exitSearchMenu()
                restoreLastBookProcess()
                return@addCallback
            }
            //拦截返回供恢复阅读进度
            if (ReadBook.lastBookProgress != null && confirmRestoreProcess != false) {
                restoreLastBookProcess()
                return@addCallback
            }
            if (isAutoPage) {
                autoPageStop()
                return@addCallback
            }
            finish()
        }
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        viewModel.initReadBookConfig(intent)
        binding.root.post {
            initReaderData(intent)
            startEpubOpeningPreview()
        }
        justInitData = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        binding.root.openFrom(intent, window, binding.readView.curPage)
        shelfDialog?.dismiss()
        // 「原文」复用阅读页时直接使用播放器的实时位置，不重新加载书籍或等待下一段。
        val followReadAloud = isReadAloudReturn(intent)
        if (followReadAloud) setIntent(intent)
        if (followReadAloud && isInitFinish && !bookChanged && binding.readView.isScrollReading &&
            viewModel.readingRecordBookKey == ReadBook.book?.bookUrl
        ) {
            pageChanged = false
            binding.readView.returnToReadAloud()
            binding.readMenu.upBookView()
            return
        }
        binding.readView.pageFactory.endScrollPreview()
        resourceFontOpenJob?.cancel()
        resourceFontReady = false
        resourceStyleReady = false
        if (ResourceReaderStyleRequest.readFrom(intent) != null) {
            // Retain this request and its actual book if the singleTask reader is recreated.
            setIntent(intent)
        } else {
            ResourceReaderStyleRequest.clear(this.intent)
        }
        val fontRequest = ResourceReaderFontRequest.readFrom(intent)
        ResourceReaderFontRequest.clear(this.intent)
        fontRequest?.writeTo(this.intent)
        justInitData = true
        epubOpeningPreview?.close()
        epubOpeningPreview = null
        epubOpeningPreparation?.close()
        epubOpeningPreparation = io.legado.app.ui.book.read.epub.EpubOpeningPreparation(applicationContext, intent.getStringExtra("bookUrl"), ReadBook.curTextChapter)
        initReaderData(intent)
        startEpubOpeningPreview()
    }

    private fun initReaderData(intent: Intent) {
        val request = ResourceReaderFontRequest.readFrom(intent)
        val styleRequest = ResourceReaderStyleRequest.readFrom(intent)
        viewModel.initData(intent, onBookBound = styleRequest?.let { requested ->
            { boundBook: String ->
                if (boundBook == requested.bookUrl && ResourceReaderStyleRequest.readFrom(this.intent) == requested &&
                    ReadBook.book?.bookUrl == requested.bookUrl
                ) {
                    resourceStyleReady = true
                    openResourceStyleIfReady()
                }
            }
        }) {
            if (isReadAloudReturn(intent) && binding.readView.isScrollReading && pageFactory.scrollPreview == null) {
                binding.readView.refreshScrollReadAloud()
            }
            if (request != null && ResourceReaderFontRequest.readFrom(this.intent) == request &&
                ReadBook.book?.bookUrl == request.bookUrl
            ) {
                resourceFontReady = true
                openResourceFontIfReady()
            }
        }
    }

    private fun startEpubOpeningPreview() {
        if (!binding.readView.isScroll && !isFinishing && !isDestroyed) {
            epubOpeningPreparation?.let {
                epubOpeningPreview = io.legado.app.ui.book.read.epub.EpubOpeningPreview(this, it)
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        upSystemUiVisibility()
        if (hasFocus) {
            if (ReadBookConfig.syncFollowSystemTheme()) {
                onReadThemeChanged()
            } else {
                binding.readMenu.upBrightnessState()
            }
        } else if (!menuLayoutIsVisible) {
            ReadBook.cancelPreDownloadTask()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        binding.root.reset()
        upSystemUiVisibility()
        binding.readView.upStatusBar()
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        if (!isTopResumedActivity) {
            ReadBook.cancelPreDownloadTask()
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onResume() {
        super.onResume()
        if (bookChanged) {
            bookChanged = false
            ReadBook.callBack = this
            initReaderData(intent)
            justInitData = true
        } else {
            //web端阅读时，app处于阅读界面，本地记录会覆盖web保存的进度，在此处恢复
            ReadBook.webBookProgress?.let {
                ReadBook.setProgress(it)
                ReadBook.webBookProgress = null
            }
            // A preset imported outside the reader can become active while this view is paused.
            if (isInitFinish && binding.readView.pendingConfiguredPageAnim != null) {
                binding.readView.upBg()
                binding.readView.upStyle()
                ReadBook.loadContent(resetPageOffset = false)
            }
        }
        upSystemUiVisibility()
        viewModel.resetReplaceRuleStateAfterResume()
        if (isInitFinish && binding.readView.isScrollReading) {
            if (BaseReadAloudService.isPlay()) binding.readView.refreshScrollReadAloud()
            else binding.readView.clearScrollReadAloud(stopped = !BaseReadAloudService.isRun)
        }
        registerReceiver(timeBatteryReceiver, timeBatteryReceiver.filter)
        binding.readView.upTime()
        screenOffTimerStart()
        // 网络监听，当从无网切换到网络环境时同步进度（注意注册的同时就会收到监听，因此界面激活时无需重复执行同步操作）
        networkChangedListener.register()
        networkChangedListener.onNetworkChanged = {
            // 当网络是可用状态且无需初始化时同步进度（初始化中已有同步进度逻辑）
            if (AppConfig.syncBookProgressPlus && NetworkUtils.isAvailable() && !justInitData && ReadBook.inBookshelf) {
                ReadBook.syncProgress({ progress -> sureNewProgress(progress) })
            }
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        openResourceFontIfReady()
        openResourceStyleIfReady()
    }

    private fun openResourceStyleIfReady() {
        if (!resourceStyleReady || isFinishing || isDestroyed || supportFragmentManager.isStateSaved ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        ) return
        val request = ResourceReaderStyleRequest.readFrom(intent) ?: return
        if (ReadBook.book?.bookUrl != request.bookUrl) return
        val existing = supportFragmentManager.fragments.filterIsInstance<ReadStyleDialog>()
            .firstOrNull { it.isAdded && !it.isRemoving }
        if (existing != null) existing.showPresetFromResource()
        else showDialogFragment<ReadStyleDialog>()
        ResourceReaderStyleRequest.clear(intent)
        resourceStyleReady = false
    }

    private fun openResourceFontIfReady() {
        if (!resourceFontReady || isFinishing || isDestroyed || supportFragmentManager.isStateSaved ||
            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || resourceFontOpenJob?.isActive == true
        ) return
        val request = ResourceReaderFontRequest.readFrom(intent) ?: return
        if (ReadBook.book?.bookUrl != request.bookUrl) return
        resourceFontOpenJob = lifecycleScope.launch {
            val path = try {
                ResourceRepository.installedFontPath(request.resourceId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!resourceFontReady || isFinishing || isDestroyed || supportFragmentManager.isStateSaved ||
                !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
                ReadBook.book?.bookUrl != request.bookUrl || ResourceReaderFontRequest.readFrom(intent) != request
            ) return@launch
            ResourceReaderFontRequest.clear(intent)
            if (path == null) {
                toastOnUi("字体已不可用，请返回资源中心刷新")
                return@launch
            }
            val dialog = when (request.destination) {
                ResourceFontDestination.BODY -> FontSelectDialog.forReaderBody(path)
                ResourceFontDestination.TITLE -> FontSelectDialog.forReaderTitle(path)
                ResourceFontDestination.INTERFACE -> return@launch
            }
            dialog.show(supportFragmentManager, "resource-font")
        }
    }

    override fun onPause() {
        binding.root.stopOpening()
        super.onPause()
        autoPageStop()
        binding.readView.stopEpubScroll()
        backupJob?.cancel()
        ReadBook.saveRead()
        ReadBook.cancelPreDownloadTask()
        unregisterReceiver(timeBatteryReceiver)
        upSystemUiVisibility()
        if (!BuildConfig.DEBUG && ReadBook.inBookshelf) {
            if (AppConfig.syncBookProgressPlus) {
                ReadBook.syncProgress()
            } else {
                ReadBook.uploadProgress()
            }
        }
        if (!BuildConfig.DEBUG) {
            Backup.autoBack(this)
        }
        justInitData = false
        networkChangedListener.unRegister()
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.book_read, menu)
        binding.readMenu.refreshMenuColorFilter()
        NgMenuPopup.bindReadingToolbarMenu(
            context = this,
            toolbar = findViewById<TitleBar>(R.id.title_bar)?.toolbar,
            menu = menu,
            themeSnapshotProvider = binding.readMenu::currentThemeSnapshot,
            glassStyleProvider = binding.readMenu::currentFloatingGlassStyle,
            prepareMenu = {
                onPrepareOptionsMenu(menu)
                onMenuOpened(Window.FEATURE_OPTIONS_PANEL, menu)
            },
            onItemClick = { onCompatOptionsItemSelected(it) }
        )
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun showReadChangeSourceMenu(anchor: View) {
        NgActionPopup(
            context = this,
            items = listOf(
                NgActionPopupItem(
                    R.id.menu_chapter_change_source,
                    R.string.chapter_change_source,
                    R.drawable.ic_menu_tabler_file_symlink
                ),
                NgActionPopupItem(
                    R.id.menu_book_change_source,
                    R.string.book_change_source,
                    R.drawable.ic_menu_tabler_arrows_exchange
                )
            ),
            themeSnapshot = binding.readMenu.currentThemeSnapshot(),
            glassStyle = binding.readMenu.currentFloatingGlassStyle(),
        ) { item ->
            when (item.itemId) {
                R.id.menu_chapter_change_source -> showChapterChangeSource()
                R.id.menu_book_change_source -> showBookChangeSource()
            }
        }.show(anchor)
    }

    override fun showReadRefreshMenu(anchor: View) {
        NgActionPopup(
            context = this,
            items = listOf(
                NgActionPopupItem(
                    R.id.menu_refresh_dur,
                    R.string.menu_refresh_dur,
                    R.drawable.ic_menu_tabler_refresh
                ),
                NgActionPopupItem(
                    R.id.menu_refresh_after,
                    R.string.menu_refresh_after,
                    R.drawable.ic_menu_tabler_refresh
                ),
                NgActionPopupItem(
                    R.id.menu_refresh_all,
                    R.string.menu_refresh_all,
                    R.drawable.ic_menu_tabler_refresh
                )
            ),
            themeSnapshot = binding.readMenu.currentThemeSnapshot(),
            glassStyle = binding.readMenu.currentFloatingGlassStyle(),
        ) { item ->
            when (item.itemId) {
                R.id.menu_refresh_dur -> refreshContentDur()
                R.id.menu_refresh_after -> refreshContentAfter()
                R.id.menu_refresh_all -> refreshContentAll()
            }
        }.show(anchor)
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        this.menu = menu
        upMenu()
        return super.onPrepareOptionsMenu(menu)
    }

    /**
     * 更新菜单
     */
    private fun upMenu() {
        val menu = menu ?: return
        val book = ReadBook.book
        if (book == null || !ReadBook.inBookshelf) {
            menu.setProgressActionsVisible(false)
        } else {
            lifecycleScope.launch {
                val webDav = menuWebDav.await()
                if (menu !== this@ReadBookActivity.menu || ReadBook.book !== book) return@launch
                menu.setProgressActionsVisible(ReadBook.inBookshelf && webDav.isOk)
            }
        }
        if (book == null) return
        val onLine = !book.isLocal
        for (i in 0 until menu.size) {
            val item = menu[i]
            when (item.groupId) {
                R.id.menu_group_local -> item.isVisible = !onLine
                else -> when (item.itemId) {
//                    R.id.menu_enable_review -> {
//                        item.isVisible = BuildConfig.DEBUG
//                        item.isChecked = AppConfig.enableReview
//                    }

                    R.id.menu_reverse_content -> item.isVisible = onLine
                }
            }
        }
    }

    private fun Menu.setProgressActionsVisible(visible: Boolean) {
        findItem(R.id.menu_get_progress)?.isVisible = visible
        findItem(R.id.menu_cover_progress)?.isVisible = visible
    }

    /**
     * 菜单
     */
    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_change_source,
            R.id.menu_book_change_source -> showBookChangeSource()

            R.id.menu_chapter_change_source -> showChapterChangeSource()

            R.id.menu_refresh,
            R.id.menu_refresh_dur -> refreshContentDur()

            R.id.menu_refresh_after -> refreshContentAfter()

            R.id.menu_refresh_all -> refreshContentAll()

            R.id.menu_download -> showDownloadDialog()
            R.id.menu_add_bookmark -> addBookmark()
            R.id.menu_edit_content -> showDialogFragment(ContentEditDialog())
            R.id.menu_update_toc -> ReadBook.book?.let {
                if (it.isEpub) {
                    BookCacheManager.clear(it)
                    EpubFile.clear()
                }
                if (it.isMobi) {
                    MobiFile.clear()
                }
                loadChapterList(it)
            }

//            R.id.menu_enable_review -> {
//                AppConfig.enableReview = !AppConfig.enableReview
//                item.isChecked = AppConfig.enableReview
//                ReadBook.loadContent(false)
//            }

            R.id.menu_log -> showDialogFragment<AppLogDialog>()
            R.id.menu_network_log -> showDialogFragment<NetworkLogDialog>()

            R.id.menu_reverse_content -> ReadBook.book?.let {
                viewModel.reverseContent(it)
            }

            R.id.menu_set_charset -> showCharsetConfig()

            R.id.menu_get_progress -> ReadBook.book?.let {
                viewModel.syncBookProgress(it) { progress ->
                    sureSyncProgress(progress)
                }
            }

            R.id.menu_cover_progress -> ReadBook.book?.let {
                ReadBook.uploadProgress(true) { toastOnUi(R.string.upload_book_success) }
            }

            R.id.menu_effective_replaces -> showDialogFragment<EffectiveReplacesDialog>()
        }
        return super.onCompatOptionsItemSelected(item)
    }

    fun applyImageStyleConfig(imageStyle: String) {
        ReadBook.book?.setImageStyle(imageStyle)
        if (imageStyle == Book.imgStyleSingle) {
            ReadBook.book?.setPageAnim(0)
            binding.readView.upPageAnim()
        }
        ReadBook.saveRead()
        ReadBook.loadContent(false)
    }

    private fun showBookChangeSource() {
        if (ReadBook.book?.menuCapabilities?.changeSource != true) return
        binding.readMenu.runMenuOut()
        ReadBook.book?.let {
            showDialogFragment(ChangeBookSourceDialog(it.name, it.author))
        }
    }

    override fun onHeaderChangeSource() {
        showBookChangeSource()
    }

    override fun onHeaderRefresh() {
        refreshContentDur()
    }

    override fun onHeaderDownload() {
        showDownloadDialog()
    }

    private fun showChapterChangeSource() = lifecycleScope.launch {
        val book = ReadBook.book ?: return@launch
        if (!book.menuCapabilities.changeSource) return@launch
        val chapter =
            appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
                ?: return@launch
        binding.readMenu.runMenuOut()
        showDialogFragment(
            ChangeChapterSourceDialog(book.name, book.author, chapter.index, chapter.title)
        )
    }

    private fun refreshContentDur() {
        if (ReadBook.bookSource == null) {
            upContent()
        } else {
            ReadBook.book?.let {
                ReadBook.curTextChapter = null
                binding.readView.upContent()
                viewModel.refreshContentDur(it)
            }
        }
    }

    private fun refreshContentAfter() {
        if (ReadBook.bookSource == null) {
            upContent()
        } else {
            ReadBook.book?.let {
                ReadBook.clearTextChapter()
                binding.readView.upContent()
                viewModel.refreshContentAfter(it)
            }
        }
    }

    private fun refreshContentAll() {
        if (ReadBook.bookSource == null) {
            upContent()
        } else {
            ReadBook.book?.let {
                refreshContentAll(it)
            }
        }
    }

    private fun refreshContentAll(book: Book) {
        ReadBook.clearTextChapter()
        binding.readView.upContent()
        viewModel.refreshContentAll(book)
    }

    /**
     * 按键拦截,显示菜单
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        val action = event.action
        val isDown = action == 0

        if (keyCode == KeyEvent.KEYCODE_MENU) {
            if (isDown && !binding.readMenu.canShowMenu) {
                binding.readMenu.runMenuIn()
                return true
            }
            if (!isDown && !binding.readMenu.canShowMenu) {
                binding.readMenu.canShowMenu = true
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * 鼠标滚轮事件
     */
    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (0 != (event.source and InputDevice.SOURCE_CLASS_POINTER)) {
            if (event.action == MotionEvent.ACTION_SCROLL) {
                val axisValue = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                LogUtils.d("onGenericMotionEvent", "axisValue = $axisValue")
                // 获得垂直坐标上的滚动方向
                if (axisValue < 0.0f) { // 滚轮向下滚
                    mouseWheelPage(PageDirection.NEXT, axisValue)
                } else { // 滚轮向上滚
                    mouseWheelPage(PageDirection.PREV, axisValue)
                }
                return true
            }
        }
        return super.onGenericMotionEvent(event)
    }

    /**
     * 按键事件
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (menuLayoutIsVisible) {
            return super.onKeyDown(keyCode, event)
        }
        val longPress = event.repeatCount > 0
        when {
            isPrevKey(keyCode) -> {
                handleKeyPage(PageDirection.PREV, longPress)
                return true
            }

            isNextKey(keyCode) -> {
                handleKeyPage(PageDirection.NEXT, longPress)
                return true
            }
        }
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> if (volumeKeyPage(PageDirection.PREV, longPress)) {
                return true
            }

            KeyEvent.KEYCODE_VOLUME_DOWN -> if (volumeKeyPage(PageDirection.NEXT, longPress)) {
                return true
            }

            KeyEvent.KEYCODE_PAGE_UP -> {
                handleKeyPage(PageDirection.PREV, longPress)
                return true
            }

            KeyEvent.KEYCODE_PAGE_DOWN -> {
                handleKeyPage(PageDirection.NEXT, longPress)
                return true
            }

            KeyEvent.KEYCODE_SPACE -> {
                handleKeyPage(PageDirection.NEXT, longPress)
                return true
            }
        }

        return super.onKeyDown(keyCode, event)
    }

    /**
     * 松开按键事件
     */
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (!menuLayoutIsVisible && (isPrevKey(keyCode) || isNextKey(keyCode))) {
            return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (volumeKeyPage(PageDirection.NONE, false)) {
                    return true
                }
            }

        }
        return super.onKeyUp(keyCode, event)
    }

    /**
     * view触摸,文字选择
     */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, event: MotionEvent): Boolean = binding.run {
        if (!binding.readView.isTextSelected) {
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                textActionMenu.dismiss()
                cancelCharacterCardLookup()
                when (v.id) {
                    R.id.cursor_left -> readView.beginSelectionHandleDrag(!readView.curPage.getReverseStartCursor())
                    R.id.cursor_right -> readView.beginSelectionHandleDrag(readView.curPage.getReverseEndCursor())
                }
            }
            MotionEvent.ACTION_MOVE -> {
                when (v.id) {
                    R.id.cursor_left -> if (!readView.curPage.getReverseStartCursor()) {
                        readView.moveSelectionHandle(true,
                            event.rawX + cursorLeft.width,
                            event.rawY - cursorLeft.height
                        )
                    } else {
                        readView.moveSelectionHandle(false,
                            event.rawX - cursorRight.width,
                            event.rawY - cursorRight.height
                        )
                    }

                    R.id.cursor_right -> if (readView.curPage.getReverseEndCursor()) {
                        readView.moveSelectionHandle(true,
                            event.rawX + cursorLeft.width,
                            event.rawY - cursorLeft.height
                        )
                    } else {
                        readView.moveSelectionHandle(false,
                            event.rawX - cursorRight.width,
                            event.rawY - cursorRight.height
                        )
                    }
                }
            }

            MotionEvent.ACTION_UP -> {
                val waitsForEndpoint = readView.finishSelectionHandleDrag()
                readView.curPage.resetReverseCursor()
                if (!waitsForEndpoint) showTextActionMenu()
            }

            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> readView.cancelSelectionHandleDrag()
        }
        return true
    }

    /**
     * 更新文字选择开始位置
     */
    override fun upSelectedStart(x: Float, y: Float, top: Float) = binding.run {
        if (cursorLeft.visibility != View.VISIBLE) {
            // 每次开始选字时，与当前阅读预设 Dock 的选中色同步。
            val selectionColor = ReadDrawerStyle.indicatorColor(this@ReadBookActivity)
            cursorLeft.setColorFilter(selectionColor)
            cursorRight.setColorFilter(selectionColor)
            readView.setSelectionHighlightTransparent(false)
        }
        cursorLeft.x = x - cursorLeft.width
        cursorLeft.y = y
        cursorLeft.visible(true)
        textMenuPosition.x = x
        textMenuPosition.y = top
    }

    /**
     * 更新文字选择结束位置
     */
    override fun upSelectedEnd(x: Float, y: Float) = binding.run {
        cursorRight.x = x
        cursorRight.y = y
        cursorRight.visible(true)
    }

    /**
     * 取消文字选择
     */
    override fun onCancelSelect() = binding.run {
        cancelCharacterCardLookup()
        readView.setSelectionHighlightTransparent(false)
        cursorLeft.invisible()
        cursorRight.invisible()
        textActionMenu.dismiss()
    }

    override fun onLongScreenshotTouchEvent(event: MotionEvent): Boolean {
        return binding.readView.onTouchEvent(event)
    }

    /**
     * 显示文本操作菜单
     */
    override fun showTextActionMenu() {
        val navigationBarHeight =
            if (!AppConfig.hideSystemNavigationBar && navigationBarGravity == Gravity.BOTTOM)
                binding.navigationBar.height else 0
        val book = ReadBook.book
        val workKey = book?.let { BookCharacterProfile.workKey(it.name, it.author) }
        val text = selectedText
        val generation = ++characterCardLookupGeneration
        characterCardLookupJob?.cancel()
        characterCardLookupJob = lifecycleScope.launch {
            val character = if (workKey != null) {
                withContext(IO) {
                    try {
                        CharacterCardSelection.match(
                            text,
                            appDb.bookCharacterDao.getCharacters(workKey),
                        )
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        AppLog.put("读取正文选中角色卡失败\n${error.localizedMessage}", error)
                        null
                    }
                }
            } else {
                null
            }
            if (generation != characterCardLookupGeneration || !binding.readView.isTextSelected) {
                return@launch
            }
            textActionMenu.setSelectionCharacterCard(character)
            textActionMenu.show(
                binding.textMenuPosition,
                binding.root.height + navigationBarHeight,
                binding.textMenuPosition.y.toInt(),
                binding.cursorLeft.y.toInt() + binding.cursorLeft.height,
                binding.cursorRight.y.toInt() + binding.cursorRight.height
            )
        }
    }

    private fun cancelCharacterCardLookup() {
        characterCardLookupGeneration++
        characterCardLookupJob?.cancel()
        characterCardLookupJob = null
    }

    /**
     * 当前选择的文本
     */
    override val selectedText: String
        get() = activeTextHighlight?.bookText ?: binding.readView.getSelectText()

    /**
     * 文本选择菜单操作
     */
    override fun onMenuItemSelected(itemId: Int): Boolean {
        when (itemId) {
            R.id.menu_scene_illustration -> {
                onClickAiSceneIllustration()
                return true
            }

            R.id.menu_edit_content -> {
                openSelectedContentEditor()
                return true
            }

            R.id.menu_aloud -> when {
                activeTextHighlight != null -> speak(selectedText)
                AppConfig.contentSelectSpeakMod == 1 -> lifecycleScope.launch {
                    binding.readView.aloudStartSelect()
                }
                else -> speak(selectedText)
            }

            R.id.menu_character_card -> {
                val character = textActionMenu.selectionCharacterCard()
                if (character != null) {
                    openCharacterCard(character)
                } else {
                    startCharacterCardFromSelection()
                }
                return true
            }

            R.id.menu_bookmark -> binding.readView.let {
                val bookmark = it.createBookmark()
                if (bookmark == null) {
                    toastOnUi(R.string.create_bookmark_error)
                } else {
                    showDialogFragment(BookmarkDialog(bookmark))
                }
                return true
            }

            R.id.menu_replace -> {
                val scopes = arrayListOf<String>()
                ReadBook.book?.name?.let {
                    scopes.add(it)
                }
                ReadBook.bookSource?.bookSourceUrl?.let {
                    scopes.add(it)
                }
                val text = selectedText.lineSequence().map { it.trim() }.joinToString("\n")
                showDialogFragment(
                    ReplaceRuleEditDialog.newRule(
                        pattern = text,
                        scope = scopes.joinToString(";"),
                    )
                )
                return true
            }

            R.id.menu_ai_purify -> {
                startAiPurifySelectedText()
                return true
            }

            R.id.menu_search_content -> {
                viewModel.searchContentQuery = selectedText
                openSearchDrawer(selectedText)
                return true
            }

            R.id.menu_dict -> {
                showDialogFragment(DictDialog(selectedText))
                return true
            }
        }
        return false
    }

    private fun openSelectedContentEditor() {
        val target = binding.readView.getContentEditTarget(activeTextHighlight) ?: return
        showDialogFragment(
            ContentEditDialog.atSelection(
                target.chapterIndex, target.chapterTitle, target.paragraphIndex,
                target.paragraphOffset, target.selectedTextPrefix,
            )
        )
    }

    private fun openCharacterCard(character: BookCharacter) {
        onCharacterNameClick(character.id)
    }

    override fun onCharacterNameClick(characterId: Long) {
        onCharacterNameClick(characterId, ReadBook.durChapterIndex, -1)
    }

    override fun onCharacterNameClick(characterId: Long, chapterIndex: Int, paragraphIndex: Int) {
        val book = ReadBook.book ?: return
        if (binding.readView.isTextSelected) binding.readView.cancelSelect()
        BookCharacterDetailActivity.open(
            this, BookCharacterProfile.workKey(book.name, book.author), characterId,
            book.automaticCharacterSilhouetteStyle(),
            chapterBookUrl = book.bookUrl, chapterIndex = chapterIndex, paragraphIndex = paragraphIndex,
        )
    }

    internal fun openReadingCharacterList() {
        val book = ReadBook.book ?: return
        startActivity<BookCharacterActivity> {
            putExtra(BookCharacterActivity.EXTRA_WORK_KEY, BookCharacterProfile.workKey(book.name, book.author))
            putExtra(BookCharacterActivity.EXTRA_BOOK_NAME, book.name)
            putExtra(BookCharacterActivity.EXTRA_BOOK_AUTHOR, book.author)
            putExtra(BookCharacterActivity.EXTRA_BOOK_URL, book.bookUrl)
            putAutomaticCharacterSilhouetteStyle(book.automaticCharacterSilhouetteStyle())
        }
    }

    internal fun onCharacterMarkSettingsChanged(
        previous: ReadCharacterMarkSettings,
        settings: ReadCharacterMarkSettings,
    ) {
        binding.readView.setCharacterMarkSettings(settings)
        if (previous.textStyle != settings.textStyle && !ReadBook.characterNameMarks.isEmpty) {
            characterStyleRefreshJob?.cancel()
            characterStyleRefreshJob = lifecycleScope.launch {
                delay(150)
                characterStyleRefreshJob = null
                refreshReadingHighlightStyles()
            }
        }
    }

    internal fun flushCharacterStyleRefresh() {
        val pending = characterStyleRefreshJob ?: return
        characterStyleRefreshJob = null
        pending.cancel()
        if (!isFinishing && !isDestroyed) refreshReadingHighlightStyles()
    }

    private fun startCharacterCardFromSelection() {
        val book = ReadBook.book
        if (book == null) {
            toastOnUi("未找到当前书籍")
            return
        }
        val name = CharacterCardSelection.normalizeSelectedName(selectedText)
        if (name == null) {
            toastOnUi("请只选择一个角色名字")
            return
        }
        val target = binding.readView.getContentEditTarget(activeTextHighlight)
        showAiCharacterCardSelection(
            book = book.copy(),
            name = name,
            chapterIndex = target?.chapterIndex ?: ReadBook.durChapterIndex,
            chapterTitle = target?.chapterTitle ?: ReadBook.curTextChapter?.title ?: book.durChapterTitle,
            onSaved = ::refreshReadingHighlightStyles,
        )
    }

    override suspend fun onTextHighlightCreate(): Bookmark? {
        val textHighlight = binding.readView.createTextHighlight()
        if (textHighlight == null) {
            toastOnUi(R.string.create_bookmark_error)
            return null
        }
        return withContext(IO) {
            textHighlightWriteMutex.withLock {
                appDb.bookmarkDao.getOrInsertTextHighlight(textHighlight)
            }
        }
    }

    override fun onTextHighlightOpened(bookmark: Bookmark) {
        activeTextHighlight = bookmark
        binding.readView.setSelectionHighlightTransparent(true)
    }

    override fun onTextHighlightUpdate(bookmark: Bookmark) {
        activeTextHighlight = bookmark
        lifecycleScope.launch(IO) {
            textHighlightWriteMutex.withLock {
                appDb.bookmarkDao.update(bookmark)
            }
        }
    }

    override fun onTextHighlightDelete(bookmark: Bookmark) {
        lifecycleScope.launch(IO) {
            textHighlightWriteMutex.withLock {
                appDb.bookmarkDao.delete(bookmark)
            }
        }
    }

    override fun onTextHighlightMenuDismissed() {
        activeTextHighlight = null
    }

    private fun startAiPurifySelectedText() {
        val selections = binding.readView.aiPurifySelection(activeTextHighlight).map { (textChapter, slices) ->
            AiPurifySelection(
                AiPurifyChapterSample(
                    textChapter.chapter.copy(),
                    textChapter.sourceParagraphs.map(AiPurifyChapterPatch::paragraph),
                ),
                slices,
            )
        }
        if (selections.isEmpty()) {
            toastOnUi(R.string.ai_purify_selection_unavailable)
            return
        }
        openAiPurifyDrawer(selections)
    }

    private fun openAiPurifyDrawer(selections: List<AiPurifySelection>? = null) {
        if (!canShowDialogSafely()) return
        val book = ReadBook.book?.copy() ?: return
        if (selections?.any { it.sample.chapter.bookUrl != book.bookUrl } == true) return
        aiPurifySession?.let { session ->
            if (session.bookUrl == book.bookUrl) return
            session.cancel()
        }
        val options = if (selections == null) {
            val total = ReadBook.chapterSize
            if (total <= 0) {
                toastOnUi(R.string.ai_purify_no_chapters)
                return
            }
            val current = (ReadBook.durChapterIndex + 1).coerceIn(1, total)
            AiPurifyRangeOptions(
                currentChapter = current,
                chapterTitle = ReadBook.curTextChapter?.takeIf { it.chapter.index == current - 1 }?.title,
                total = total,
                limit = AiConfig.purifyChapterSampleLimit,
            )
        } else null
        val session = ReaderAiPurifySession(
            activity = this,
            bookUrl = book.bookUrl,
            options = options,
            selectedLength = selections.orEmpty().sumOf { selected -> selected.slices.sumOf { it.end - it.start } },
            generate = { range, onChapterLoaded ->
                if (selections != null) {
                    generateAiPurifyParagraph(selections, book)
                } else {
                    generateAiPurifyChapters(book, checkNotNull(options).total, checkNotNull(range), onChapterLoaded)
                }
            },
            onRecent = { showLastAiPurify(book.bookUrl) },
            onApplyError = { showAiPurifyErrorIfNeeded(R.string.ai_purify, it) },
            onFinished = { finished ->
                if (aiPurifySession === finished) aiPurifySession = null
            },
        )
        aiPurifySession = session
        session.open()
    }

    private suspend fun generateAiPurifyParagraph(
        selections: List<AiPurifySelection>,
        book: Book,
    ): AiPurifyResultUi = withContext(IO) {
        val limit = AiConfig.purifyParagraphLimit
        check(selections.sumOf { selected -> selected.slices.sumOf { it.end - it.start } } <= limit) {
            getString(R.string.ai_purify_selection_too_long, limit)
        }
        val patches = mutableListOf<AiPurifyChapterPatch>()
        val models = mutableListOf<String>()
        val original = mutableListOf<String>()
        val cleaned = mutableListOf<String>()
        var deleted = 0
        val bookUrl = book.bookUrl
        val bookWatermarks = LocalBook.readAvailableTxt(book) { reader ->
            AiPurifyBookWatermarks.fromLocalText(reader) { ensureActive() }
        }
        for ((sample, slices) in selections) {
            val inputs = slices.map { slice ->
                val text = sample.paragraphs[slice.id - 1]
                AiPurifyInput(
                    id = slice.id,
                    input = text.substring(slice.start, slice.end),
                    before = text.substring(0, slice.start).takeLast(240).ifEmpty { null },
                    after = text.substring(slice.end).take(240).ifEmpty { null },
                    wholeParagraph = slice.start == 0 && slice.end == text.length,
                )
            }.mapIndexed { index, input ->
                // Neighbors outside this selection are useful even for a single short fragment.
                val before = if (index == 0) sample.paragraphs.getOrNull(input.id - 2) else null
                val after = if (index == slices.lastIndex) sample.paragraphs.getOrNull(input.id) else null
                input.copy(
                    before = (before?.plus("\n").orEmpty() + input.before.orEmpty()).takeLast(240).ifEmpty { null },
                    after = (input.after.orEmpty() + after?.let { "\n" + it }.orEmpty()).take(240).ifEmpty { null },
                )
            }
            val result = AiPurifyHelper.purify(inputs, bookWatermarks)
            result.model?.let(models::add)
            val grouped = result.rules.groupBy { it.id }
            val byId = slices.associateBy { it.id }
            val edits = result.rules.map { edit -> edit.copy(start = edit.start + byId.getValue(edit.id).start) }
            if (edits.isNotEmpty()) patches.add(sample.patch(edits))
            for (input in inputs) {
                original.add(input.input)
                cleaned.add(AiPurifyEdits.apply(input.input, grouped[input.id].orEmpty()) ?: input.input)
            }
            deleted += edits.sumOf { (it.old.length - it.new.length).coerceAtLeast(0) }
        }
        val before = original.joinToString("\n")
        val after = cleaned.joinToString("\n")
        AiPurifyResultUi(
            model = formatAiPurifyModelNames(models),
            originalCount = before.length,
            cleanedCount = after.length,
            paragraph = AiPurifyParagraphUi(before, after, deleted, aiPurifyTextDiff(before, after)),
            apply = { applyAiPurify(bookUrl, patches) },
        )
    }

    private fun canShowDialogSafely(): Boolean {
        return !isFinishing && !isDestroyed
    }

    private fun showAiPurifyErrorIfNeeded(titleResource: Int, error: Throwable) {
        if (error is CancellationException) {
            return
        }
        if (!canShowDialogSafely()) {
            return
        }
        runCatching {
            showReadConfirmDialog(
                context = this,
                title = getString(titleResource),
                message = error.localizedMessage ?: error.toString(),
                confirmLabel = getString(R.string.ok),
                onConfirm = {},
            )
        }
    }

    private data class AiPurifyChapterSample(val chapter: BookChapter, val paragraphs: List<String>) {
        fun patch(edits: List<AiPurifyEdit>) = AiPurifyChapterPatch(
            chapter.url, chapter.index, AiPurifyChapterPatch.digest(paragraphs), edits,
        )
    }

    private data class AiPurifySelection(val sample: AiPurifyChapterSample, val slices: List<AiPurifyChapterSlice>)

    private suspend fun applyAiPurify(bookUrl: String, patches: List<AiPurifyChapterPatch>, partial: Boolean = false) {
        val book = ReadBook.book?.takeIf { it.bookUrl == bookUrl }?.copy() ?: return
        val batch = withContext(IO) {
            withChapterCachePublication(bookUrl) {
                val verified = patches.filter { it.edits.isNotEmpty() }.mapNotNull { patch ->
                    val chapter = appDb.bookChapterDao.getChapterByUrl(bookUrl, patch.url) ?: return@mapNotNull null
                    val current = loadPurifySample(book, chapter) ?: return@mapNotNull null
                    if (AiPurifyChapterPatch.digest(current.paragraphs) == patch.sourceDigest) {
                        patch.copy(chapterIndex = chapter.index)
                    } else null
                }
                if (verified.isEmpty()) null else AiPurifyStore.append(bookUrl, verified)
            }
        }
        if (batch == null) {
            toastOnUi(R.string.ai_purify_text_changed)
            return
        }
        viewModel.aiPurifyChanged(bookUrl, batch.chapters.map { it.chapterIndex })
        if (ReadBook.book?.bookUrl != bookUrl || !canShowDialogSafely()) return
        val message = if (partial || batch.chapters.size < patches.size) {
            getString(R.string.ai_purify_partial_applied, batch.editCount)
        } else {
            resources.getQuantityString(R.plurals.ai_purify_applied_count, batch.editCount, batch.editCount)
        }
        binding.readView.longSnackbar(message, getString(R.string.ai_purify_view_changes)) {
            showLastAiPurify(bookUrl, batch.id)
        }
    }

    private fun showLastAiPurify(bookUrl: String, expectedBatch: String? = null) {
        lifecycleScope.launch {
            try {
                val batch = withContext(IO) { AiPurifyStore.latest(bookUrl) }
                if (!canShowDialogSafely() || ReadBook.book?.bookUrl != bookUrl) return@launch
                if (batch == null || expectedBatch != null && batch.id != expectedBatch) {
                    toastOnUi(R.string.ai_purify_no_recent_changes)
                    return@launch
                }
                showAiPurifyCompleted(batch.chapters.flatMap { it.ruleEntries() }.map { it.second }) {
                    lifecycleScope.launch {
                        try {
                            val undone = withContext(IO) {
                                withChapterCachePublication(bookUrl) { AiPurifyStore.undoLatest(bookUrl, batch.id) }
                            }
                            if (undone) {
                                viewModel.aiPurifyChanged(bookUrl, batch.chapters.map { it.chapterIndex })
                                toastOnUi(R.string.ai_purify_undone)
                            } else {
                                toastOnUi(R.string.ai_purify_no_recent_changes)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            toastOnUi(error.generationFailureMessage(this@ReadBookActivity))
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                toastOnUi(error.generationFailureMessage(this@ReadBookActivity))
            }
        }
    }

    override fun onClickAiPurifyChapter() {
        openAiPurifyDrawer()
    }

    private fun onClickAiSceneIllustration() {
        val book = ReadBook.book?.takeIf { it.menuCapabilities.textContent } ?: return
        val selection = binding.readView.sceneIllustrationSelection()
        if (selection.isEmpty()) {
            toastOnUi(R.string.reader_scene_select_text)
            return
        }
        sceneIllustrationSession?.dispose()
        binding.readView.cancelSelect()
        sceneIllustrationSession = ReaderManualIllustrationSession(this, book.copy(), selection,
            inlineIllustrations, ReaderScenePreferences.load(book.bookUrl)).also { it.open() }
    }

    private fun relayoutSceneDraft(draft: ReaderSceneDraft) {
        if (ReadBook.book?.bookUrl == draft.chapter.bookUrl &&
            draft.chapter.index in (ReadBook.durChapterIndex - 1)..(ReadBook.durChapterIndex + 1)) {
            ReadBook.loadContent(draft.chapter.index, resetPageOffset = false) {
                binding.readView.post { binding.readView.finishSceneDraftLayout(draft) }
            }
        }
    }

    internal fun onSceneDraftAction(id: String, action: SceneDraftAction) = inlineIllustrations.action(id, action)

    internal fun onSceneAppearanceChanged(bookUrl: String) {
        val book = ReadBook.book?.takeIf { it.bookUrl == bookUrl } ?: return
        binding.readView.cancelSceneDraftFollow()
        sceneNavigationJob?.cancel()
        sceneNavigationJob = null
        if (book.isEpub) binding.readView.refreshEpubStyle()
        else ReadBook.loadContent(resetPageOffset = false)
    }

    internal fun onSavedScenePreview(saved: ReaderSceneIllustrations.Saved, onDeleted: () -> Unit = {}) =
        inlineIllustrations.previewSaved(saved, onDeleted)

    internal fun jumpToSavedSceneIllustration(saved: ReaderSceneIllustrations.Saved, onUnavailable: () -> Unit) {
        val book = ReadBook.book?.takeIf { it.bookUrl == saved.chapter.bookUrl } ?: return
        binding.readView.cancelSceneDraftFollow()
        sceneNavigationJob?.cancel()
        sceneNavigationJob = lifecycleScope.launch {
            val request = coroutineContext[Job]
            val unavailable: () -> Unit = {
                if (sceneNavigationJob === request && ReadBook.book === book && !isFinishing && !isDestroyed) {
                    onUnavailable()
                }
            }
            try {
                val chapter = withContext(IO) { ReaderSceneIllustrations.resolveChapter(saved) }
                if (ReadBook.book !== book || isFinishing || isDestroyed) return@launch
                if (chapter == null || chapter.index !in 0 until ReadBook.chapterSize) return@launch unavailable()

                fun currentChapter() = ReadBook.curTextChapter?.takeIf {
                    it.isCompleted && it.chapter.bookUrl == chapter.bookUrl && it.chapter.url == chapter.url &&
                        it.chapter.index == chapter.index && ReadBook.durChapterIndex == chapter.index
                }

                val target = currentChapter() ?: run {
                    ReadBook.openChapterAndAwaitLayout(chapter.index)
                    currentChapter()
                } ?: return@launch unavailable()
                binding.readView.revealSceneIllustration(
                    target, saved.image.id, alignInScroll = true, onUnavailable = unavailable,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                unavailable()
            }
        }
    }

    internal fun refreshSavedSceneIllustration(saved: ReaderSceneIllustrations.Saved) {
        val chapter = saved.chapter
        if (isFinishing || isDestroyed || ReadBook.book?.bookUrl != chapter.bookUrl) return
        if (saved.fromPreviousSource && chapter.url.isEmpty()) {
            ReadBook.loadContent(resetPageOffset = false)
        } else if (chapter.index in (ReadBook.durChapterIndex - 1)..(ReadBook.durChapterIndex + 1)) {
            ReadBook.loadContent(chapter.index, resetPageOffset = false)
        }
    }

    override fun onClickAiCharacterCards() {
        val book = ReadBook.book?.takeIf { it.menuCapabilities.textContent }
        val chapter = ReadBook.curTextChapter?.takeIf { it.chapter.index == ReadBook.durChapterIndex }
        if (book == null || chapter == null || chapter.sourceParagraphs.isEmpty()) {
            toastOnUi(R.string.ai_character_card_candidates_no_text)
            return
        }
        showAiCharacterCardCandidates(
            book = book.copy(),
            chapterIndex = chapter.chapter.index,
            chapterTitle = chapter.title,
            paragraphs = chapter.sourceParagraphs,
            onSaved = ::refreshReadingHighlightStyles,
        )
    }

    override fun showAiFeatureSettings() {
        showDialogFragment<ReadAiFeatureSettingsDialog>()
    }

    internal fun openReaderAiSettings(page: String?) {
        startActivity(Intent(this, ConfigActivity::class.java).apply {
            putExtra("configTag", ConfigTag.AI_CONFIG)
            if (page != null) {
                putExtra(AiConfigFragment.EXTRA_INITIAL_PAGE, page)
                putExtra(ConfigActivity.EXTRA_AI_CONFIG_DIRECT_ENTRY, true)
            }
        })
    }

    private suspend fun generateAiPurifyChapters(
        book: Book,
        chapterCount: Int,
        range: IntRange,
        onChapterLoaded: () -> Unit,
    ): AiPurifyResultUi = withContext(IO) {
        check(!range.isEmpty() && range.first >= 0 && range.last < chapterCount) {
            getString(R.string.ai_purify_sample_range_invalid)
        }
        val limit = AiConfig.purifyChapterSampleLimit
        check(range.last - range.first + 1 <= limit) {
            getString(R.string.ai_purify_sample_range_exceeded, limit)
        }
        val failures = mutableListOf<Pair<Int, Exception>>()
        val samples = range.mapNotNull { index ->
            ensureActive()
            try {
                val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, index)
                    ?: throw NoStackTraceException(getString(R.string.ai_purify_chapter_missing))
                loadPurifySample(book, chapter)
                    ?: throw NoStackTraceException(getString(R.string.ai_purify_chapter_uncached))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failures.add(index to error)
                null
            }
        }
        val bookWatermarks = LocalBook.readAvailableTxt(book) { reader ->
            AiPurifyBookWatermarks.fromLocalText(reader) { ensureActive() }
        }
        withContext(Main) { onChapterLoaded() }
        val semaphore = Semaphore(AiConfig.purifyChapterConcurrencyLimit)
        val attempts = samples.map { sample ->
            async {
                semaphore.withPermit {
                    try {
                        Result.success(AiPurifyHelper.generateRuleCandidates(
                            sample.paragraphs, sample.chapter.title, bookWatermarks, bookStart = sample.chapter.index == 0,
                        ))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                }
            }
        }.awaitAll()
        val models = mutableListOf<String>()
        var originalCount = 0
        val patches = samples.mapIndexedNotNull { index, sample ->
            val result = attempts[index].getOrElse {
                failures.add(sample.chapter.index to (it as Exception))
                return@mapIndexedNotNull null
            }
            result.model?.let(models::add)
            originalCount += result.originalCharCount
            result.rules.takeIf { it.isNotEmpty() }?.let(sample::patch)
        }
        val failureMessage = failures.takeIf { it.isNotEmpty() }?.let { failed ->
            failed.groupBy({ (_, error) -> error.generationFailureMessage(this@ReadBookActivity) }, { it.first })
                .entries.joinToString("\n") { (reason, chapters) ->
                    val names = chapters.joinToString(", ", limit = 5, truncated = "…") { index ->
                        getString(R.string.ai_purify_drawer_chapter, index + 1)
                    }
                    reason + "\n" + getString(R.string.ai_purify_failed_chapters, chapters.size, names)
                }
        }
        if (attempts.none { it.isSuccess } && failureMessage != null) throw NoStackTraceException(failureMessage)
        val entries = patches.flatMap { it.ruleEntries() }
        AiPurifyResultUi(
            model = formatAiPurifyModelNames(models),
            originalCount = originalCount,
            cleanedCount = originalCount + entries.sumOf { (edit, _) -> edit.new.length - edit.old.length },
            rules = entries.map { it.second },
            chapterFailureMessage = failureMessage,
            apply = { selected ->
                val selectedPatches = patches.mapNotNull { patch ->
                    val edits = patch.ruleEntries().filter { (_, rule) -> rule.key in selected }.map { it.first }
                    if (edits.isEmpty()) null else patch.copy(edits = edits)
                }
                applyAiPurify(book.bookUrl, selectedPatches, failureMessage != null)
            },
        )
    }

    private fun loadPurifySample(book: Book, chapter: BookChapter): AiPurifyChapterSample? {
        val raw = BookHelp.getContent(book, chapter) ?: return null
        val content = ContentProcessor.get(book).getContent(book, chapter, raw, includeTitle = false)
        return AiPurifyChapterSample(chapter, content.textList.map(AiPurifyChapterPatch::paragraph))
    }

    private fun formatAiPurifyModelNames(models: List<String>): String? {
        val distinctModels = models.filter { it.isNotBlank() }.distinct()
        return when (distinctModels.size) {
            0 -> null
            1 -> distinctModels.single()
            else -> distinctModels.first() + " +" + (distinctModels.size - 1)
        }
    }

    private fun AiPurifyChapterPatch.ruleEntries(): List<Pair<AiPurifyEdit, AiPurifyRuleUi>> =
        edits.map { edit ->
            val type = when (edit.type) {
                "typo" -> R.string.ai_purify_rule_type_typo
                "ad" -> R.string.ai_purify_rule_type_ad
                else -> R.string.ai_purify_rule_type_noise
            }
            val before = edit.old.replace("\n", "\\n").take(48)
            val after = edit.new.replace("\n", "\\n").take(48)
            val rule = AiPurifyRuleUi(
                key = url + "\u0000" + edit.id + "\u0000" + edit.start,
                type = getString(type),
                summary = if (after.isEmpty()) getString(R.string.ai_purify_deleted_change, before)
                    else getString(R.string.ai_purify_replaced_change, "$before → $after"),
                original = edit.old,
                cleaned = edit.new,
                hits = listOf(AiPurifyRuleHit(chapterIndex + 1, edit.id, 1)),
            )
            edit to rule
        }

    /**
     * 文本选择菜单操作完成
     */
    override fun onMenuActionFinally() = binding.run {
        textActionMenu.dismiss()
        readView.cancelSelect()
    }

    private fun speak(text: String) {
        if (tts == null) {
            tts = TTS()
        }
        tts?.speak(text)
    }

    /**
     * 鼠标滚轮翻页
     */
    private fun mouseWheelPage(direction: PageDirection, distance: Float) {
        if (menuLayoutIsVisible || !AppConfig.mouseWheelPage) {
            return
        }
        if (binding.readView.isScroll) {
            // 滚动视图时滚动,否则翻页
            (binding.readView.pageDelegate as? ScrollPageDelegate)?.curPage?.scroll((distance * 50).toInt())
        } else {
            keyPageDebounce(direction, mouseWheel = true, longPress = false)
        }
    }
    /**
     * 音量键翻页
     */
    private fun volumeKeyPage(direction: PageDirection, longPress: Boolean): Boolean {
        if (!AppConfig.volumeKeyPage) {
            return false
        }
        handleKeyPage(direction, longPress)
        return true
    }

    private fun handleKeyPage(direction: PageDirection, longPress: Boolean) {
        if (AppConfig.keyPageOnLongPress || direction == PageDirection.NONE) {
            keyPage(direction)
        } else {
            keyPageDebounce(direction, longPress = longPress)
        }
    }

    private fun keyPageDebounce(
        direction: PageDirection,
        mouseWheel: Boolean = false,
        longPress: Boolean
    ) {
        if (longPress) {
            return
        }
        nextPageDebounce.apply {
            wait = if (mouseWheel) 200L else 600L
            leading = !mouseWheel
            trailing = mouseWheel
        }
        prevPageDebounce.apply {
            wait = if (mouseWheel) 200L else 600L
            leading = !mouseWheel
            trailing = mouseWheel
        }
        when (direction) {
            PageDirection.NEXT -> nextPageDebounce.invoke()
            PageDirection.PREV -> prevPageDebounce.invoke()
            else -> {}
        }
    }

    private fun keyPage(direction: PageDirection) {
        binding.readView.cancelSelect()
        binding.readView.pageDelegate?.isCancel = false
        binding.readView.pageDelegate?.keyTurnPage(direction)
    }

    override fun upMenuView() {
        handler.post {
            observeTextHighlights()
            observeCharacterNames()
            upMenu()
            binding.readMenu.upBookView()
        }
    }

    private fun observeCharacterNames() {
        val book = ReadBook.book
        val key = book?.let { BookCharacterProfile.workKey(it.name, it.author) to it.bookUrl }
        if (key == observedCharacterBook) return
        observedCharacterBook = key
        characterNamesObserveJob?.cancel()
        if (key == null) {
            ReadBook.characterNameMarks = CharacterNameMarks.empty
            binding.readView.setCharacterNames(CharacterNameMarks.empty)
            return
        }
        binding.readView.setCharacterNames(ReadBook.characterNameMarks.forBook(key.second))
        characterNamesObserveJob = lifecycleScope.launch {
            appDb.bookCharacterDao.flowCharacters(key.first)
                .map { CharacterNameMarks.from(key.second, it) }
                .flowOn(IO)
                .collectLatest { marks ->
                    if (ReadBook.book?.bookUrl != key.second) return@collectLatest
                    val previous = ReadBook.characterNameMarks.forBook(key.second)
                    ReadBook.characterNameMarks = marks
                    binding.readView.setCharacterNames(marks)
                    if (!previous.sameEntriesAs(marks) &&
                        ReadCharacterMarkSettings.load(this@ReadBookActivity).textStyle != null
                    ) {
                        refreshReadingHighlightStyles()
                    }
                }
        }
    }

    private fun refreshReadingHighlightStyles() {
        if (!binding.readView.refreshHighlightRules()) {
            ChapterProvider.upStyle()
            if (isInitFinish) ReadBook.loadContent(resetPageOffset = false)
        }
    }

    private fun observeTextHighlights() {
        val book = ReadBook.book
        val bookKey = book?.let { it.name to it.author }
        if (bookKey == observedTextHighlightBook) return
        observedTextHighlightBook = bookKey
        textHighlightObserveJob?.cancel()
        binding.readView.setTextHighlights(emptyList())
        if (book == null) return
        textHighlightObserveJob = lifecycleScope.launch {
            appDb.bookmarkDao.flowByBook(book.name, book.author).collectLatest { bookmarks ->
                binding.readView.setTextHighlights(
                    bookmarks.filter(Bookmark::isTextHighlight)
                )
            }
        }
    }

    override fun onReadThemeChanged() {
        binding.readView.upBg()
        binding.readView.upStyle()
        binding.readView.upContent(0, false)
        binding.readMenu.reset()
        binding.readMenu.upBrightnessState()
        upSystemUiVisibility()
    }

    override fun loadChapterList(book: Book) {
        ReadBook.upMsg(getString(R.string.toc_updateing))
        viewModel.loadChapterList(book)
    }

    override fun beginReplaceRuleRenderBatch() {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (replaceRuleRenderFlushScheduled) {
                binding.root.removeCallbacks(replaceRuleRenderFlushRunnable)
                replaceRuleRenderFlushScheduled = false
            }
            replaceRuleRenderBatchDepth++
        }
    }

    override fun endReplaceRuleRenderBatch() {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (replaceRuleRenderBatchDepth > 0) {
                replaceRuleRenderBatchDepth--
            }
            scheduleReplaceRuleRenderFlush()
        }
    }

    private fun deferReplaceRuleRender(
        resetPageOffset: Boolean,
        success: (() -> Unit)? = null
    ): Boolean {
        if (replaceRuleRenderBatchDepth == 0 && !replaceRuleRenderFlushScheduled) {
            return false
        }
        replaceRuleRenderPending = true
        replaceRuleRenderResetPageOffset =
            replaceRuleRenderResetPageOffset || resetPageOffset
        success?.let(replaceRuleRenderSuccessActions::add)
        loadStates = false
        return true
    }

    private fun scheduleReplaceRuleRenderFlush() {
        if (replaceRuleRenderBatchDepth != 0 ||
            !replaceRuleRenderPending ||
            replaceRuleRenderFlushScheduled
        ) {
            return
        }
        replaceRuleRenderFlushScheduled = true
        binding.root.postOnAnimation(replaceRuleRenderFlushRunnable)
    }

    private fun flushReplaceRuleRender() {
        replaceRuleRenderFlushScheduled = false
        if (replaceRuleRenderBatchDepth != 0 || !replaceRuleRenderPending) {
            return
        }
        val resetPageOffset = replaceRuleRenderResetPageOffset
        val successActions = replaceRuleRenderSuccessActions.toList()
        replaceRuleRenderPending = false
        replaceRuleRenderResetPageOffset = false
        replaceRuleRenderSuccessActions.clear()
        binding.readView.upContent(0, resetPageOffset)
        upSeekBarProgress()
        successActions.forEach { it.invoke() }
    }

    /**
     * 内容加载完成
     */
    override fun contentLoadFinish() {
        ReadAloudMiniPlayer.preloadCover(this)
        val startReadAloud = intent.getBooleanExtra("readAloud", false)
        if (startReadAloud) {
            intent.removeExtra("readAloud")
            ReadBook.readAloud()
        }
        loadStates = true
        resourceFontReady = true
        binding.root.post { openResourceFontIfReady() }
    }

    /**
     * 更新内容
     */
    override fun upContent(
        relativePosition: Int,
        resetPageOffset: Boolean,
        success: (() -> Unit)?
    ) {
        lifecycleScope.launch {
            if (deferReplaceRuleRender(resetPageOffset, success)) {
                return@launch
            }
            binding.readView.upContent(relativePosition, resetPageOffset)
            if (relativePosition == 0) {
                upSeekBarProgress()
            }
            loadStates = false
            success?.invoke()
        }
    }

    override suspend fun upContentAwait(
        relativePosition: Int,
        resetPageOffset: Boolean,
        success: (() -> Unit)?
    ) = withContext(Main.immediate) {
        if (deferReplaceRuleRender(resetPageOffset)) {
            return@withContext
        }
        binding.readView.upContent(relativePosition, resetPageOffset)
        if (relativePosition == 0) {
            upSeekBarProgress()
        }
        loadStates = false
    }

    override fun upPageAnim(upRecorder: Boolean) {
        lifecycleScope.launch {
            val readView = binding.readView
            if (upRecorder || readView.pendingConfiguredPageAnim != null) {
                readView.upPageAnim(upRecorder)
            }
        }
    }

    override fun onSidePageAnimSelected(pageAnim: Int) {
        ReadBook.book?.setPageAnim(-1)
        ReadBookConfig.pageAnim = pageAnim
        ReadBookConfig.save()
        ReadBook.saveRead()
        upPageAnim(false)
        ReadBook.loadContent(false)
    }

    override fun notifyBookChanged() {
        bookChanged = true
        if (!ReadBook.inBookshelf) {
            viewModel.removeFromBookshelf { super.finish() }
        }
    }

    override fun cancelSelect() {
        runOnUiThread {
            binding.readView.cancelSelect()
        }
    }

    override fun dismissTextActionMenu() {
        textActionMenu.dismiss()
    }

    /**
     * 页面改变
     */
    override fun pageChanged(manual: Boolean) {
        if (manual) {
            pageChanged = true
        }
        binding.readView.onPageChange()
        handler.post {
            upSeekBarProgress()
        }
        executor.execute {
            startBackupJob()
        }
    }

    /**
     * 更新进度条位置
     */
    private fun upSeekBarProgress() {
        val preview = pageFactory.scrollPreview
        val progress = when (AppConfig.progressBarBehavior) {
            "page" -> preview?.pageIndex ?: ReadBook.durPageIndex
            else /* chapter */ -> preview?.currentChapter?.position ?: ReadBook.durChapterIndex
        }
        binding.readMenu.setSeekPage(progress)
    }

    /**
     * 显示菜单
     */
    override val oldBook: Book?
        get() = ReadBook.book

    override fun changeTo(source: BookSource, book: Book, toc: List<BookChapter>) {
        if (!book.isAudio) {
            viewModel.changeTo(book, toc)
        } else {
            ReadAloud.stop(this)
            lifecycleScope.launch {
                withContext(IO) {
                    ReadBook.book?.migrateTo(book, toc)
                    book.removeType(BookType.updateError)
                    ReadBook.book?.delete()
                    appDb.bookDao.insert(book)
                }
                startActivityForBook(book)
                finish()
            }
        }
    }

    override fun replaceContent(content: String) {
        ReadBook.book?.let {
            viewModel.saveContent(it, content)
        }
    }

    override fun showActionMenu() {
        when {
            isAutoPage -> showDialogFragment<AutoReadDialog>()
            isShowingSearchResult -> binding.searchMenu.runMenuIn()
            else -> binding.readMenu.runMenuIn()
        }
    }

    /**
     * 自动翻页
     */
    override fun autoPage() {
        ReadAloud.stop(this)
        if (isAutoPage) {
            autoPageStop()
        } else {
            applyAutoPageMode()
            binding.readView.autoPager.start()
            binding.readMenu.setAutoPage(true)
            screenTimeOut = -1L
            screenOffTimerStart()
        }
    }

    internal fun applyAutoPageMode(
        @PageAnim.Anim pageAnim: Int = ReadBookConfig.autoReadPageMode,
    ) {
        val mode = if (pageAnim == PageAnim.coverPageAnim) {
            PageAnim.coverPageAnim
        } else {
            PageAnim.scrollPageAnim
        }
        ReadBookConfig.autoReadPageMode = mode
        binding.readView.autoPager.reset()
        binding.readView.upPageAnim(mode)
        ReadBook.loadContent(false)
    }

    override fun autoPageStop() {
        if (isAutoPage) {
            binding.readView.autoPager.stop()
            binding.readView.upPageAnim()
            ReadBook.loadContent(false)
            binding.readMenu.setAutoPage(false)
            dismissDialogFragment<AutoReadDialog>()
            upScreenTimeOut()
        }
    }

    override fun openSourceEditActivity() {
        ReadBook.bookSource?.let {
            sourceEditActivity.launch {
                putExtra("sourceUrl", it.bookSourceUrl)
            }
        }
    }

    override fun openBookInfoActivity() {
        ReadBook.book?.let {
            bookInfoActivity.launch {
                putExtra("name", it.name)
                putExtra("author", it.author)
            }
        }
    }

    /**
     * 替换
     */
    override fun openReplaceRule() {
        replaceActivity.launch(
            ReplaceRuleActivity.startIntent(
                this,
                bookName = ReadBook.book?.name,
                sourceName = ReadBook.bookSource?.bookSourceName,
                sourceUrl = ReadBook.bookSource?.bookSourceUrl
            )
        )
    }

    internal fun openTocRules() {
        startActivity(TxtTocRuleResult.managementIntent(this))
    }

    /**
     * 打开目录
     */
    override fun openChapterList() {
        createReadCatalogDialog()?.show(supportFragmentManager, "readCatalog")
    }

    internal fun createReadCatalogDialog(): ReadCatalogDialog? {
        if (ReadBook.book == null) return null
        val style = ReadCatalogStyle.fromValue(
            getPrefString(PreferKey.readCatalogStyle, ReadCatalogStyle.CARD.value)
        )
        return when (style) {
            ReadCatalogStyle.CARD -> ReadCatalogDialog()
            ReadCatalogStyle.COMPACT_SIDE -> ReadCompactCatalogDialog()
            ReadCatalogStyle.DENSE_LIST -> ReadDenseCatalogDialog()
        }
    }

    /**
     * 打开阅读页内的全文搜索抽屉
     */
    override fun openSearchDrawer(searchWord: String?) {
        if (ReadBook.book == null) return
        if (supportFragmentManager.findFragmentByTag(ReadSearchDialog.TAG) != null) return
        val resolvedQuery = searchWord ?: viewModel.searchContentQuery
        val selectedIndex = if (resolvedQuery == viewModel.searchContentQuery) {
            viewModel.searchResultIndex
        } else {
            -1
        }
        ReadSearchDialog.newInstance(resolvedQuery, selectedIndex)
            .show(supportFragmentManager, ReadSearchDialog.TAG)
    }

    internal fun showSearchResult(searchResults: List<SearchResult>, index: Int) {
        if (searchResults.isEmpty()) return
        val safeIndex = index.coerceIn(searchResults.indices)
        val searchResult = searchResults[safeIndex]
        if (!isShowingSearchResult) {
            ReadBook.saveCurrentBookProgress() // 退出全文搜索时恢复进入前的进度
        }
        viewModel.searchContentQuery = searchResult.query
        viewModel.searchResultList = searchResults.toList()
        viewModel.searchResultIndex = safeIndex
        binding.searchMenu.upSearchResultList(searchResults)
        binding.searchMenu.updateSearchResultIndex(safeIndex)
        isShowingSearchResult = true
        skipToSearch(searchResult)
        showActionMenu()
    }

    override fun setSourceEnabled(enabled: Boolean) {
        viewModel.setSourceEnabled(enabled)
    }

    /**
     * 显示阅读样式配置
     */
    override fun showReadStyle() {
        showDialogFragment<ReadStyleDialog>()
    }

    /**
     * 显示更多设置
     */
    override fun showMoreSetting() {
        showDialogFragment<MoreConfigDialog>()
    }

    override fun showPageTurningSettings() {
        showDialogFragment(MoreConfigDialog.forPageTurning())
    }

    override fun showContentSettings() {
        showDialogFragment<ReadContentSettingsDialog>()
    }

    override fun showCharacterSettings() {
        showDialogFragment<ReadCharacterSettingsDialog>()
    }

    override fun showFloatingSettings() {
        showDialogFragment(ReadStyleDialog.forFloating())
    }

    internal fun floatingToolMaxCapacity(): Int = binding.readMenu.floatingToolMaxCapacity()

    /**
     * 更新状态栏,导航栏
     */
    override fun upSystemUiVisibility() {
        upSystemUiVisibility(isInMultiWindow, !menuLayoutIsVisible, bottomDialog > 0)
        upNavigationBarColor()
    }

    // 退出全文搜索
    override fun exitSearchMenu() {
        if (isShowingSearchResult) {
            isShowingSearchResult = false
            binding.searchMenu.invalidate()
            binding.searchMenu.invisible()
            ReadBook.clearSearchResult()
            binding.readView.cancelSelect(true)
        }
    }

    override fun restoreSearchOrigin() {
        if (!isShowingSearchResult) return
        exitSearchMenu()
        ReadBook.restoreLastBookProgress()
    }

    /* 恢复到 全文搜索/进度条跳转前的位置 */
    private fun restoreLastBookProcess() {
        if (confirmRestoreProcess == true) {
            ReadBook.restoreLastBookProgress()
        } else if (confirmRestoreProcess == null) {
            showReadConfirmDialog(
                context = this,
                title = getString(R.string.draw),
                message = getString(R.string.restore_last_book_process),
                confirmLabel = getString(R.string.yes),
                cancelLabel = getString(R.string.no),
                onConfirm = {
                    confirmRestoreProcess = true
                    ReadBook.restoreLastBookProgress() //恢复启动全文搜索前的进度
                },
                onCancel = {
                    ReadBook.lastBookProgress = null
                    confirmRestoreProcess = false
                },
                onOutsideDismiss = {
                    ReadBook.lastBookProgress = null
                    confirmRestoreProcess = false
                },
            )
        }
    }

    override fun showLogin() {
        ReadBook.bookSource?.let {
            startActivity<SourceLoginActivity> {
                putExtra("bookType", BookType.text)
            }
        }
    }

    override fun payAction() {
        val book = ReadBook.book ?: return
        if (book.isLocal) return
        val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
        if (chapter == null) {
            toastOnUi("no chapter")
            return
        }
        showReadConfirmDialog(
            context = this,
            title = getString(R.string.chapter_pay),
            message = chapter.title,
            confirmLabel = getString(R.string.yes),
            cancelLabel = getString(R.string.no),
            onConfirm = {
                executeReadSourcePayAction(
                    activity = this,
                    book = book,
                    chapter = chapter,
                    bookType = BookType.text,
                    sourceProvider = { ReadBook.bookSource },
                ) {
                    //购买成功后刷新目录
                    ReadBook.book?.let {
                        ReadBook.curTextChapter = null
                        BookHelp.delContent(book, chapter)
                        loadChapterList(book)
                    }
                }
            },
        )
    }

    /**
     * 点击图片
     */
    private fun evalImageClick(
        source: BookSource,
        java: SourceLoginJsExtensions,
        book: Book,
        chapter: BookChapter,
        click: String,
        src: String,
        coroutineContext: CoroutineContext,
    ): Any? {
        val result = source.evalJS(click) {
            put("java", java)
            put("book", book)
            put("chapter", chapter)
            put("result", src)
        }
        if (result?.toString() == MAIN_JS_IMAGE_CLICK_DEFERRED &&
            !source.mainJs.isNullOrBlank()
        ) {
            val handled = JsSourceEngine(source, coroutineContext).callFunctionIfExists(
                "onImageClick",
                listOf(
                    "click" to click,
                    "result" to src,
                    "book" to book,
                    "chapter" to chapter,
                    "uiJava" to java,
                ),
            ).isTrue()
            if (!handled) {
                throw NoStackTraceException("单文件JS源未处理延迟图片点击")
            }
        }
        return result
    }

    override fun oldClickImg(src: String): Boolean {
        val urlMatcher = paramPattern.matcher(src)
        if (urlMatcher.find()) {
            val urlOptionStr = src.substring(urlMatcher.end())
            val urlOptionMap = GSON.fromJsonObject<Map<String, String>>(urlOptionStr).getOrNull()
            val click = urlOptionMap?.get("click")
            if (click != null) {
                Coroutine.async(lifecycleScope,IO) {
                    val source = ReadBook.bookSource ?: return@async
                    val java = SourceLoginJsExtensions(this@ReadBookActivity, source, BookType.text)
                    val book = ReadBook.book ?: return@async
                    val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex) ?: throw Exception("no find chapter")
                    runScriptWithContext {
                        evalImageClick(source, java, book, chapter, click, src, coroutineContext)
                    }
                }.onError {
                    AppLog.put("执行图片链接click键值出错\n${it.localizedMessage}", it, true)
                }
                return true
            }
            val jsStr = urlOptionMap?.get("js") ?: return false
            Coroutine.async(lifecycleScope, IO) {
                val source = ReadBook.bookSource ?: return@async
                val book = ReadBook.book ?: return@async
                val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex) ?: throw Exception("no find chapter")
                val urlNoOption = src.take(urlMatcher.start())
                AnalyzeRule(book, source).apply {
                    setCoroutineContext(coroutineContext)
                    setBaseUrl(chapter.url)
                    setChapter(chapter)
                    evalJS(jsStr, urlNoOption)
                }
            }.onError {
                AppLog.put("执行图片链接js键值出错\n${it.localizedMessage}", it, true)
            }
            return true
        }
        return false
    }

    override fun clickImg(click: String, src: String) {
        Coroutine.async(lifecycleScope,IO) {
            val source = ReadBook.bookSource ?: return@async
            val java = SourceLoginJsExtensions(this@ReadBookActivity, source, BookType.text)
            val book = ReadBook.book ?: return@async
            val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex) ?: throw Exception("no find chapter")
            runScriptWithContext {
                evalImageClick(source, java, book, chapter, click, src, coroutineContext)
            }
        }.onError {
            AppLog.put("执行图片链接click键值出错\n${it.localizedMessage}", it, true)
        }
    }

    override fun onTextHighlightClick(
        bookmark: Bookmark,
        anchorX: Float,
        top: Float,
        bottom: Float,
    ) {
        binding.readView.cancelSelect()
        activeTextHighlight = bookmark
        val navigationBarHeight =
            if (!AppConfig.hideSystemNavigationBar && navigationBarGravity == Gravity.BOTTOM) {
                binding.navigationBar.height
            } else {
                0
            }
        textActionMenu.showTextHighlight(
            view = binding.textMenuPosition,
            windowHeight = binding.root.height + navigationBarHeight,
            anchorX = anchorX.toInt(),
            anchorTopY = top.toInt(),
            anchorBottomY = bottom.toInt(),
            textHighlight = bookmark,
        )
    }


    /**
     * 朗读按钮
     */
    override fun onClickReadAloud() {
        if (BaseReadAloudService.isRun) {
            ReadAloudMiniPlayer.attach(this)
            toggleReadAloud()
            return
        }
        ReadAloudMiniPlayer.showStarting(this)
        binding.root.postOnAnimation {
            binding.root.postOnAnimation {
                if (!isFinishing && !isDestroyed) {
                    toggleReadAloud()
                }
            }
        }
    }

    private fun toggleReadAloud() {
        autoPageStop()
        when {
            !BaseReadAloudService.isRun -> {
                if (ReadAloud.upReadAloudClass() != null) {
                    ReadAloudMiniPlayer.detach(this)
                    ReadAloudLauncher.openPlayer(this, autoStart = true)
                    return
                }
                if (binding.readView.aloudStartVisible()) return
                val scrollPageAnim = ReadBook.pageAnim() == 3
                if (scrollPageAnim) {
                    val pos = binding.readView.getReadAloudPos()
                    if (pos != null) {
                        val (index, line) = pos
                        if (ReadBook.durChapterIndex != index) {
                            ReadBook.openChapter(index, line.chapterPosition, false) {
                                ReadBook.readAloud(startPos = line.pagePosition)
                            }
                        } else {
                            ReadBook.durChapterPos = line.chapterPosition
                            ReadBook.readAloud(startPos = line.pagePosition)
                        }
                    } else {
                        ReadBook.readAloud()
                    }
                } else {
                    ReadBook.readAloud()
                }
            }

            !BaseReadAloudService.isPlay() -> {
                if (pageChanged && pageFactory.scrollPreview == null) {
                    pageChanged = false
                    startReadAloudFromVisiblePosition()
                } else {
                    ReadAloud.resume(this)
                }
            }

            else -> ReadAloud.pause(this)
        }
    }

    private fun startReadAloudFromVisiblePosition() {
        if (binding.readView.aloudStartVisible()) return
        val pos = binding.readView.getReadAloudPos()
        if (pos == null) {
            ReadBook.readAloud()
            return
        }
        val (index, line) = pos
        if (ReadBook.durChapterIndex != index) {
            ReadBook.openChapter(index, line.chapterPosition, false) {
                ReadBook.readAloud(startPos = line.pagePosition)
            }
        } else {
            ReadBook.durChapterPos = line.chapterPosition
            ReadBook.readAloud(startPos = line.pagePosition)
        }
    }

    /**
     * 长按图片
     */
    @SuppressLint("RtlHardcoded")
    override fun onImageLongPress(x: Float, y: Float, src: String) {
        popupAction.setItems(
            listOf(
                SelectItem(getString(R.string.show), "show"),
                SelectItem(getString(R.string.refresh), "refresh"),
                SelectItem(getString(R.string.action_save), "save"),
                SelectItem(getString(R.string.menu), "menu"),
                SelectItem(getString(R.string.select_folder), "selectFolder")
            )
        )
        popupAction.onActionClick = {
            when (it) {
                "show" -> showDialogFragment(PhotoDialog(src, isBook = true))
                "refresh" -> viewModel.refreshImage(src)
                "save" -> {
                    val path = ACache.get().getAsString(AppConst.imagePathKey)
                    if (path.isNullOrEmpty()) {
                        selectImageDir.launch(
                            SelectDirectoryContract.Request(value = src)
                        )
                    } else {
                        viewModel.saveImage(src, path.toUri())
                    }
                }

                "menu" -> showActionMenu()
                "selectFolder" -> selectImageDir.launch(null)
            }
            popupAction.dismiss()
        }
        val navigationBarHeight =
            if (!AppConfig.hideSystemNavigationBar && navigationBarGravity == Gravity.BOTTOM)
                binding.navigationBar.height else 0
        popupAction.showAtLocation(
            binding.readView, Gravity.BOTTOM or Gravity.LEFT, x.toInt(),
            binding.root.height + navigationBarHeight - y.toInt()
        )
    }

    private fun sureSyncProgress(progress: BookProgress) {
        val syncToken = ReadBook.book?.let(ReadBook::captureProgressSync) ?: return
        showReadConfirmDialog(
            context = this,
            title = getString(R.string.get_book_progress),
            message = getString(R.string.current_progress_exceeds_cloud),
            confirmLabel = getString(R.string.ok),
            cancelLabel = getString(R.string.no),
            onConfirm = {
                if (ReadBook.isProgressSyncCurrent(syncToken)) ReadBook.setProgress(progress)
            },
        )
    }

    /* 进度条跳转到指定章节 */
    override fun skipToChapter(index: Int) {
        ReadBook.saveCurrentBookProgress() //退出章节跳转恢复此时进度
        viewModel.openChapter(index)
    }

    /* 全文搜索跳转 */
    override fun navigateToSearch(searchResult: SearchResult, index: Int) {
        viewModel.searchResultIndex = index
        skipToSearch(searchResult)
    }

    private var readConfigPreviewCount = 0

    internal fun beginReadConfigPreview() {
        readConfigPreviewCount++
        onMenuShow()
    }

    internal fun endReadConfigPreview() {
        readConfigPreviewCount = (readConfigPreviewCount - 1).coerceAtLeast(0)
        if (menuLayoutIsVisible || readConfigPreviewCount > 0) onMenuShow() else onMenuHide()
    }

    override fun onMenuShow() {
        binding.readView.autoPager.pause()
        binding.readView.upTipVisibility(readConfigPreviewCount == 0)
    }

    override fun onMenuHide() {
        if (readConfigPreviewCount == 0) binding.readView.autoPager.resume()
        else binding.readView.autoPager.pause()
        binding.readView.upTipVisibility(false)
    }

    override fun onLayoutPageCompleted(index: Int, page: TextPage) {
        upSeekBarThrottle.invoke()
        binding.readView.onLayoutPageCompleted(index, page)
    }

    override fun onLayoutCompleted() {
        binding.readView.onLayoutCompleted()
    }

    /* 全文搜索跳转 */
    private fun skipToSearch(searchResult: SearchResult) {
        if (searchResult.chapterIndex != ReadBook.durChapterIndex) {
            viewModel.openChapter(searchResult.chapterIndex) {
                jumpToPosition(searchResult)
            }
        } else {
            jumpToPosition(searchResult)
        }
    }

    private fun jumpToPosition(searchResult: SearchResult) {
        val curTextChapter = ReadBook.curTextChapter ?: return
        if (!isShowingSearchResult || binding.searchMenu.selectedSearchResult != searchResult ||
            curTextChapter.chapter.index != searchResult.chapterIndex) return
        binding.searchMenu.updateSearchInfo()
        val searchResultPositions =
            viewModel.searchResultPositions(curTextChapter, searchResult)
        if (searchResultPositions[6] < 0 || searchResultPositions[5] <= 0) return
        binding.readView.showSearchResult(curTextChapter, searchResultPositions) { selecting ->
            isSelectingSearchResult = selecting
        }
    }

    override fun addBookmark() {
        val book = ReadBook.book
        val preview = pageFactory.scrollPreview
        val page = preview?.page ?: ReadBook.curTextChapter?.getPage(ReadBook.durPageIndex)
        if (book != null && page != null) {
            val bookmark = book.createBookMark().apply {
                chapterIndex = preview?.currentChapter?.position ?: ReadBook.durChapterIndex
                chapterPos = preview?.position ?: ReadBook.durChapterPos
                chapterName = page.title
                bookText = page.text.trim()
            }
            showDialogFragment(BookmarkDialog(bookmark))
        }
    }

    override fun changeReplaceRuleState() {
        ReadBook.book?.let { setReadContentReplaceEnabled(!it.getUseReplaceRule()) }
    }

    internal fun setReadContentReplaceEnabled(enabled: Boolean) {
        ReadBook.book?.let {
            it.setUseReplaceRule(enabled)
            ReadBook.saveRead()
            viewModel.replaceRuleChanged()
        }
    }

    internal fun setReadContentRemoveSameTitle(enabled: Boolean) {
        ReadBook.book?.let {
            it.setRemoveSameTitle(enabled)
            ReadBook.saveRead()
            ReadBook.loadContent(false)
        }
    }

    internal fun setReadContentReSegment(enabled: Boolean) {
        ReadBook.book?.let {
            it.setReSegment(enabled)
            ReadBook.loadContent(false)
        }
    }

    private fun startBackupJob() {
        backupJob?.cancel()
        backupJob = lifecycleScope.launch(IO) {
            delay(300000)
            ReadBook.book?.let {
                AppWebDav.uploadBookProgress(it)
                ensureActive()
                it.update()
                Backup.autoBack(this@ReadBookActivity)
            }
        }
    }

    override fun sureNewProgress(progress: BookProgress) {
        val syncToken = ReadBook.book?.let(ReadBook::captureProgressSync) ?: return
        syncDialog?.dismiss()
        syncDialog = showReadConfirmDialog(
            context = this,
            title = getString(R.string.get_book_progress),
            message = getString(R.string.cloud_progress_exceeds_current),
            confirmLabel = getString(R.string.ok),
            cancelLabel = getString(R.string.no),
            onConfirm = {
                if (ReadBook.isProgressSyncCurrent(syncToken)) ReadBook.setProgress(progress)
            },
        )
    }

    override fun finish() {
        val book = ReadBook.book ?: return super.finish()
        if (ReadBook.inBookshelf) {
            val closing = !isFinishing && binding.root.prepareReturn(window, book.bookUrl)
            callBackBookEnd()
            super.finish()
            if (closing) {
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
            return
        }
        if (!AppConfig.showAddToShelfAlert) {
            callBackBookEnd()
            viewModel.removeFromBookshelf { super.finish() }
        } else {
            if (shelfDialog?.isShowing == true) return
            shelfDialog = showReadTrialShelfDialog(
                context = this,
                prompt = TrialShelfPrompt(book) { ReadBook.book.takeUnless { ReadBook.inBookshelf } },
                onDismiss = { if (shelfDialog?.isShowing != true) shelfDialog = null },
                onAdded = { saved ->
                    SourceCallBack.callBackBook(SourceCallBack.ADD_BOOK_SHELF, ReadBook.bookSource, saved)
                    ReadBook.inBookshelf = true
                    setResult(RESULT_OK)
                },
                onDiscard = {
                    callBackBookEnd()
                    viewModel.removeFromBookshelf { super.finish() }
                },
            )
        }
    }

    private fun callBackBookEnd() {
        SourceCallBack.callBackBook(SourceCallBack.END_READ, ReadBook.bookSource, ReadBook.book, ReadBook.curTextChapter?.chapter)
    }

    override fun onDestroy() {
        shelfDialog?.dismiss()
        aiPurifySession?.cancel()
        sceneIllustrationSession?.dispose()
        sceneIllustrationSession = null
        inlineIllustrations.dispose()
        epubOpeningPreview?.close()
        epubOpeningPreview = null
        epubOpeningPreparation?.close()
        epubOpeningPreparation = null
        super.onDestroy()
        binding.root.removeCallbacks(replaceRuleRenderFlushRunnable)
        tts?.clearTts()
        textActionMenu.dismiss()
        popupAction.dismiss()
        binding.readView.onDestroy()
        ReadBook.unregister(this)
        handler.removeCallbacksAndMessages(null) // 清理Handler消息
        if (!ReadBook.inBookshelf && !isChangingConfigurations) {
            viewModel.removeFromBookshelf(null)
        }
        if (!BuildConfig.DEBUG) {
            Backup.autoBack(this)
        }
    }

    override fun observeLiveBus() = binding.run {
        observeEvent<String>(EventBus.TIME_CHANGED) { readView.upTime() }
        observeEvent<Int>(EventBus.BATTERY_CHANGED) { readView.upBattery(it) }
        observeEvent<Boolean>(EventBus.SYSTEM_UI_MODE_CHANGED) { systemNightMode ->
            if (ReadBookConfig.syncFollowSystemTheme(systemNightMode)) {
                onReadThemeChanged()
            }
        }
        observeEvent<Boolean>(EventBus.MEDIA_BUTTON) {
            if (it) {
                toggleReadAloud()
            } else {
                ReadBook.readAloud(BaseReadAloudService.isPlay())
            }
        }
        observeEvent<ArrayList<Int>>(EventBus.UP_CONFIG) {
            it.forEach { value ->
                when (value) {
                    0 -> upSystemUiVisibility()
                    1 -> readView.upBg()
                    2 -> readView.upStyle()
                    3 -> readView.upBgAlpha()
                    4 -> readView.upPageSlopSquare()
                    5 -> if (isInitFinish) ReadBook.loadContent(resetPageOffset = false)
                    6 -> readView.upContent(resetPageOffset = false)
                    8 -> ChapterProvider.upStyle()
                    9 -> readView.invalidateTextPage()
                    10 -> ChapterProvider.upLayout()
                    11 -> readView.submitRenderTask()
                    12 -> readView.upPageTouchClick()
                    13 -> refreshReadingHighlightStyles()
                    14 -> readView.refreshEpubStyle()
                }
            }
        }
        observeEvent<Int>(EventBus.ALOUD_STATE) {
            val keepManualPosition = pageChanged
            if (it == Status.STOP || it == Status.PAUSE) {
                readView.stopFollowingReadAloud()
                if (readView.isScrollReading) {
                    readView.clearScrollReadAloud(stopped = it == Status.STOP)
                } else if (!keepManualPosition) {
                    ReadBook.curTextChapter?.let { textChapter ->
                        val page = textChapter.getPageByReadPos(ReadBook.durChapterPos)
                        if (page != null) {
                            page.removePageAloudSpan()
                            readView.upContent(resetPageOffset = false)
                        }
                    }
                }
            }
            if (it == Status.PLAY || it == Status.STOP) {
                pageChanged = false
            }
            if (it == Status.PLAY && readView.isScrollReading) readView.refreshScrollReadAloud()
        }
        observeEventSticky<Int>(EventBus.TTS_PROGRESS) { chapterStart ->
            // 服务已先写入实际播放位置。滚动浏览只更新高亮，不用迟到的事件覆盖位置。
            if (readView.isScrollReading) {
                if (BaseReadAloudService.isPlay()) readView.refreshScrollReadAloud()
                return@observeEventSticky
            }
            if (pageChanged) {
                return@observeEventSticky
            }
            // Keep EPUB's position, follow request and repaint in one UI turn;
            // an IO callback queued before a page commit must not seek back afterwards.
            val epub = ReadBook.book?.isEpub == true
            lifecycleScope.launch(if (epub) Main.immediate else IO) {
                if (BaseReadAloudService.isPlay() && (!epub || !pageChanged)) {
                    ReadBook.curTextChapter?.let { textChapter ->
                        ReadBook.durChapterPos = chapterStart
                        val pageIndex = ReadBook.durPageIndex
                        val aloudSpanStart = chapterStart - textChapter.getReadLength(pageIndex)
                        textChapter.getPage(pageIndex)
                            ?.upPageAloudSpan(aloudSpanStart)
                        withContext(Main.immediate) { readView.followReadAloud(chapterStart) }
                        upContent()
                    }
                }
            }
        }
        observeEvent<Boolean>(PreferKey.keepLight) {
            upScreenTimeOut()
        }
        observeEvent<String>(PreferKey.showBrightnessView) {
            readMenu.upFloatingToolVisibility()
        }
        observeEvent<String>(PreferKey.readFloatingToolOrder) {
            readMenu.upFloatingToolSettings()
        }
        observeEvent<String>(PreferKey.readMenuShowChapterProgress) {
            readMenu.upChapterProgressVisibility()
        }
        observeEvent<Boolean>(EventBus.UPDATE_READ_ACTION_BAR) {
            readMenu.reset()
        }
        observeEvent<Boolean>(EventBus.READ_ALOUD_OPEN_PLAYER) {
            ReadAloudLauncher.openPlayer(this@ReadBookActivity)
        }
        observeEvent<Boolean>(EventBus.UP_SEEK_BAR) {
            readMenu.upSeekBar()
        }
        observeEvent<Boolean>(EventBus.REFRESH_BOOK_CONTENT) { //书源js函数触发刷新
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                ReadBook.book?.let {
                    ReadBook.curTextChapter = null
                    binding.readView.upContent()
                    viewModel.refreshContentDur(it)
                }
            }
        }
        observeEvent<Boolean>(EventBus.REFRESH_BOOK_TOC) { //书源js函数触发刷新
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                ReadBook.book?.let {
                    loadChapterList(it)
                }
            }
        }
    }

    private fun upScreenTimeOut() {
        val keepLightPrefer = getPrefString(PreferKey.keepLight)?.toInt() ?: 0
        screenTimeOut = keepLightPrefer * 1000L
        screenOffTimerStart()
    }

    /**
     * 重置黑屏时间
     */
    override fun screenOffTimerStart() {
        handler.post {
            if (screenTimeOut < 0) {
                keepScreenOn(true)
                return@post
            }
            val t = screenTimeOut - sysScreenOffTime
            if (t > 0) {
                keepScreenOn(true)
                handler.removeCallbacks(screenOffRunnable)
                handler.postDelayed(screenOffRunnable, screenTimeOut)
            } else {
                keepScreenOn(false)
            }
        }
    }

    override fun onReplaceRuleSaved() {
        viewModel.replaceRuleChanged()
    }

    companion object {
        const val RESULT_DELETED = 100
        internal const val EXTRA_FOLLOW_READ_ALOUD = "followReadAloud"

        internal fun isReadAloudReturn(intent: Intent): Boolean {
            if (!intent.getBooleanExtra(EXTRA_FOLLOW_READ_ALOUD, false)) return false
            if (intent.hasExtra("bookmarkTime") || intent.hasExtra("index")) return false
            val book = ReadBook.book ?: return false
            return BaseReadAloudService.isRun && BaseReadAloudService.activeBookUrl == book.bookUrl &&
                intent.getStringExtra("bookUrl") == book.bookUrl && ReadBook.isScroll
        }

        private const val MAIN_JS_IMAGE_CLICK_DEFERRED =
            "__legado_main_js_image_click_deferred__"
    }

}
