@file:Suppress("DEPRECATION")

package io.legado.app.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import androidx.annotation.CallSuper
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import androidx.media.AudioFocusRequestCompat
import androidx.media.AudioManagerCompat
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.constant.PreferKey
import io.legado.app.constant.Status
import io.legado.app.help.MediaHelp
import io.legado.app.help.bgm.BgmPlaybackController
import io.legado.app.help.config.AppConfig
import io.legado.app.help.tts.ReadAloudBufferProgress
import io.legado.app.help.tts.ReadAloudCursor
import io.legado.app.help.tts.ReadAloudSubtitleProgress
import io.legado.app.help.tts.readAloudCharStart
import io.legado.app.help.tts.ReadAloudParagraphProjection
import io.legado.app.help.tts.readText
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.glide.ImageLoader
import io.legado.app.lib.permission.Permissions
import io.legado.app.lib.permission.PermissionsCompat
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.model.ReadingRecordSource
import io.legado.app.model.ReadingRecordTracker
import io.legado.app.model.ListeningPlaybackCoordinator
import io.legado.app.receiver.MediaButtonReceiver
import io.legado.app.ui.book.character.ChapterStoryboard
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.model.ListeningHistorySource
import io.legado.app.model.ListeningHistoryStore
import io.legado.app.model.ListeningPlaybackTarget
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.utils.LogUtils
import io.legado.app.utils.activityPendingIntent
import io.legado.app.utils.broadcastPendingIntent
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.observeEvent
import io.legado.app.utils.observeSharedPreferences
import io.legado.app.utils.postEvent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import splitties.systemservices.audioManager
import splitties.systemservices.notificationManager
import splitties.systemservices.powerManager
import splitties.systemservices.telephonyManager
import splitties.systemservices.wifiManager

/**
 * 朗读服务
 */
