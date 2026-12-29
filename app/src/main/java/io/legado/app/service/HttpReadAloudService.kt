package io.legado.app.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.script.ScriptException
import io.legado.app.BuildConfig
import io.legado.app.constant.EventBus
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.Status
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.AiTtsStoryboardHelper
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.tts.BookTtsAutomationConfig
import io.legado.app.help.tts.BookTtsCastingCoordinator
import io.legado.app.help.tts.ReadAloudTtsRouter
import io.legado.app.help.tts.ReadAloudCacheManager
import io.legado.app.help.tts.ReadAloudAudioTask
import io.legado.app.help.tts.ReadAloudMediaItemIdentity
import io.legado.app.help.tts.ReadAloudPlaylistAppendAction
import io.legado.app.help.tts.ReadAloudPreparedItemRange
import io.legado.app.help.tts.ReadAloudPreparedPlaybackTarget
import io.legado.app.help.tts.canReusePreparedReadAloudPlaylist
import io.legado.app.help.tts.preparedReadAloudChapterPosition
import io.legado.app.help.tts.preparedReadAloudPlaybackTarget
import io.legado.app.help.tts.previousReadAloudChapterMediaCount
import io.legado.app.help.tts.expectedReadAloudSeamlessMediaItemCount
import io.legado.app.help.tts.isReadAloudSeamlessPrefixReady
import io.legado.app.help.tts.ReadAloudCursor
import io.legado.app.help.tts.ReadAloudSpeechRange
import io.legado.app.help.tts.SUBTITLE_TICK_MS
import io.legado.app.help.tts.ReadAloudPlaylistProductionState
import io.legado.app.help.tts.ReadAloudTaskLog
import io.legado.app.help.tts.ReadAloudTaskLog.Stage
import io.legado.app.help.tts.readAloudTaskLog
import io.legado.app.help.tts.shouldSyncReadAloudMediaItemTransition
import io.legado.app.help.tts.TtsEngineSetting
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.help.tts.TtsPlaybackProfile
import io.legado.app.help.tts.TtsLoudnessAnalyzer
import io.legado.app.help.tts.ReadAloudSpeechTiming
import io.legado.app.help.tts.readSpeechMarks
import io.legado.app.help.tts.speechMarksFile
import io.legado.app.help.tts.TtsPlayerFactory
import io.legado.app.help.tts.TtsSynthesisContext
import io.legado.app.help.tts.TtsSpeedPolicy
import io.legado.app.help.tts.TtsScriptEngineClient
import io.legado.app.help.tts.TtsEngineType
import io.legado.app.help.tts.packages.MicrosoftOfflineClient
import io.legado.app.help.tts.TtsVoicePlaybackParams
import io.legado.app.help.tts.isReadAloudSynthesisTextSilent
import io.legado.app.help.tts.prepareReadAloudAudioTasks
import io.legado.app.help.tts.readAloudPlaylistAppendAction
import io.legado.app.help.tts.readAloudPlaybackCompletionTarget
import io.legado.app.help.tts.ReadAloudParagraphProjection
import io.legado.app.help.tts.estimateReadAloudSpeechOffset
import io.legado.app.help.tts.readText
import io.legado.app.help.tts.projectStoryboardForPlayback
import io.legado.app.help.tts.normalizeStoryboardSynthesisText
import io.legado.app.help.tts.parseReadAloudMediaItemIdentity
import io.legado.app.help.tts.toTtsSynthesisContext
import io.legado.app.help.tts.forEngineCapabilities
import io.legado.app.help.tts.hasReadAloudPlayablePrefix
import io.legado.app.help.tts.readAloudStartupPrefixCount
import io.legado.app.help.tts.ReadAloudStartupBuffer
import io.legado.app.help.tts.hasReadAloudProductionGap
import io.legado.app.help.tts.shouldHandoffReadAloudChapter
import io.legado.app.help.tts.writeReadAloudAudioAtomically
import io.legado.app.help.tts.writeReadAloudAudioWithWavRetry
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadingRecordSource
import io.legado.app.model.ReadingRecordTracker
import io.legado.app.model.ReadBook
import io.legado.app.model.ListeningPlaybackCoordinator
import io.legado.app.model.CacheBook
import io.legado.app.ui.book.character.ChapterStoryboard
import io.legado.app.ui.book.character.StoryboardScene
import io.legado.app.ui.book.character.StoryboardSegment
import io.legado.app.ui.book.character.StoryboardSegmentType
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.utils.FileUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.postEvent
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.htmlunit.corejs.javascript.WrappedException
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private const val SILENT_SOUND_FILE_SIZE = 2160L

// 预合成和后续章节共用同一个 Deferred。失败由出错的步骤记录一次，两个等待方只收到空结果。
internal suspend inline fun <T> runStoryboardPreloadStep(
    task: ReadAloudTaskLog.Chapter?,
    failure: Stage,
    onError: (Stage, Exception) -> Unit,
    block: () -> T,
): T? = try {
    block()
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    currentCoroutineContext().ensureActive()
    task?.stage(failure)
    onError(failure, error)
    null
}

/**
 * 在线朗读
 */
