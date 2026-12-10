package io.legado.app.integration.video

import android.app.ActivityManager
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Looper
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.help.video.Media3VideoEngine
import io.legado.app.help.video.VideoPlaybackBridge
import io.legado.app.help.video.VideoPlaybackTarget
import io.legado.app.model.VideoPlay
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.features.api.video.PlaybackSelection
import io.legado.features.preload.NextVideoPreloader
import io.legado.features.preload.VideoPreloadHandoff
import io.legado.features.preload.videoEpisode
import io.legado.features.preload.videoVolume
import kotlinx.coroutines.*
import splitties.init.appCtx
import java.io.File

internal object NgVideoPreload {
    const val DETAIL_TOKEN = "io.legado.video.DETAIL_PRELOAD_TOKEN"

    private data class Key(
        val sourceVersion: String, val book: String, val volume: Int,
        val chapter: Int, val url: String, val variables: String?, val selection: PlaybackSelection,
        val buffer: Int, val fallback: Boolean, val enhancement: Int,
    )

    private data class DetailTarget(
        val episode: Key, val toc: String, val baseUrl: String, val bookVariables: Map<String, String>,
        val position: Int,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs get() = appCtx.getSharedPreferences("feature_modules", Context.MODE_PRIVATE)
    private fun defaultEnabled(): Boolean {
        val television = (appCtx.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager)
            .currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        val lowRam = (appCtx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isLowRamDevice
        return !television && !lowRam
    }

    var enabled: Boolean
        get() = prefs.getBoolean("video:preopen", defaultEnabled())
        set(value) {
            prefs.edit().putBoolean("video:preopen", value).apply()
            if (!value) clear()
        }

    var detailEnabled: Boolean
        get() = prefs.getBoolean("video:detail_preload", defaultEnabled())
        set(value) {
            prefs.edit().putBoolean("video:detail_preload", value).apply()
            if (!value) detail.clear()
        }

    private val preloader = NextVideoPreloader<Key, NgResolvedEpisode, Media3VideoEngine>(
        scope = scope,
        expiresAt = { it.expiresAt },
        usable = { it.reusable },
        release = { it.releaseMediaPlayer() },
        onFailure = { AppLog.put("视频预加载：准备失败，切集时将正常解析 (${it.javaClass.simpleName})") },
        warming = { it.warming },
    )

    private val detail = VideoPreloadHandoff<DetailTarget, NgResolvedEpisode, Media3VideoEngine>(
        scope = scope,
        expiresAt = { it.expiresAt },
        usable = { it.reusable },
        release = { it.releaseMediaPlayer() },
        onFailure = { AppLog.put("视频预加载：详情页准备失败 (${it.javaClass.simpleName})") },
    )

    private fun key(source: BookSource, book: Book, chapter: BookChapter, volume: Int, selection: PlaybackSelection) =
        Key(GSON.toJson(source), book.bookUrl, volume, chapter.index, chapter.url, chapter.variable,
            selection.copy(episodeId = "", position = 0),
            VideoPlay.bufferPolicy, VideoPlay.decoderFallback, NgVideoBridge.enhancement.id)

    private fun detailKey(source: BookSource, book: Book, chapter: BookChapter, volume: Int,
                          position: Int, selection: PlaybackSelection): DetailTarget {
        val episode = key(source, book, chapter, volume, selection)
            .copy(variables = GSON.toJson(chapter.variableMap.toSortedMap()))
        return DetailTarget(episode, book.tocUrl, chapter.baseUrl, book.variableMap.toMap(), position)
    }

    private fun detailTarget(source: BookSource?, book: Book, chapters: List<BookChapter>): Pair<DetailTarget, BookChapter>? {
        if (!detailEnabled || source == null || source.getKey() != book.origin ||
            (source.eventListener && !source.getContentRule().callBackJs.isNullOrEmpty())) return null
        val volume = videoVolume(chapters, chapters.filter { it.isVolume }, book.durVolumeIndex, BookChapter::index)
        val episode = videoEpisode(volume.episodes, volume.marker, book.chapterInVolumeIndex, ::playableVolume) ?: return null
        return detailKey(source, book, episode.chapter, volume.index, book.durChapterPos, PlaybackSelection()) to episode.chapter
    }

    fun preloadDetail(owner: Any, source: BookSource?, book: Book, chapters: List<BookChapter>) {
        val (key, chapter) = detailTarget(source, book, chapters) ?: run {
            detail.leave(owner)
            return
        }
        val bookCopy = snapshotBook(book)
        val chapterCopy = chapter.copy(variable = key.episode.variables)
        detail.start(owner, key, resolve = { resolve(key.episode.sourceVersion, bookCopy, chapterCopy, key.episode.selection) },
            prepare = { plan ->
                val playback = VideoPlaybackBridge.state.value
                if (key.position == 0 && !playback.prepared && !playback.preparing) {
                    preloader.clear()
                    preparePlayer(plan, discardLive = true)
                } else null
            })
    }

    fun offerDetail(owner: Any, source: BookSource?, book: Book, chapters: List<BookChapter>): Long? =
        detailTarget(source, book, chapters)?.let { detail.offer(owner, it.first) }

    fun leaveDetail(owner: Any) = detail.leave(owner)

    fun stopDetailOffer(token: Long) = detail.stopOffer(token)

    fun discardDetailOffer(token: Long) {
        if (Looper.myLooper() == Looper.getMainLooper()) detail.discardOffer(token)
        else scope.launch { detail.discardOffer(token) }
    }

    suspend fun consumeDetail(token: Long, source: BookSource, book: Book, chapter: BookChapter,
                              selection: PlaybackSelection, use: (NgResolvedEpisode, Media3VideoEngine?) -> Boolean): Boolean =
        detail.consume(token, detailKey(source, book, chapter, VideoPlay.durVolumeIndex, VideoPlay.durChapterPos, selection), use)

    fun playableVolume(chapter: BookChapter) = !chapter.url.startsWith(chapter.title)

    private fun snapshotBook(book: Book) =
        book.copy(variable = GSON.toJson(book.variableMap), readConfig = book.readConfig?.copy()).also {
            it.infoHtml = book.infoHtml
            it.tocHtml = book.tocHtml
            it.downloadUrls = book.downloadUrls?.toList()
        }

    private suspend fun resolve(source: String, book: Book, chapter: BookChapter, selection: PlaybackSelection) =
        withContext(Dispatchers.IO) {
            NgVideoEpisodeResolver.resolve(GSON.fromJson(source, BookSource::class.java), book, chapter, selection,
                File(FileUtils.getCachePath(), "video_temp"), save = false)
        }

    private fun preparePlayer(plan: NgResolvedEpisode, discardLive: Boolean = false): Media3VideoEngine {
        val player = Media3VideoEngine()
        try {
            player.prepare(plan.request.url, plan.request.headers, false, 1f, true, null,
                0, false, request = plan.request, warmup = true, discardLiveWarmup = discardLive)
            return player
        } catch (error: Exception) {
            player.releaseMediaPlayer()
            throw error
        }
    }

    private fun key(index: Int): Key? {
        if (!enabled || VideoPlay.singleUrl) return null
        val source = VideoPlay.source as? BookSource ?: return null
        val book = VideoPlay.book ?: return null
        val chapter = VideoPlay.episodes?.getOrNull(index)?.takeUnless { it.isVolume } ?: return null
        return key(source, book, chapter, VideoPlay.durVolumeIndex, NgVideoBridge.selection())
    }

    val hasBackgroundWork: Boolean get() = preloader.hasBackgroundWork

    fun suspendBackground() = preloader.suspendBackground()

    suspend fun awaitPendingStop() = preloader.awaitPendingStop()

    fun update() {
        val nextIndex = VideoPlay.chapterInVolumeIndex + 1
        val candidate = key(nextIndex)
        val source = VideoPlay.source as? BookSource
        val book = VideoPlay.book
        val chapter = VideoPlay.episodes?.getOrNull(nextIndex)
        if (candidate == null || source == null || book == null || chapter == null) {
            clear()
            return
        }
        preloader.update(candidate, eligible = true,
            resolve = {
                val bookCopy = snapshotBook(book).apply {
                    durChapterIndex = chapter.index
                    chapterInVolumeIndex = nextIndex
                    durVolumeIndex = candidate.volume
                    durChapterTitle = chapter.title
                    durChapterPos = 0
                }
                resolve(candidate.sourceVersion, bookCopy, chapter.copy(variable = GSON.toJson(chapter.variableMap)),
                    candidate.selection)
            }, prepare = { plan -> preparePlayer(plan) })
    }

    fun tryStart(target: VideoPlaybackTarget): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            clear()
            return false
        }
        val candidate = key(VideoPlay.chapterInVolumeIndex)
        if (target !== VideoPlaybackBridge || candidate == null || VideoPlay.durChapterPos != 0) {
            clear()
            return false
        }
        val warmed = preloader.take(candidate) ?: return false
        return try {
            VideoPlay.chapter = VideoPlay.episodes?.getOrNull(VideoPlay.chapterInVolumeIndex)
            NgVideoBridge.adoptEpisode(warmed.resource)
            VideoPlaybackBridge.adoptPrepared(warmed.player, warmed.resource.request.url, warmed.resource.title)
            AppLog.put("视频预加载：已接管下一集播放器")
            true
        } catch (error: Exception) {
            warmed.player.releaseMediaPlayer()
            AppLog.put("视频预加载：接管失败，回退正常播放", error)
            false
        }
    }

    fun clear() {
        if (Looper.myLooper() == Looper.getMainLooper()) preloader.clear()
        else scope.launch { preloader.clear() }
    }
}
