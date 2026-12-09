package io.legado.app.help.video

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.AudioManager
import android.view.Surface
import android.net.ConnectivityManager
import android.os.SystemClock
import androidx.media3.common.PlaybackException
import io.legado.app.constant.AppLog
import io.legado.app.model.VideoPlay
import io.legado.app.integration.video.NgVideoBridge
import io.legado.app.integration.video.NgVideoPreload
import io.legado.features.adapter.VideoFeatures
import io.legado.features.adskip.AdSegment
import io.legado.features.adskip.AdSkipTimeline
import io.legado.features.adskip.ContentAdDetector
import io.legado.features.adskip.HlsAdBreaks
import io.legado.features.adskip.mergeAdSegments
import io.legado.features.preload.PlaybackLoadingGate
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import splitties.init.appCtx
import java.io.File

data class VideoPlaybackState(
    val title: String = "",
    val preparing: Boolean = false,
    val resolvingEpisode: Boolean = false,
    val prepared: Boolean = false,
    val playing: Boolean = false,
    val ended: Boolean = false,
    val buffering: Boolean = false,
    val position: Long = 0,
    val duration: Long = 0,
    val buffered: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val rotation: Int = 0,
    val speed: Float = 1f,
    val error: String? = null,
    val mediaRevision: Int = 0,
    val seekRevision: Int = 0,
    val networkConfirmation: Boolean = false,
    val showLoading: Boolean = false,
    val canUndoAdSkip: Boolean = false,
    val canSkipSuspectedAd: Boolean = false,
    val detectAds: Boolean = true,
    val previewAds: Boolean = true,
    val manualAdCount: Int = 0,
    val adMarkStart: Long? = null,
) {
    val aspect: Float get() = if (width > 0 && height > 0) {
        if (rotation % 180 == 0) width.toFloat() / height else height.toFloat() / width
    } else 16f / 9f
}