abstract class BaseReadAloudService : BaseService(),
    AudioManager.OnAudioFocusChangeListener {

    companion object {
        @JvmStatic
        var isRun = false
            private set

        @JvmStatic
        var pause = true
            private set

        @JvmStatic
        var timeMinute: Int = 0
            private set

        @JvmStatic
        var activeBookUrl: String? = null
            private set

        @Volatile
        private var playbackStateOwner: BaseReadAloudService? = null

        @Volatile
        private var actualPlaybackConfirmed = false

        @Volatile
        private var subtitleProgress: ReadAloudSubtitleProgress? = null

        /** 只向当前章的播放器提供已解析身份的整章分镜，不采用预取章或按页切片。 */
        internal fun currentStoryboard(chapter: TextChapter): ChapterStoryboard? =
            playbackStateOwner?.playerStoryboard?.takeIf { isRun && it.first === chapter }?.second

        fun currentSubtitleProgress(bookUrl: String?, chapterIndex: Int): ReadAloudSubtitleProgress? =
            subtitleProgress?.takeIf { isRun && it.bookUrl == bookUrl && it.chapterIndex == chapterIndex }

        @Volatile
        var preparationStage: Int = PREPARATION_NONE
            private set

        @Volatile
        var ttsRouteWarning: TtsRouteWarning? = null
            private set

        fun isPlay(): Boolean {
            return isRun && (actualPlaybackConfirmed || !pause)
        }

        fun isActualPlaybackConfirmed(): Boolean = isRun && actualPlaybackConfirmed

        fun isPreparing(): Boolean = isRun && preparationStage != PREPARATION_NONE

        // 保留原 PAUSE 事件供阅读页和迷你播放器使用，完整播放器还需区分失败和普通暂停。
        fun isPausedAfterFailure(): Boolean = pause && playbackStateOwner?.preparationFailed == true

        fun preparationMessage(): String = when (preparationStage) {
            PREPARATION_STORYBOARD -> "正在生成分镜…"
            PREPARATION_CASTING -> "正在分配发音人…"
            PREPARATION_AUDIO -> "正在准备朗读…"
            else -> ""
        }

        const val PREPARATION_NONE = 0
        const val PREPARATION_STORYBOARD = 1
        const val PREPARATION_AUDIO = 2
        const val PREPARATION_CASTING = 3

        private const val TAG = "BaseReadAloudService"

    }

    protected var preparationFailed = false

    private val useWakeLock = appCtx.getPrefBoolean(PreferKey.readAloudWakeLock, false)
    private val wakeLock by lazy {
        powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "legado:ReadAloudService")
            .apply {
                this.setReferenceCounted(false)
            }
    }
    private val wifiLock by lazy {
        @Suppress("DEPRECATION")
        wifiManager?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "legado:AudioPlayService")
            ?.apply {
                setReferenceCounted(false)
            }
    }
    private val mFocusRequest: AudioFocusRequestCompat by lazy {
        MediaHelp.buildAudioFocusRequestCompat(this)
    }
    private val mediaSessionCompat by lazy {
        MediaSessionCompat(this, "readAloud")
    }
    private val phoneStateListener by lazy {
        ReadAloudPhoneStateListener()
    }
    internal var contentList = emptyList<String>()
    protected var playbackParagraphStarts = emptyList<Int>()
    internal var nowSpeak: Int = 0
    internal var readAloudNumber: Int = 0
    internal var textChapter: TextChapter? = null
    @Volatile
    protected var playerStoryboard: Pair<TextChapter, ChapterStoryboard>? = null
    private var positionRequest: Coroutine<*>? = null
    protected val isPreparingReadAloud: Boolean get() = positionRequest?.isActive == true
    @Volatile
    private var activeReadAloudInput: Pair<TextChapter, io.legado.app.help.tts.ReadAloudTextSource>? = null

    protected fun readAloudInput(chapter: TextChapter): io.legado.app.help.tts.ReadAloudTextSource =
        activeReadAloudInput?.takeIf { it.first === chapter }?.second ?: chapter.readAloudText

    protected fun bindReadAloudInput(chapter: TextChapter, source: io.legado.app.help.tts.ReadAloudTextSource) {
        activeReadAloudInput = chapter to source
    }

    protected fun readAloudPageCount(chapter: TextChapter): Int = readAloudInput(chapter).pageText?.size ?: 0
    protected val needsLayoutProgress: Boolean get() = textChapter?.contentPositionMap != null
    protected fun readAloudPageStart(chapter: TextChapter, index: Int): Int = readAloudInput(chapter).pageText?.startAt(index) ?: 0
    protected fun moveReadAloudPage(next: Boolean) {
        val chapter = textChapter ?: return
        val trace = io.legado.app.BuildConfig.DEBUG && chapter.contentPositionMap != null
        if (trace) {
            val layoutPages = readAloudInput(chapter).pageText is io.legado.app.help.tts.LayoutReadAloudPageText
            val target = if (layoutPages) readAloudPageStart(chapter, pageIndex)
                else if (next) chapter.getNextPageLength(ReadBook.durChapterPos)
                else chapter.getPrevPageLength(ReadBook.durChapterPos)
            val caller = Throwable().stackTrace.firstOrNull { it.methodName != "moveReadAloudPage" }
            android.util.Log.d("EpubAloudTrace", "native-page-request service=${javaClass.simpleName} caller=${caller?.className}.${caller?.methodName} " +
                "chapter=${chapter.chapter.index} next=$next layoutPages=$layoutPages servicePage=$pageIndex " +
                "nativePage=${ReadBook.durPageIndex} position=${ReadBook.durChapterPos} target=$target speech=$readAloudNumber")
        }
        if (readAloudInput(chapter).pageText is io.legado.app.help.tts.LayoutReadAloudPageText) {
            ReadBook.commitContentPosition(readAloudPageStart(chapter, pageIndex))
        } else if (next) ReadBook.moveToNextPage() else ReadBook.moveToPrevPage()
        if (trace) android.util.Log.d("EpubAloudTrace", "native-page-return chapter=${chapter.chapter.index} " +
            "position=${ReadBook.durChapterPos} nativePage=${ReadBook.durPageIndex}")
    }
    internal var pageIndex = 0
    private var needResumeOnAudioFocusGain = false
    private lateinit var backgroundMusic: BgmPlaybackController
    private var needResumeOnCallStateIdle = false
    private var registeredPhoneStateListener = false
    private var dsJob: Job? = null
    private var upNotificationJob: Coroutine<*>? = null
    private var cover: Bitmap =
        BitmapFactory.decodeResource(appCtx.resources, R.drawable.icon_read_book)
    var pageChanged = false
    private var toLast = false
    var paragraphStartPos = 0
    var readAloudByPage = false
        private set

    private val broadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY == intent.action) {
                pauseReadAloud()
            }
        }
    }

    @SuppressLint("WakelockTimeout")
    override fun onCreate() {
        super.onCreate()
        playbackStateOwner = this
        subtitleProgress = null
        backgroundMusic = BgmPlaybackController(this)
        ReadingRecordTracker.register(ReadingRecordSource.READ_ALOUD, this)
        actualPlaybackConfirmed = false
        preparationStage = PREPARATION_NONE
        ttsRouteWarning = null
        isRun = true
        pause = false
        observeLiveBus()
        initMediaSession()
        initBroadcastReceiver()
        initPhoneStateListener()
        upMediaSessionPlaybackState(PlaybackStateCompat.STATE_PLAYING)
        setTimer(AppConfig.ttsTimer)
        if (AppConfig.ttsTimer > 0) {
            toastOnUi("朗读定时 ${AppConfig.ttsTimer} 分钟")
        }
        execute {
            ImageLoader
                .loadBitmap(this@BaseReadAloudService, ReadBook.book?.getDisplayCover())
                .submit()
                .get()
        }.onSuccess {
            if (it.width > 16 && it.height > 16) {
                cover = it
                upReadAloudNotification()
            }
        }
    }

    fun observeLiveBus() {
        observeEvent<Bundle>(EventBus.READ_ALOUD_PLAY) {
            val play = it.getBoolean("play")
            val pageIndex = it.getInt("pageIndex")
            val startPos = it.getInt("startPos")
            val forceRebuild = it.getBoolean("forceRebuild")
            newReadAloud(play, pageIndex, startPos, forceRebuild)
        }
        observeSharedPreferences { _, key ->
            when (key) {
                PreferKey.ignoreAudioFocus,
                PreferKey.pauseReadAloudWhilePhoneCalls -> {
                    initPhoneStateListener()
                }
            }
        }
    }

    override fun onDestroy() {
        backgroundMusic.release()
        ReadingRecordTracker.remove(ReadingRecordSource.READ_ALOUD, this)
        super.onDestroy()
        val ownsPlaybackState = playbackStateOwner === this
        if (useWakeLock) {
            wakeLock.release()
            wifiLock?.release()
        }
        unregisterReceiver(broadcastReceiver)
        if (ownsPlaybackState) {
            ListeningHistoryStore.flush()
            isRun = false
            pause = true
            actualPlaybackConfirmed = false
            preparationStage = PREPARATION_NONE
            ttsRouteWarning = null
            playbackStateOwner = null
            subtitleProgress = null
            activeBookUrl = null
            abandonFocus()
            postEvent(EventBus.TTS_ROUTE_WARNING, true)
            postEvent(EventBus.ALOUD_STATE, Status.STOP)
            notificationManager.cancel(NotificationId.ReadAloudService)
            upMediaSessionPlaybackState(PlaybackStateCompat.STATE_STOPPED)
        }
        mediaSessionCompat.release()
        ReadBook.uploadProgress()
        unregisterPhoneStateListener(phoneStateListener)
        upNotificationJob?.invokeOnCompletion {
            if (playbackStateOwner == null || playbackStateOwner === this) {
                notificationManager.cancel(NotificationId.ReadAloudService)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            IntentAction.play -> newReadAloud(
                intent.getBooleanExtra("play", true),
                intent.getIntExtra("pageIndex", ReadBook.durPageIndex),
                intent.getIntExtra("startPos", 0),
                intent.getBooleanExtra("forceRebuild", false),
                intent.takeIf { it.hasExtra("contentPosition") }?.getIntExtra("contentPosition", 0),
            )

            IntentAction.pause -> pauseReadAloud()
            IntentAction.resume -> resumeReadAloud()
            IntentAction.upTtsSpeechRate -> upSpeechRate(true)
            IntentAction.prepareTtsCasting -> prepareTtsCasting()
            IntentAction.refreshTtsRoute -> refreshTtsRoute()
            IntentAction.refreshTtsPlaybackParams -> refreshTtsPlaybackParams()
            IntentAction.prevParagraph -> prevP()
            IntentAction.nextParagraph -> nextP()
            IntentAction.prev -> prevChapter()
            IntentAction.next -> nextChapter()
            IntentAction.addTimer -> addTimer()
            IntentAction.setTimer -> setTimer(intent.getIntExtra("minute", 0))
            IntentAction.stop -> {
                backgroundMusic.release()
                stopSelf()
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun newReadAloud(
        play: Boolean,
        pageIndex: Int,
        startPos: Int,
        forceRebuild: Boolean = false,
        contentPosition: Int? = null,
    ) {
        positionRequest?.cancel()
        if (ownsPlaybackState()) subtitleProgress = null
        val chapter = ReadBook.curTextChapter ?: return
        val bookUrl = ReadBook.book?.bookUrl
        val fromLast = toLast
        onBgmSpeechWaiting()
        onNewReadAloudRequest()
        positionRequest = execute(executeContext = IO) {
            val readAloudText = chapter.readAloudText
            if (!readAloudText.isReady) {
                return@execute
            }
            var number = contentPosition ?: (chapter.getReadLength(pageIndex) + startPos)
            val byPage = getPrefBoolean(PreferKey.readAloudByPage)
            val contents = readAloudText.readText(byPage)
                .split("\n")
                .filter { it.isNotEmpty() }
            val projection = ReadAloudParagraphProjection(readAloudText.text, contents)
            if (projection.slices.isEmpty()) return@execute
            if (fromLast) {
                val lastStart = projection.slices.last().chapterPosition
                number = if (byPage) lastStart else maxOf(lastStart, chapter.getLastParagraphPosition())
            }
            val speak = projection.playbackIndexAt(number)
            val start = projection.slices[speak].chapterPosition
            val pos = contents[speak].readAloudCharStart(number - start)
            number = start + pos
            val targetPage = readAloudText.pageText?.indexAt(number) ?: pageIndex
            // Publish the complete request and reposition the player in one UI turn.
            // Old media callbacks must never observe partially prepared positions.
            withContext(Main.immediate) {
                if (!ownsPlaybackState()) return@withContext
                positionRequest = null
                textChapter = chapter
                bindReadAloudInput(chapter, readAloudText)
                activeBookUrl = bookUrl
                rememberSubtitleProgress(ReadAloudCursor(number), dispatch = false)
                readAloudNumber = number
                readAloudByPage = byPage
                contentList = contents
                playbackParagraphStarts = projection.slices.map { it.chapterPosition }
                nowSpeak = speak
                paragraphStartPos = pos
                this@BaseReadAloudService.pageIndex = targetPage
                if (fromLast) toLast = false
                upTtsBufferProgress(number + 1)
                if (tryReusePreparedPlayback(play, forceRebuild)) {
                    return@withContext
                }
                if (play) {
                    play()
                } else {
                    playStop()
                    pageChanged = true
                }
            }
        }.onError {
            AppLog.put("启动朗读出错\n${it.localizedMessage}", it, true)
        }
    }

    internal fun getReadAloudText(index: Int): String {
        val text = contentList.getOrNull(index) ?: return ""
        val startOffset = paragraphStartPos.takeIf { index == nowSpeak } ?: 0
        return getReadAloudText(textChapter, index, text, startOffset)
    }

    protected fun getReadAloudText(
        chapter: TextChapter?,
        index: Int,
        originalText: String,
        startOffset: Int = 0
    ): String {
        val safeOffset = startOffset.coerceIn(0, originalText.length)
        val text = originalText.substring(safeOffset)
        return removeLeadingChapterTitle(text, index, chapter, safeOffset)
    }

    internal fun isReadAloudTextSilent(index: Int = nowSpeak): Boolean {
        val text = getReadAloudText(index)
        return text.isBlank() || text.matches(AppPattern.notReadAloudRegex)
    }

    internal fun skipCurrentReadAloudTextIfNeeded(): Boolean {
        if (!isReadAloudTextSilent()) {
            return true
        }
        return advanceReadAloudPosition()
    }

    internal fun advanceReadAloudPosition(): Boolean {
        if (nowSpeak !in contentList.indices) {
            nextChapter()
            return false
        }
        if (nowSpeak >= contentList.lastIndex) {
            nextChapter()
            return false
        }
        nowSpeak++
        moveToPlaybackParagraphStart()
        return true
    }

    /** Exact chapter offsets replace +1/-1 guesses for inserted page boundaries or empty media pages. */
    private fun moveToPlaybackParagraphStart() {
        paragraphStartPos = 0
        readAloudNumber = playbackParagraphStarts[nowSpeak]
        textChapter?.let { chapter ->
            val target = readAloudInput(chapter).pageText?.indexAt(readAloudNumber) ?: pageIndex
            if (target != pageIndex) {
                val next = target > pageIndex
                pageIndex = target
                moveReadAloudPage(next)
            }
        }
        upTtsProgress(readAloudNumber + 1, ReadAloudCursor(readAloudNumber))
    }

    private fun removeLeadingChapterTitle(
        text: String,
        index: Int,
        chapter: TextChapter?,
        startOffset: Int
    ): String {
        if (!AppConfig.skipReadAloudChapterTitle || index != 0 || startOffset > 0) {
            return text
        }
        val trimStartIndex = text.indexOfFirst { !it.isWhitespace() && it != '　' }
        if (trimStartIndex < 0) {
            return text
        }
        val content = text.substring(trimStartIndex)
        readAloudChapterTitleCandidates(chapter).forEach { title ->
            if (content == title) {
                return ""
            }
            if (content.startsWith(title)) {
                val remaining = content.substring(title.length)
                if (remaining.firstOrNull()?.isReadAloudTitleSeparator() == true) {
                    return text.substring(0, trimStartIndex) + remaining.trimStart()
                }
            }
        }
        return text
    }

    private fun readAloudChapterTitleCandidates(chapter: TextChapter?): List<String> {
        val displayTitle = chapter?.title.orEmpty()
        val rawTitle = chapter?.chapter?.title.orEmpty()
        return sequenceOf(displayTitle, rawTitle)
            .flatMap { it.splitToSequence('\n') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedByDescending { it.length }
            .toList()
    }

    private fun Char.isReadAloudTitleSeparator(): Boolean {
        if (isWhitespace() || this == '　') {
            return true
        }
        return when (Character.getType(this)) {
            Character.CONNECTOR_PUNCTUATION.toInt(),
            Character.DASH_PUNCTUATION.toInt(),
            Character.START_PUNCTUATION.toInt(),
            Character.END_PUNCTUATION.toInt(),
            Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
            Character.FINAL_QUOTE_PUNCTUATION.toInt(),
            Character.OTHER_PUNCTUATION.toInt() -> true
            else -> false
        }
    }

    @SuppressLint("WakelockTimeout")
    open fun play() {
        if (playbackStateOwner !== this) return
        onBgmSpeechWaiting()
        ReadingRecordTracker.setActive(ReadingRecordSource.READ_ALOUD, this, false)
        ListeningPlaybackCoordinator.beforeReadAloud()
        if (useWakeLock) {
            wakeLock.acquire()
            wifiLock?.acquire()
        }
        actualPlaybackConfirmed = false
        isRun = true
        pause = false
        needResumeOnAudioFocusGain = false
        needResumeOnCallStateIdle = false
        upReadAloudNotification()
        upMediaSessionPlaybackState(PlaybackStateCompat.STATE_PLAYING)
        postEvent(EventBus.ALOUD_STATE, Status.PLAY)
    }

    abstract fun playStop()

    protected open fun tryReusePreparedPlayback(
        play: Boolean,
        forceRebuild: Boolean
    ): Boolean = false

    /**
     * 新位置请求进入服务时立即终止旧位置生产者，避免异步初始化期间继续回写旧进度。
     */
    protected open fun onNewReadAloudRequest() = Unit

    @CallSuper
    open fun pauseReadAloud(abandonFocus: Boolean = true) {
        ReadingRecordTracker.setActive(ReadingRecordSource.READ_ALOUD, this, false)
        if (useWakeLock) {
            wakeLock.release()
            wifiLock?.release()
        }
        if (playbackStateOwner !== this) return
        backgroundMusic.onPaused()
        ListeningHistoryStore.flush()
        actualPlaybackConfirmed = false
        preparationStage = PREPARATION_NONE
        pause = true
        if (abandonFocus) {
            abandonFocus()
        }
        upReadAloudNotification()
        upMediaSessionPlaybackState(PlaybackStateCompat.STATE_PAUSED)
        postEvent(EventBus.ALOUD_STATE, Status.PAUSE)
        ReadBook.uploadProgress()
        doDs()
    }

    @SuppressLint("WakelockTimeout")
    @CallSuper
    open fun resumeReadAloud() {
        ListeningPlaybackCoordinator.beforeReadAloud()
        resumeReadAloudInternal()
    }

    private fun resumeReadAloudInternal() {
        if (playbackStateOwner !== this) return
        pause = false
        needResumeOnAudioFocusGain = false
        needResumeOnCallStateIdle = false
        upReadAloudNotification()
        upMediaSessionPlaybackState(PlaybackStateCompat.STATE_PLAYING)
        postEvent(EventBus.ALOUD_STATE, Status.PLAY)
    }

    /**
     * 以播放器真实状态校正服务事件。服务重建时，旧实例的迟到回调不会覆盖新实例。
     * @return 当前实例是否接受了这次真实播放状态。
     */
    protected fun syncActualPlaybackState(isPlaying: Boolean): Boolean {
        if (playbackStateOwner !== this) return false
        if (isPlaying && pause) {
            actualPlaybackConfirmed = false
            return false
        }
        if (isPlaying) onBgmSpeechStarted() else onBgmSpeechWaiting()
        ReadingRecordTracker.setPlaybackActive(
            ReadingRecordSource.READ_ALOUD, this, isPlaying, textChapter?.chapter?.bookUrl
        )
        val stateChanged = actualPlaybackConfirmed != isPlaying
        actualPlaybackConfirmed = isPlaying
        if (isPlaying) {
            preparationStage = PREPARATION_NONE
        }
        if (isPlaying && stateChanged) {
            recordListeningProgress(ReadBook.durChapterPos, newPlayback = true)
            postEvent(EventBus.ALOUD_STATE, Status.PLAY)
        }
        return true
    }

    protected fun updatePreparationStage(stage: Int) {
        if (playbackStateOwner !== this) return
        preparationStage = stage
    }

    protected fun updateTtsRouteWarning(warning: TtsRouteWarning?) {
        if (playbackStateOwner !== this) return
        ttsRouteWarning = warning
        postEvent(EventBus.TTS_ROUTE_WARNING, true)
    }

    protected fun clearTtsRouteWarning(bookUrl: String?) {
        val warning = ttsRouteWarning ?: return
        if (bookUrl == null || warning.bookUrl == bookUrl) {
            updateTtsRouteWarning(null)
        }
    }

    protected fun ownsPlaybackState(): Boolean = playbackStateOwner === this

    // BGM observes real audio separately from progress and reading-record publication.
    protected fun onBgmSpeechStarted() {
        if (ownsPlaybackState() && !pause) backgroundMusic.onSpeechStarted()
    }

    protected fun onBgmSpeechWaiting() {
        if (ownsPlaybackState()) backgroundMusic.onSpeechWaiting()
    }

    abstract fun upSpeechRate(reset: Boolean = false)

    open fun refreshTtsRoute() = Unit

    open fun refreshTtsPlaybackParams() = Unit

    open fun prepareTtsCasting() = Unit

    protected fun publishSubtitleProgress(cursor: ReadAloudCursor) = rememberSubtitleProgress(cursor, dispatch = true)

    private fun rememberSubtitleProgress(cursor: ReadAloudCursor, dispatch: Boolean) {
        if (!ownsPlaybackState()) return
        val chapter = textChapter ?: return
        val next = ReadAloudSubtitleProgress(chapter.chapter.bookUrl, chapter.chapter.index, cursor)
        if (subtitleProgress == next) return
        subtitleProgress = next
        if (dispatch) postEvent(EventBus.TTS_SUBTITLE_PROGRESS, next)
    }

    fun upTtsProgress(progress: Int, cursor: ReadAloudCursor) {
        // 精细字幕可按语音时间校准，翻页和持久化仍使用原来的正文进度。
        rememberSubtitleProgress(cursor, dispatch = false)
        // 先同步共享位置，确保新打开的阅读页和播放器原文页首帧就使用真实播放段落。
        // 这也覆盖跳过章名时服务在界面收到下一次事件前已经推进到正文的场景。
        ReadBook.durChapterPos = progress
        recordListeningProgress(progress)
        postEvent(EventBus.TTS_PROGRESS, progress)
    }

    private fun recordListeningProgress(position: Int, newPlayback: Boolean = false) {
        if (!ownsPlaybackState() || !actualPlaybackConfirmed || pause ||
            !ListeningPlaybackCoordinator.isHistoryTarget(ListeningPlaybackTarget.READ_ALOUD)
        ) return
        val book = ReadBook.book ?: return
        val chapter = textChapter?.chapter ?: return
        if (book.bookUrl != activeBookUrl || chapter.bookUrl != book.bookUrl ||
            chapter.index != ReadBook.durChapterIndex
        ) return
        val previous = ListeningHistoryStore.current.value
        if (!newPlayback && (previous?.source != ListeningHistorySource.READ_ALOUD ||
            previous.bookUrl != book.bookUrl || previous.chapterIndex != chapter.index)
        ) return
        ListeningHistoryStore.record(ListeningHistorySource.READ_ALOUD, book.bookUrl, chapter.index, position)
    }

    internal fun upTtsBufferProgress(progress: Int) {
        postEvent(
            EventBus.TTS_BUFFER_PROGRESS,
            ReadAloudBufferProgress(
                chapterIndex = textChapter?.position ?: ReadBook.durChapterIndex,
                chapterPosition = progress
            )
        )
    }

    data class TtsRouteWarning(val bookUrl: String?)

    private fun prevP() {
        if (nowSpeak > 0) {
            playStop()
            do {
                nowSpeak--
            } while (nowSpeak > 0 && contentList[nowSpeak].matches(AppPattern.notReadAloudRegex))
            moveToPlaybackParagraphStart()
            play()
        } else {
            toLast = true
            ReadBook.moveToPrevChapter(true)
        }
    }

    private fun nextP() {
        if (nowSpeak < contentList.size - 1) {
            playStop()
            nowSpeak++
            moveToPlaybackParagraphStart()
            play()
        } else {
            nextChapter()
        }
    }

    private fun setTimer(minute: Int) {
        timeMinute = minute
        doDs()
    }

    private fun addTimer() {
        if (timeMinute == 180) {
            timeMinute = 0
        } else {
            timeMinute += 10
            if (timeMinute > 180) timeMinute = 180
        }
        doDs()
    }

    /**
     * 定时
     */
    protected fun notifySeamlessChapterChanged() {
        postEvent(EventBus.READ_ALOUD_DS, timeMinute)
        upReadAloudNotification()
    }

    @Synchronized
    private fun doDs() {
        postEvent(EventBus.READ_ALOUD_DS, timeMinute)
        upReadAloudNotification()
        dsJob?.cancel()
        dsJob = lifecycleScope.launch {
            while (isActive) {
                delay(60000)
                if (!pause) {
                    if (timeMinute >= 0) {
                        timeMinute--
                    }
                    if (timeMinute == 0) {
                        ReadAloud.stop(this@BaseReadAloudService)
                        postEvent(EventBus.READ_ALOUD_DS, timeMinute)
                        break
                    }
                }
                postEvent(EventBus.READ_ALOUD_DS, timeMinute)
                upReadAloudNotification()
            }
        }
    }

    /**
     * 请求音频焦点
     * @return 音频焦点
     */
    fun requestFocus(): Boolean {
        backgroundMusic.onPrimaryStarting()
        if (AppConfig.ignoreAudioFocus) {
            return true
        }
        val requestFocus = MediaHelp.requestFocus(mFocusRequest)
        if (!requestFocus) {
            pauseReadAloud(false)
            toastOnUi("未获取到音频焦点")
        }
        return requestFocus
    }

    /**
     * 放弃音频焦点
     */
    private fun abandonFocus() {
        AudioManagerCompat.abandonAudioFocusRequest(audioManager, mFocusRequest)
    }

    /**
     * 更新媒体状态
     */
    private fun upMediaSessionPlaybackState(state: Int) {
        mediaSessionCompat.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(MediaHelp.MEDIA_SESSION_ACTIONS)
                .setState(state, nowSpeak.toLong(), 1f)
                // 为系统媒体控件添加定时按钮
                .addCustomAction(
                    "ACTION_ADD_TIMER",
                    getString(R.string.set_timer),
                    R.drawable.ic_time_add_24dp
                )
                .build()
        )
    }

    /**
     * 初始化MediaSession, 注册多媒体按钮
     */
    private fun initMediaSession() {
        mediaSessionCompat.setCallback(object : MediaSessionCompat.Callback() {
            override fun onPlay() {
                resumeReadAloud()
            }

            override fun onPause() {
                pauseReadAloud()
            }

            override fun onSkipToNext() {
                if (getPrefBoolean("mediaButtonPerNext", false)) {
                    nextChapter()
                } else {
                    nextP()
                }
            }

            override fun onSkipToPrevious() {
                if (getPrefBoolean("mediaButtonPerNext", false)) {
                    prevChapter()
                } else {
                    prevP()
                }
            }

            override fun onStop() {
                backgroundMusic.release()
                stopSelf()
            }

            override fun onCustomAction(action: String, extras: Bundle?) {
                if (action == "ACTION_ADD_TIMER") addTimer()
            }

            override fun onMediaButtonEvent(mediaButtonEvent: Intent): Boolean {
                return MediaButtonReceiver.handleIntent(
                    this@BaseReadAloudService, mediaButtonEvent
                )
            }
        })
        mediaSessionCompat.setMediaButtonReceiver(
            broadcastPendingIntent<MediaButtonReceiver>(Intent.ACTION_MEDIA_BUTTON)
        )
        mediaSessionCompat.isActive = true
    }

    private fun upMediaMetadata() {
        var nTitle: String = when {
            pause -> getString(R.string.read_aloud_pause)
            timeMinute > 0 -> getString(
                R.string.read_aloud_timer,
                timeMinute
            )

            else -> getString(R.string.read_aloud_t)
        }
        nTitle += ": ${ReadBook.book?.name}"
        val metadata = MediaMetadataCompat.Builder()
            .putBitmap(MediaMetadataCompat.METADATA_KEY_ART, cover)
            .putText(MediaMetadataCompat.METADATA_KEY_TITLE, ReadBook.curTextChapter?.title ?: "null")
            .putText(MediaMetadataCompat.METADATA_KEY_ARTIST, nTitle)
            .putText(MediaMetadataCompat.METADATA_KEY_ALBUM, ReadBook.book?.author ?: "null")
//            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, nowSpeak.toLong())
            .build()
        mediaSessionCompat.setMetadata(metadata)
    }

    /**
     * 注册多媒体按钮监听
     */
    private fun initBroadcastReceiver() {
        val intentFilter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        registerReceiver(broadcastReceiver, intentFilter)
    }

    /**
     * 音频焦点变化
     */
    override fun onAudioFocusChange(focusChange: Int) {
        if (AppConfig.ignoreAudioFocus) {
            AppLog.put("忽略音频焦点处理(TTS)")
            return
        }
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (needResumeOnAudioFocusGain) {
                    AppLog.put("音频焦点获得,继续朗读")
                    resumeReadAloud()
                } else {
                    AppLog.put("音频焦点获得")
                }
            }

            AudioManager.AUDIOFOCUS_LOSS -> {
                AppLog.put("音频焦点丢失,暂停朗读")
                pauseReadAloud()
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                AppLog.put("音频焦点暂时丢失并会很快再次获得,暂停朗读")
                if (!pause) {
                    needResumeOnAudioFocusGain = true
                    pauseReadAloud(false)
                }
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // 短暂丢失焦点，这种情况是被其他应用申请了短暂的焦点希望其他声音能压低音量（或者关闭声音）凸显这个声音（比如短信提示音），
                AppLog.put("音频焦点短暂丢失,不做处理")
            }
        }
    }

    private fun upReadAloudNotification() {
        upNotificationJob = execute {
            try {
                upMediaMetadata()
                val notification = createNotification()
                notificationManager.notify(NotificationId.ReadAloudService, notification.build())
            } catch (e: Exception) {
                AppLog.put("创建朗读通知出错,${e.localizedMessage}", e, true)
            }
        }
    }

    private fun createNotification(): NotificationCompat.Builder {
        var nTitle: String = when {
            pause -> getString(R.string.read_aloud_pause)
            timeMinute > 0 -> getString(
                R.string.read_aloud_timer,
                timeMinute
            )

            else -> getString(R.string.read_aloud_t)
        }
        nTitle += ": ${ReadBook.book?.name}"
        var nSubtitle = ReadBook.curTextChapter?.title
        if (nSubtitle.isNullOrBlank())
            nSubtitle = getString(R.string.read_aloud_s)
        val builder = NotificationCompat
            .Builder(this, AppConst.channelIdReadAloud)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setSmallIcon(R.drawable.ic_volume_up)
            .setSubText(getString(R.string.read_aloud))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentTitle(nTitle)
            .setContentText(nSubtitle)
            .setContentIntent(
                activityPendingIntent<ReadBookActivity>("activity")
            )
            .setVibrate(null)
            .setSound(null)
            .setLights(0, 0, 0)
        builder.setLargeIcon(cover)
        // 按钮定义：上一章、播放、停止、下一章、定时
        builder.addAction(
            R.drawable.ic_skip_previous,
            getString(R.string.previous_chapter),
            aloudServicePendingIntent(IntentAction.prev)
        )
        if (pause) {
            builder.addAction(
                R.drawable.ic_play_24dp,
                getString(R.string.resume),
                aloudServicePendingIntent(IntentAction.resume)
            )
        } else {
            builder.addAction(
                R.drawable.ic_pause_24dp,
                getString(R.string.pause),
                aloudServicePendingIntent(IntentAction.pause)
            )
        }
        builder.addAction(
            R.drawable.ic_skip_next,
            getString(R.string.next_chapter),
            aloudServicePendingIntent(IntentAction.next)
        )
        builder.addAction(
            R.drawable.ic_stop_black_24dp,
            getString(R.string.stop),
            aloudServicePendingIntent(IntentAction.stop)
        )
        builder.addAction(
            R.drawable.ic_time_add_24dp,
            getString(R.string.set_timer),
            aloudServicePendingIntent(IntentAction.addTimer)
        )
        builder.setStyle(androidx.media.app.NotificationCompat.MediaStyle()
            .setShowActionsInCompactView(0, 1, 2)
            .setMediaSession(mediaSessionCompat.sessionToken)
        )
        return builder
    }

    /**
     * 更新通知
     */
    override fun startForegroundNotification() {
        execute {
            try {
                upMediaMetadata()
                val notification = createNotification()
                startForeground(NotificationId.ReadAloudService, notification.build())
            } catch (e: Exception) {
                AppLog.put("创建朗读通知出错,${e.localizedMessage}", e, true)
                //创建通知出错不结束服务就会崩溃,服务必须绑定通知
                stopSelf()
            }
        }
    }

    abstract fun aloudServicePendingIntent(actionStr: String): PendingIntent?

    open fun prevChapter() {
        toLast = false
        resumeReadAloudInternal()
        ReadBook.moveToPrevChapter(true, toLast = false)
    }

    open fun nextChapter() {
        ReadBook.upReadTime()
        AppLog.putDebug("${ReadBook.curTextChapter?.chapter?.title} 朗读结束跳转下一章并朗读")
        resumeReadAloudInternal()
        if (!ReadBook.moveToNextChapter(true)) {
            backgroundMusic.release()
            stopSelf()
        }
    }

    private fun initPhoneStateListener() {
        val needRegister = AppConfig.ignoreAudioFocus && AppConfig.pauseReadAloudWhilePhoneCalls
        if (needRegister && registeredPhoneStateListener) {
            return
        }
        if (needRegister) {
            registerPhoneStateListener(phoneStateListener)
        } else {
            unregisterPhoneStateListener(phoneStateListener)
        }
    }

    private fun unregisterPhoneStateListener(l: PhoneStateListener) {
        if (registeredPhoneStateListener) {
            withReadPhoneStatePermission {
                telephonyManager.listen(l, PhoneStateListener.LISTEN_NONE)
                registeredPhoneStateListener = false
            }
        }
    }

    private fun registerPhoneStateListener(l: PhoneStateListener) {
        withReadPhoneStatePermission {
            telephonyManager.listen(l, PhoneStateListener.LISTEN_CALL_STATE)
            registeredPhoneStateListener = true
        }
    }

    private fun withReadPhoneStatePermission(block: () -> Unit) {
        try {
            block.invoke()
        } catch (_: SecurityException) {
            PermissionsCompat.Builder()
                .addPermissions(Permissions.READ_PHONE_STATE)
                .rationale(R.string.read_aloud_read_phone_state_permission_rationale)
                .onGranted {
                    try {
                        block.invoke()
                    } catch (_: SecurityException) {
                        LogUtils.d(TAG, "Grant read phone state permission fail.")
                    }
                }
                .request()
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    inner class ReadAloudPhoneStateListener : PhoneStateListener() {
        override fun onCallStateChanged(state: Int, phoneNumber: String?) {
            super.onCallStateChanged(state, phoneNumber)
            when (state) {
                TelephonyManager.CALL_STATE_IDLE -> {
                    if (needResumeOnCallStateIdle) {
                        AppLog.put("来电结束,继续朗读")
                        resumeReadAloud()
                    } else {
                        AppLog.put("来电结束")
                    }
                }

                TelephonyManager.CALL_STATE_RINGING -> {
                    if (!pause) {
                        AppLog.put("来电响铃,暂停朗读")
                        needResumeOnCallStateIdle = true
                        pauseReadAloud()
                    } else {
                        AppLog.put("来电响铃")
                    }
                }

                TelephonyManager.CALL_STATE_OFFHOOK -> {
                    AppLog.put("来电接听,不做处理")
                }
            }
        }
    }

}