@SuppressLint("UnsafeOptInUsageError")
class HttpReadAloudService : BaseReadAloudService(),
    Player.Listener {
    private val exoPlayer: ExoPlayer by lazy {
        TtsPlayerFactory.create(
            context = this,
            allowFormatChanges = AppConfig.readAloudMultiRole
        )
    }
    private val ttsFolderPath: String by lazy {
        val directory = ReadBook.book?.let { book ->
            ReadAloudCacheManager.ttsCacheDirectory(this, book)
        } ?: ReadAloudCacheManager.ttsCacheRootDirectory(this)
        directory.absolutePath + File.separator
    }
    private var downloadTask: Coroutine<*>? = null
    private var playIndexJob: Job? = null
    private var lastSpeechTiming: MediaSpeechTiming? = null
    private var backgroundStoryboardPreload: BackgroundStoryboardPreload? = null
    private var nextStoryboardPreload: StoryboardPreload? = null
    private var nextAudioPreloadJob: Job? = null
    private var seamlessChapterQueueJob: Job? = null
    private val downloadErrorNo = AtomicInteger()
    private var playErrorNo = 0
    private var ttsRouter: ReadAloudTtsRouter? = null
    private var playbackStartedAt = 0L
    private var firstAudioLogged = false
    private var speakItems: List<SpeakItem> = emptyList()
    private var speakItemIndex = 0
    private var playlistChapterIndex = -1
    private var playlistReadByPage = false
    private var playlistParagraphs = emptyList<String>()
    private var pendingPlaylistSeek: PendingPlaylistSeek? = null
    private var preparedSeekInProgress = false
    private var progressGeneration = 0L
    @Volatile
    private var nextChapterPlaybackPlan: NextChapterPlaybackPlan? = null
    @Volatile
    private var seamlessChapterPlan: SeamlessChapterPlan? = null
    private val playlistProductionState = ReadAloudPlaylistProductionState()
    private var listeningTask: ReadAloudTaskLog.Chapter? = null

    override fun onCreate() {
        super.onCreate()
        ReadAloudCacheManager.audioRetention.beginSession()
        exoPlayer.addListener(this)
        applyPlaybackRate()
    }

    override fun onDestroy() {
        listeningTask?.stop()
        super.onDestroy()
        downloadTask?.cancel()
        cancelBackgroundStoryboardPreload()
        cancelNextStoryboardPreload()
        nextAudioPreloadJob?.cancel()
        seamlessChapterQueueJob?.cancel()
        exoPlayer.release()
        // lifecycleScope owns the current audio producers and the next-chapter
        // preloads. Do not evict files until they have completed cancellation.
        val root = ReadAloudCacheManager.ttsCacheRootDirectory(applicationContext)
        val releaseCacheSession: () -> Unit = {
            ReadAloudCacheManager.audioRetention.endSession()
            Coroutine.async {
                val result = ReadAloudCacheManager.trimAudioCacheIfIdle(root)
                if (BuildConfig.DEBUG && !result.deferred) {
                    Log.d("Legado", "AI听书 audio cache bytes=${result.beforeBytes}->${result.afterBytes} evicted=${result.removed}")
                }
            }
        }
        lifecycleScope.coroutineContext[Job]?.invokeOnCompletion { releaseCacheSession() }
            ?: releaseCacheSession()
    }

    override fun play() {
        pageChanged = false
        exoPlayer.stop()
        if (!requestFocus()) return
        if (contentList.isEmpty()) {
            AppLog.putDebug("朗读列表为空")
            ReadBook.readAloud(engineVerified = true)
        } else {
            while (nowSpeak in contentList.indices && isReadAloudTextSilent()) {
                if (!skipCurrentReadAloudTextIfNeeded()) {
                    return
                }
            }
            val prefetchedPlan = takeNextChapterPlaybackPlan()
            val seamlessHandoff = prefetchedPlan?.hasPlayablePrefix() == true
            val preparationStage = when {
                seamlessHandoff -> BaseReadAloudService.PREPARATION_NONE
                AppConfig.readAloudMultiRole -> BaseReadAloudService.PREPARATION_STORYBOARD
                else -> BaseReadAloudService.PREPARATION_NONE
            }
            val retryCasting = preparationFailed
            preparationFailed = false
            updatePreparationStage(preparationStage)
            super.play()
            if (preparationStage != BaseReadAloudService.PREPARATION_NONE) {
                postEvent(EventBus.ALOUD_STATE, Status.LOADING)
            }
            downloadAndPlayAudios(prefetchedPlan, retryCasting)
        }
    }

    override fun playStop() {
        listeningTask?.stop()
        playerStoryboard = null
        lastSpeechTiming = null
        onBgmSpeechWaiting()
        updatePreparationStage(BaseReadAloudService.PREPARATION_NONE)
        exoPlayer.stop()
        playIndexJob?.cancel()
        speakItems = emptyList()
        speakItemIndex = 0
        playlistChapterIndex = -1
        playlistParagraphs = emptyList()
        cancelPreparedSeek()
        clearSeamlessChapterQueue()
    }

    private fun cancelPreparedSeek() {
        pendingPlaylistSeek?.job?.cancel()
        pendingPlaylistSeek = null
        preparedSeekInProgress = false
    }

    override fun onNewReadAloudRequest() {
        cancelPreparedSeek()
        progressGeneration++
        playIndexJob?.cancel()
        // 当前请求可能直接复用 prepared playlist；跨章 staged 计划必须和 timeline 同寿命。
        // 只有 downloadAndPlayAudios() 真正清空并重建 timeline 时才清理该计划。
    }

    private fun clearSeamlessChapterQueue() {
        seamlessChapterQueueJob?.cancel()
        seamlessChapterQueueJob = null
        seamlessChapterPlan = null
    }

    override fun tryReusePreparedPlayback(play: Boolean, forceRebuild: Boolean): Boolean {
        if (preparationFailed) return false
        if (playlistReadByPage != readAloudByPage ||
            (playlistChapterIndex == ReadBook.durChapterIndex && playlistParagraphs != contentList)
        ) {
            // Pagination invalidates audio ranges, not the chapter's semantic storyboard/preloads.
            downloadTask?.cancel()
            nextAudioPreloadJob?.cancel()
            nextChapterPlaybackPlan = null
            clearSeamlessChapterQueue()
            playlistProductionState.begin()
            return false
        }
        if (!canReusePreparedReadAloudPlaylist(
                forceRebuild = forceRebuild,
                playlistChapterIndex = playlistChapterIndex,
                currentChapterIndex = ReadBook.durChapterIndex,
                hasSpeakItems = speakItems.isNotEmpty(),
                playlistReadByPage = playlistReadByPage,
                requestedReadByPage = readAloudByPage,
            )
        ) {
            return false
        }
        val target = preparedReadAloudPlaybackTarget(
            ranges = speakItems.map { item ->
                ReadAloudPreparedItemRange(item.paragraphIndex, item.start, item.end)
            },
            targetParagraphIndex = nowSpeak,
            targetParagraphOffset = paragraphStartPos,
            mediaItemCount = exoPlayer.mediaItemCount
        ) ?: return false

        pageChanged = false
        playIndexJob?.cancel()
        speakItemIndex = target.itemIndex
        seekToPreparedPlayback(target)
        updatePreparationStage(BaseReadAloudService.PREPARATION_NONE)
        if (play) {
            if (pause) {
                super.resumeReadAloud()
            } else {
                postEvent(EventBus.ALOUD_STATE, Status.PLAY)
            }
            if (pendingPlaylistSeek == null) {
                exoPlayer.play()
                upPlayPos()
            }
        } else {
            exoPlayer.pause()
            if (!pause) super.pauseReadAloud(true) else postEvent(EventBus.ALOUD_STATE, Status.PAUSE)
        }
        return true
    }

    private fun seekToPreparedPlayback(target: ReadAloudPreparedPlaybackTarget) {
        preparedSeekInProgress = true
        // 整段跳转不需要解码或等待时间表。句内跳转在取得目标媒体的时长前保持静音。
        if (target.itemOffset == 0) {
            exoPlayer.seekTo(target.itemIndex, 0L)
            updatePreparedSeekProgress(target)
            if (exoPlayer.playbackState == Player.STATE_READY) preparedSeekInProgress = false
            return
        }
        pendingPlaylistSeek = PendingPlaylistSeek(target)
        exoPlayer.pause()
        updatePreparedSeekProgress(target)
        if (exoPlayer.currentMediaItemIndex != target.itemIndex || exoPlayer.playbackState == Player.STATE_ENDED) {
            exoPlayer.seekTo(target.itemIndex, 0L)
        }
        if (exoPlayer.playbackState == Player.STATE_IDLE) exoPlayer.prepare()
        if (exoPlayer.playbackState == Player.STATE_READY) applyPendingPlaylistSeek()
    }

    private fun applyPendingPlaylistSeek() {
        val pending = pendingPlaylistSeek ?: return
        val target = pending.target
        if (pending.job != null || exoPlayer.currentMediaItemIndex != target.itemIndex) return
        val media = exoPlayer.currentMediaItem ?: return
        val item = speakItems.getOrNull(target.itemIndex) ?: return
        // 同步 seekTo 也会触发播放器回调，等本次请求先发布播放/暂停意图。
        pending.job = lifecycleScope.launch(Main) {
            val range = item.speechRange()
            val timing = loadSpeechTiming(media, range.spoken)
            if (pendingPlaylistSeek !== pending || !ownsPlaybackState() ||
                exoPlayer.currentMediaItem?.mediaId != media.mediaId
            ) return@launch
            val position = range.seekMs(target.itemOffset, exoPlayer.duration, timing)
            speakItemIndex = target.itemIndex
            pendingPlaylistSeek = null
            exoPlayer.seekTo(position)
            updatePreparedSeekProgress(target)
            if (exoPlayer.playbackState == Player.STATE_READY) {
                preparedSeekInProgress = false
                if (!pause) {
                    exoPlayer.play()
                    upPlayPos()
                }
            }
        }
    }

    private fun updatePreparedSeekProgress(target: ReadAloudPreparedPlaybackTarget) {
        val item = speakItems.getOrNull(target.itemIndex) ?: return
        val start = if (item.paragraphIndex == nowSpeak) {
            currentParagraphBaseNumber() + item.start + target.itemOffset
        } else {
            readAloudNumber
        }
        upTtsProgress(start + 1, ReadAloudCursor(start))
    }

    private fun updateNextPos() {
        if (speakItems.isNotEmpty()) {
            updateNextPosBySpeakItem()
        } else {
            advanceReadAloudPosition()
        }
    }

    private fun updateNextPosBySpeakItem() {
        val currentItem = speakItems.getOrNull(speakItemIndex)
        if (currentItem == null) {
            advanceReadAloudPosition()
            return
        }
        if (speakItemIndex < speakItems.lastIndex) {
            val nextItem = speakItems[speakItemIndex + 1]
            speakItemIndex++
            if (nextItem.paragraphIndex == currentItem.paragraphIndex) {
                val start = currentParagraphBaseNumber() + nextItem.start
                upTtsProgress(start + 1, ReadAloudCursor(start))
                return
            }
            advanceToParagraph(nextItem.paragraphIndex)
        } else {
            val completionTarget = readAloudPlaybackCompletionTarget(
                currentParagraphIndex = currentItem.paragraphIndex,
                paragraphCount = contentList.size,
                isSilent = { index -> isReadAloudTextSilent(index) }
            )
            advanceToParagraph(completionTarget)
            speakItems = emptyList()
            speakItemIndex = 0
        }
    }

    private fun advanceToParagraph(paragraphIndex: Int) {
        while (nowSpeak < paragraphIndex && nowSpeak in contentList.indices) {
            if (!advanceReadAloudPosition()) {
                return
            }
        }
    }

    private fun currentParagraphBaseNumber(): Int {
        return readAloudNumber - paragraphStartPos
    }

    private fun buildSpeakMediaItem(
        file: File,
        profile: TtsPlaybackProfile,
        generation: Long,
        itemIndex: Int,
        item: SpeakItem,
        chapterIndex: Int = playlistChapterIndex
    ): MediaItem {
        TtsPlayerFactory.registerPlaybackProfile(
            player = exoPlayer,
            profile = profile,
            voiceParams = voicePlaybackParams(profile),
        )
        return MediaItem.Builder()
            .setUri(Uri.fromFile(file))
            .setTag(profile)
            .setMediaId(
                ReadAloudMediaItemIdentity(
                    generation = generation,
                    chapterIndex = chapterIndex,
                    itemIndex = itemIndex,
                    paragraphIndex = item.paragraphIndex,
                    start = item.start,
                    end = item.end
                ).toMediaId()
            )
            .build()
    }

    private fun currentSpeakItemIndex(mediaItem: MediaItem?): Int? {
        val identity = mediaItem?.mediaId
            ?.let(::parseReadAloudMediaItemIdentity)
            ?: return null
        if (!playlistProductionState.isCurrent(identity.generation) ||
            identity.chapterIndex != playlistChapterIndex
        ) return null
        val item = speakItems.getOrNull(identity.itemIndex) ?: return null
        return identity.itemIndex.takeIf {
            identity.paragraphIndex == item.paragraphIndex &&
                    identity.start == item.start &&
                    identity.end == item.end
        }
    }

    private fun syncSpeakItemPosition(itemIndex: Int): Boolean {
        val item = speakItems.getOrNull(itemIndex) ?: return false
        if (item.paragraphIndex < nowSpeak) return false
        speakItemIndex = itemIndex
        if (item.paragraphIndex > nowSpeak) {
            advanceToParagraph(item.paragraphIndex)
        }
        return nowSpeak == item.paragraphIndex
    }

    private fun takeNextChapterPlaybackPlan(): NextChapterPlaybackPlan? {
        val plan = nextChapterPlaybackPlan?.takeIf { plan ->
            plan.target == storyboardPreloadTarget(ReadBook.durChapterIndex) &&
                    plan.readByPage == readAloudByPage && plan.playbackParagraphs == contentList &&
                    nowSpeak == 0 && paragraphStartPos == 0
        }
        nextChapterPlaybackPlan = null
        return plan
    }

    private fun NextChapterPlaybackPlan.hasPlayablePrefix(): Boolean {
        val preparedItemCount = preparedAudios
            .takeWhile { it.file.isFile && it.file.length() > 0L }
            .size
        return hasReadAloudPlayablePrefix(preparedItemCount, itemCount, minimumPrefixCount)
    }

    private fun startListeningTask(): ReadAloudTaskLog.Chapter {
        val index = ReadBook.durChapterIndex
        return readAloudTaskLog.start(
            book = ReadBook.book?.bookUrl,
            index = index,
            title = textChapter?.title,
            hasNext = index + 1 < ReadBook.chapterSize,
            preload = !AppConfig.readAloudMultiRole || AiConfig.readAloudStoryboardPreloadCount > 0,
        ).also { listeningTask = it }
    }

    private fun downloadAndPlayAudios(
        prefetchedPlan: NextChapterPlaybackPlan? = takeNextChapterPlaybackPlan(),
        retryCasting: Boolean = false,
    ) {
        clearSeamlessChapterQueue()
        val seamlessHandoff = prefetchedPlan?.hasPlayablePrefix() == true
        playbackStartedAt = if (BuildConfig.DEBUG && AppConfig.readAloudMultiRole && !pause) System.nanoTime() else 0L
        firstAudioLogged = false
        cancelPreparedSeek()
        if (!pause && !seamlessHandoff && AppConfig.readAloudMultiRole) {
            updatePreparationStage(BaseReadAloudService.PREPARATION_STORYBOARD)
            postEvent(EventBus.ALOUD_STATE, Status.LOADING)
        }
        exoPlayer.clearMediaItems()
        updateThoughtEffect()
        downloadTask?.cancel()
        val currentTarget = storyboardPreloadTarget(ReadBook.durChapterIndex)
        if (!AppConfig.readAloudMultiRole || currentTarget == null ||
            backgroundStoryboardPreload?.covers(currentTarget) != true
        ) {
            cancelBackgroundStoryboardPreload()
        }
        if (!AppConfig.readAloudMultiRole || nextStoryboardPreload?.target != currentTarget) {
            cancelNextStoryboardPreload()
        }
        nextAudioPreloadJob?.cancel()
        playlistReadByPage = readAloudByPage
        playlistParagraphs = contentList
        val productionToken = playlistProductionState.begin()
        val task = startListeningTask()
        val routeWarningTracker = RouteWarningTracker(productionToken)
        downloadTask = execute {
            ensureActive()
            val engineV2 = ReadAloud.httpTtsEngineV2
            if (engineV2 == null) {
                throw NoStackTraceException("tts is null")
            }
                var head: OfflineHead? = null
                val storyboardChapter = textChapter
                val storyboard = try {
                    if (AppConfig.readAloudMultiRole) task.stage(Stage.STORYBOARD)
                    loadCurrentAiStoryboard {
                        task.stage(Stage.GENERATING)
                        try {
                            head = prepareOfflineHead(engineV2)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            e.printOnDebug()
                        }
                    }
                } catch (error: Throwable) {
                    if (error is CancellationException) throw error
                    currentCoroutineContext().ensureActive()
                    task.stage(Stage.STORYBOARD_FAILED)
                    playlistProductionState.cancel(productionToken)
                    AppLog.put(
                        "AI听书分镜生成失败，朗读已暂停\n${error.localizedMessage}",
                        error,
                        true
                    )
                    pauseAfterPreparationFailure(productionToken)
                    return@execute
                }
                // 预取音频仍按当前原文和实际绑定验证，防止旧路由穿过手选或分镜重建。
                ensureActive()
                if (storyboard != null) task.event("分镜已就绪")
                ttsRouter = ReadAloudTtsRouter.createForCurrentBook()
                val currentRouter = ttsRouter
                speakItems = buildSpeakItems(storyboard)
                if (storyboardChapter === textChapter && playlistProductionState.isCurrent(productionToken)) {
                    playerStoryboard = if (storyboardChapter != null && storyboard != null) {
                        storyboardChapter to storyboard
                    } else null
                }
                speakItemIndex = 0
                playlistChapterIndex = ReadBook.durChapterIndex
                if (speakItems.isEmpty()) {
                    task.stage(Stage.EMPTY)
                    playlistProductionState.cancel(productionToken)
                    nextChapter()
                    return@execute
                }
                val nextChapterIndex = ReadBook.durChapterIndex + 1
                var nextStoryboardTask: Deferred<ChapterStoryboard?>? = null
                fun preloadAfterFirstAudio() {
                    if (nextStoryboardTask == null && playlistProductionState.isCurrent(productionToken)) {
                        nextStoryboardTask = startNextStoryboardPreload(nextChapterIndex, task.following)
                        scheduleAdditionalStoryboardPreloads(nextStoryboardTask, task)
                    }
                }
                val currentSpeakItems = speakItems
                val paragraphStarts = playbackParagraphStarts
                val cachedPrefix = findCachedSpeakPrefix(
                    engineV2 = engineV2,
                    items = currentSpeakItems,
                    router = currentRouter
                )
                val minimumPrefixCount = startupPrefixCount(currentSpeakItems, textChapter, nowSpeak == 0 && paragraphStartPos == 0)
                task.audio(currentSpeakItems.size, cachedPrefix.size, cachedPrefix.lastOrNull()?.item?.paragraphIndex?.plus(1))
                val startupBuffer = ReadAloudStartupBuffer<PreparedSpeakAudio>(minimumPrefixCount)
                val cachedPlayable = hasReadAloudPlayablePrefix(cachedPrefix.size, currentSpeakItems.size, minimumPrefixCount)
                if (!pause) {
                    if (!cachedPlayable) {
                        updatePreparationStage(BaseReadAloudService.PREPARATION_AUDIO)
                        postEvent(EventBus.ALOUD_STATE, Status.LOADING)
                    } else {
                        updatePreparationStage(BaseReadAloudService.PREPARATION_NONE)
                    }
                }
                // Do not expose a title-only playlist to the player or to prepared seeks. Release a complete
                // opening prefix atomically, whether its files came from cache or fresh synthesis.
                fun appendPreparedAudio(audios: List<PreparedSpeakAudio>) {
                    if (!playlistProductionState.isCurrent(productionToken) || audios.isEmpty()) return
                    val ready = startupBuffer.offer(audios)
                    if (ready.isEmpty()) return
                    val firstIndex = exoPlayer.mediaItemCount
                    check(firstIndex + ready.size <= currentSpeakItems.size)
                    val lastItem = currentSpeakItems[firstIndex + ready.lastIndex]
                    preparedReadAloudChapterPosition(
                        paragraphStarts = paragraphStarts,
                        paragraphIndex = lastItem.paragraphIndex,
                        preparedEnd = lastItem.end
                    )?.let(::upTtsBufferProgress)
                    exoPlayer.addMediaItems(ready.mapIndexed { index, audio ->
                        buildSpeakMediaItem(
                            file = audio.file,
                            profile = audio.profile,
                            generation = productionToken,
                            itemIndex = firstIndex + index,
                            item = currentSpeakItems[firstIndex + index]
                        )
                    })
                    when (readAloudPlaylistAppendAction(
                        resumeProductionGap = playlistProductionState.onItemAppended(productionToken),
                        wasPlaylistEmpty = firstIndex == 0,
                        playbackIdle = firstIndex == 0 || exoPlayer.playbackState == Player.STATE_IDLE
                    )) {
                        ReadAloudPlaylistAppendAction.RESUME -> {
                            applyPlaybackProfile(ready.first().profile)
                            exoPlayer.seekTo(firstIndex, 0L)
                            exoPlayer.prepare()
                        }
                        ReadAloudPlaylistAppendAction.START -> {
                            applyPlaybackProfile(ready.first().profile)
                            exoPlayer.seekTo(0, 0L)
                            exoPlayer.prepare()
                        }
                        ReadAloudPlaylistAppendAction.NONE -> Unit
                    }
                    if (firstIndex == 0) {
                        if (BuildConfig.DEBUG) Log.d("Legado", "AI听书 startup_prefix chapter=$playlistChapterIndex ready=${ready.size} required=$minimumPrefixCount")
                        preloadAfterFirstAudio()
                    }
                }
                if (cachedPrefix.isNotEmpty()) {
                    if (AppConfig.readAloudMultiRole) {
                        // Release the title + first body prefix before scanning later cached audio.
                        // Never change the synthesized bytes or wait for the entire chapter.
                        var offset = 0
                        while (offset < cachedPrefix.size) {
                            ensureActive()
                            val count = if (offset == 0) minimumPrefixCount.coerceAtLeast(1) else 8
                            val end = minOf(cachedPrefix.size, offset + count)
                            val batch = withContext(IO) {
                                cachedPrefix.subList(offset, end).map { cached ->
                                    ensureActive()
                                    PreparedSpeakAudio(
                                        cached.file,
                                        cached.profile.copy(sourceLufs = TtsLoudnessAnalyzer.measure(cached.file)),
                                    )
                                }
                            }
                            withContext(Main) { appendPreparedAudio(batch) }
                            offset = end
                        }
                    } else withContext(Main) {
                        appendPreparedAudio(cachedPrefix.map { PreparedSpeakAudio(it.file, it.profile) })
                    }
                }
                var currentNextAudioPreloadJob: Job? = null
                try {
                    prepareCurrentSpeakFiles(
                        task = task,
                        engineV2 = engineV2,
                        items = currentSpeakItems.drop(cachedPrefix.size),
                        hasAudio = cachedPlayable,
                        retryCasting = retryCasting,
                        head = head,
                        router = currentRouter,
                        routeWarningTracker = routeWarningTracker
                    ) { audio ->
                        withContext(Main) { appendPreparedAudio(listOf(audio)) }
                    }
                    currentNextAudioPreloadJob = nextStoryboardTask?.let { preloadTask ->
                        lifecycleScope.launch(IO) {
                            try {
                                preloadTask.await()?.let { nextStoryboard ->
                                    preDownloadAudios(
                                        task = task.following,
                                        engineV2 = engineV2,
                                        chapterIndex = nextChapterIndex,
                                        storyboard = nextStoryboard,
                                        ownerToken = productionToken,
                                        routeWarningTracker = routeWarningTracker
                                    )
                                }
                            } catch (error: Throwable) {
                                if (error is CancellationException) throw error
                                task.following.stage(Stage.AUDIO_FAILED)
                                AppLog.put(
                                    "下一章朗读音频预下载失败，已保留当前章播放" +
                                            "\n${error.localizedMessage}",
                                    error
                                )
                            }
                        }
                    }
                    nextAudioPreloadJob = currentNextAudioPreloadJob
                    withContext(Main) {
                        if (playlistProductionState.isCurrent(productionToken) &&
                            routeWarningTracker.roleEngineSucceeded.get()
                        ) {
                            clearTtsRouteWarning(ReadBook.book?.bookUrl)
                        }
                        if (!scheduleNextChapterProduction(productionToken, task.following) &&
                            playlistProductionState.finish(productionToken)
                        ) {
                            finishPlaybackBatch()
                        }
                    }
                } catch (e: Throwable) {
                    playlistProductionState.cancel(productionToken)
                    currentNextAudioPreloadJob?.cancel()
                    if (e !is CancellationException) {
                        task.stage(if (e is CastingError) Stage.CASTING_FAILED else Stage.AUDIO_FAILED)
                        val step = if (e is CastingError) "自动选音" else "朗读音频合成"
                        AppLog.put("${step}失败\n${e.localizedMessage}", e, true)
                        pauseAfterPreparationFailure(productionToken)
                    }
                    return@execute
                }
        }.onError {
            if (it is CancellationException || !ownsPlaybackState() ||
                !playlistProductionState.isCurrent(productionToken)
            ) return@onError
            task.stage(Stage.AUDIO_FAILED)
            playlistProductionState.cancel(productionToken)
            AppLog.put("朗读下载出错\n${it.localizedMessage}", it, true)
            pauseAfterPreparationFailure(productionToken)
        }
    }

    private class CastingError(cause: Throwable) : Exception(cause.localizedMessage, cause)

    private fun pauseAfterPreparationFailure(token: Long) = runOnPlayerThread {
        if (!ownsPlaybackState() || !playlistProductionState.isCurrent(token)) return@runOnPlayerThread
        preparationFailed = true
        listeningTask?.cancelPreload()
        cancelBackgroundStoryboardPreload()
        cancelNextStoryboardPreload()
        nextAudioPreloadJob?.cancel()
        pauseReadAloud()
    }

    private suspend fun preDownloadAudios(
        task: ReadAloudTaskLog.Chapter,
        engineV2: TtsEngineSetting,
        chapterIndex: Int,
        storyboard: ChapterStoryboard?,
        ownerToken: Long,
        routeWarningTracker: RouteWarningTracker
    ) {
        val textChapter = loadStoryboardTextChapter(chapterIndex) ?: return task.stage(Stage.UNAVAILABLE)
        val target = storyboardPreloadTarget(chapterIndex) ?: return task.stage(Stage.UNAVAILABLE)
        // 下一章使用独立路由快照，不能在当前章仍合成时替换全局路由。
        val preloadRouter = ReadAloudTtsRouter.createForCurrentBook()
        val readAloudText = textChapter.readAloudText
        if (!readAloudText.hasContent) return task.stage(Stage.EMPTY)
        // items 必须覆盖整章；只有实际音频预下载仍限制为前 10 条。
        val readByPage = readAloudByPage
        val contentList = readAloudText.readText(readByPage)
            .splitToSequence("\n")
            .filter { it.isNotEmpty() }
            .toList()
        val allItems = buildSpeakItemsForContent(
            paragraphs = contentList,
            storyboard = storyboard,
            startParagraphIndex = 0,
            maxItems = Int.MAX_VALUE,
            sourceChapter = textChapter
        )
        val preDownloadItems = allItems.take(10)
        task.audio(preDownloadItems.size)
        val preparedAudios = arrayListOf<PreparedSpeakAudio>()
        prepareSpeakFilesConcurrently(
            task = task,
            engineV2 = engineV2,
            items = preDownloadItems,
            cacheChapter = textChapter,
            router = preloadRouter,
            routeWarningTracker = routeWarningTracker
        ) { audio ->
            if (!playlistProductionState.isCurrent(ownerToken)) return@prepareSpeakFilesConcurrently
            preparedAudios += audio
            nextChapterPlaybackPlan = NextChapterPlaybackPlan(
                target = target,
                readByPage = readByPage,
                playbackParagraphs = contentList,
                itemCount = allItems.size,
                minimumPrefixCount = startupPrefixCount(allItems, textChapter),
                preparedAudios = preparedAudios.toList()
            )
        }
    }

    /**
     * 当前章生产完成后，使用同一 worker 上限生产下一章。合成可以并发完成，
     * prepareSpeakFilesConcurrently 会按原 item 顺序回调，因此这里只按连续前缀追加。
     */
    private fun scheduleNextChapterProduction(generation: Long, task: ReadAloudTaskLog.Chapter): Boolean {
        if (AppConfig.readAloudMultiRole ||
            seamlessChapterPlan != null ||
            seamlessChapterQueueJob?.isActive == true
        ) return false
        val sourceChapterIndex = playlistChapterIndex
        val sourceMediaItemCount = speakItems.size
        val targetChapterIndex = sourceChapterIndex + 1
        if (targetChapterIndex !in 0 until ReadBook.chapterSize ||
            !playlistProductionState.continueProduction(generation)
        ) return false

        seamlessChapterQueueJob = lifecycleScope.launch(IO) {
            var plan: SeamlessChapterPlan? = null
            try {
                task.stage(Stage.READING)
                val engineV2 = ReadAloud.httpTtsEngineV2
                    ?: throw NoStackTraceException("tts is null")
                val nextTextChapter = loadStoryboardTextChapter(targetChapterIndex)
                    ?: throw NoStackTraceException("下一章正文不可用")
                task.chapterTitle(nextTextChapter.title)
                val nextReadAloudText = nextTextChapter.readAloudText
                if (!nextReadAloudText.hasContent) {
                    throw NoStackTraceException("下一章没有可朗读页面")
                }
                val nextContentList = nextReadAloudText.readText(readAloudByPage)
                    .splitToSequence("\n")
                    .filter { it.isNotEmpty() }
                    .toList()
                val nextRouter = ReadAloudTtsRouter.createForCurrentBook()
                val nextItems = buildSpeakItemsForContent(
                    paragraphs = nextContentList,
                    storyboard = null,
                    startParagraphIndex = 0,
                    maxItems = Int.MAX_VALUE,
                    sourceChapter = nextTextChapter
                )
                if (nextItems.isEmpty()) {
                    throw NoStackTraceException("下一章没有可合成文本")
                }
                val cachedItems = findCachedSpeakPrefix(
                    engineV2 = engineV2,
                    items = nextItems,
                    router = nextRouter,
                    cacheChapter = nextTextChapter
                )
                val nextPlan = SeamlessChapterPlan(
                    task = task,
                    generation = generation,
                    sourceChapterIndex = sourceChapterIndex,
                    sourceMediaItemCount = sourceMediaItemCount,
                    chapterIndex = targetChapterIndex,
                    textChapter = nextTextChapter,
                    readAloudInput = nextReadAloudText,
                    contentList = nextContentList,
                    paragraphStarts = ReadAloudParagraphProjection(nextReadAloudText.text, nextContentList)
                        .slices.map { it.chapterPosition },
                    router = nextRouter,
                    items = nextItems,
                    startupBuffer = ReadAloudStartupBuffer(startupPrefixCount(nextItems, nextTextChapter))
                )
                plan = nextPlan
                val attached = withContext(Main) {
                    attachSeamlessChapterPlan(nextPlan, cachedItems)
                }
                if (!attached) {
                    task.stage(Stage.CANCELLED)
                    withContext(Main) {
                        seamlessChapterQueueJob = null
                        if (playlistChapterIndex == sourceChapterIndex &&
                            playlistProductionState.finish(generation)
                        ) {
                            finishPlaybackBatch()
                        }
                    }
                    return@launch
                }

                val routeWarningTracker = RouteWarningTracker(generation)
                task.audio(nextItems.size, cachedItems.size, cachedItems.lastOrNull()?.item?.paragraphIndex?.plus(1))
                prepareSpeakFilesConcurrently(
                    task = task,
                    engineV2 = engineV2,
                    items = nextItems.drop(cachedItems.size),
                    cacheChapter = nextTextChapter,
                    router = nextRouter,
                    routeWarningTracker = routeWarningTracker
                ) { audio ->
                    val appended = withContext(Main) {
                        appendSeamlessChapterItem(nextPlan, audio)
                    }
                    if (!appended) {
                        throw NoStackTraceException("流式队列状态已变化")
                    }
                }
                withContext(Main) {
                    completeSeamlessChapterProduction(nextPlan)
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                task.stage(if (plan == null) Stage.UNAVAILABLE else Stage.AUDIO_FAILED)
                withContext(Main) {
                    failSeamlessChapterProduction(
                        generation = generation,
                        sourceChapterIndex = sourceChapterIndex,
                        plan = plan,
                        error = error
                    )
                }
            }
        }
        return true
    }

    private fun attachSeamlessChapterPlan(
        plan: SeamlessChapterPlan,
        cachedItems: List<CachedSpeakItem>
    ): Boolean {
        if (!ownsPlaybackState() ||
            !playlistProductionState.isCurrent(plan.generation) ||
            playlistChapterIndex != plan.sourceChapterIndex ||
            ReadBook.durChapterIndex != plan.sourceChapterIndex ||
            seamlessChapterPlan != null ||
            exoPlayer.mediaItemCount != plan.sourceMediaItemCount
        ) return false

        seamlessChapterPlan = plan
        AppLog.putDebug(
            "听书流式队列预生产 ${plan.sourceChapterIndex}->${plan.chapterIndex}" +
                    " items=${plan.items.size} cached=${cachedItems.size}" +
                    " workers=${AppConfig.readAloudWorkerCount}"
        )
        return appendSeamlessChapterAudios(plan, cachedItems.map { PreparedSpeakAudio(it.file, it.profile) })
    }

    private fun appendSeamlessChapterItem(plan: SeamlessChapterPlan, audio: PreparedSpeakAudio): Boolean =
        appendSeamlessChapterAudios(plan, listOf(audio))

    private fun appendSeamlessChapterAudios(plan: SeamlessChapterPlan, audios: List<PreparedSpeakAudio>): Boolean {
        if (!isActiveSeamlessChapterPlan(plan)) return false
        if (audios.isEmpty()) return true
        val ready = plan.startupBuffer.offer(audios)
        if (ready.isEmpty()) return true
        val itemIndex = plan.preparedAudios.size
        if (itemIndex + ready.size > plan.items.size) return false
        val firstMediaItemIndex = exoPlayer.mediaItemCount
        exoPlayer.addMediaItems(ready.mapIndexed { index, audio ->
            buildSpeakMediaItem(
                file = audio.file,
                profile = audio.profile,
                generation = plan.generation,
                itemIndex = itemIndex + index,
                item = plan.items[itemIndex + index],
                chapterIndex = plan.chapterIndex
            )
        })
        plan.preparedAudios += ready
        if (plan.handedOff) updateSeamlessChapterBufferProgress(plan)
        resumeSeamlessPlaybackIfNeeded(plan.generation, firstMediaItemIndex)
        return true
    }

    private fun isActiveSeamlessChapterPlan(plan: SeamlessChapterPlan): Boolean {
        if (!ownsPlaybackState() ||
            !playlistProductionState.isCurrent(plan.generation) ||
            seamlessChapterPlan !== plan
        ) return false
        val activeChapterIndex = if (plan.handedOff) plan.chapterIndex else plan.sourceChapterIndex
        val expectedMediaItemCount = expectedReadAloudSeamlessMediaItemCount(
            sourceMediaItemCount = plan.sourceMediaItemCount,
            preparedItemCount = plan.preparedAudios.size,
            handedOff = plan.handedOff
        )
        return playlistChapterIndex == activeChapterIndex &&
                ReadBook.durChapterIndex == activeChapterIndex &&
                exoPlayer.mediaItemCount == expectedMediaItemCount
    }

    private fun resumeSeamlessPlaybackIfNeeded(
        generation: Long,
        firstMediaItemIndex: Int
    ) {
        when (readAloudPlaylistAppendAction(
            resumeProductionGap = playlistProductionState.onItemAppended(generation),
            wasPlaylistEmpty = firstMediaItemIndex == 0,
            playbackIdle = exoPlayer.playbackState == Player.STATE_IDLE
        )) {
            ReadAloudPlaylistAppendAction.RESUME -> {
                applyPlaybackProfileForMediaItem(firstMediaItemIndex)
                exoPlayer.seekTo(firstMediaItemIndex, 0L)
                exoPlayer.prepare()
            }

            ReadAloudPlaylistAppendAction.START -> {
                applyPlaybackProfileForMediaItem(0)
                exoPlayer.seekTo(0, 0L)
                exoPlayer.prepare()
            }

            ReadAloudPlaylistAppendAction.NONE -> Unit
        }
    }

    private fun updateSeamlessChapterBufferProgress(plan: SeamlessChapterPlan) {
        val lastPreparedItem = plan.items.getOrNull(plan.preparedAudios.lastIndex) ?: return
        preparedReadAloudChapterPosition(
            paragraphStarts = plan.paragraphStarts,
            paragraphIndex = lastPreparedItem.paragraphIndex,
            preparedEnd = lastPreparedItem.end
        )?.let(::upTtsBufferProgress)
    }

    private fun completeSeamlessChapterProduction(plan: SeamlessChapterPlan) {
        if (!isActiveSeamlessChapterPlan(plan)) {
            plan.task.stage(Stage.AUDIO_FAILED)
            failSeamlessChapterProduction(
                generation = plan.generation,
                sourceChapterIndex = plan.sourceChapterIndex,
                plan = plan,
                error = NoStackTraceException("流式队列完成时状态不一致")
            )
            return
        }
        plan.productionComplete = true
        seamlessChapterQueueJob = null
        AppLog.putDebug(
            "听书流式队列生产完成 chapter=${plan.chapterIndex}" +
                    " items=${plan.preparedAudios.size} handedOff=${plan.handedOff}"
        )
        if (plan.handedOff) {
            seamlessChapterPlan = null
            if (!scheduleNextChapterProduction(plan.generation, plan.task.following) &&
                playlistProductionState.finish(plan.generation)
            ) {
                finishPlaybackBatch()
            }
        } else if (playlistProductionState.finish(plan.generation)) {
            finishPlaybackBatch()
        }
    }

    private fun failSeamlessChapterProduction(
        generation: Long,
        sourceChapterIndex: Int,
        plan: SeamlessChapterPlan?,
        error: Throwable
    ) {
        if (!playlistProductionState.isCurrent(generation)) return
        seamlessChapterQueueJob = null
        if (plan?.handedOff == true) {
            AppLog.put("下一章流式合成失败\n${error.localizedMessage}", error, true)
            playlistProductionState.cancel(generation)
            pauseReadAloud()
            return
        }
        if (plan != null && seamlessChapterPlan === plan) {
            if (playlistChapterIndex == sourceChapterIndex &&
                exoPlayer.mediaItemCount > plan.sourceMediaItemCount
            ) {
                exoPlayer.removeMediaItems(
                    plan.sourceMediaItemCount,
                    exoPlayer.mediaItemCount
                )
            }
            seamlessChapterPlan = null
        }
        AppLog.put("下一章朗读预合成失败，保留当前章播放\n${error.localizedMessage}", error)
        if (playlistProductionState.finish(generation)) {
            finishPlaybackBatch()
        }
    }

    /** 先合成能确定声音的连续前缀。第一句缺声时才需要在起播前等这一批。 */
    private suspend fun prepareCurrentSpeakFiles(
        task: ReadAloudTaskLog.Chapter,
        engineV2: TtsEngineSetting,
        items: List<SpeakItem>,
        hasAudio: Boolean,
        retryCasting: Boolean,
        head: OfflineHead?,
        router: ReadAloudTtsRouter?,
        routeWarningTracker: RouteWarningTracker,
        onPrepared: suspend (PreparedSpeakAudio) -> Unit
    ) = coroutineScope {
        val firstMissing = if (router == null) -1 else items.indexOfFirst { item ->
            router.route(item.segment, engineV2).needsAssignment
        }
        suspend fun prepare(batch: List<SpeakItem>, routes: ReadAloudTtsRouter?) {
            if (batch.isEmpty()) return
            prepareSpeakFilesConcurrently(
                task = task, engineV2 = engineV2, items = batch, router = routes, head = head,
                routeWarningTracker = routeWarningTracker, onPrepared = onPrepared
            )
        }
        if (firstMissing < 0) {
            prepare(items, router)
            return@coroutineScope
        }
        val book = ReadBook.book ?: throw NoStackTraceException("当前书籍为空")
        val workKey = BookCharacterProfile.workKey(book.name, book.author)
        val waitingForFirst = firstMissing == 0 && !hasAudio
        val casting = async(IO) {
            runCatching {
                BookTtsCastingCoordinator.assignMissingVoices(
                    workKey, items.asSequence().mapNotNull { it.segment }, retryFailed = retryCasting
                ) {
                    task.casting(true)
                    if (waitingForFirst && !pause) {
                        updatePreparationStage(BaseReadAloudService.PREPARATION_CASTING)
                        postEvent(EventBus.ALOUD_STATE, Status.LOADING)
                    }
                }
                task.casting(false)
                ReadAloudTtsRouter.create(book)
            }
        }
        prepare(items.take(firstMissing), router)
        val refreshed = casting.await().getOrElse {
            if (it is CancellationException) throw it
            throw CastingError(it)
        }
        ensureActive()
        if (!playlistProductionState.isCurrent(routeWarningTracker.productionToken)) return@coroutineScope
        if (waitingForFirst && !pause) updatePreparationStage(BaseReadAloudService.PREPARATION_AUDIO)
        ttsRouter = refreshed
        prepare(items.drop(firstMissing), refreshed)
    }

    private suspend fun prepareSpeakFilesConcurrently(
        task: ReadAloudTaskLog.Chapter,
        engineV2: TtsEngineSetting,
        items: List<SpeakItem>,
        cacheChapter: TextChapter? = null,
        router: ReadAloudTtsRouter? = ttsRouter,
        head: OfflineHead? = null,
        routeWarningTracker: RouteWarningTracker,
        onPrepared: suspend (PreparedSpeakAudio) -> Unit = {}
    ) {
        val offset = task.readyCount()
        val tasks = items.mapIndexed { index, item ->
            val route = routeFor(router, engineV2, item.segment)
            val routedEngine = route?.engine ?: engineV2
            val synthesisText = item.synthesisText()
            val synthesisContext = item.synthesisContext?.forEngineCapabilities(routedEngine)
            val fileName = md5SpeakFileName(
                synthesisText, route, cacheChapter ?: textChapter, synthesisContext,
                thought = item.segment?.type == StoryboardSegmentType.THOUGHT
            )
            // 无法合成的项不得与同文本、同引擎的已选发音人共享任务。
            val blocked = route?.needsAssignment == true || route?.bindingUnavailable == true
            ReadAloudAudioTask(
                cacheKey = if (blocked) "blocked:${route.roleId}:$fileName" else fileName,
                engineKey = routedEngine.id,
                concurrencyLimit = routedEngine::effectiveMaxConcurrency,
                prepare = {
                    val started = System.nanoTime()
                    // 只有正式分镜的合成键完全相同，才等候同一次离线合成。
                    if (head != null && head.key == fileName) head.task.join()
                    val number = offset + index + 1
                    val audio = try {
                        val role = item.segment?.speakerName.orEmpty().ifBlank { "当前角色" }
                        if (route?.needsAssignment == true) {
                            throw NoStackTraceException("“$role”未选到发音人，请重试或在角色朗读中指定声音")
                        }
                        route?.problem?.let { throw NoStackTraceException("“$role”$it") }
                        val file = try {
                            prepareSpeakFile(engineV2, item, route, fileName, synthesisContext, synthesisText) {
                                task.started(number)
                            }
                        } finally {
                            task.finished(number)
                        }
                        if (route?.roleId != null) routeWarningTracker.roleEngineSucceeded.set(true)
                        val profile = playbackProfile(routedEngine, route, item)
                        val lufs = if (AppConfig.readAloudMultiRole) withContext(IO) {
                            TtsLoudnessAnalyzer.measure(file)
                        } else null
                        PreparedSpeakAudio(file = file, profile = profile.copy(sourceLufs = lufs))
                    } catch (error: Throwable) {
                        if (error !is CancellationException && cacheChapter == null && route?.roleId != null &&
                            playlistProductionState.isCurrent(routeWarningTracker.productionToken)
                        ) {
                            updateTtsRouteWarning(TtsRouteWarning(ReadBook.book?.bookUrl))
                        }
                        throw error
                    }
                    if (BuildConfig.DEBUG && item === items.first()) {
                        val elapsed = (System.nanoTime() - started) / 1_000_000
                        Log.d("Legado", "AI听书 audio prefetch=${cacheChapter != null} elapsedMs=$elapsed")
                    }
                    audio
                }
            )
        }
        var ordered = 0
        prepareReadAloudAudioTasks(tasks, AppConfig.readAloudWorkerCounts) { audio ->
            val item = items[ordered++]
            task.prepared(offset + ordered, item.paragraphIndex + 1)
            onPrepared(audio)
        }
    }

    private fun findCachedSpeakPrefix(
        engineV2: TtsEngineSetting?,
        items: List<SpeakItem>,
        router: ReadAloudTtsRouter?,
        cacheChapter: TextChapter? = textChapter
    ): List<CachedSpeakItem> {
        val cachedItems = arrayListOf<CachedSpeakItem>()
        for (item in items) {
            val primaryRoute = routeFor(router, engineV2, item.segment)
            if (primaryRoute?.needsAssignment == true || primaryRoute?.bindingUnavailable == true) break
            val synthesisText = item.synthesisText()
            val routedEngine = primaryRoute?.engine ?: engineV2
            val synthesisContext = item.synthesisContext
                ?.forEngineCapabilities(routedEngine)
            val fileName = md5SpeakFileName(
                content = synthesisText,
                route = primaryRoute,
                textChapter = cacheChapter,
                synthesisContext = synthesisContext,
                thought = item.segment?.type == StoryboardSegmentType.THOUGHT
            )
            val cachedFile = getSpeakFileAsMd5(fileName).takeIf { file ->
                file.isFile && file.length() > 0L
            }
            if (cachedFile == null) break
            ReadAloudCacheManager.audioRetention.markUsed(cachedFile)
            val profileEngine = primaryRoute?.engine ?: engineV2 ?: break
            cachedItems += CachedSpeakItem(
                item = item,
                file = cachedFile,
                profile = playbackProfile(
                    engine = profileEngine,
                    route = primaryRoute,
                    item = item,
                ),
            )
        }
        return cachedItems
    }

    private fun playbackProfile(
        engine: TtsEngineSetting,
        route: ReadAloudTtsRouter.Route?,
        item: SpeakItem,
    ): TtsPlaybackProfile = TtsPlaybackProfile(
        engineId = engine.id,
        voiceId = route?.voiceId ?: engine.activeVoiceId,
        isThought = item.segment?.type == StoryboardSegmentType.THOUGHT,
    )

    private suspend fun prepareSpeakFile(
        engineV2: TtsEngineSetting,
        item: SpeakItem,
        route: ReadAloudTtsRouter.Route?,
        fileName: String,
        synthesisContext: TtsSynthesisContext?,
        synthesisText: String,
        onSynthesis: () -> Unit = {},
    ): File {
        currentCoroutineContext().ensureActive()
        val speakText = synthesisText.replace(AppPattern.notReadAloudRegex, "")
        if (speakText.isEmpty()) {
            AppLog.put("阅读片段内容为空，使用无声音频代替。\n朗读文本：${item.sourceText}")
            if (!hasSpeakFile(fileName)) {
                createSilentSound(fileName)
            }
        } else {
            removeSilentSpeakFile(fileName)
            val target = getSpeakFileAsMd5(fileName)
            writeReadAloudAudioWithWavRetry(
                target = target,
                text = speakText,
                onRejected = { issue, nextAttempt ->
                    AppLog.put(
                        "TTS音频疑似在句中截断，正在第${nextAttempt}次合成" +
                                "\n实际时长：${issue.durationMillis}ms，文本长度：${issue.speechUnits}"
                    )
                }
            ) {
                onSynthesis()
                getSpeakStream(engineV2, speakText, route, synthesisContext)
            }
        }
        return getSpeakFileAsMd5(fileName).also(ReadAloudCacheManager.audioRetention::markUsed)
    }

    private fun SpeakItem.synthesisText(): String {
        return normalizeStoryboardSynthesisText(text, segment?.type)
    }

    private suspend fun getSpeakStream(
        engineV2: TtsEngineSetting,
        speakText: String,
        route: ReadAloudTtsRouter.Route?,
        synthesisContext: TtsSynthesisContext?
    ): InputStream {
        val routedEngine = route?.engine ?: engineV2
        while (true) {
            try {
                val stream = if (routedEngine.type == TtsEngineType.OFFLINE) {
                    check(android.os.Build.VERSION.SDK_INT >= 26) { "微软离线语音需要 Android 8.0 或更高版本" }
                    routedEngine.runtimeUnavailableReason?.let { throw IOException(it) }
                    MicrosoftOfflineClient.synthesize(
                        this, routedEngine.offlineRevision.orEmpty(),
                        route?.voiceId ?: routedEngine.activeVoiceId.orEmpty(), speakText
                    )
                } else {
                    TtsScriptEngineClient.getSynthesisStream(
                        engine = routedEngine,
                        text = speakText,
                        voiceId = route?.voiceId ?: routedEngine.activeVoiceId,
                        styleId = null,
                        speed = TtsSpeedPolicy.synthesisSpeed(routedEngine),
                        synthesisContext = synthesisContext,
                        captureTiming = true,
                        coroutineContext = currentCoroutineContext()
                    )
                }
                currentCoroutineContext().ensureActive()
                downloadErrorNo.set(0)
                return stream
            } catch (e: Exception) {
                when (e) {
                    is CancellationException -> throw e
                    is ScriptException, is WrappedException -> {
                        AppLog.put("js错误\n${e.localizedMessage}", e, true)
                        e.printOnDebug()
                        throw e
                    }

                    is SocketTimeoutException, is ConnectException -> {
                        if (downloadErrorNo.incrementAndGet() > 5) {
                            val msg = "tts超时或连接错误超过5次\n${e.localizedMessage}"
                            AppLog.put(msg, e, true)
                            throw e
                        }
                    }

                    else -> {
                        val errorCount = downloadErrorNo.incrementAndGet()
                        val msg = if (routedEngine.type == TtsEngineType.OFFLINE) {
                            "离线语音合成错误\n${e.localizedMessage}"
                        } else {
                            "tts下载错误\n${e.localizedMessage}"
                        }
                        AppLog.put(msg, e)
                        e.printOnDebug()
                        if (errorCount > 5) {
                            val msg1 = "TTS服务器连续5次错误，已暂停阅读。"
                            AppLog.put(msg1, e, true)
                        }
                        throw e
                    }
                }
            }
        }
    }

    private data class OfflineHead(val key: String, val task: Job)

    /**
     * 首次启动离线引擎可能需要数秒。用当前起点的第一段并行准备一份本地音频。
     * 不向网络引擎预发正文，也不修改分镜。正式播放仍按原文、引擎版本和实际音色查缓存。
     */
    private fun CoroutineScope.prepareOfflineHead(engine: TtsEngineSetting): OfflineHead? {
        val chapter = textChapter ?: return null
        val book = ReadBook.book ?: return null
        val first = buildSpeakItemsForContent(contentList, null, nowSpeak, 1, chapter, paragraphStartPos)
            .firstOrNull() ?: return null
        val route = ReadAloudTtsRouter.create(book).route(first.segment, engine)
        if (route.engine.type != TtsEngineType.OFFLINE || route.bindingUnavailable) return null
        val text = first.synthesisText()
        val key = md5SpeakFileName(text, route, chapter)
        if (hasSpeakFile(key)) return null
        return OfflineHead(key, launch(IO) {
            try {
                val started = System.nanoTime()
                prepareSpeakFile(engine, first, route, key, null, text)
                if (BuildConfig.DEBUG) {
                    val elapsed = (System.nanoTime() - started) / 1_000_000
                    Log.d("Legado", "AI听书 offline_head elapsedMs=$elapsed")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // 提前合成失败不影响正式合成。
                error.printOnDebug()
            }
        })
    }

    private suspend fun loadCurrentAiStoryboard(onColdRequest: () -> Unit): ChapterStoryboard? {
        if (!AppConfig.readAloudMultiRole) return null
        val book = ReadBook.book ?: return null
        val chapter = textChapter ?: return null
        val content = AiTtsStoryboardHelper.readAloudContentFromChapter(chapter)
            .takeIf { it.isNotBlank() } ?: return null
        val workKey = BookCharacterProfile.workKey(book.name, book.author)
        return AiTtsStoryboardHelper.getOrGenerate(
            book = book,
            chapterIndex = ReadBook.durChapterIndex,
            chapterTitle = chapter.title,
            content = content,
            characters = appDb.bookCharacterDao.getCharacters(workKey),
            onColdRequest = onColdRequest
        )
    }

    private fun storyboardPreloadTarget(chapterIndex: Int): StoryboardPreloadTarget? =
        ReadBook.book?.let { StoryboardPreloadTarget(it.bookUrl, chapterIndex) }

    private fun cancelNextStoryboardPreload() {
        nextStoryboardPreload?.task?.cancel()
        nextStoryboardPreload = null
    }

    private fun cancelBackgroundStoryboardPreload() {
        backgroundStoryboardPreload?.task?.cancel()
        backgroundStoryboardPreload = null
    }

    private fun startNextStoryboardPreload(
        chapterIndex: Int,
        task: ReadAloudTaskLog.Chapter,
    ): Deferred<ChapterStoryboard?>? {
        // The current chapter has obtained its storyboard. A retained preload can be released now.
        cancelNextStoryboardPreload()
        if (!AppConfig.readAloudMultiRole) {
            return null
        }
        val preloadCount = AiConfig.readAloudStoryboardPreloadCount
        if (preloadCount <= 0) {
            return null
        }
        if (chapterIndex !in 0 until ReadBook.chapterSize) {
            return null
        }
        val target = storyboardPreloadTarget(chapterIndex) ?: return null
        return lifecycleScope.async(IO) {
            task.stage(Stage.READING)
            preGenerateAiStoryboard(target, task)
        }.also { nextStoryboardPreload = StoryboardPreload(target, it) }
    }

    private fun scheduleAdditionalStoryboardPreloads(
        nextStoryboardTask: Deferred<ChapterStoryboard?>?,
        owner: ReadAloudTaskLog.Chapter,
    ) {
        if (nextStoryboardTask == null || !AppConfig.readAloudMultiRole ||
            backgroundStoryboardPreload?.task?.isActive == true
        ) {
            return
        }
        val preloadCount = AiConfig.readAloudStoryboardPreloadCount
        if (preloadCount <= 1) {
            return
        }
        val sourceTarget = storyboardPreloadTarget(ReadBook.durChapterIndex) ?: return
        val firstChapterIndex = sourceTarget.chapterIndex + 2
        val maxChapterIndex = minOf(sourceTarget.chapterIndex + preloadCount, ReadBook.chapterSize - 1)
        if (firstChapterIndex > maxChapterIndex) {
            return
        }
        val task = lifecycleScope.launch(IO) {
            if (nextStoryboardTask.await() == null) return@launch
            for (chapterIndex in firstChapterIndex..maxChapterIndex) {
                currentCoroutineContext().ensureActive()
                if (ReadBook.book?.bookUrl != sourceTarget.bookUrl) break
                owner.event("预加载后续分镜 · 目录第 ${chapterIndex + 1} 项")
                val storyboard = preGenerateAiStoryboard(sourceTarget.copy(chapterIndex = chapterIndex))
                if (storyboard == null) {
                    owner.event("后续分镜预加载中止 · 目录第 ${chapterIndex + 1} 项")
                    break
                }
                owner.event("后续分镜已就绪 · 目录第 ${chapterIndex + 1} 项")
            }
        }
        backgroundStoryboardPreload = BackgroundStoryboardPreload(sourceTarget, maxChapterIndex, task)
    }

    private suspend fun preGenerateAiStoryboard(
        target: StoryboardPreloadTarget,
        task: ReadAloudTaskLog.Chapter? = null,
    ): ChapterStoryboard? {
        fun report(stage: Stage, error: Exception) {
            AppLog.put("AI听书预加载${stage.label}，章节 ${target.chapterIndex}\n${error.localizedMessage}", error)
        }
        fun unavailable(): ChapterStoryboard? {
            task?.stage(Stage.UNAVAILABLE)
            return null
        }
        val book = ReadBook.book?.takeIf { it.bookUrl == target.bookUrl } ?: return unavailable()
        val workKey = BookCharacterProfile.workKey(book.name, book.author)
        val chapter = runStoryboardPreloadStep(task, Stage.UNAVAILABLE, ::report) {
            loadStoryboardTextChapter(target.chapterIndex)
                ?.takeIf { it.chapter.bookUrl == target.bookUrl && it.chapter.index == target.chapterIndex }
                ?: return unavailable()
        } ?: return null
        task?.stage(Stage.STORYBOARD, chapter.title)
        val storyboard = runStoryboardPreloadStep(task, Stage.STORYBOARD_FAILED, ::report) {
            val content = AiTtsStoryboardHelper.readAloudContentFromChapter(chapter)
                .takeIf { it.isNotBlank() } ?: return unavailable()
            AiTtsStoryboardHelper.getOrGenerate(
                book = book,
                chapterIndex = target.chapterIndex,
                chapterTitle = chapter.title,
                content = content,
                characters = appDb.bookCharacterDao.getCharacters(workKey),
                onColdRequest = { task?.stage(Stage.GENERATING) }
            )
        } ?: return null
        return runStoryboardPreloadStep(task, Stage.CASTING_FAILED, ::report) {
            currentCoroutineContext().ensureActive()
            BookTtsCastingCoordinator.assignMissingRolesForPlayback(workKey, storyboard) {
                task?.stage(Stage.CASTING)
            }
            task?.stage(Stage.WAIT_AUDIO)
            storyboard
        }
    }

    private suspend fun loadStoryboardTextChapter(chapterIndex: Int): TextChapter? {
        textChapter?.takeIf { chapterIndex == ReadBook.durChapterIndex }?.let {
            return it
        }
        ReadBook.nextTextChapter
            ?.takeIf {
                chapterIndex == ReadBook.durChapterIndex + 1 && it.isCompleted
            }
            ?.let { return it }
        if (chapterIndex !in 0 until ReadBook.chapterSize) {
            return null
        }
        val book = ReadBook.book ?: return null
        val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex) ?: return null
        val rawContent = BookHelp.getContent(book, chapter) ?: run {
            val bookSource = ReadBook.bookSource ?: return null
            CacheBook.getOrCreate(bookSource, book).downloadAwait(chapter)
        }
        val contentProcessor = ContentProcessor.get(book.name, book.origin)
        val displayTitle = chapter.getDisplayTitle(
            contentProcessor.getTitleReplaceRules(),
            book.getUseReplaceRule(),
            replaceBook = book.toReplaceBook()
        )
        val contents = contentProcessor.getContent(
            book,
            chapter,
            rawContent,
            includeTitle = false
        )
        return ChapterProvider.getTextChapterAsync(
            lifecycleScope,
            book,
            chapter,
            displayTitle,
            contents,
            ReadBook.simulatedChapterSize
        ).also { generated ->
            generated.layoutChannel.receiveAsFlow().collect()
        }
    }

    private fun startupPrefixCount(items: List<SpeakItem>, chapter: TextChapter?, fromChapterStart: Boolean = true): Int {
        val first = items.firstOrNull()
        val title = chapter?.title?.filterNot(Char::isWhitespace).orEmpty()
        val beginsWithTitle = fromChapterStart && first?.paragraphIndex == 0 && title.isNotEmpty() &&
            first.sourceText.filterNot(Char::isWhitespace) == title
        return readAloudStartupPrefixCount(items.map { it.paragraphIndex }, beginsWithTitle)
    }

    private fun buildSpeakItems(storyboard: ChapterStoryboard?): List<SpeakItem> {
        return buildSpeakItemsForContent(
            paragraphs = contentList,
            storyboard = storyboard,
            startParagraphIndex = nowSpeak,
            maxItems = Int.MAX_VALUE,
            sourceChapter = textChapter,
            startParagraphOffset = paragraphStartPos
        )
    }

    private fun buildSpeakItemsForContent(
        paragraphs: List<String>,
        storyboard: ChapterStoryboard?,
        startParagraphIndex: Int,
        maxItems: Int,
        sourceChapter: TextChapter? = null,
        startParagraphOffset: Int = 0
    ): List<SpeakItem> {
        val items = arrayListOf<SpeakItem>()
        val playbackStoryboard = storyboard?.let {
            val chapter = checkNotNull(sourceChapter) { "分镜播放缺少整章正文" }
            projectStoryboardForPlayback(it, readAloudInput(chapter).text, paragraphs)
        }
        val sceneByParagraph = playbackStoryboard?.scenes
            .orEmpty()
            .flatMap { scene ->
                scene.segments.map { segment -> segment.paragraphIndex to scene }
            }
            .toMap()
        paragraphs.forEachIndexed { index, originalText ->
            if (index < startParagraphIndex || items.size >= maxItems) return@forEachIndexed
            val readableText = sourceChapter?.let { chapter ->
                getReadAloudText(
                    chapter = chapter,
                    index = index,
                    originalText = originalText,
                    startOffset = startParagraphOffset.takeIf {
                        index == startParagraphIndex
                    } ?: 0
                )
            } ?: originalText
            val readableStart = readableStartOffset(originalText, readableText)
            if (readableStart >= originalText.length) return@forEachIndexed
            val paragraphSegments = AiTtsStoryboardHelper.segmentsForParagraph(
                storyboard = playbackStoryboard,
                paragraphIndex = index,
                fallbackText = originalText
            )
            val paragraphItems = paragraphSegments.mapNotNull { segment ->
                segment.toSpeakItem(
                    index,
                    originalText,
                    readableStart,
                    sceneByParagraph[index]
                )
            }
            if (paragraphItems.isNotEmpty()) {
                items += paragraphItems.take(maxItems - items.size)
            } else {
                val readable = readableText
                if (!isReadAloudSynthesisTextSilent(readable)) {
                    items += SpeakItem(
                        paragraphIndex = index,
                        text = readable,
                        start = readableStart,
                        end = originalText.length,
                        sourceText = originalText,
                        synthesisContext = null,
                        scene = null,
                        segment = StoryboardSegment(
                            type = StoryboardSegmentType.NARRATION,
                            paragraphIndex = index,
                            text = readable,
                            speakerName = null,
                            evidence = "旁白",
                            start = readableStart,
                            end = originalText.length
                        )
                    )
                }
            }
        }
        return items
    }

    private fun StoryboardSegment.toSpeakItem(
        paragraphIndex: Int,
        originalText: String,
        readableStart: Int,
        scene: StoryboardScene?
    ): SpeakItem? {
        val safeStart = maxOf(start, readableStart).coerceIn(0, originalText.length)
        val safeEnd = end.coerceIn(0, originalText.length)
        if (safeEnd <= safeStart) return null
        val speakText = originalText.substring(safeStart, safeEnd)
        // 只过滤音频项，正文段落与 paragraphIndex 保持不变，由播放推进逻辑跨过该段。
        if (isReadAloudSynthesisTextSilent(speakText)) return null
        return SpeakItem(
            paragraphIndex = paragraphIndex,
            text = speakText,
            start = safeStart,
            end = safeEnd,
            sourceText = originalText,
            synthesisContext = toTtsSynthesisContext(scene),
            scene = scene,
            segment = copy(
                paragraphIndex = paragraphIndex,
                text = speakText,
                start = safeStart,
                end = safeEnd
            )
        )
    }

    private fun readableStartOffset(originalText: String, readableText: String): Int {
        if (readableText.isBlank()) {
            return originalText.length
        }
        if (readableText == originalText) {
            return 0
        }
        if (originalText.endsWith(readableText)) {
            return originalText.length - readableText.length
        }
        return originalText.indexOf(readableText).takeIf { it >= 0 } ?: 0
    }

    private fun routeFor(
        router: ReadAloudTtsRouter?,
        engineV2: TtsEngineSetting?,
        segment: StoryboardSegment?,
    ): ReadAloudTtsRouter.Route? {
        val baseEngine = engineV2 ?: return null
        return router?.route(segment, baseEngine)
    }

    private fun md5SpeakFileName(
        content: String,
        route: ReadAloudTtsRouter.Route?,
        textChapter: TextChapter? = this.textChapter,
        synthesisContext: TtsSynthesisContext? = null,
        thought: Boolean = false
    ): String {
        // 同一句台词可能既是对白又是心声，合成任务同时携带播放器音效配置。
        val scenarioMode = if (thought) "thought" else if (AppConfig.readAloudMultiRole) "multi" else "single"
        val engine = route?.engine ?: ReadAloud.httpTtsEngineV2
            ?: throw IllegalStateException("未选择脚本朗读引擎")
        val effectiveSpeed = TtsSpeedPolicy.synthesisSpeed(engine)
        return MD5Utils.md5Encode16(textChapter?.title ?: "") + "_" +
                MD5Utils.md5Encode16(
                    listOf(
                        scenarioMode,
                        if (engine.type == TtsEngineType.OFFLINE) listOf(
                            engine.id, engine.offlineRevision.orEmpty(),
                            route?.voiceId ?: engine.activeVoiceId.orEmpty(), content
                        ).joinToString("-|-") else TtsScriptEngineClient.audioCacheKey(
                            engine = engine,
                            text = content,
                            voiceId = route?.voiceId ?: engine.activeVoiceId,
                            styleId = null,
                            speed = effectiveSpeed,
                            synthesisContext = synthesisContext
                        )
                    ).joinToString("-|-")
                )
    }

    private fun applyPlaybackRate() {
        if (TtsPlayerFactory.usesProfileAwareRenderer(exoPlayer)) {
            TtsPlayerFactory.applyPlaybackBaseRate(
                player = exoPlayer,
                baseRate = TtsSpeedPolicy.playbackRate(AppConfig.speechRatePlay),
            )
            return
        }
        val profile = exoPlayer.currentMediaItem
            ?.localConfiguration
            ?.tag as? TtsPlaybackProfile
        applyPlaybackProfile(profile)
    }

    private fun applyPlaybackProfileForMediaItem(index: Int) {
        val profile = exoPlayer.getMediaItemAt(index)
            .localConfiguration
            ?.tag as? TtsPlaybackProfile
        applyPlaybackProfile(profile)
    }

    private fun applyPlaybackProfile(profile: TtsPlaybackProfile?) {
        if (TtsPlayerFactory.usesProfileAwareRenderer(exoPlayer)) {
            applyPlaybackRate()
            return
        }
        TtsPlayerFactory.applyPlaybackAdjustments(
            player = exoPlayer,
            baseRate = TtsSpeedPolicy.playbackRate(AppConfig.speechRatePlay),
            voiceParams = profile?.let(::voicePlaybackParams) ?: TtsVoicePlaybackParams(),
        )
    }

    private fun voicePlaybackParams(profile: TtsPlaybackProfile): TtsVoicePlaybackParams {
        return TtsEngineStore.engine(profile.engineId)
            ?.voicePlaybackParams(profile.voiceId)
            ?: TtsVoicePlaybackParams()
    }

    private suspend fun createSilentSound(fileName: String) {
        writeReadAloudAudioAtomically(
            getSpeakFileAsMd5(fileName),
            resources.openRawResource(R.raw.silent_sound)
        )
    }

    private fun hasSpeakFile(name: String): Boolean {
        return FileUtils.exist("${ttsFolderPath}$name.mp3")
    }

    private fun removeSilentSpeakFile(name: String) {
        getSpeakFileAsMd5(name)
            .takeIf { it.isFile && it.length() == SILENT_SOUND_FILE_SIZE }
            ?.delete()
    }

    private fun getSpeakFileAsMd5(name: String): File {
        return File("${ttsFolderPath}$name.mp3")
    }

    override fun pauseReadAloud(abandonFocus: Boolean) {
        runOnPlayerThread {
            playIndexJob?.cancel()
            kotlin.runCatching { exoPlayer.pause() }
                .onSuccess {
                    listeningTask?.paused()
                    super.pauseReadAloud(abandonFocus)
                }
                .onFailure { AppLog.put("暂停在线朗读失败", it) }
        }
    }

    override fun resumeReadAloud() {
        ListeningPlaybackCoordinator.beforeReadAloud()
        runOnPlayerThread(::resumeReadAloudOnPlayerThread)
    }

    private fun resumeReadAloudOnPlayerThread() {
        if (pendingPlaylistSeek != null) {
            super.resumeReadAloud()
            return
        }
        // 失败时队列可能仅有开头几句；继续播放要重建未完成的部分，不能在前缀结束时误跳下一章。
        if (preparationFailed) {
            play()
            return
        }
        if (!pageChanged && exoPlayer.mediaItemCount == 0 && downloadTask?.isActive == true &&
            playlistChapterIndex == ReadBook.durChapterIndex && speakItems.isNotEmpty()) {
            // A paused opening prefix is still being prepared. Do not discard/restart that producer.
            super.resumeReadAloud()
            postEvent(EventBus.ALOUD_STATE, Status.LOADING)
            return
        }
        if (pageChanged || exoPlayer.mediaItemCount == 0 ||
            exoPlayer.playbackState == Player.STATE_IDLE ||
            exoPlayer.playbackState == Player.STATE_ENDED
        ) {
            play()
            return
        }
        kotlin.runCatching { exoPlayer.play() }
            .onSuccess {
                super.resumeReadAloud()
                // play() 可能在进入 onSuccess 前同步触发 onIsPlayingChanged(true)，
                // 当时 Base 的 pause 仍为 true，真实回调会被拒绝。清除 pause 后补齐确认，
                // 已经在播放时立即收敛；仍在缓冲时继续等待后续 listener 回调。
                syncActualPlaybackState(exoPlayer.isPlaying)
                upPlayPos()
            }
            .onFailure { AppLog.put("继续在线朗读失败", it) }
    }

    private fun runOnPlayerThread(action: () -> Unit) {
        if (Looper.myLooper() == exoPlayer.applicationLooper) {
            action()
        } else {
            Handler(exoPlayer.applicationLooper).post(action)
        }
    }

    private fun SpeakItem.speechRange() = ReadAloudSpeechRange(text, synthesisText().ifEmpty { text })

    /** 在目标媒体上校验时间戳。未知时长只信任已解码的波形，时长就绪后重新查表。 */
    private suspend fun loadSpeechTiming(media: MediaItem, spoken: String): ReadAloudSpeechTiming? {
        val path = media.localConfiguration?.uri?.path ?: return null
        while (ownsPlaybackState() && exoPlayer.currentMediaItem?.mediaId == media.mediaId) {
            val duration = exoPlayer.duration
            lastSpeechTiming?.takeIf { it.mediaId == media.mediaId && it.durationMs == duration }
                ?.let { return it.timing }
            val timing = withContext(IO) {
                val file = File(path)
                val key = TtsLoudnessAnalyzer.contentKey(file) ?: return@withContext null
                val marks = readSpeechMarks(file, key)
                marks?.let { ReadAloudSpeechTiming.create(spoken, it, null, duration) }
                    ?: ReadAloudSpeechTiming.create(
                        spoken, null, TtsLoudnessAnalyzer.analyze(file, key)?.speech, duration,
                    )
            }
            if (exoPlayer.currentMediaItem?.mediaId != media.mediaId) return null
            if (duration != exoPlayer.duration) continue
            lastSpeechTiming = MediaSpeechTiming(media.mediaId, duration, timing)
            return timing
        }
        return null
    }

    private fun upPlayPos() {
        if (isPreparingReadAloud || pendingPlaylistSeek != null) return
        playIndexJob?.cancel()
        val textChapter = textChapter ?: return
        val activeGeneration = progressGeneration
        playIndexJob = lifecycleScope.launch {
            val item = speakItems.getOrNull(speakItemIndex) ?: return@launch
            val media = exoPlayer.currentMediaItem ?: return@launch
            if (currentSpeakItemIndex(media) != speakItemIndex || item.paragraphIndex != nowSpeak) return@launch
            val base = currentParagraphBaseNumber() + item.start
            val range = item.speechRange()
            // 切句立即选中目标，不在时间表到达前用比例猜测已读字数。音频照常播放。
            if (exoPlayer.currentPosition == 0L && lastSpeechTiming?.mediaId != media.mediaId) {
                upTtsProgress(base + 1, ReadAloudCursor(base))
            }
            var lastOffset = -1
            var lastSubtitle: ReadAloudCursor? = null
            var lastTime = -1L
            var lastDuration = 0L
            var timing: ReadAloudSpeechTiming? = null
            while (activeGeneration == progressGeneration && ownsPlaybackState() && !isPreparingReadAloud && !pause &&
                exoPlayer.currentMediaItem?.mediaId == media.mediaId
            ) {
                if (exoPlayer.playbackState == Player.STATE_ENDED ||
                    exoPlayer.playbackState == Player.STATE_IDLE) return@launch
                if (exoPlayer.isPlaying && exoPlayer.duration > 0L) {
                    if (lastDuration != exoPlayer.duration) {
                        timing = loadSpeechTiming(media, range.spoken)
                        if (activeGeneration != progressGeneration || !ownsPlaybackState() || pause ||
                            exoPlayer.currentMediaItem?.mediaId != media.mediaId
                        ) return@launch
                    }
                    // IO 结束后再采样，倍速只影响染色过渡的时长，不二次缩放媒体时钟。
                    val duration = exoPlayer.duration
                    val ms = exoPlayer.currentPosition
                    val cursor = range.cursor(base, ms, duration, TtsPlayerFactory.currentPlaybackSpeed(exoPlayer), timing)
                    val subtitle = lastSubtitle?.takeIf {
                        duration == lastDuration && ms >= lastTime && it.start > cursor.start
                    } ?: cursor
                    // 阅读页翻页及历史记录保持原有的正文进度，不使用染色末端。
                    val offset = estimateReadAloudSpeechOffset(item.text.length, ms, duration)
                    val position = base + offset + 1
                    if (pageIndex + 1 < readAloudPageCount(textChapter)
                        && position > readAloudPageStart(textChapter, pageIndex + 1)
                    ) {
                        pageIndex++
                        moveReadAloudPage(true)
                        upTtsProgress(position, subtitle)
                    } else if (lastSubtitle == null || needsLayoutProgress && offset != lastOffset) {
                        upTtsProgress(position, subtitle)
                    } else if (subtitle != lastSubtitle) {
                        publishSubtitleProgress(subtitle)
                    }
                    lastSubtitle = subtitle
                    lastOffset = offset
                    lastTime = ms
                    lastDuration = duration
                }
                delay(if (exoPlayer.isPlaying) SUBTITLE_TICK_MS else 100L)
            }
        }
    }

    /**
     * 更新朗读速度
     */
    override fun upSpeechRate(reset: Boolean) {
        applyPlaybackRate()
        if (!pause) {
            upPlayPos()
        }
    }

    override fun refreshTtsRoute() {
        cancelPreparedSeek()
        cancelBackgroundStoryboardPreload()
        cancelNextStoryboardPreload()
        nextChapterPlaybackPlan = null
        clearSeamlessChapterQueue()
        playIndexJob?.cancel()
        downloadTask?.cancel()
        exoPlayer.stop()
        // 失败暂停期间的设置变更只撤销旧队列，下一次用户播放才重新准备。
        if (preparationFailed) return
        if (!pause) {
            postEvent(EventBus.ALOUD_STATE, Status.LOADING)
        }
        downloadAndPlayAudios()
    }

    private fun updateThoughtEffect() {
        if (!TtsPlayerFactory.usesProfileAwareRenderer(exoPlayer)) return
        val book = ReadBook.book ?: return
        val key = BookCharacterProfile.workKey(book.name, book.author)
        TtsPlayerFactory.setThoughtEffectEnabled(exoPlayer, BookTtsAutomationConfig.thoughtEffectEnabled(key))
    }

    override fun refreshTtsPlaybackParams() {
        if (TtsPlayerFactory.usesProfileAwareRenderer(exoPlayer)) {
            updateThoughtEffect()
            for (index in 0 until exoPlayer.mediaItemCount) {
                val profile = exoPlayer.getMediaItemAt(index)
                    .localConfiguration
                    ?.tag as? TtsPlaybackProfile
                    ?: continue
                TtsPlayerFactory.registerPlaybackProfile(
                    player = exoPlayer,
                    profile = profile,
                    voiceParams = voicePlaybackParams(profile),
                )
            }
        }
        applyPlaybackRate()
        if (!pause) upPlayPos()
    }

    override fun prepareTtsCasting() {
        nextChapterPlaybackPlan = null
        clearSeamlessChapterQueue()
        playIndexJob?.cancel()
        downloadTask?.cancel()
        cancelBackgroundStoryboardPreload()
        cancelNextStoryboardPreload()
        nextAudioPreloadJob?.cancel()
        // 新代次在分配完成前保持 producing，吞掉旧队列可能迟到的 ENDED。
        playlistProductionState.begin()
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        ttsRouter = null
        speakItems = emptyList()
        speakItemIndex = 0
        playlistChapterIndex = -1
        playlistParagraphs = emptyList()
        cancelPreparedSeek()
        startListeningTask().stage(Stage.CASTING)
        updatePreparationStage(BaseReadAloudService.PREPARATION_CASTING)
        postEvent(EventBus.ALOUD_STATE, Status.LOADING)
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        super.onPlaybackStateChanged(playbackState)
        if (!ownsPlaybackState() || preparationFailed || isPreparingReadAloud || playbackState != exoPlayer.playbackState) return
        when (playbackState) {
            Player.STATE_IDLE -> {
                // 空闲
            }

            Player.STATE_BUFFERING -> {
                if (!pause && !preparedSeekInProgress) {
                    postEvent(EventBus.ALOUD_STATE, Status.LOADING)
                }
            }

            Player.STATE_READY -> {
                if (pendingPlaylistSeek != null) {
                    applyPendingPlaylistSeek()
                    return
                }
                preparedSeekInProgress = false
                updatePreparationStage(BaseReadAloudService.PREPARATION_NONE)
                if (pause) return
                exoPlayer.play()
                upPlayPos()
                postEvent(EventBus.ALOUD_STATE, Status.PLAY)
            }

            Player.STATE_ENDED -> {
                if (playlistProductionState.onPlaybackEnded()) {
                    finishPlaybackBatch()
                } else if (!pause && (
                            seamlessChapterQueueJob?.isActive == true ||
                                    hasReadAloudProductionGap(
                                        enqueuedItemCount = exoPlayer.mediaItemCount,
                                        totalItemCount = speakItems.size
                                    )
                            )
                ) {
                    listeningTask?.playbackWaiting(true)
                    updatePreparationStage(BaseReadAloudService.PREPARATION_AUDIO)
                    postEvent(EventBus.ALOUD_STATE, Status.LOADING)
                }
            }
        }
    }

    private fun finishPlaybackBatch() {
        playErrorNo = 0
        updateNextPos()
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
    }

    private fun logFirstPlayback() {
        if (playbackStartedAt == 0L || !exoPlayer.isPlaying || !ownsPlaybackState()) return
        val index = currentSpeakItemIndex(exoPlayer.currentMediaItem) ?: return
        val item = speakItems.getOrNull(index) ?: return
        val elapsed = (System.nanoTime() - playbackStartedAt) / 1_000_000
        if (!firstAudioLogged) {
            Log.d("Legado", "AI听书 first_audio chapter=$playlistChapterIndex elapsedMs=$elapsed")
            firstAudioLogged = true
        }
        if (item.paragraphIndex == 0 && item.text.trim() == textChapter?.title?.trim()) return
        Log.d("Legado", "AI听书 first_body chapter=$playlistChapterIndex elapsedMs=$elapsed")
        playbackStartedAt = 0L
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        super.onIsPlayingChanged(isPlaying)
        if (isPlaying) logFirstPlayback()
        if (ownsPlaybackState() && isPlaying == exoPlayer.isPlaying) {
            if (isPlaying) listeningTask?.playbackWaiting(false)
            if (isPlaying) onBgmSpeechStarted() else onBgmSpeechWaiting()
        }
        if (isPreparingReadAloud) {
            // Position preparation gates progress publication, not actual elapsed audio.
            if (ownsPlaybackState() && isPlaying == exoPlayer.isPlaying) {
                ReadingRecordTracker.setPlaybackActive(
                    ReadingRecordSource.READ_ALOUD, this, isPlaying && !pause, textChapter?.chapter?.bookUrl
                )
            }
            return
        }
        syncActualPlaybackState(isPlaying)
    }

    private fun handoffSeamlessChapter(identity: ReadAloudMediaItemIdentity): Boolean {
        val plan = seamlessChapterPlan ?: return false
        if (!shouldHandoffReadAloudChapter(
                currentChapterIndex = playlistChapterIndex,
                mediaChapterIndex = identity.chapterIndex,
                stagedChapterIndex = plan.chapterIndex
            ) ||
            identity.generation != plan.generation ||
            !playlistProductionState.isCurrent(identity.generation) ||
            plan.sourceChapterIndex != playlistChapterIndex ||
            !isReadAloudSeamlessPrefixReady(
                itemIndex = identity.itemIndex,
                preparedItemCount = plan.preparedAudios.size
            )
        ) return false
        val item = plan.items.getOrNull(identity.itemIndex) ?: return false
        if (identity.paragraphIndex != item.paragraphIndex ||
            identity.start != item.start ||
            identity.end != item.end
        ) return false
        val oldChapterMediaCount = previousReadAloudChapterMediaCount(
            exoPlayer.currentMediaItemIndex
        )
        if (oldChapterMediaCount <= 0) return false

        ReadBook.upReadTime()
        ReadBook.nextTextChapter = plan.textChapter
        if (!ReadBook.moveToNextChapter(
                upContent = true,
                restartReadAloud = false
            )
        ) return false

        progressGeneration++
        playIndexJob?.cancel()
        textChapter = ReadBook.curTextChapter ?: plan.textChapter
        textChapter?.let { bindReadAloudInput(it, plan.readAloudInput) }
        contentList = plan.contentList
        playbackParagraphStarts = plan.paragraphStarts
        speakItems = plan.items
        speakItemIndex = identity.itemIndex
        playlistChapterIndex = plan.chapterIndex
        playlistParagraphs = plan.contentList
        cancelPreparedSeek()
        ttsRouter = plan.router
        nowSpeak = item.paragraphIndex
        paragraphStartPos = 0
        readAloudNumber = plan.paragraphStarts.getOrNull(nowSpeak) ?: 0
        pageIndex = plan.readAloudInput.pageText?.indexAt(readAloudNumber) ?: 0
        exoPlayer.removeMediaItems(0, oldChapterMediaCount)
        plan.handedOff = true
        plan.task.handoff(plan.chapterIndex + 1 < ReadBook.chapterSize)
        listeningTask = plan.task
        AppLog.putDebug(
            "听书流式队列交接 ${plan.sourceChapterIndex}->${plan.chapterIndex}" +
                    " prepared=${plan.preparedAudios.size}/${plan.items.size}"
        )
        updatePreparationStage(BaseReadAloudService.PREPARATION_NONE)
        notifySeamlessChapterChanged()
        val start = readAloudNumber + item.start
        upTtsProgress(start + 1, ReadAloudCursor(start))
        updateSeamlessChapterBufferProgress(plan)
        if (plan.productionComplete) {
            seamlessChapterPlan = null
            scheduleNextChapterProduction(identity.generation, plan.task.following)
        }
        return true
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (!ownsPlaybackState() || isPreparingReadAloud) return
        if (mediaItem?.mediaId != exoPlayer.currentMediaItem?.mediaId) return
        val identity = mediaItem?.mediaId
            ?.let(::parseReadAloudMediaItemIdentity)
            ?: return
        if (!TtsPlayerFactory.usesProfileAwareRenderer(exoPlayer)) {
            applyPlaybackProfile(mediaItem.localConfiguration?.tag as? TtsPlaybackProfile)
        }
        if (identity.chapterIndex != playlistChapterIndex &&
            !handoffSeamlessChapter(identity)
        ) return
        val itemIndex = currentSpeakItemIndex(mediaItem) ?: return
        logFirstPlayback()
        if (pendingPlaylistSeek != null) return
        val previousIndex = speakItemIndex
        if (!shouldSyncReadAloudMediaItemTransition(
                playlistChanged = reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED,
                previousItemIndex = previousIndex,
                currentItemIndex = itemIndex
            )
        ) return
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
            playErrorNo = 0
        }
        if (!syncSpeakItemPosition(itemIndex)) return
        upPlayPos()
    }

    override fun onPlayerError(error: PlaybackException) {
        super.onPlayerError(error)
        if (!ownsPlaybackState()) return
        cancelPreparedSeek()
        AppLog.put("朗读错误\n${contentList[nowSpeak]}", error)
        deleteCurrentSpeakFile()
        playErrorNo++
        if (playErrorNo >= 5) {
            toastOnUi("朗读连续5次错误, 最后一次错误代码(${error.localizedMessage})")
            AppLog.put("朗读连续5次错误, 最后一次错误代码(${error.localizedMessage})", error)
            pauseReadAloud()
        } else {
            if (exoPlayer.hasNextMediaItem()) {
                exoPlayer.seekToNextMediaItem()
                exoPlayer.prepare()
            } else {
                exoPlayer.clearMediaItems()
                updateNextPos()
            }
        }
    }

    private fun deleteCurrentSpeakFile() {
        val mediaItem = exoPlayer.currentMediaItem ?: return
        val filePath = mediaItem.localConfiguration!!.uri.path!!
        val file = File(filePath)
        if (file.delete()) file.speechMarksFile().delete()
    }

    override fun aloudServicePendingIntent(actionStr: String): PendingIntent? {
        return servicePendingIntent<HttpReadAloudService>(actionStr)
    }

    private data class SpeakItem(
        val paragraphIndex: Int,
        val text: String,
        val start: Int,
        val end: Int,
        val sourceText: String,
        val synthesisContext: TtsSynthesisContext?,
        val scene: StoryboardScene?,
        val segment: StoryboardSegment?
    )

    private data class CachedSpeakItem(
        val item: SpeakItem,
        val file: File,
        val profile: TtsPlaybackProfile,
    )

    private data class PreparedSpeakAudio(
        val file: File,
        val profile: TtsPlaybackProfile,
    )

    private class PendingPlaylistSeek(val target: ReadAloudPreparedPlaybackTarget) {
        var job: Job? = null
    }

    private data class MediaSpeechTiming(
        val mediaId: String,
        val durationMs: Long,
        val timing: ReadAloudSpeechTiming?,
    )

    private data class RouteWarningTracker(
        val productionToken: Long,
        val roleEngineSucceeded: AtomicBoolean = AtomicBoolean()
    )

    private data class NextChapterPlaybackPlan(
        val target: StoryboardPreloadTarget,
        val readByPage: Boolean,
        val playbackParagraphs: List<String>,
        val itemCount: Int,
        val minimumPrefixCount: Int,
        val preparedAudios: List<PreparedSpeakAudio>
    )

    private data class StoryboardPreloadTarget(
        val bookUrl: String,
        val chapterIndex: Int,
    )

    private data class StoryboardPreload(
        val target: StoryboardPreloadTarget,
        val task: Deferred<ChapterStoryboard?>,
    )

    private data class BackgroundStoryboardPreload(
        val source: StoryboardPreloadTarget,
        val lastChapterIndex: Int,
        val task: Job,
    ) {
        fun covers(target: StoryboardPreloadTarget): Boolean =
            target.bookUrl == source.bookUrl &&
                target.chapterIndex in source.chapterIndex..lastChapterIndex
    }

    private data class SeamlessChapterPlan(
        val task: ReadAloudTaskLog.Chapter,
        val generation: Long,
        val sourceChapterIndex: Int,
        val sourceMediaItemCount: Int,
        val chapterIndex: Int,
        val textChapter: TextChapter,
        val readAloudInput: io.legado.app.help.tts.ReadAloudTextSource,
        val contentList: List<String>,
        val paragraphStarts: List<Int>,
        val router: ReadAloudTtsRouter?,
        val items: List<SpeakItem>,
        val startupBuffer: ReadAloudStartupBuffer<PreparedSpeakAudio>,
        val preparedAudios: MutableList<PreparedSpeakAudio> = arrayListOf(),
        var handedOff: Boolean = false,
        var productionComplete: Boolean = false
    )

}