/** A single media session shared by the activity and the overlay, independent of composition. */
object VideoPlaybackBridge : VideoPlaybackTarget, VideoPlaybackListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(VideoPlaybackState(detectAds = detectionEnabled, previewAds = previewEnabled))
    val state = mutableState.asStateFlow()
    private val mutableOwner = MutableStateFlow<Any?>(null)
    val owner = mutableOwner.asStateFlow()
    private val completionEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val completions = completionEvents.asSharedFlow()
    private var manager = Media3VideoEngine()
    private val loadingGate = PlaybackLoadingGate()
    init {
        scope.launch {
            state.map { it.mediaRevision to ((it.preparing || it.buffering) && it.error == null) }
                .distinctUntilChanged().collectLatest { (_, waiting) ->
                    loadingGate.reset()
                    mutableState.update { it.copy(showLoading = loadingGate.update(waiting, SystemClock.elapsedRealtime())) }
                    if (waiting) {
                        delay(500)
                        mutableState.update { it.copy(showLoading = loadingGate.update(true, SystemClock.elapsedRealtime())) }
                    }
                }
        }
    }
    private val audio by lazy { appCtx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val focus = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            scope.launch {
                onVideoPause()
                if (change == AudioManager.AUDIOFOCUS_LOSS) {
                    seekOnStart = state.value.position
                    ticker?.cancel()
                    recovery.restarted()
                    resetAdTimeline()
                    manager.releaseMediaPlayer()
                    mutableState.update { it.copy(prepared = false, preparing = false, buffering = false) }
                }
            }
        }
    }
    override var seekOnStart = 0L
    override var mapHeadData: Map<String, String>? = null
    private var url: String? = null
    private var cachePath: File? = null
    private var cache = false
    private val lease = VideoOutputLease<Surface>()
    private var outputWidth = 0
    private var outputHeight = 0
    private var ticker: Job? = null
    private val framePreview = VideoFramePreview(scope)
    internal val framePreviewState = framePreview.state
    private var dimensionFallback: Job? = null
    private var hasPlaybackPosition = false
    private var dimensionsForEnhancementRestart: Triple<Int, Int, Int>? = null
    private var playWhenReady = true
    private var selectedSpeed = 1f
    private val connectivity get() = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var networkRetry: Job? = null
    private val recovery = VideoFeatures.Recovery()
    private val adPreferences get() = appCtx.getSharedPreferences("video_ad_skip", Context.MODE_PRIVATE)
    private val detectionEnabled get() = adPreferences.getBoolean("detect_hls", true)
    private val previewEnabled get() = adPreferences.getBoolean("preview_content", true)
    private val adPreview = VideoAdPreview()
    private val adTemplates by lazy { AdAudioTemplates(adPreferences) }
    private var previewJob: Job? = null
    private var openingAudioScanned = false
    private var openingAudioRetryAt = 0L
    private var previewDuringBuffering = false
    private var adLearningJob: Job? = null
    private var previewIdentity: Any? = null
    private var previewCoveredUntil = 0L
    private var previewNextAttempt = 0L
    private var previewAudioOnly = false
    private var previewMatches = emptyList<AdSegment>()
    private var previewSuspicions = emptyList<AdSegment>()
    private var previewAudio = emptyMap<Long, Int>()
    private var previewPictures = emptyList<ContentAdDetector.Picture>()
    private var contentSkipUndone = false
    private val adTimeline = AdSkipTimeline()
    private var manualAds = emptyList<AdSegment>()
    private var detectedAds = HlsAdBreaks()
    private val skippedSuspicions = mutableSetOf<AdSegment>()
    private var suspectedAd: AdSegment? = null
    private var frameAds = emptyList<AdSegment>()
    private val frameAdScanner = VideoFrameAdScanner()
    private var captureAdFrame: (() -> Bitmap?)? = null
    private var adSkipUndo: Long? = null
    private var adSkipNotice: Job? = null

    internal fun attach(owner: Any, surface: Surface, width: Int, height: Int, captureFrame: () -> Bitmap?) {
        lease.attach(owner, surface)
        captureAdFrame = captureFrame
        frameAdScanner.reset()
        outputWidth = width
        outputHeight = height
        manager.setDisplay(surface, width, height)
        // A paused decoder needs to render its current frame into the new texture.
        if (state.value.prepared && !state.value.playing) {
            manager.seekTo(state.value.position.coerceAtMost((state.value.duration - 1).coerceAtLeast(0)))
        }
        mutableOwner.value = owner
    }

    internal fun attachFramePreview(revision: Int, surface: Surface) {
        framePreview.attach(revision, surface, manager::createFramePreviewPlayer)
    }

    internal fun captureFramePreview(surface: Surface, capture: () -> Bitmap?) {
        framePreview.onTextureUpdated(surface, capture)
    }

    internal fun detachFramePreview(surface: Surface) {
        framePreview.detach(surface)
    }

    internal fun beginFramePreview(revision: Int, position: Long, tolerance: Long) {
        val current = state.value
        if (current.mediaRevision != revision || !current.prepared || current.resolvingEpisode ||
            current.error != null || current.duration <= 0 || manager.isLive || !manager.canSeek
        ) return
        framePreview.begin(revision, position.coerceIn(0, current.duration - 1), tolerance)
    }

    internal fun updateFramePreview(revision: Int, position: Long) {
        val current = state.value
        if (current.mediaRevision != revision || current.duration <= 0) return
        framePreview.move(revision, position.coerceIn(0, current.duration - 1))
    }

    internal fun finishFrameScrub(revision: Int, position: Long, keepPreview: Boolean = true) {
        val current = state.value
        if (current.mediaRevision != revision || !current.prepared || current.resolvingEpisode ||
            current.error != null || current.duration <= 0 || !manager.canSeek
        ) {
            cancelFramePreview()
            return
        }
        val target = position.coerceIn(0, current.duration)
        if (keepPreview) framePreview.finish(target) else cancelFramePreview()
        seekTo(target, exact = !manager.isLive)
    }

    internal fun cancelFramePreview() = framePreview.cancel()

    fun resize(owner: Any, surface: Surface, width: Int, height: Int) {
        if (lease.owner !== owner || lease.output !== surface) return
        outputWidth = width
        outputHeight = height
        manager.setDisplay(surface, width, height)
    }

    fun detach(owner: Any, surface: Surface) {
        if (lease.detach(owner, surface)) {
            previewJob?.cancel()
            captureAdFrame = null
            frameAdScanner.reset()
            manager.setDisplay(null)
        }
    }

    override fun loading() {
        NgVideoPreload.clear()
        onVideoPause()
        recovery.reset()
        ticker?.cancel()
        networkRetry?.cancel()
        // A failed new source must never resume the previous source's resolved URL.
        url = null
        resetAdTimeline()
        hasPlaybackPosition = false
        manager.releaseMediaPlayer()
        mutableState.update { it.copy(preparing = true, resolvingEpisode = false, prepared = false, ended = false, position = seekOnStart,
            duration = 0, buffering = false, error = null, networkConfirmation = false) }
    }

    fun onEpisodeResolving() {
        cancelFramePreview()
        mutableState.update { it.copy(resolvingEpisode = true) }
    }

    fun cancelEpisodeResolution() {
        if (!state.value.resolvingEpisode) return
        VideoPlay.stopLoading(byUser = true)
        loadError("已停止解析")
    }

    override fun loadError(message: String) {
        cancelFramePreview()
        ticker?.cancel()
        networkRetry?.cancel()
        dimensionsForEnhancementRestart = null
        mutableState.update { it.copy(preparing = false, resolvingEpisode = false, error = message) }
    }

    fun preserveVideoDimensionsForEnhancementRestart() {
        val current = state.value
        dimensionsForEnhancementRestart = if (current.width > 0 && current.height > 0) {
            Triple(current.width, current.height, current.rotation)
        } else null
    }

    override fun setUp(url: String?, cache: Boolean, cachePath: File?, title: String?): Boolean {
        recovery.reset()
        networkRetry?.cancel()
        ticker?.cancel()
        dimensionFallback?.cancel()
        hasPlaybackPosition = false
        manager.releaseMediaPlayer()
        this.url = url
        resetAdTimeline()
        this.cache = cache
        this.cachePath = cachePath
        val dimensions = dimensionsForEnhancementRestart.also { dimensionsForEnhancementRestart = null }
        mutableState.value = VideoPlaybackState(title = title.orEmpty(), speed = selectedSpeed,
            position = seekOnStart, width = dimensions?.first ?: 0, height = dimensions?.second ?: 0,
            rotation = dimensions?.third ?: 0, mediaRevision = state.value.mediaRevision + 1, detectAds = detectionEnabled, previewAds = previewEnabled)
        if (!url.isNullOrBlank()) fetchVideoDimensions(url, mapHeadData.orEmpty(), state.value.mediaRevision)
        return !url.isNullOrBlank()
    }

    private fun fetchVideoDimensions(url: String, headers: Map<String, String>, revision: Int) {
        dimensionFallback = scope.launch(Dispatchers.IO) {
            delay(1500)
            if (state.value.mediaRevision != revision || state.value.width > 0 && state.value.height > 0) return@launch
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(url, headers)
                val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 0
                val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 0
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                    ?.toIntOrNull()?.let { ((it % 360) + 360) % 360 } ?: 0
                if (width <= 0 || height <= 0) return@launch
                withContext(Dispatchers.Main.immediate) {
                    mutableState.update { current ->
                        if (current.mediaRevision != revision || current.width > 0 && current.height > 0) {
                            current
                        } else {
                            current.copy(width = width, height = height, rotation = rotation)
                        }
                    }
                    if (state.value.mediaRevision == revision && state.value.width > 0 && state.value.height > 0) {
                        VideoPlay.isPortraitVideo = state.value.aspect < 1f / 1.2f
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Decoder callbacks remain the primary source when metadata probing is unavailable.
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun startPlayLogic() {
        val url = url ?: return
        resetAdTimeline()
        playWhenReady = true
        recovery.restarted()
        ticker?.cancel()
        networkRetry?.cancel()
        manager.setListener(this)
        audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        mutableState.update { it.copy(preparing = true, error = null) }
        try {
            manager.prepare(url, mapHeadData, false, selectedSpeed, cache, cachePath, seekOnStart, playWhenReady)
            startTicker()
        } catch (error: Exception) {
            manager.releaseMediaPlayer()
            loadError("播放器初始化失败：${error.localizedMessage.orEmpty()}")
        }
    }

    override fun onPrepared() {
        // Output, bookmark and playWhenReady are supplied before prepare. A READY
        // callback must not bind the output or trigger another startup seek.
        seekOnStart = 0
        hasPlaybackPosition = true
        onVideoSizeChanged(state.value.rotation)
        mutableState.update { it.copy(preparing = false, prepared = true, playing = playWhenReady, ended = false,
            duration = manager.duration.coerceAtLeast(0), error = null) }
    }

    @Suppress("DEPRECATION")
    internal fun adoptPrepared(prepared: Media3VideoEngine, address: String, title: String) {
        ticker?.cancel()
        networkRetry?.cancel()
        dimensionFallback?.cancel()
        recovery.reset()
        manager.setListener(null)
        manager.pause()
        manager.setDisplay(null)
        manager.releaseMediaPlayer()
        manager = prepared
        url = address
        cache = true
        cachePath = null
        seekOnStart = 0
        playWhenReady = VideoPlay.autoPlay
        hasPlaybackPosition = prepared.ready
        resetAdTimeline()
        mutableState.value = VideoPlaybackState(title = title, preparing = !prepared.ready,
            position = 0, speed = selectedSpeed, mediaRevision = state.value.mediaRevision + 1, detectAds = detectionEnabled, previewAds = previewEnabled)
        prepared.setDisplay(lease.output, outputWidth, outputHeight)
        if (playWhenReady) audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        prepared.activate(this, selectedSpeed, playWhenReady)
        onTimelineChanged()
        startTicker()
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                if (previewIdentity != null && previewIdentity != manager.adPreviewMedia()?.identity) clearAdPreview()
                if (!maybeSkipAd()) {
                    inspectAdFrame()
                    inspectUpcomingAds()
                }
                // Reattaching a completed video seeks just before its end to paint the last frame.
                // That decoder position must not turn a completed session into a paused one.
                mutableState.update { if (it.ended || !it.prepared) it else it.copy(position = manager.currentPosition.coerceAtLeast(0),
                    duration = manager.duration.coerceAtLeast(0), buffered = manager.bufferedPercentage) }
                val current = state.value
                NgVideoPreload.update(manager.isPlaying, current.preparing || current.buffering,
                    current.duration, current.position, manager.bufferedPosition, manager.isLive)
                if (!current.ended && recovery.stalled(SystemClock.elapsedRealtime(), current.position,
                        manager.bufferedPosition, current.preparing || current.buffering,
                        manager.isPlaying, playWhenReady)) {
                    if (!recoverPlayback("缓冲超时")) failPlayback("视频缓冲超时，请重试或切换线路")
                    return@launch
                }
                delay(500)
            }
        }
    }

    fun toggle() {
        if (state.value.playing) onVideoPause()
        else if (!state.value.prepared && url?.startsWith("http", true) == true &&
            !isWifiConnected()) {
            mutableState.update { it.copy(networkConfirmation = true) }
        } else onVideoResume()
    }
    fun confirmNetwork(play: Boolean) {
        mutableState.update { it.copy(networkConfirmation = false) }
        if (play) onVideoResume()
    }
    override fun onVideoPause() {
        previewJob?.cancel()
        frameAdScanner.reset()
        NgVideoPreload.clear()
        playWhenReady = false
        val pendingRetry = networkRetry?.isActive == true
        networkRetry?.cancel()
        recovery.restarted()
        manager.pause()
        mutableState.update { it.copy(playing = false,
            preparing = if (pendingRetry) false else it.preparing,
            buffering = if (pendingRetry) false else it.buffering) }
    }
    override fun onVideoResume() = onVideoResume(false)
    override fun onVideoResume(seek: Boolean) {
        playWhenReady = true
        if (state.value.error != null) recovery.reset()
        recovery.restarted()
        if (state.value.ended || state.value.duration > 0 && state.value.position >= state.value.duration) {
            adTimeline.reset()
            skippedSuspicions.clear()
            seekTo(0)
        }
        if (!state.value.prepared) {
            if (url == null && state.value.error != null) {
                retry()
                return
            }
            startPlayLogic()
            return
        }
        @Suppress("DEPRECATION")
        audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        manager.start()
        mutableState.update { it.copy(playing = true) }
    }
    fun seekTo(position: Long) {
        cancelFramePreview()
        seekTo(position, exact = false)
    }

    private fun seekTo(position: Long, exact: Boolean) {
        previewJob?.cancel()
        frameAdScanner.reset()
        clearAdSkipNotice()
        setSuspectedAd(null)
        recovery.restarted()
        val target = if (state.value.duration > 0) position.coerceIn(0, state.value.duration) else position.coerceAtLeast(0)
        if (state.value.prepared) manager.seekTo(target, exact) else seekOnStart = target
        mutableState.update { it.copy(position = target, ended = false, seekRevision = it.seekRevision + 1) }
    }

    private fun resetAdTimeline() {
        adLearningJob?.cancel()
        framePreview.clear()
        clearAdPreview()
        openingAudioScanned = false
        openingAudioRetryAt = 0L
        contentSkipUndone = false
        clearAdSkipNotice()
        frameAdScanner.reset()
        manualAds = emptyList()
        frameAds = emptyList()
        detectedAds = HlsAdBreaks()
        skippedSuspicions.clear()
        suspectedAd = null
        rebuildAdTimeline()
        adTimeline.reset()
        mutableState.update { it.copy(manualAdCount = 0, adMarkStart = null, canSkipSuspectedAd = false) }
    }

    private fun rebuildAdTimeline() {
        adTimeline.replace(manualAds + detectedAds.confirmed + frameAds + previewMatches)
    }

    override fun onTimelineChanged() {
        if (previewIdentity != null && previewIdentity != manager.adPreviewMedia()?.identity) clearAdPreview()
        val result = if (detectionEnabled && !url.isNullOrBlank()) manager.detectHlsAds() else HlsAdBreaks()
        if (result != detectedAds) {
            detectedAds = result
            rebuildAdTimeline()
            setSuspectedAd(null)
        }
        inspectOpeningAudio()
    }

    fun setAdDetection(enabled: Boolean) {
        adPreferences.edit().putBoolean("detect_hls", enabled).apply()
        mutableState.update { it.copy(detectAds = enabled) }
        if (!enabled) {
            adLearningJob?.cancel()
            clearAdPreview()
            frameAdScanner.reset()
            frameAds = emptyList()
            rebuildAdTimeline()
        }
        onTimelineChanged()
    }

    fun setAdPreview(enabled: Boolean) {
        adPreferences.edit().putBoolean("preview_content", enabled).apply()
        mutableState.update { it.copy(previewAds = enabled) }
        if (!enabled) {
            adLearningJob?.cancel()
            clearAdPreview()
        }
    }

    fun clearLearnedAds() {
        adLearningJob?.cancel()
        adTemplates.clear()
        clearAdPreview()
    }

    private fun clearAdPreview() {
        previewJob?.cancel()
        previewIdentity = null
        previewCoveredUntil = 0L
        previewNextAttempt = 0L
        previewAudioOnly = false
        previewMatches = emptyList()
        previewSuspicions = emptyList()
        previewAudio = emptyMap()
        previewPictures = emptyList()
        rebuildAdTimeline()
        setSuspectedAd(null)
    }

    private fun inspectUpcomingAds() {
        if (!state.value.previewAds || !canInspectAdFrame() ||
            previewJob?.isActive == true || adLearningJob?.isActive == true) return
        if (inspectOpeningAudio() || captureAdFrame == null) return
        val templates = adTemplates.read()
        val position = manager.currentPosition
        val now = SystemClock.elapsedRealtime()
        val duration = manager.duration
        val buffered = manager.bufferedPosition
        if (now < previewNextAttempt || buffered - position < 12_000 || duration - position < 8_000) return
        val media = manager.adPreviewMedia() ?: return
        if (position > previewCoveredUntil || previewCoveredUntil - position > 55_000 || previewIdentity != media.identity) {
            clearAdPreview()
            previewCoveredUntil = position
            previewIdentity = media.identity
        }
        if (previewCoveredUntil - position >= 16_000) return
        val start = if (previewAudio.isEmpty()) position else maxOf(position, previewCoveredUntil - 2_000)
        val end = minOf(start + 24_000, buffered, duration)
        if (end - start < 8_000 || end <= previewCoveredUntil + 2_000) return
        val window = AdSegment(start, end)
        val session = manager
        previewNextAttempt = now + 5_000
        previewDuringBuffering = false
        previewJob = scope.launch {
            val picture = if (previewAudioOnly) null else withTimeoutOrNull(15_000) {
                adPreview.scan(media, window, picture = true)
            }
            if (picture == null && templates.isNotEmpty()) previewAudioOnly = true
            val samples = picture ?: if (previewAudioOnly && manager.bufferedPosition - manager.currentPosition >= 10_000) {
                withTimeoutOrNull(12_000) { adPreview.scan(media, window, picture = false) }
            } else null
            if (!isActive || manager !== session || manager.adPreviewMedia()?.identity != media.identity) return@launch
            if (samples == null) {
                previewNextAttempt = SystemClock.elapsedRealtime() + 45_000
                return@launch
            }
            val oldest = (manager.currentPosition - ContentAdDetector.MAX_AD_MS - 2_000).coerceAtLeast(0)
            val audio = (previewAudio + samples.audio).filterKeys { it >= oldest }
            val pictures = (previewPictures + samples.pictures).filter { it.positionMs >= oldest }
                .distinctBy { it.positionMs / 240 }.sortedBy { it.positionMs }
            val (matches, candidates) = withContext(Dispatchers.Default) {
                ContentAdDetector.match(templates, audio) to ContentAdDetector.suggest(pictures, audio)
            }
            if (manager !== session || manager.adPreviewMedia()?.identity != media.identity) return@launch
            previewCoveredUntil = end
            previewAudio = audio
            previewPictures = pictures
            previewMatches = if (contentSkipUndone) emptyList() else mergeAdSegments(
                previewMatches.filter { it.endMs >= oldest } + matches,
            )
            previewSuspicions = candidates.filter { candidate -> previewMatches.none {
                it.startMs < candidate.endMs && candidate.startMs < it.endMs
            } }
            rebuildAdTimeline()
        }
    }

    private fun inspectOpeningAudio(): Boolean {
        val current = state.value
        if (openingAudioScanned || contentSkipUndone || !playWhenReady || url.isNullOrBlank() ||
            !current.detectAds || !current.previewAds || current.adMarkStart != null ||
            previewJob?.isActive == true || adLearningJob?.isActive == true ||
            SystemClock.elapsedRealtime() < openingAudioRetryAt) return false
        val templates = adTemplates.read()
        if (templates.isEmpty()) return false
        val media = manager.adPreviewMedia() ?: return false
        val longest = templates.maxOf { it.size } * ContentAdDetector.AUDIO_STEP_MS
        val end = minOf(longest + 3_000, ContentAdDetector.MAX_AD_MS, manager.duration)
        if (manager.currentPosition >= end) {
            openingAudioScanned = true
            return false
        }
        val session = manager
        openingAudioScanned = true
        previewIdentity = media.identity
        previewDuringBuffering = true
        previewJob = scope.launch {
            val window = AdSegment(0, end)
            val samples = withTimeoutOrNull(30_000) {
                adPreview.scanOpeningAudio(media, window, templates)
            }
            if (samples == null) {
                openingAudioScanned = false
                openingAudioRetryAt = SystemClock.elapsedRealtime() + 45_000
                return@launch
            }
            if (manager !== session || manager.adPreviewMedia()?.identity != media.identity) return@launch
            previewCoveredUntil = samples.audio.keys.last()
            previewAudio = samples.audio
            previewMatches = mergeAdSegments(previewMatches + samples.matches)
            rebuildAdTimeline()
            if (samples.matches.isNotEmpty()) maybeSkipAd()
        }
        return true
    }

    private fun learnAdAudio(segment: AdSegment): String {
        adLearningJob?.cancel()
        val marked = "已标记广告位置，本次播放将跳过"
        if (!state.value.detectAds || !state.value.previewAds) {
            return "$marked。开启预扫内嵌广告后可学习声音"
        }
        val length = segment.endMs - segment.startMs
        if (length !in 5_000..ContentAdDetector.MAX_AD_MS) {
            return "$marked。声音学习支持 5–45 秒的片段"
        }
        val media = manager.adPreviewMedia() ?: return "$marked。此片源暂不支持声音学习"
        if (previewIdentity == media.identity) {
            val cached = ContentAdDetector.learn(segment, previewAudio)
            if (cached != null) {
                adTemplates.add(cached)
                return "$marked，已保存广告声音样本"
            }
        }
        previewJob?.cancel()
        val window = AdSegment((segment.startMs - 500).coerceAtLeast(0), minOf(manager.duration, segment.endMs + 500))
        val session = manager
        adLearningJob = scope.launch {
            val samples = try {
                withTimeout(60_000) { adPreview.scan(media, window, picture = false) }
            } catch (_: TimeoutCancellationException) {
                AppLog.put("广告声音学习超时，样本未保存", toast = true)
                return@launch
            }
            if (manager !== session || manager.adPreviewMedia()?.identity != media.identity) {
                AppLog.put("片源已变化，广告声音样本未保存", toast = true)
                return@launch
            }
            val template = samples?.let { ContentAdDetector.learn(segment, it.audio) }
            when {
                samples == null -> AppLog.put("未能读取完整的广告音频，样本未保存", toast = true)
                template == null -> AppLog.put("广告音频缺少足够的声音特征，样本未保存", toast = true)
                else -> {
                    adTemplates.add(template)
                    AppLog.put("已保存广告声音样本，后续播放可自动匹配", toast = true)
                }
            }
        }
        return "$marked。正在学习广告声音"
    }

    private fun inspectAdFrame() {
        val capture = captureAdFrame ?: return
        if (!frameAdScanner.readyForSample() || !canInspectAdFrame()) return
        val position = manager.currentPosition
        val duration = manager.duration
        if (frameAds.any { position >= it.startMs && position < it.endMs }) return
        frameAdScanner.inspect(position, duration, capture) { segment ->
            if (!canInspectAdFrame() || manager.currentPosition !in segment.startMs until segment.endMs) return@inspect
            frameAds = mergeAdSegments(frameAds + segment)
            rebuildAdTimeline()
        }
    }

    private fun canInspectAdFrame(): Boolean {
        val current = state.value
        return current.detectAds && !url.isNullOrBlank() && current.prepared && !current.preparing &&
            current.adMarkStart == null && manager.isPlaying && manager.canSeek && !manager.isLive && manager.duration > 0
    }

    fun markAdBoundary(): String {
        if (url.isNullOrBlank()) return "请先打开要标记的视频"
        val duration = manager.duration
        if (!state.value.prepared || !manager.canSeek || manager.isLive || duration <= 0) return "仅可标记已加载的点播视频"
        val position = manager.currentPosition.coerceIn(0, duration)
        val start = state.value.adMarkStart
        if (start == null) {
            previewJob?.cancel()
            frameAdScanner.reset()
            mutableState.update { it.copy(adMarkStart = position) }
            return "已标记广告开始，拖动进度条后再标记结束"
        }
        if (position <= start) return "广告结束时间必须晚于开始时间"
        if (start == 0L && position == duration) return "请选择广告片段范围"
        val segments = mergeAdSegments(manualAds + AdSegment(start, position))
        manualAds = segments
        rebuildAdTimeline()
        mutableState.update { it.copy(adMarkStart = null, manualAdCount = segments.size) }
        return learnAdAudio(AdSegment(start, position))
    }

    fun cancelAdMark() {
        mutableState.update { it.copy(adMarkStart = null) }
    }

    fun removeManualAds() {
        manualAds = emptyList()
        rebuildAdTimeline()
        mutableState.update { it.copy(adMarkStart = null, manualAdCount = 0) }
    }

    private fun maybeSkipAd(): Boolean {
        if (!state.value.prepared || !manager.canSeek || manager.isLive || manager.duration <= 0) {
            setSuspectedAd(null)
            return false
        }
        val position = manager.currentPosition
        if (manager.isPlaying && state.value.adMarkStart == null) {
            val segment = adTimeline.segmentAt(position)
            if (segment != null) {
                skipAd(segment, position)
                return true
            }
        }
        val candidate = (detectedAds.suspected + previewSuspicions).firstOrNull {
            state.value.adMarkStart == null && position >= it.startMs && position < it.endMs && it !in skippedSuspicions
        }
        setSuspectedAd(candidate)
        return false
    }

    private fun setSuspectedAd(segment: AdSegment?) {
        if (segment == suspectedAd) return
        suspectedAd = segment
        mutableState.update { it.copy(canSkipSuspectedAd = segment != null) }
    }

    fun skipSuspectedAd() {
        val segment = suspectedAd ?: return
        val position = manager.currentPosition
        if (position < segment.startMs || position >= segment.endMs) return
        skippedSuspicions += segment
        skipAd(segment, position)
    }

    private fun skipAd(segment: AdSegment, position: Long) {
        val target = segment.endMs.coerceAtMost(manager.duration)
        if (target <= position) return
        setSuspectedAd(null)
        seekTo(target, exact = true)
        adSkipUndo = position
        mutableState.update { it.copy(canUndoAdSkip = true) }
        adSkipNotice = scope.launch {
            delay(5_000)
            adSkipUndo = null
            mutableState.update { it.copy(canUndoAdSkip = false) }
        }
    }

    fun undoAdSkip() {
        val position = adSkipUndo ?: return
        if (previewMatches.any { position in it.startMs until it.endMs }) {
            contentSkipUndone = true
            previewMatches = emptyList()
            rebuildAdTimeline()
        }
        seekTo(position, exact = true)
    }

    private fun clearAdSkipNotice() {
        adSkipNotice?.cancel()
        adSkipNotice = null
        adSkipUndo = null
        mutableState.update { it.copy(canUndoAdSkip = false) }
    }

    fun speed(value: Float, temporary: Boolean = false) {
        if (!temporary) selectedSpeed = value
        manager.setSpeed(value, true)
        mutableState.update { it.copy(speed = value) }
    }
    fun restoreSpeed() = speed(selectedSpeed)
    fun next(offset: Int) = VideoPlay.upDurIndex(offset, this)
    fun retry() = VideoPlay.startPlay(this)

    override fun onAutoCompletion() {
        mutableState.update { it.copy(playing = false, buffering = false, ended = true, position = it.duration) }
        VideoPlay.saveRead()
        if (!next(1)) {
            onVideoPause()
            completionEvents.tryEmit(Unit)
        }
    }
    override fun onCompletion() {
        previewJob?.cancel()
        frameAdScanner.reset()
        playWhenReady = false
        ticker?.cancel()
        networkRetry?.cancel()
        manager.setListener(null)
    }
    override fun onBufferingUpdate(percent: Int) { mutableState.update { it.copy(buffered = percent) } }
    override fun onSeekComplete() { mutableState.update { it.copy(seekRevision = it.seekRevision + 1) } }
    override fun onError(what: Int, extra: Int) {
        val recoverable = what == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
            what == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            what == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            what == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
            what == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
        if (recoverable && recoverPlayback("网络错误 $what")) return
        failPlayback("播放失败 ($what / $extra)，请重试或切换线路")
    }

    private fun saveRecoveryPosition() {
        seekOnStart = if (state.value.prepared) manager.currentPosition.coerceAtLeast(0) else state.value.position
        if (hasPlaybackPosition) VideoPlay.saveRead(seekOnStart.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
    }

    private fun recoverPlayback(reason: String): Boolean {
        val currentUrl = url ?: return false
        if (!playWhenReady) return false
        val attempt = recovery.nextAttempt() ?: return false
        NgVideoPreload.clear()
        saveRecoveryPosition()
        ticker?.cancel()
        networkRetry?.cancel()
        resetAdTimeline()
        manager.releaseMediaPlayer()
        val revision = state.value.mediaRevision
        mutableState.update { it.copy(preparing = true, prepared = false, playing = false, buffering = false,
            position = seekOnStart, buffered = 0, error = null) }
        AppLog.put("视频播放：$reason，保留进度自动重连 ($attempt/2)")
        networkRetry = scope.launch {
            delay(attempt * 750L)
            if (playWhenReady && url == currentUrl && state.value.mediaRevision == revision) {
                networkRetry = null
                startPlayLogic()
            }
        }
        return true
    }

    private fun failPlayback(message: String) {
        NgVideoPreload.clear()
        saveRecoveryPosition()
        ticker?.cancel()
        networkRetry?.cancel()
        resetAdTimeline()
        manager.releaseMediaPlayer()
        playWhenReady = false
        mutableState.update { it.copy(preparing = false, prepared = false, playing = false, buffering = false,
            position = seekOnStart, error = message) }
        AppLog.put("视频播放：$message")
    }
    override fun onInfo(what: Int, extra: Int) {
        when (what) {
            701 -> {
                if (!previewDuringBuffering) previewJob?.cancel()
                mutableState.update { it.copy(buffering = true) }
            }
            702 -> mutableState.update { it.copy(buffering = false) }
            10001 -> mutableState.update { it.copy(rotation = extra) }
        }
    }
    override fun onRenderedFirstFrame() {
        framePreview.mainFrameRendered()
    }

    override fun onVideoSizeChanged(rotationDegrees: Int) {
        val sarNum = manager.videoSarNum.coerceAtLeast(1)
        val sarDen = manager.videoSarDen.coerceAtLeast(1)
        val width = (manager.currentVideoWidth.toLong() * sarNum / sarDen).toInt()
        val height = manager.currentVideoHeight
        if (width <= 0 || height <= 0) return
        mutableState.update { it.copy(width = width, height = height, rotation = rotationDegrees) }
        VideoPlay.isPortraitVideo = state.value.aspect < 1f / 1.2f
    }
    override fun onBackFullscreen() = Unit

    @Suppress("DEPRECATION")
    private fun isWifiConnected(): Boolean =
        connectivity.activeNetworkInfo?.type == ConnectivityManager.TYPE_WIFI

    fun releasePlayer() {
        NgVideoPreload.clear()
        dimensionsForEnhancementRestart = null
        playWhenReady = false
        recovery.reset()
        ticker?.cancel()
        networkRetry?.cancel()
        dimensionFallback?.cancel()
        resetAdTimeline()
        manager.setListener(null)
        manager.setDisplay(null)
        manager.releaseMediaPlayer()
    }

    @Suppress("DEPRECATION")
    fun release(owner: Any) {
        if (!lease.release(owner)) return
        captureAdFrame = null
        framePreview.clear()
        // Until the decoder is prepared, UI position can still be a loading placeholder.
        // Keep the book/RSS/cache bookmark, including when source resolution failed.
        if (hasPlaybackPosition) VideoPlay.saveRead(state.value.position.toInt())
        VideoPlay.stopLoading()
        ticker?.cancel()
        networkRetry?.cancel()
        audio.abandonAudioFocus(focus)
        manager.setDisplay(null)
        mutableOwner.value = null
        VideoPlay.releaseAllVideos()
        url = null
        selectedSpeed = 1f
        hasPlaybackPosition = false
        mutableState.value = VideoPlaybackState(detectAds = detectionEnabled, previewAds = previewEnabled)
    }
}
