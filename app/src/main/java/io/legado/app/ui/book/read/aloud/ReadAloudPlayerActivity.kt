package io.legado.app.ui.book.read.aloud

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Point
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.annotation.RequiresApi
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.IntRect
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.base.ComposeActivityBinding
import io.legado.app.constant.EventBus
import io.legado.app.constant.Status
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.help.ai.AiTtsStoryboardHelper
import io.legado.app.help.ai.StoryboardCatalogIndex
import io.legado.app.help.book.BookHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ListeningMotionConfig
import io.legado.app.help.config.ListeningMotionSettings
import io.legado.app.help.config.ReadAloudPlayerDisplayConfig
import io.legado.app.help.config.ReadAloudPlayerDisplaySettings
import io.legado.app.help.tts.ReadAloudBufferProgress
import io.legado.app.help.tts.ReadAloudCursor
import io.legado.app.help.tts.ReadAloudSubtitleProgress
import io.legado.app.help.tts.TtsSpeedPolicy
import io.legado.app.help.tts.shouldHandleReadAloudProgress
import io.legado.app.help.tts.shouldProjectReadAloudSubtitle
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.book.bgm.BgmListeningDialog
import io.legado.app.ui.book.character.BookCharacterActivity
import io.legado.app.ui.book.character.BookCharacterTtsActivity
import io.legado.app.ui.book.character.BookStoryboardActivity
import io.legado.app.ui.book.character.ChapterStoryboard
import io.legado.app.ui.book.character.EXTRA_STORYBOARD_CACHE
import io.legado.app.ui.book.character.EXTRA_STORYBOARD_CHAPTER
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.character.automaticCharacterSilhouetteStyle
import io.legado.app.ui.book.character.putAutomaticCharacterSilhouetteStyle
import io.legado.app.ui.config.ConfigActivity
import io.legado.app.ui.config.ConfigTag
import io.legado.app.ui.config.TtsSheetLaunchDebouncer
import io.legado.app.ui.design.components.compose.NgWindowDrawerOwner
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgThemeResolver
import io.legado.app.ui.design.theme.NgThemeSnapshot
import io.legado.app.utils.Debounce
import io.legado.app.utils.observeEvent
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReadAloudPlayerActivity : BaseActivity<ComposeActivityBinding>(
    imageBg = false,
    showOpenMenuIcon = false,
), NgWindowDrawerOwner {

    override val binding by viewBinding(ComposeActivityBinding::inflate)

    private var uiState by mutableStateOf(ReadAloudPlayerUiState())
    internal val showingDialogue by derivedStateOf { uiState.page == ReadAloudPlayerPage.DIALOGUE }
    private var windowEnvironment by mutableStateOf(ListeningWindowEnvironment())
    private var paneLayout by mutableStateOf<ListeningPaneLayout?>(null)
    private var paneDialogHost: ReadAloudPaneDialogHost? = null
    private var playerThemeSnapshot by mutableStateOf<NgThemeSnapshot?>(null)
    private var coverPalette by mutableStateOf(SoftLightPalette.neutral)
    private var drawerAppTheme by mutableStateOf<NgThemeSnapshot?>(null)
    override val windowLiquidDrawer by derivedStateOf { uiState.displaySettings.liquidDrawer }
    override val windowDrawerTheme by derivedStateOf {
        drawerAppTheme?.let { app ->
            ReadAloudPlayerTheme.controlDrawerSnapshot(this, coverPalette, windowLiquidDrawer, app)
        }
    }
    private var playerThemeJob: Job? = null
    private var playerThemeKey: String? = null
    private var lastProgress: ReadAloudCursor? = null
    private var cachedChapterIndex = -1
    private var cachedTextChapter: io.legado.app.ui.book.read.page.entities.TextChapter? = null
    private var cachedParagraphs = emptyList<ReadAloudParagraphUi>()
    private var lastParagraphIndex = -1
    private var dialogueJob: Job? = null
    private var dialogueSource: TextChapter? = null
    private var dialogueStoryboard: ChapterStoryboard? = null
    private var rightSpeaker: String? = null
    private var dialogueWorkKey: String? = null
    private var paragraphSeeking = false
    private var pendingSeekParagraphIndex = -1
    private var pendingBufferProgress: ReadAloudBufferProgress? = null
    private var bufferProgressFramePosted = false
    private var switchingChapter = false
    private var switchingVoice = false
    private var loadingChapterContent = false
    private var chapterSwitchRevision = 0L
    private var chapterSwitchJob: Job? = null
    private var playButtonLoading = false
    private var pendingPlayState: Boolean? = null
    private var pendingPlayCommandDispatched = false
    private val drawerLaunchDebouncer = TtsSheetLaunchDebouncer()
    private val previousVolumePageDebounce by lazy {
        Debounce(wait = 600L, leading = true, trailing = false) { turnPageByVolume(next = false) }
    }
    private val nextVolumePageDebounce by lazy {
        Debounce(wait = 600L, leading = true, trailing = false) { turnPageByVolume(next = true) }
    }
    private val applyPendingBufferProgress = Runnable {
        bufferProgressFramePosted = false
        val progress = pendingBufferProgress
        pendingBufferProgress = null
        if (progress != null) syncParagraphBufferProgress(progress)
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        refreshListeningWindowEnvironment()
        paneDialogHost = ReadAloudPaneDialogHost(supportFragmentManager, ::listeningPaneBounds)
        refreshListeningTheme(force = true)
        initContent()
        refreshStaticState()
        refreshPreparationState()
        refreshProgress(currentSubtitlePosition())
        consumeAutoStart(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra(LISTENING_EFFECT_REQUEST)) return
        refreshListeningTheme(force = true)
        refreshStaticState()
        refreshPreparationState()
        refreshProgress(currentSubtitlePosition())
        consumeAutoStart(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshListeningWindowEnvironment()
        ReadAloudMiniPlayer.detach(this)
        // 从角色资料页回来时重新读取头像。
        dialogueSource = null
        refreshStaticState()
        refreshPreparationState()
    }

    override fun onPostResume() {
        super.onPostResume()
        val id = intent.getStringExtra(LISTENING_EFFECT_REQUEST) ?: return
        val manager = supportFragmentManager
        if (manager.isStateSaved) return
        intent.removeExtra(LISTENING_EFFECT_REQUEST)
        val current = manager.findFragmentByTag("readAloudMore") as? ReadAloudMoreDialog
        if (current != null) {
            current.showEffectPackage(id)
        } else {
            ReadAloudMoreDialog().apply {
                arguments = Bundle().apply { putString(LISTENING_EFFECT_REQUEST, id) }
            }.show(manager, "readAloudMore")
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (AppConfig.volumeKeyPage &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            val next = keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
            if (AppConfig.keyPageOnLongPress) {
                turnPageByVolume(next)
            } else if (event.repeatCount == 0) {
                if (next) nextVolumePageDebounce() else previousVolumePageDebounce()
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (AppConfig.volumeKeyPage &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) return true
        return super.onKeyUp(keyCode, event)
    }

    private fun turnPageByVolume(next: Boolean) {
        if (loadingChapterContent || switchingChapter || switchingVoice) return
        val chapter = ReadBook.curTextChapter?.takeIf { it.isCompleted } ?: return
        val pages = chapter.readAloudText.pageText ?: return
        if (pages.size == 0) return
        val target = pages.adjacentPagePosition(ReadBook.durChapterPos, next)
        if (target != null) {
            seekToPagePosition(chapter, target)
            return
        }

        val changed = if (next) {
            ReadBook.moveToNextChapter(upContent = true)
        } else {
            val lastPosition = ReadBook.prevTextChapter?.takeIf { it.isCompleted }
                ?.readAloudText?.pageText?.let { previous ->
                    if (previous.size > 0) previous.startAt(previous.size - 1) else null
                }
            ReadBook.moveToPrevChapter(upContent = true, toLast = true, startPosition = lastPosition)
        }
        if (changed) {
            resetParagraphCache()
            refreshStaticState()
            refreshProgress(currentSubtitlePosition(), restoreSubtitle = true)
        }
    }

    private fun seekToPagePosition(
        chapter: io.legado.app.ui.book.read.page.entities.TextChapter,
        position: Int,
    ) {
        val targetPage = chapter.getPageIndexByCharIndex(position)
        if (targetPage < 0) return
        val wasRun = BaseReadAloudService.isRun
        val wasPlaying = wantsPlayback()
        clearParagraphSeek()
        ReadBook.durChapterPos = position
        ReadBook.saveRead(pageChanged = true)
        lastProgress = null
        refreshProgress(ReadAloudCursor(position), restoreSubtitle = true)
        if (wasRun) {
            ReadAloud.play(
                context = this,
                play = wasPlaying,
                pageIndex = targetPage,
                startPos = (position - chapter.getReadLength(targetPage)).coerceAtLeast(0),
                engineVerified = true,
                contentPosition = position,
            )
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshListeningWindowEnvironment()
    }

    @RequiresApi(Build.VERSION_CODES.N)
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean) {
        super.onMultiWindowModeChanged(isInMultiWindowMode)
        refreshListeningWindowEnvironment(isInMultiWindowMode)
    }

    @Suppress("DEPRECATION")
    private fun refreshListeningWindowEnvironment(
        multiWindow: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInMultiWindowMode,
    ) {
        // 播放器自身是深色。入场、返回和配置变化时，抽屉另取应用实际生效的日夜主题。
        drawerAppTheme = NgThemeResolver.resolve(this)
        val maximumSize = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.maximumWindowMetrics.bounds.let { Point(it.width(), it.height()) }
        } else Point().also { windowManager.defaultDisplay.getRealSize(it) }
        val environment = ListeningWindowEnvironment(
            largeDisplay = isLargeListeningDisplay(
                maximumSize.x, maximumSize.y, resources.configuration.densityDpi,
            ),
            multiWindow = multiWindow,
        )
        windowEnvironment = environment
        val orientation = if (shouldLockListeningPortrait(environment)) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        if (requestedOrientation != orientation) requestedOrientation = orientation
    }

    private fun initContent() {
        binding.composeView.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
        )
        binding.composeView.setContent {
            NgAppTheme(snapshot = playerThemeSnapshot) {
                ReadAloudPlayerScreen(
                    state = uiState,
                    windowEnvironment = windowEnvironment,
                    onPaneLayoutChanged = ::updatePaneLayout,
                    onCoverPaletteChanged = { coverPalette = it },
                    onAction = ::handleAction,
                )
            }
        }
    }

    internal fun listeningPaneBounds(music: Boolean): IntRect? =
        paneLayout?.let { if (music) it.music else it.controls }

    private fun updatePaneLayout(layout: ListeningPaneLayout?) {
        if (paneLayout == layout) return
        paneLayout = layout
        paneDialogHost?.refresh()
    }

    private fun refreshListeningTheme(
        force: Boolean = false,
        settings: ListeningMotionSettings = ListeningMotionConfig.current(),
    ) {
        val book = ReadBook.book ?: return
        val sourceOrigin = ReadBook.bookSource?.bookSourceUrl
        val key = ReadAloudPlayerTheme.key(this, book, sourceOrigin, settings)
        if (!force && playerThemeKey == key) return
        playerThemeKey = key
        playerThemeJob?.cancel()
        playerThemeSnapshot = ReadAloudPlayerTheme.initialSnapshot(
            context = this,
            book = book,
            sourceOrigin = sourceOrigin,
            settings = settings,
        )
        playerThemeJob = lifecycleScope.launch {
            playerThemeSnapshot = ReadAloudPlayerTheme.resolveSnapshot(
                context = this@ReadAloudPlayerActivity,
                book = book,
                sourceOrigin = sourceOrigin,
                settings = settings,
            )
        }
    }

    private fun handleAction(action: ReadAloudPlayerAction) {
        when (action) {
            ReadAloudPlayerAction.Close -> finish()
            ReadAloudPlayerAction.BackgroundMusic -> showDrawer("bgmListening", ::BgmListeningDialog)
            ReadAloudPlayerAction.OpenBookInfo -> openBookInfo()
            ReadAloudPlayerAction.Timer -> {
                showDrawer("readAloudTimer", ::ReadAloudTimerDialog)
            }
            ReadAloudPlayerAction.Speed -> {
                showDrawer("readAloudSpeed", ::ReadAloudSpeedDialog)
            }
            ReadAloudPlayerAction.Refresh -> refreshCurrentChapter()
            ReadAloudPlayerAction.Original -> openOriginal()
            ReadAloudPlayerAction.More -> showMoreSheet()
            ReadAloudPlayerAction.Mode -> {
                showDrawer("readAloudMode", ::ReadAloudModeDialog)
            }
            ReadAloudPlayerAction.Catalog -> openChapterList()
            ReadAloudPlayerAction.TogglePlay -> togglePlay()
            ReadAloudPlayerAction.PreviousChapter -> openAdjacentChapter(next = false)
            ReadAloudPlayerAction.NextChapter -> openAdjacentChapter(next = true)
            is ReadAloudPlayerAction.SelectPage -> showPage(action.page)
            is ReadAloudPlayerAction.SelectParagraph -> {
                if (!switchingChapter && !switchingVoice && !loadingChapterContent && !paragraphSeeking &&
                    cachedTextChapter === ReadBook.curTextChapter &&
                    cachedParagraphs.getOrNull(action.index) === action.paragraph
                ) {
                    seekToParagraph(action.index)
                }
            }
            is ReadAloudPlayerAction.SeekPreview -> previewSeekParagraph(action.paragraphIndex)
            ReadAloudPlayerAction.SeekFinished -> finishParagraphSeek()
            ReadAloudPlayerAction.SeekCancelled -> cancelParagraphSeek()
            is ReadAloudPlayerAction.PlayLine -> playDialogueLine(action.chapter, action.line)
            is ReadAloudPlayerAction.SpeakerLines -> {
                if (action.chapter === uiState.dialogueChapter) {
                    showDrawer("dialogueLines") {
                        DialogueLinesSheet().apply {
                            dialogue = action.chapter
                            speaker = action.speaker
                        }
                    }
                }
            }
        }
    }

    private fun consumeAutoStart(intent: Intent) {
        if (!intent.getBooleanExtra(ReadAloudLauncher.EXTRA_AUTO_START, false)) return
        intent.removeExtra(ReadAloudLauncher.EXTRA_AUTO_START)
        if (isCurrentBookAlreadyReading(intent)) {
            if (!BaseReadAloudService.isPlay()) {
                ReadAloud.resume(this)
            }
            setPlayButtonLoading(BaseReadAloudService.isPreparing())
            refreshStaticState()
            refreshPreparationState()
            refreshProgress(currentSubtitlePosition())
            return
        }
        startReadAloudAfterContentReady()
    }

    private fun isCurrentBookAlreadyReading(intent: Intent): Boolean {
        if (!BaseReadAloudService.isRun) return false
        val targetBookUrl = intent.getStringExtra(ReadAloudLauncher.EXTRA_BOOK_URL)
            ?: ReadBook.book?.bookUrl
            ?: return false
        return BaseReadAloudService.activeBookUrl == targetBookUrl
    }

    private fun refreshStaticState() {
        val book = ReadBook.book
        val chapter = ReadBook.curTextChapter
        val motionSettings = ListeningMotionConfig.current()
        val display = ReadAloudPlayerDisplayConfig.forReadAloud()
        val nextState = uiState.copy(
            page = if (uiState.bookUrl == book?.bookUrl) display.resolvePage(uiState.page) else ReadAloudPlayerPage.COVER,
            bookName = book?.name?.takeIf { it.isNotBlank() } ?: "阅读NG",
            bookAuthor = book?.getRealAuthor().orEmpty(),
            bookUrl = book?.bookUrl.orEmpty(),
            chapterTitle = chapter?.title ?: "正在准备朗读",
            coverPath = book?.getDisplayCover(),
            sourceOrigin = ReadBook.bookSource?.bookSourceUrl,
            speedLabel = speedLabel(),
            timerLabel = BaseReadAloudService.timeMinute.takeIf { it > 0 }
                ?.let { "${it}分" }
                ?: "定时",
            motionSettings = motionSettings,
            displaySettings = display,
        )
        if (nextState != uiState) uiState = nextState
        refreshDialogue()
        refreshListeningTheme(settings = motionSettings)
        refreshPlayState()
    }

    private fun clearDialogue() {
        dialogueJob?.cancel()
        dialogueJob = null
        dialogueSource = null
        dialogueStoryboard = null
        if (uiState.dialogueChapter != null) uiState = uiState.copy(dialogueChapter = null)
    }

    /** 分镜只在换章、服务给出新结果或重进播放器时取一次，不跟随逐字游标反复查库。 */
    private fun refreshDialogue() {
        val chapter = ReadBook.curTextChapter
        val book = ReadBook.book
        if (uiState.displaySettings.dialogue == null || chapter == null || book == null ||
            !chapter.isCompleted || chapter.chapter.index != ReadBook.durChapterIndex ||
            chapter.chapter.bookUrl != book.bookUrl
        ) {
            clearDialogue()
            return
        }
        // 仅进入对白页时加载分镜。同章来回翻页保留已有解析结果。
        if (!showingDialogue) {
            if (dialogueSource !== chapter) clearDialogue()
            return
        }
        val active = BaseReadAloudService.currentStoryboard(chapter)
        if (dialogueSource === chapter && dialogueStoryboard === active) return
        dialogueJob?.cancel()
        if (dialogueSource !== chapter) {
            uiState = uiState.copy(dialogueChapter = null)
        }
        dialogueSource = chapter
        dialogueStoryboard = active
        val workKey = BookCharacterProfile.workKey(book.name, book.author)
        if (dialogueWorkKey != workKey) {
            dialogueWorkKey = workKey
            rightSpeaker = null
        }
        val previousRight = rightSpeaker
        dialogueJob = lifecycleScope.launch {
            val result = withContext(IO) {
                val text = chapter.readAloudText.text
                val dao = appDb.bookCharacterDao
                val cards = dao.getCharacters(workKey)
                val board = active ?: try {
                    AiTtsStoryboardHelper.loadCachedOrMemory(
                        book, chapter.chapter.index, chapter.title, text, cards,
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // 分镜尚未生成或引擎不可用时仍显示正文，播放器不发起生成请求。
                    null
                }
                readAloudDialogue(text, board, cards, dao.getTtsCastRoles(workKey), previousRight)
            }
            if (ReadBook.curTextChapter === chapter && ReadBook.book?.bookUrl == book.bookUrl &&
                ReadBook.durChapterIndex == chapter.chapter.index && uiState.displaySettings.dialogue != null
            ) {
                rightSpeaker = result.rightSpeaker
                uiState = uiState.copy(dialogueChapter = result)
            }
        }
    }

    private fun refreshPlayState() {
        if (playButtonLoading || pendingPlayState != null) return
        val playing = BaseReadAloudService.isPlay()
        if (uiState.isPlaying != playing) uiState = uiState.copy(isPlaying = playing)
    }

    private fun serviceProgress() = BaseReadAloudService.currentSubtitleProgress(
        ReadBook.book?.bookUrl, ReadBook.durChapterIndex,
    )

    private fun currentSubtitlePosition() = serviceProgress()?.cursor ?: ReadAloudCursor(ReadBook.durChapterPos)

    private fun refreshProgress(progress: ReadAloudCursor, restoreSubtitle: Boolean = false) {
        // 连续播放换章时，即使手指仍在进度条上，旧章的预览也不能拦截新章的字幕。
        val chapterChanged = cachedTextChapter !== ReadBook.curTextChapter
        if (chapterChanged) clearParagraphSeek()
        if (!shouldHandleReadAloudProgress(
                paragraphSeeking = paragraphSeeking,
                lastProgress = lastProgress,
                progress = progress,
                restoreSubtitle = restoreSubtitle || chapterChanged
            )
        ) return
        lastProgress = progress
        if (BaseReadAloudService.isPreparing()) {
            showPreparationMessage()
            return
        }
        if (ReadBook.curTextChapter?.isCompleted == true) {
            refreshSubtitle(progress)
        }
    }

    private fun refreshSubtitle(progress: ReadAloudCursor) {
        if (!ensureParagraphCache()) return
        if (showingDialogue) refreshDialogue()
        val index = currentParagraphIndex(progress.start)
        val paragraph = cachedParagraphs.getOrNull(index)
        val subtitle = paragraph?.text ?: "正在准备朗读…"
        val offset = paragraph?.displayOffset(progress.start) ?: 0
        val cursor = paragraph?.displayCursor(progress) ?: progress
        if (!shouldProjectReadAloudSubtitle(
                lastParagraphIndex = lastParagraphIndex,
                currentSubtitle = uiState.subtitle,
                nextParagraphIndex = index,
                nextSubtitle = subtitle
            )
        ) {
            if (uiState.subtitleOffset != offset || uiState.subtitleCursor != cursor) {
                uiState = uiState.copy(subtitleOffset = offset, subtitleCursor = cursor)
            }
            return
        }
        lastParagraphIndex = index
        syncParagraphProgress(index)
        syncLyrics(index)
        uiState = uiState.copy(subtitle = subtitle, subtitleOffset = offset, subtitleCursor = cursor)
    }

    private fun ensureParagraphCache(): Boolean {
        val chapterIndex = ReadBook.durChapterIndex
        val chapter = ReadBook.curTextChapter?.takeIf { it.isCompleted } ?: return false
        if (chapterIndex == cachedChapterIndex && cachedTextChapter === chapter && cachedParagraphs.isNotEmpty()) return true
        clearParagraphSeek()
        cachedChapterIndex = chapterIndex
        cachedTextChapter = chapter
        lastParagraphIndex = -1
        cachedParagraphs = readAloudSubtitleParagraphs(chapter.readAloudText.text)
        uiState = uiState.copy(
            paragraphs = cachedParagraphs,
            chapterIndex = chapterIndex,
            progressMax = (cachedParagraphs.size - 1).coerceAtLeast(0),
            progress = 0,
            bufferedProgress = 0,
        )
        return cachedParagraphs.isNotEmpty()
    }

    private fun currentParagraphIndex(progress: Int): Int {
        if (cachedParagraphs.isEmpty() && !ensureParagraphCache()) return 0
        return cachedParagraphs.indexOfFirst { progress in it.range }.let { exact ->
            if (exact >= 0) exact else cachedParagraphs.indexOfLast { progress >= it.range.first }
        }.coerceIn(0, cachedParagraphs.lastIndex.coerceAtLeast(0))
    }

    private fun syncParagraphProgress(index: Int) {
        val maxIndex = (cachedParagraphs.size - 1).coerceAtLeast(0)
        val safeIndex = index.coerceIn(0, maxIndex)
        uiState = uiState.copy(
            progressMax = maxIndex,
            progress = safeIndex,
            bufferedProgress = maxOf(uiState.bufferedProgress, safeIndex),
        )
    }

    private fun syncParagraphBufferProgress(buffer: ReadAloudBufferProgress) {
        if (buffer.chapterIndex != ReadBook.durChapterIndex || !ensureParagraphCache()) return
        val bufferedIndex = currentParagraphIndex(buffer.chapterPosition)
        val nextBufferedProgress = maxOf(uiState.bufferedProgress, uiState.progress, bufferedIndex)
        if (nextBufferedProgress == uiState.bufferedProgress) return
        uiState = uiState.copy(bufferedProgress = nextBufferedProgress)
    }

    private fun enqueueParagraphBufferProgress(buffer: ReadAloudBufferProgress) {
        if (buffer.chapterIndex != ReadBook.durChapterIndex) return
        val current = pendingBufferProgress
        pendingBufferProgress = when {
            current == null || current.chapterIndex != buffer.chapterIndex -> buffer
            buffer.chapterPosition > current.chapterPosition -> buffer
            else -> current
        }
        if (bufferProgressFramePosted) return
        bufferProgressFramePosted = true
        binding.root.postOnAnimation(applyPendingBufferProgress)
    }

    private fun clearPendingBufferProgress() {
        pendingBufferProgress = null
        bufferProgressFramePosted = false
        binding.root.removeCallbacks(applyPendingBufferProgress)
    }

    private fun syncLyrics(index: Int) {
        if (cachedParagraphs.isEmpty()) return
        uiState = uiState.copy(
            currentParagraphIndex = index.coerceIn(0, cachedParagraphs.lastIndex)
        )
    }

    private fun previewSeekParagraph(index: Int) {
        if (cachedTextChapter !== ReadBook.curTextChapter || !ensureParagraphCache()) return
        paragraphSeeking = true
        val safeIndex = index.coerceIn(0, cachedParagraphs.lastIndex)
        val maxIndex = cachedParagraphs.lastIndex.coerceAtLeast(0)
        pendingSeekParagraphIndex = safeIndex
        lastParagraphIndex = safeIndex
        uiState = uiState.copy(
            progressMax = maxIndex,
            progress = safeIndex,
            bufferedProgress = maxOf(uiState.bufferedProgress, safeIndex),
            currentParagraphIndex = safeIndex,
            subtitle = cachedParagraphs[safeIndex].text,
            subtitleCursor = ReadAloudCursor(cachedParagraphs[safeIndex].displayStart),
            dialogueSeek = uiState.dialogueSeek + 1,
            subtitleOffset = 0,
        )
    }

    private fun clearParagraphSeek() {
        paragraphSeeking = false
        pendingSeekParagraphIndex = -1
    }

    private fun cancelParagraphSeek() {
        if (!paragraphSeeking) return
        clearParagraphSeek()
        refreshProgress(currentSubtitlePosition(), restoreSubtitle = true)
    }

    private fun finishParagraphSeek() {
        if (!paragraphSeeking) return
        val targetIndex = pendingSeekParagraphIndex
        clearParagraphSeek()
        if (cachedTextChapter !== ReadBook.curTextChapter ||
            targetIndex == currentParagraphIndex(currentSubtitlePosition().start)
        ) {
            refreshProgress(currentSubtitlePosition(), restoreSubtitle = true)
        } else {
            seekToParagraph(targetIndex)
        }
    }

    private fun seekToParagraph(index: Int) {
        if (!ensureParagraphCache()) return
        val target = cachedParagraphs.getOrNull(index.coerceIn(cachedParagraphs.indices)) ?: return
        val chapter = ReadBook.curTextChapter?.takeIf { it.isCompleted } ?: return
        val targetPos = target.range.first.coerceAtLeast(0)
        val targetPage = chapter.getPageIndexByCharIndex(targetPos).coerceAtLeast(0)
        val pageStart = chapter.getReadLength(targetPage)
        val pageStartPos = (targetPos - pageStart).coerceAtLeast(0)
        val wasRun = BaseReadAloudService.isRun
        val wasPlaying = wantsPlayback()
        ReadBook.durChapterPos = targetPos
        lastProgress = null
        refreshProgress(ReadAloudCursor(targetPos))
        if (wasRun) {
            ReadAloud.play(
                context = this,
                play = wasPlaying,
                pageIndex = targetPage,
                startPos = pageStartPos,
                engineVerified = true,
            )
        }
    }

    internal fun playDialogueLine(dialogue: DialogueChapter, line: DialogueLine) {
        val chapter = dialogueSource ?: return
        if (dialogue !== uiState.dialogueChapter || ReadBook.curTextChapter !== chapter ||
            ReadBook.book?.bookUrl != chapter.chapter.bookUrl || ReadBook.durChapterIndex != chapter.chapter.index ||
            loadingChapterContent || switchingChapter || switchingVoice || paragraphSeeking
        ) return
        val position = line.start
        val page = chapter.getPageIndexByCharIndex(position).coerceAtLeast(0)
        ReadBook.durChapterPos = position
        refreshProgress(ReadAloudCursor(position), restoreSubtitle = true)
        uiState = uiState.copy(dialogueSeek = uiState.dialogueSeek + 1)
        if (!BaseReadAloudService.isRun) {
            startReadAloudAfterContentReady()
        } else {
            clearPendingPlayRequest()
            ReadAloud.play(
                context = this,
                play = true,
                pageIndex = page,
                startPos = (position - chapter.getReadLength(page)).coerceAtLeast(0),
                contentPosition = position,
                engineVerified = true,
            )
        }
    }

    private fun togglePlay() {
        val target = !(pendingPlayState ?: uiState.isPlaying)
        if (!BaseReadAloudService.isRun && !loadingChapterContent &&
            !switchingChapter && !switchingVoice && target
        ) {
            startReadAloudAfterContentReady()
        } else {
            requestPlayState(target)
        }
    }

    private fun requestPlayState(playing: Boolean) {
        pendingPlayState = playing
        pendingPlayCommandDispatched = false
        playButtonLoading = false
        val nextState = uiState.copy(isPreparing = false, isPlaying = playing)
        if (nextState != uiState) uiState = nextState
        dispatchPendingPlayCommandIfPossible()
    }

    private fun dispatchPendingPlayCommandIfPossible() {
        val playing = pendingPlayState ?: return
        if (loadingChapterContent || pendingPlayCommandDispatched || !BaseReadAloudService.isRun) return
        pendingPlayCommandDispatched = true
        runCatching {
            if (playing) ReadAloud.resume(this) else ReadAloud.pause(this)
        }.onFailure { error ->
            clearPendingPlayRequest()
            playButtonLoading = false
            refreshPlayState()
            toastOnUi("切换播放状态失败\n${error.localizedMessage ?: "未知错误"}")
        }
    }

    private fun openChapterList() {
        showDrawer("readAloudCatalog", ::ReadAloudCatalogDialog)
    }

    private fun refreshCurrentChapter() {
        val book = ReadBook.book ?: run {
            toastOnUi("当前书籍为空")
            return
        }
        val chapterIndex = ReadBook.durChapterIndex
        val chapterPos = ReadBook.durChapterPos
        val wasRun = BaseReadAloudService.isRun
        val playAfterSwitch = wantsPlayback()
        cancelChapterSwitch()
        val revision = chapterSwitchRevision
        pendingPlayState = playAfterSwitch
        pendingPlayCommandDispatched = true
        switchingChapter = true
        loadingChapterContent = true
        setPlayButtonLoading(true)
        if (wasRun) {
            ReadAloud.stop(this)
        }
        resetChapterUi("正在准备朗读")
        toastOnUi("正在刷新当前章节")
        chapterSwitchJob = lifecycleScope.launch(start = CoroutineStart.LAZY) {
            var started = false
            try {
                withContext(IO) {
                    if (ReadBook.bookSource != null) {
                        appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex)?.let {
                            BookHelp.delContent(book, it)
                        }
                    }
                }
                ensureActive()
                if (revision != chapterSwitchRevision || ReadBook.book?.bookUrl != book.bookUrl) return@launch
                ReadBook.msg = null
                ReadBook.clearTextChapter()
                ReadBook.removeLoading(chapterIndex)
                ReadBook.durChapterIndex = chapterIndex
                ReadBook.durChapterPos = chapterPos.coerceAtLeast(0)
                ReadBook.saveRead()
                ReadBook.loadContentAwait(chapterIndex, upContent = false, resetPageOffset = false)
                ensureActive()
                if (revision != chapterSwitchRevision || ReadBook.book?.bookUrl != book.bookUrl) return@launch
                val chapter = checkNotNull(ReadBook.curTextChapter?.takeIf { it.isCompleted }) {
                    "章节内容未加载"
                }
                ReadBook.durChapterPos = ReadBook.durChapterPos.coerceIn(0, chapter.getContent().length)
                loadingChapterContent = false
                resetParagraphCache()
                refreshStaticState()
                refreshProgress(currentSubtitlePosition())
                val play = wantsPlayback()
                if (wasRun) {
                    resumeReadAloudAfterReload(play)
                    pendingPlayCommandDispatched = play
                    if (!play) dispatchPendingPlayCommandIfPossible()
                } else if (play) {
                    ReadBook.readAloud(play = true, startPos = currentPageStartPos())
                    pendingPlayCommandDispatched = true
                } else {
                    settlePlayState(false)
                }
                started = true
                binding.root.postDelayed({
                    if (revision == chapterSwitchRevision) finishChapterSwitch()
                }, 1200L)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (revision == chapterSwitchRevision && !isFinishing && !isDestroyed) {
                    toastOnUi("刷新失败：${error.localizedMessage ?: "未知错误"}")
                }
            } finally {
                if (revision == chapterSwitchRevision) {
                    chapterSwitchJob = null
                    loadingChapterContent = false
                    if (!started) {
                        switchingChapter = false
                        settlePlayState(false)
                        refreshStaticState()
                    }
                }
            }
        }
        chapterSwitchJob?.start()
    }

    private fun startReadAloudAfterContentReady() {
        if (loadingChapterContent) return
        loadingChapterContent = true
        pendingPlayState = true
        pendingPlayCommandDispatched = false
        setPlayButtonLoading(true)
        lifecycleScope.launch {
            try {
                val issue = withContext(IO) { ReadAloud.prepareReadAloudClass() }
                if (issue != null) {
                    settlePlayState(false)
                    if (!isFinishing && !isDestroyed) {
                        toastOnUi(issue)
                        showDrawer("readAloudMode", ::ReadAloudModeDialog)
                    }
                    return@launch
                }
                val prepared = ReadAloudLauncher.loadCurrentChapter(this@ReadAloudPlayerActivity)
                if (!prepared) {
                    settlePlayState(false)
                    refreshStaticState()
                    toastOnUi(ReadBook.msg ?: "加载正文失败")
                    return@launch
                }
                resetParagraphCache()
                refreshStaticState()
                refreshProgress(currentSubtitlePosition())
                if (pendingPlayState == false) {
                    settlePlayState(false)
                    return@launch
                }
                switchingChapter = true
                ReadBook.readAloud(
                    play = true,
                    startPos = currentPageStartPos(),
                    engineVerified = true,
                )
                pendingPlayCommandDispatched = true
                binding.root.postDelayed(::finishChapterSwitch, 1200L)
            } finally {
                loadingChapterContent = false
            }
        }
    }

    private fun resumeReadAloudAfterReload(wasPlaying: Boolean) {
        val chapter = ReadBook.curTextChapter?.takeIf { it.isCompleted }
        val targetPage = chapter
            ?.getPageIndexByCharIndex(ReadBook.durChapterPos)
            ?.coerceAtLeast(0)
            ?: ReadBook.durPageIndex
        val pageStart = chapter?.getReadLength(targetPage) ?: 0
        val startPos = (ReadBook.durChapterPos - pageStart).coerceAtLeast(0)
        ReadAloud.play(
            context = this,
            play = wasPlaying,
            pageIndex = targetPage,
            startPos = startPos,
            engineVerified = true,
        )
        if (!wasPlaying) {
            binding.root.postDelayed({ setPlayButtonLoading(false) }, 1200L)
        }
    }

    fun setMultiRoleEnabled(enabled: Boolean) {
        if (AppConfig.readAloudMultiRole == enabled) return
        val wasRun = BaseReadAloudService.isRun
        val startPos = currentPageStartPos()
        val subtitleChapter = ReadBook.curTextChapter?.takeIf { it.isCompleted }
        val resumePosition = subtitleChapter?.let { currentSubtitlePosition().start }
        val playAfterSwitch = wantsPlayback()
        AppConfig.readAloudScenarioMode = if (enabled) 1 else 0
        refreshStaticState()
        if (wasRun) {
            switchingVoice = true
            setPlayButtonLoading(true)
            ReadAloud.stop(this)
            binding.root.postDelayed({
                lifecycleScope.launch {
                    val issue = withContext(IO) { ReadAloud.prepareReadAloudClass() }
                    if (issue != null) {
                        switchingVoice = false
                        settlePlayState(false)
                        toastOnUi(issue)
                        return@launch
                    }
                    if (subtitleChapter != null && resumePosition != null) {
                        if (subtitleChapter !== ReadBook.curTextChapter) {
                            switchingVoice = false
                            refreshPreparationState()
                            return@launch
                        }
                        ReadAloud.play(
                            context = this@ReadAloudPlayerActivity,
                            play = pendingPlayState ?: playAfterSwitch,
                            pageIndex = subtitleChapter.getPageIndexByCharIndex(resumePosition).coerceAtLeast(0),
                            contentPosition = resumePosition,
                            engineVerified = true,
                        )
                    } else {
                        ReadBook.readAloud(
                            play = wantsPlayback(),
                            startPos = startPos,
                            engineVerified = true,
                        )
                    }
                    binding.root.postDelayed({
                        switchingVoice = false
                        if (!wantsPlayback()) setPlayButtonLoading(false)
                        refreshPreparationState()
                    }, 1200L)
                }
            }, 180L)
        }
    }

    private fun showPage(page: ReadAloudPlayerPage) {
        val target = uiState.displaySettings.resolvePage(page)
        if (uiState.page == target) return
        uiState = uiState.copy(page = target)
        if (showingDialogue) refreshDialogue()
    }

    /** 播放器已不内嵌分镜调试列表，保留入口以兼容共享试听控制调用。 */
    fun stopStoryboardPreview() = Unit

    private fun openAdjacentChapter(next: Boolean) {
        if (BaseReadAloudService.isRun) {
            if (next) ReadAloud.nextChapter(this) else ReadAloud.prevChapter(this)
            return
        }
        val offset = if (next) 1 else -1
        openChapterInPlayer(ReadBook.durChapterIndex + offset, autoPlay = true)
    }

    fun openChapterFromCatalog(chapterIndex: Int) {
        openChapterInPlayer(chapterIndex, autoPlay = false)
    }

    private fun openChapterInPlayer(chapterIndex: Int, autoPlay: Boolean) {
        if (chapterIndex == ReadBook.durChapterIndex) return
        val bookUrl = ReadBook.book?.bookUrl ?: return
        if (chapterIndex !in 0 until ReadBook.chapterSize) return
        val wasRun = BaseReadAloudService.isRun
        val playAfterSwitch = autoPlay || wantsPlayback()
        cancelChapterSwitch()
        val revision = ++chapterSwitchRevision
        // STOP describes the old service, not the user's intent for the new chapter.
        pendingPlayState = playAfterSwitch
        pendingPlayCommandDispatched = true
        switchingChapter = true
        loadingChapterContent = true
        setPlayButtonLoading(true)
        if (wasRun) {
            ReadAloud.stop(this)
        }
        resetChapterUi("正在加载章节")
        chapterSwitchJob = lifecycleScope.launch(start = CoroutineStart.LAZY) {
            var completed = false
            try {
                ReadBook.openChapterForReadAloud(chapterIndex)
                if (autoPlay && !wasRun && wantsPlayback()) {
                    withContext(IO) { ReadAloud.prepareReadAloudClass() }
                }
                ensureActive()
                if (revision != chapterSwitchRevision || isFinishing || isDestroyed ||
                    ReadBook.book?.bookUrl != bookUrl || ReadBook.durChapterIndex != chapterIndex
                ) return@launch
                loadingChapterContent = false
                refreshStaticState()
                refreshProgress(ReadAloudCursor(0))
                val play = wantsPlayback()
                if (!play && !wasRun && autoPlay) {
                    finishChapterSwitch()
                    completed = true
                    return@launch
                }
                ReadBook.readAloud(play = play, startPos = 0, engineVerified = wasRun)
                pendingPlayCommandDispatched = play
                if (!play) dispatchPendingPlayCommandIfPossible()
                completed = true
                binding.root.postDelayed({
                    if (revision == chapterSwitchRevision) finishChapterSwitch()
                }, 800L)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (revision == chapterSwitchRevision && !isFinishing && !isDestroyed) {
                    toastOnUi("加载章节失败：${error.localizedMessage ?: "未知错误"}")
                }
            } finally {
                if (revision == chapterSwitchRevision) {
                    chapterSwitchJob = null
                    loadingChapterContent = false
                    if (!completed) {
                        switchingChapter = false
                        settlePlayState(false)
                        refreshStaticState()
                    }
                }
            }
        }
        chapterSwitchJob?.start()
    }

    private fun cancelChapterSwitch() {
        chapterSwitchRevision++
        chapterSwitchJob?.let {
            it.cancel()
            loadingChapterContent = false
            switchingChapter = false
        }
        chapterSwitchJob = null
    }

    fun runVoiceSwitch(block: () -> Unit) {
        switchingVoice = true
        setPlayButtonLoading(true)
        try {
            block()
        } finally {
            binding.root.postDelayed(::finishVoiceSwitch, 1200L)
        }
    }

    private fun finishChapterSwitch() {
        switchingChapter = false
        if (!BaseReadAloudService.isRun) {
            settlePlayState(false)
        } else {
            dispatchPendingPlayCommandIfPossible()
        }
        refreshPreparationState()
    }

    private fun finishVoiceSwitch() {
        switchingVoice = false
        refreshPreparationState()
    }

    fun currentPageStartPos(): Int {
        val pageStart = ReadBook.curTextChapter
            ?.takeIf { it.isCompleted }
            ?.getReadLength(ReadBook.durPageIndex)
            ?: 0
        return (ReadBook.durChapterPos - pageStart).coerceAtLeast(0)
    }

    private fun setPlayButtonLoading(loading: Boolean) {
        val effectiveLoading = loading && pendingPlayState != false
        if (playButtonLoading == effectiveLoading) {
            if (!effectiveLoading && pendingPlayState == null) refreshPlayState()
            return
        }
        playButtonLoading = effectiveLoading
        val nextState = uiState.copy(
            isPreparing = effectiveLoading,
            isPlaying = when {
                pendingPlayState != null -> checkNotNull(pendingPlayState)
                else -> BaseReadAloudService.isPlay()
            },
        )
        if (nextState != uiState) uiState = nextState
    }

    private fun settlePlayState(playing: Boolean) {
        clearPendingPlayRequest()
        playButtonLoading = false
        val nextState = uiState.copy(isPreparing = false, isPlaying = playing)
        if (nextState != uiState) uiState = nextState
    }

    private fun clearPendingPlayRequest() {
        pendingPlayState = null
        pendingPlayCommandDispatched = false
    }

    fun wantsPlayback(): Boolean = pendingPlayState ?: uiState.isPlaying

    fun openOriginal() {
        ReadBook.book?.let {
            startActivity<io.legado.app.ui.book.read.ReadBookActivity> {
                putExtra("bookUrl", it.bookUrl)
                putExtra(io.legado.app.ui.book.read.ReadBookActivity.EXTRA_FOLLOW_READ_ALOUD, true)
            }
        }
        finish()
    }

    private fun openBookInfo() {
        ReadBook.book?.let {
            startActivity<io.legado.app.ui.book.info.BookInfoActivity> {
                ReadAloudLauncher.markPlayerDerived(this)
                putExtra("name", it.name)
                putExtra("author", it.author)
                putExtra("bookUrl", it.bookUrl)
            }
        }
    }

    private fun refreshPreparationState() {
        val preparing = BaseReadAloudService.isPreparing()
        when {
            preparing && pendingPlayState != false -> {
                setPlayButtonLoading(true)
                showPreparationMessage()
            }
            preparing -> setPlayButtonLoading(false)
            loadingChapterContent || switchingChapter || switchingVoice -> Unit
            playButtonLoading && BaseReadAloudService.isRun &&
                !BaseReadAloudService.isActualPlaybackConfirmed() -> Unit
            else -> {
                setPlayButtonLoading(false)
                if (!paragraphSeeking) {
                    refreshProgress(currentSubtitlePosition(), restoreSubtitle = true)
                }
            }
        }
    }

    private fun showPreparationMessage() {
        val subtitle = BaseReadAloudService.preparationMessage().ifBlank { "正在准备朗读…" }
        if (uiState.subtitle != subtitle) uiState = uiState.copy(subtitle = subtitle)
    }

    internal fun openCharacterTtsBindings() {
        ReadBook.book?.let {
            startActivity<BookCharacterTtsActivity> {
                ReadAloudLauncher.markPlayerDerived(this)
                putExtra(
                    BookCharacterActivity.EXTRA_WORK_KEY,
                    BookCharacterProfile.workKey(it.name, it.author),
                )
                putExtra(BookCharacterActivity.EXTRA_BOOK_NAME, it.name)
                putExtra(BookCharacterActivity.EXTRA_BOOK_AUTHOR, it.author)
                putExtra(BookCharacterActivity.EXTRA_BOOK_URL, it.bookUrl)
                putAutomaticCharacterSilhouetteStyle(it.automaticCharacterSilhouetteStyle())
            }
        }
    }

    internal fun openStoryboardResult(entry: StoryboardCatalogIndex.CachedChapter? = null) {
        ReadBook.book?.let {
            startActivity<BookStoryboardActivity> {
                ReadAloudLauncher.markPlayerDerived(this)
                if (entry != null) {
                    putExtra(EXTRA_STORYBOARD_CHAPTER, entry.index)
                    putExtra(EXTRA_STORYBOARD_CACHE, entry.key)
                }
                putExtra(
                    BookCharacterActivity.EXTRA_WORK_KEY,
                    BookCharacterProfile.workKey(it.name, it.author),
                )
                putExtra(BookCharacterActivity.EXTRA_BOOK_NAME, it.name)
                putExtra(BookCharacterActivity.EXTRA_BOOK_AUTHOR, it.author)
                putExtra(BookCharacterActivity.EXTRA_BOOK_URL, it.bookUrl)
            }
        } ?: toastOnUi("当前书籍为空")
    }

    fun openEngineConfig() {
        startActivity<ConfigActivity> {
            ReadAloudLauncher.markPlayerDerived(this)
            putExtra("configTag", ConfigTag.TTS_ENGINE_CONFIG)
        }
    }

    fun previewMotionSettings(settings: ListeningMotionSettings) {
        val normalized = settings.copy(intensity = settings.intensity.coerceIn(0, 100))
        uiState = uiState.copy(motionSettings = normalized)
        refreshListeningTheme(settings = normalized)
    }

    fun previewDisplaySettings(settings: ReadAloudPlayerDisplaySettings) {
        uiState = uiState.copy(displaySettings = settings, page = settings.resolvePage(uiState.page))
        refreshDialogue()
    }

    internal fun previewDialogueHeight(height: Int) {
        if (uiState.dialoguePreviewHeight != height) {
            uiState = uiState.copy(dialoguePreviewHeight = height)
        }
    }

    private fun showMoreSheet() {
        showDrawer("readAloudMore", ::ReadAloudMoreDialog)
    }

    private fun showDrawer(tag: String, create: () -> DialogFragment) {
        val fragmentManager = supportFragmentManager
        if (fragmentManager.isStateSaved || fragmentManager.findFragmentByTag(tag) != null) return
        if (!drawerLaunchDebouncer.tryAcquire(SystemClock.elapsedRealtime())) return
        create().show(fragmentManager, tag)
    }

    override fun observeLiveBus() {
        observeEvent<Int>(EventBus.ALOUD_STATE) {
            when (it) {
                Status.LOADING -> {
                    val preparing = BaseReadAloudService.isPreparing()
                    if (preparing && pendingPlayState != false) {
                        setPlayButtonLoading(true)
                        showPreparationMessage()
                    }
                }
                Status.PAUSE -> {
                    // 首句未出声时仍有播放意图。失败已结束本次操作，不能把暂停当成过期回调再发 resume。
                    if (pendingPlayState == true && !BaseReadAloudService.isPausedAfterFailure()) {
                        pendingPlayCommandDispatched = false
                        dispatchPendingPlayCommandIfPossible()
                    } else {
                        settlePlayState(false)
                    }
                }
                Status.STOP -> {
                    if (switchingChapter || switchingVoice) {
                        setPlayButtonLoading(true)
                    } else {
                        settlePlayState(false)
                    }
                }
                Status.PLAY -> {
                    val preparing = BaseReadAloudService.isPreparing()
                    if (pendingPlayState == false) {
                        setPlayButtonLoading(false)
                        pendingPlayCommandDispatched = false
                        dispatchPendingPlayCommandIfPossible()
                    } else if (preparing) {
                        setPlayButtonLoading(true)
                    } else if (!BaseReadAloudService.isActualPlaybackConfirmed()) {
                        if (pendingPlayState == null) {
                            uiState = uiState.copy(isPlaying = true)
                        }
                        setPlayButtonLoading(true)
                    } else {
                        settlePlayState(true)
                        refreshProgress(currentSubtitlePosition(), restoreSubtitle = true)
                    }
                }
            }
            refreshStaticState()
            if (it == Status.STOP && !switchingChapter && !switchingVoice) {
                finish()
            }
        }
        observeEvent<Int>(EventBus.TTS_PROGRESS) {
            val preparing = BaseReadAloudService.isPreparing()
            if (!preparing && !switchingChapter && !switchingVoice &&
                pendingPlayState != false && BaseReadAloudService.isActualPlaybackConfirmed()
            ) {
                settlePlayState(true)
            }
            refreshProgress(if (preparing) ReadAloudCursor(it) else currentSubtitlePosition(), restoreSubtitle = !preparing)
        }
        observeEvent<ReadAloudSubtitleProgress>(EventBus.TTS_SUBTITLE_PROGRESS) { event ->
            // 保留切换期间的 STOP 防护。新音频一旦实际起播，立即接受当前服务最新的逐字事件。
            if (event === serviceProgress() && !loadingChapterContent && !BaseReadAloudService.isPreparing() &&
                ((!switchingChapter && !switchingVoice) || BaseReadAloudService.isActualPlaybackConfirmed())
            ) {
                refreshProgress(event.cursor)
            }
        }
        observeEvent<ReadAloudBufferProgress>(EventBus.TTS_BUFFER_PROGRESS) {
            enqueueParagraphBufferProgress(it)
        }
        observeEvent<Int>(EventBus.READ_ALOUD_DS) {
            dispatchPendingPlayCommandIfPossible()
            refreshStaticState()
        }
    }

    private fun speedLabel(): String = TtsSpeedPolicy.playbackLabel(AppConfig.speechRatePlay)

    fun refreshPlaybackSpeedLabel() {
        val speedLabel = speedLabel()
        if (uiState.speedLabel != speedLabel) uiState = uiState.copy(speedLabel = speedLabel)
    }

    private fun resetParagraphCache() {
        clearParagraphSeek()
        clearDialogue()
        clearPendingBufferProgress()
        cachedChapterIndex = -1
        cachedTextChapter = null
        cachedParagraphs = emptyList()
        lastParagraphIndex = -1
        lastProgress = null
    }

    private fun resetChapterUi(message: String) {
        resetParagraphCache()
        uiState = uiState.copy(
            chapterTitle = message,
            subtitle = message,
            subtitleOffset = 0,
            paragraphs = emptyList(),
            currentParagraphIndex = 0,
            progressMax = 0,
            progress = 0,
            bufferedProgress = 0,
        )
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            io.legado.app.help.bgm.BgmPlaybackController.releaseForegroundPlayback()
        }
    }

    override fun onDestroy() {
        previousVolumePageDebounce.cancel()
        nextVolumePageDebounce.cancel()
        cancelChapterSwitch()
        paneDialogHost?.dispose()
        paneDialogHost = null
        playerThemeJob?.cancel()
        dialogueJob?.cancel()
        clearPendingBufferProgress()
        clearPendingPlayRequest()
        super.onDestroy()
    }
}
