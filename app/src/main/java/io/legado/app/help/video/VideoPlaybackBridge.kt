package io.legado.app.help.video

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.AudioManager
import android.view.Surface
import android.net.ConnectivityManager
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import io.legado.app.constant.AppLog
import io.legado.app.help.config.AppConfig
import io.legado.app.help.exoplayer.VideoDiskCache
import io.legado.app.help.http.okHttpClient
import io.legado.app.model.VideoPlay
import io.legado.app.integration.video.NgVideoBridge
import io.legado.app.integration.video.NgVideoPreload
import io.legado.features.adapter.VideoFeatures
import io.legado.features.adskip.AdSegment
import io.legado.features.adskip.AdSkipTimeline
import io.legado.features.adskip.ContentAdDetector
import io.legado.features.adskip.HlsAdBreaks
import io.legado.features.adskip.mergeAdSegments
import io.legado.features.preload.AdPreviewPolicy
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
import java.io.IOException
import java.util.IdentityHashMap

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
    private var cacheFillJob: Job? = null
    private var cacheFillTransfer: VideoDiskCache.FillTransfer? = null
    private var cacheFillNextAt = 0L
    private var cacheFillFailures = 0
    private var cacheFillHlsIndex = 0
    private val cacheFillWorker = Dispatchers.IO.limitedParallelism(1)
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
    private var adPerformance: VideoAdPerformance? = null
    private val adPreview = VideoAdPreview { adPerformance }
    private val adTemplates by lazy { AdAudioTemplates(adPreferences) }
    private var previewJob: Job? = null
    private var openingAudioScanned = false
    private var openingAudioRetryAt = 0L
    private var firstFrameRendered = false
    private var stablePlaybackSince: Long? = null
    private var adLearningJob: Job? = null
    private var adLearningScanning = false
    private var previewIdentity: Any? = null
    private var previewCoveredUntil = 0L
    private var previewNextAttempt = 0L
    private var previewAudioOnly = false
    private var previewMatches = emptyList<AdSegment>()
    private var previewSuspicions = emptyList<AdSegment>()
    private var previewAudio = emptyMap<Long, Int>()
    private var previewPictures = emptyList<ContentAdDetector.Picture>()
    private var playbackPictures = emptyList<ContentAdDetector.Picture>()
    private var playbackMatches = emptyList<AdSegment>()
    private var playbackSuspicions = emptyList<AdSegment>()
    private var analyzedPictures = emptyList<ContentAdDetector.Picture>()
    private var playbackMatchJob: Job? = null
    private var playbackAudioVersion = -1L
    private var playbackMatchAt = 0L
    private var contentSkipUndone = false
    private val adTimeline = AdSkipTimeline()
    private var manualAds = emptyList<AdSegment>()
    private var hlsAdPlaylist: HlsMediaPlaylist? = null
    private var hlsAdSession: Any? = null
    private val hlsAdResults = IdentityHashMap<HlsMediaPlaylist, HlsAdBreaks>()
    private var hlsAdJob: Job? = null
    private var detectedAds = HlsAdBreaks()
    private val skippedSuspicions = mutableSetOf<AdSegment>()
    private var suspectedAd: AdSegment? = null
    private var frameAds = emptyList<AdSegment>()
    private val frameAdScanner = VideoFrameAdScanner()
    private var captureThumbnail: (() -> Bitmap?)? = null
    private var captureAdFrame: ((Int) -> Bitmap?)? = null
    private var adFrameVisible: (() -> Boolean)? = null
    private var adSkipUndo: Long? = null
    private var adSkipNotice: Job? = null

    internal fun attach(
        owner: Any, surface: Surface, width: Int, height: Int,
        isFrameVisible: () -> Boolean, capturePreview: () -> Bitmap?, captureFrame: (Int) -> Bitmap?,
    ) {
        lease.attach(owner, surface)
        captureThumbnail = capturePreview
        captureAdFrame = captureFrame
        adFrameVisible = isFrameVisible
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

    internal fun beginFramePreview(revision: Int, position: Long) {
        val current = state.value
        if (current.mediaRevision != revision || !current.prepared || current.resolvingEpisode ||
            current.error != null || current.duration <= 0 || manager.isLive || !manager.canSeek
        ) return
        interruptBackgroundVideo()
        frameAdScanner.reset()
        framePreview.begin(revision, position.coerceIn(0, current.duration - 1))
    }

    internal fun updateFramePreview(revision: Int, position: Long) {
        val current = state.value
        if (current.mediaRevision != revision || current.duration <= 0) return
        framePreview.move(revision, position.coerceIn(0, current.duration - 1))
    }

    internal fun finishFrameScrub(revision: Int, position: Long) {
        val current = state.value
        if (current.mediaRevision != revision || !current.prepared || current.resolvingEpisode ||
            current.error != null || current.duration <= 0 || !manager.canSeek
        ) {
            cancelFramePreview(revision)
            return
        }
        val target = position.coerceIn(0, current.duration)
        cancelFramePreview(revision)
        seekTo(target, exact = !manager.isLive)
    }

    internal fun cancelFramePreview(revision: Int? = null) = framePreview.cancel(revision)

    fun resize(owner: Any, surface: Surface, width: Int, height: Int) {
        if (lease.owner !== owner || lease.output !== surface) return
        outputWidth = width
        outputHeight = height
        manager.setDisplay(surface, width, height)
    }

    fun detach(owner: Any, surface: Surface) {
        if (lease.detach(owner, surface)) {
            interruptBackgroundVideo()
            captureThumbnail = null
            captureAdFrame = null
            adFrameVisible = null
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
        interruptBackgroundVideo()
        cancelFramePreview()
        mutableState.update { it.copy(resolvingEpisode = true) }
    }

    fun cancelEpisodeResolution() {
        if (!state.value.resolvingEpisode) return
        VideoPlay.stopLoading(byUser = true)
        loadError("已停止解析")
    }

    override fun loadError(message: String) {
        finishAdPerformance()
        stopCacheFill()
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
        finishAdPerformance()
        manager.releaseMediaPlayer()
        this.url = url
        resetAdTimeline()
        this.cache = cache
        this.cachePath = cachePath
        val dimensions = dimensionsForEnhancementRestart.also { dimensionsForEnhancementRestart = null }
        mutableState.value = VideoPlaybackState(title = title.orEmpty(), speed = selectedSpeed,
            position = seekOnStart, width = dimensions?.first ?: 0, height = dimensions?.second ?: 0,
            rotation = dimensions?.third ?: 0, mediaRevision = state.value.mediaRevision + 1, detectAds = detectionEnabled, previewAds = previewEnabled)
        if (!url.isNullOrBlank() && (url.startsWith('/') || Uri.parse(url).scheme in setOf("file", "content"))) {
            fetchLocalVideoDimensions(url, state.value.mediaRevision)
        }
        return !url.isNullOrBlank()
    }

    private fun fetchLocalVideoDimensions(url: String, revision: Int) {
        dimensionFallback = scope.launch(Dispatchers.IO) {
            delay(1500)
            if (state.value.mediaRevision != revision || state.value.width > 0 && state.value.height > 0) return@launch
            val retriever = MediaMetadataRetriever()
            try {
                val uri = Uri.parse(url)
                if (uri.scheme == null) retriever.setDataSource(url) else retriever.setDataSource(appCtx, uri)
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
        startAdPerformance()
        try {
            manager.setAdSampling(state.value.detectAds && state.value.previewAds)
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
        if (VideoPlay.framePreviewEnabled && manager.canSeek && !manager.isLive && manager.duration > 0) {
            openFramePreview(manager.duration)
        }
        onVideoSizeChanged(state.value.rotation)
        mutableState.update { it.copy(preparing = false, prepared = true, playing = playWhenReady, ended = false,
            duration = manager.duration.coerceAtLeast(0), error = null) }
    }

    @Suppress("DEPRECATION")
    internal fun adoptPrepared(prepared: Media3VideoEngine, address: String, title: String) {
        finishAdPerformance()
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
        startAdPerformance(alreadyLoaded = true)
        prepared.setDisplay(lease.output, outputWidth, outputHeight)
        if (playWhenReady) audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        prepared.setAdSampling(state.value.detectAds && state.value.previewAds)
        prepared.activate(this, selectedSpeed, playWhenReady)
        onTimelineChanged()
        startTicker()
    }

    private fun openFramePreview(duration: Long) {
        if (framePreview.hasMedia) return
        val address = url ?: return
        framePreview.open(address, mapHeadData.orEmpty(), duration,
            diskCacheKey = manager.diskCacheKey,
            thumbnails = NgVideoBridge.currentRequest()?.takeIf { it.url == address }?.thumbnails,
            loadThumbnails = NgVideoBridge.thumbnailLoader(address, duration))
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                adPerformance?.report()
                val canStartBackground = updateBackgroundVideo()
                validateAdPreviewIdentity()
                if (!maybeSkipAd()) {
                    inspectAdFrame()
                    inspectPlaybackSamples()
                    if (canStartBackground && !NgVideoPreload.hasBackgroundWork) {
                        if (!adScanBusy && !updateCacheFill()) {
                            inspectUpcomingAds()
                            if (!adScanBusy) NgVideoPreload.update()
                        }
                    }
                }
                // Reattaching a completed video seeks just before its end to paint the last frame.
                // That decoder position must not turn a completed session into a paused one.
                mutableState.update { if (it.ended || !it.prepared) it else it.copy(position = manager.currentPosition.coerceAtLeast(0),
                    duration = manager.duration.coerceAtLeast(0), buffered = manager.bufferedPercentage) }
                val current = state.value
                if (cacheFillJob?.isCompleted == false && !canFillCache()) stopCacheFill()
                val capture = captureThumbnail
                if (VideoPlay.framePreviewEnabled && firstFrameRendered && current.duration > 0 &&
                    current.prepared && !current.buffering && !current.resolvingEpisode &&
                    current.error == null && manager.canSeek && !manager.isLive &&
                    adFrameVisible?.invoke() == true
                ) {
                    openFramePreview(current.duration)
                    if (capture != null && manager.isPlaying) {
                        framePreview.sample(current.position.coerceAtMost(current.duration - 1), capture)
                    }
                    framePreview.fill(current.duration, manager.timelineSegments(), manager.hlsDiskCache)
                    if (!playWhenReady && !manager.warming && !NgVideoPreload.hasBackgroundWork &&
                        previewJob?.isActive != true && adLearningJob?.isActive != true
                    ) framePreview.prefetchSource() else framePreview.stopPrefetch()
                } else framePreview.stopPrefetch()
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
        interruptBackgroundVideo(cancelLearning = adLearningScanning)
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
        framePreview.stopPrefetch()
        stablePlaybackSince = null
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
        framePreview.stopPrefetch()
        interruptBackgroundVideo(cancelLearning = adLearningScanning)
        frameAdScanner.reset()
        playbackPictures = emptyList()
        clearAdSkipNotice()
        setSuspectedAd(null)
        recovery.restarted()
        val target = if (state.value.duration > 0) position.coerceIn(0, state.value.duration) else position.coerceAtLeast(0)
        if (state.value.prepared) manager.seekTo(target, exact) else seekOnStart = target
        mutableState.update { it.copy(position = target, ended = false, seekRevision = it.seekRevision + 1) }
    }

    private fun startAdPerformance(alreadyLoaded: Boolean = false) {
        if (!AppConfig.recordLog) return
        val engine = manager
        adPerformance = VideoAdPerformance(state.value.previewAds, { engine.playbackNetworkBytes },
            if (alreadyLoaded) engine.playbackNetworkBytes else 0L)
    }

    private fun finishAdPerformance() {
        adPerformance?.report(force = true)
        adPerformance = null
    }

    private fun canFillCache(): Boolean {
        val current = state.value
        val headroom = bufferAheadMs()
        return isWifiConnected() && !connectivity.isActiveNetworkMetered &&
            lease.output != null && VideoPlay.framePreviewEnabled &&
            current.prepared && current.error == null && manager.canSeek && !manager.warming &&
            !backgroundVideoBlocked(headroom) && headroom >= 30_000
    }

    private fun updateCacheFill(): Boolean {
        if (cacheFillJob?.isCompleted == false) return true
        val specs = manager.hlsDiskCache?.resources
        val progressive = manager.progressiveCacheUri?.let { uri ->
            manager.diskCacheKey?.let { key -> DataSpec.Builder().setUri(uri).setKey(key).build() }
        }
        val now = SystemClock.elapsedRealtime()
        if (progressive == null && (specs == null || cacheFillHlsIndex >= specs.size) ||
            cacheFillFailures >= 3 || now < cacheFillNextAt || !canFillCache()
        ) return false
        cacheFillNextAt = now + 4_000
        val transfer = VideoDiskCache.FillTransfer(okHttpClient, mapHeadData.orEmpty().toMap())
        val startIndex = cacheFillHlsIndex
        cacheFillTransfer = transfer
        cacheFillJob = scope.launch {
            try {
                val (index, written) = withContext(cacheFillWorker) {
                    var index = startIndex
                    val range = if (progressive != null) VideoDiskCache.nextRange(progressive, false) else {
                        val resources = checkNotNull(specs)
                        var missing: DataSpec? = null
                        while (index < resources.size && missing == null) {
                            ensureActive()
                            missing = VideoDiskCache.nextRange(resources[index], true)
                            if (missing == null) index++
                        }
                        missing
                    }
                    ensureActive()
                    val success = try {
                        range?.let(transfer::write)
                    } catch (_: IOException) {
                        VideoDiskCache.FillResult.FAILED
                    }
                    index to success
                }
                if (cacheFillHlsIndex != index) cacheFillFailures = 0
                cacheFillHlsIndex = index
                when (written) {
                    VideoDiskCache.FillResult.PROGRESSED -> cacheFillFailures = 0
                    VideoDiskCache.FillResult.FAILED -> {
                        cacheFillFailures++
                        if (progressive == null && cacheFillFailures >= 3) {
                            cacheFillHlsIndex++
                            cacheFillFailures = 0
                        }
                        cacheFillNextAt = SystemClock.elapsedRealtime() + 15_000
                    }
                    VideoDiskCache.FillResult.DEFERRED, null -> {
                        cacheFillNextAt = SystemClock.elapsedRealtime() + 15_000
                    }
                }
            } finally {
                if (cacheFillTransfer === transfer) cacheFillTransfer = null
            }
        }
        return true
    }

    private fun stopCacheFill() {
        cacheFillJob?.cancel()
        cacheFillTransfer?.cancel()
    }

    private fun resetAdTimeline() {
        stopCacheFill()
        cacheFillFailures = 0
        cacheFillHlsIndex = 0
        cacheFillNextAt = 0
        finishAdPerformance()
        adLearningJob?.cancel()
        framePreview.clear()
        clearAdPreview()
        clearPlaybackSamples()
        firstFrameRendered = false
        stablePlaybackSince = null
        contentSkipUndone = false
        clearAdSkipNotice()
        frameAdScanner.reset()
        manualAds = emptyList()
        frameAds = emptyList()
        hlsAdJob?.cancel()
        hlsAdPlaylist = null
        hlsAdSession = null
        hlsAdResults.clear()
        detectedAds = HlsAdBreaks()
        skippedSuspicions.clear()
        suspectedAd = null
        rebuildAdTimeline()
        adTimeline.reset()
        mutableState.update { it.copy(manualAdCount = 0, adMarkStart = null, canSkipSuspectedAd = false) }
    }

    private fun rebuildAdTimeline() {
        adTimeline.replace(manualAds + detectedAds.confirmed + frameAds + previewMatches + playbackMatches)
    }

    private fun validateAdPreviewIdentity() {
        if (previewIdentity != null && previewIdentity != manager.adPreviewMedia()?.identity) clearAdPreview()
    }

    override fun onTimelineChanged() {
        validateAdPreviewIdentity()
        val session = manager.adSession
        val snapshot = if (state.value.detectAds && !url.isNullOrBlank()) manager.hlsAdPlaylist() else null
        if (session === hlsAdSession && snapshot === hlsAdPlaylist) return
        hlsAdJob?.cancel()
        if (session !== hlsAdSession) {
            hlsAdSession = session
            hlsAdResults.clear()
        }
        hlsAdPlaylist = snapshot
        clearPlaybackSamples()
        rebuildAdTimeline()
        val cached = snapshot?.let(hlsAdResults::get)
        updateHlsAds(cached ?: HlsAdBreaks())
        if (snapshot != null && cached == null) {
            hlsAdJob = scope.launch {
                val result = withContext(Dispatchers.Default) { snapshot.detectAds() }
                if (manager.adSession !== session || hlsAdPlaylist !== snapshot) return@launch
                if (hlsAdResults.size == 4) hlsAdResults.remove(hlsAdResults.keys.first())
                hlsAdResults[snapshot] = result
                updateHlsAds(result)
            }
        }
    }

    private fun updateHlsAds(result: HlsAdBreaks) {
        if (result == detectedAds) return
        detectedAds = result
        adPerformance?.detected("hls", result.confirmed.size)
        rebuildAdTimeline()
        setSuspectedAd(null)
    }

    fun setAdDetection(enabled: Boolean) {
        adPreferences.edit().putBoolean("detect_hls", enabled).apply()
        mutableState.update { it.copy(detectAds = enabled) }
        manager.setAdSampling(enabled && state.value.previewAds)
        if (!enabled) {
            adLearningJob?.cancel()
            clearPlaybackSamples()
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
        manager.setAdSampling(enabled && state.value.detectAds)
        if (!enabled) {
            adLearningJob?.cancel()
            clearPlaybackSamples()
            clearAdPreview()
        }
    }

    fun clearLearnedAds() {
        adLearningJob?.cancel()
        adTemplates.clear()
        clearPlaybackSamples()
        clearAdPreview()
    }

    private fun clearAdPreview(resetOpening: Boolean = true) {
        previewJob?.cancel()
        previewIdentity = null
        if (resetOpening) {
            openingAudioScanned = false
            openingAudioRetryAt = 0L
        }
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

    private fun clearPlaybackSamples() {
        playbackMatchJob?.cancel()
        playbackAudioVersion = -1L
        playbackMatchAt = 0L
        playbackMatches = emptyList()
        playbackSuspicions = emptyList()
        playbackPictures = emptyList()
        analyzedPictures = emptyList()
    }

    private fun inspectPlaybackSamples() {
        if (!state.value.previewAds || !canInspectAdFrame() || playbackMatchJob?.isActive == true) return
        val now = SystemClock.elapsedRealtime()
        if (now < playbackMatchAt) return
        playbackMatchAt = now + 2_000
        val templates = if (contentSkipUndone) emptyList() else adTemplates.read()
        val pictures = playbackPictures
        if (templates.isEmpty() && pictures.size < 2) return
        val versionToSkip = if (pictures === analyzedPictures) playbackAudioVersion else -1L
        val (version, samples) = manager.adAudioSnapshot(versionToSkip) ?: return
        playbackAudioVersion = version
        analyzedPictures = pictures
        val session = manager.adSession ?: return
        val playlist = hlsAdPlaylist
        val position = manager.currentPosition
        playbackMatchJob = scope.launch {
            val (matches, candidates) = withContext(Dispatchers.Default) {
                val oldest = position - ContentAdDetector.MAX_AD_MS - 2_000
                val audio = samples.filterKeys { it in oldest..(position + 2_000) }
                val recentPictures = pictures.filter { it.positionMs in oldest..position }.sortedBy { it.positionMs }
                ContentAdDetector.match(templates, audio) to ContentAdDetector.suggest(recentPictures, audio)
            }
            if (manager.adSession !== session || hlsAdPlaylist !== playlist ||
                !state.value.previewAds || !state.value.detectAds) return@launch
            if (candidates.isNotEmpty()) {
                playbackSuspicions = mergeAdSegments(playbackSuspicions + candidates).takeLast(32)
            }
            if (!contentSkipUndone && matches.isNotEmpty()) {
                val previousMatches = playbackMatches
                playbackMatches = mergeAdSegments(previousMatches + matches).takeLast(32)
                if (playbackMatches != previousMatches) adPerformance?.detected("pcm", matches.size)
                rebuildAdTimeline()
                if (canInspectAdFrame()) maybeSkipAd()
            }
        }
    }

    private fun inspectUpcomingAds() {
        if (!state.value.previewAds || !canInspectAdFrame() || adScanBusy || adFrameVisible?.invoke() != true) return
        if (inspectOpeningAudio()) return
        val now = SystemClock.elapsedRealtime()
        if (now < previewNextAttempt) return
        val position = manager.currentPosition
        val media = manager.adPreviewMedia() ?: return
        if (previewCoveredUntil - position > 55_000 || previewIdentity != media.identity) {
            clearAdPreview(resetOpening = previewIdentity != media.identity && previewIdentity != null)
            previewIdentity = media.identity
        }
        val requested = VideoAdPreview.forwardWindow(position, manager.bufferedPosition, manager.duration, previewCoveredUntil)
            ?: return
        val cacheOnly = media.hasSegmentCache
        val window = if (cacheOnly) media.cachedWindow(requested, VideoAdPreview.MIN_FORWARD_WINDOW_MS, allowLaterStart = true) ?: run {
            previewNextAttempt = now + 5_000
            return
        } else requested
        val templates = adTemplates.read()
        val session = manager.adSession
        val picture = !previewAudioOnly
        previewJob = scope.launch {
            val samples = adPreview.scanForward(media, window, picture = picture, cacheOnly = cacheOnly)
            if (!isActive || manager.adSession !== session || manager.adPreviewMedia()?.identity != media.identity) return@launch
            if (samples == null) {
                val retryAudio = picture && templates.isNotEmpty()
                if (retryAudio) previewAudioOnly = true
                previewNextAttempt = SystemClock.elapsedRealtime() + if (retryAudio) 5_000L else 45_000L
                return@launch
            }
            val oldest = (manager.currentPosition - ContentAdDetector.MAX_AD_MS - 2_000).coerceAtLeast(0)
            val audio = (previewAudio + samples.audio).filterKeys { it >= oldest }
            val pictures = (previewPictures + samples.pictures).filter { it.positionMs >= oldest }
                .distinctBy { it.positionMs / 240 }.sortedBy { it.positionMs }
            val playedAudio = manager.adAudioSnapshot()?.second.orEmpty()
            val playedPictures = playbackPictures
            val (matches, candidates) = withContext(Dispatchers.Default) {
                val combinedAudio = playedAudio.filterKeys { it >= oldest } + audio
                val combinedPictures = (pictures + playedPictures.filter { it.positionMs >= oldest })
                    .distinctBy { it.positionMs / 240 }.sortedBy { it.positionMs }
                ContentAdDetector.match(templates, combinedAudio) to ContentAdDetector.suggest(combinedPictures, combinedAudio)
            }
            if (manager.adSession !== session || manager.adPreviewMedia()?.identity != media.identity) return@launch
            previewNextAttempt = SystemClock.elapsedRealtime() + 5_000
            previewCoveredUntil = window.endMs
            adPerformance?.detected("forward", matches.size)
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
        if (openingAudioScanned || contentSkipUndone || SystemClock.elapsedRealtime() < openingAudioRetryAt) return false
        val templates = adTemplates.read()
        if (templates.isEmpty()) return false
        val media = manager.adPreviewMedia() ?: return false
        val longest = templates.maxOf { it.size } * ContentAdDetector.AUDIO_STEP_MS
        val end = minOf(longest + 3_000, ContentAdDetector.MAX_AD_MS, manager.duration)
        if (manager.currentPosition >= end || playbackMatches.any { it.startMs < end }) {
            openingAudioScanned = true
            return false
        }
        if (manager.bufferedPosition < end) return false
        val session = manager.adSession
        previewIdentity = media.identity
        previewJob = scope.launch {
            val window = AdSegment(0, end)
            val samples = withTimeoutOrNull(30_000) {
                val cacheOnly = media.cachedWindow(window, end) != null
                adPreview.scanOpeningAudio(media, window, templates, cacheOnly = cacheOnly)
            }
            if (samples == null) {
                openingAudioScanned = false
                openingAudioRetryAt = SystemClock.elapsedRealtime() + 45_000
                return@launch
            }
            if (manager.adSession !== session || manager.adPreviewMedia()?.identity != media.identity || contentSkipUndone) {
                openingAudioScanned = false
                return@launch
            }
            openingAudioScanned = true
            previewAudio = samples.audio + previewAudio
            previewMatches = mergeAdSegments(previewMatches + samples.matches)
            rebuildAdTimeline()
            adPerformance?.detected("opening", samples.matches.size)
            if (samples.matches.isNotEmpty()) maybeSkipAd()
        }
        return true
    }

    private fun learnAdAudio(segment: AdSegment): String {
        val marked = "已标记广告位置，本次播放将跳过"
        if (!state.value.detectAds || !state.value.previewAds) {
            return "$marked。开启预扫内嵌广告后可学习声音"
        }
        val length = segment.endMs - segment.startMs
        if (length !in 5_000..ContentAdDetector.MAX_AD_MS) {
            return "$marked。声音学习支持 5–45 秒的片段"
        }
        val media = manager.adPreviewMedia()
        val played = manager.adAudioSnapshot()?.second.orEmpty()
        val scanned = if (media != null && previewIdentity == media.identity) previewAudio else emptyMap()
        val cached = ContentAdDetector.learn(segment, scanned + played)
        if (cached != null) {
            adTemplates.add(cached)
            return "$marked，已保存广告声音样本"
        }
        if (media == null) return "$marked。尚未播放完整片段，此片源不支持后台补采"
        if (adLearningJob?.isCompleted == false) return "$marked。已有声音学习任务在处理"
        val readyToScan = canStartBackgroundVideo()
        previewJob?.cancel()
        NgVideoPreload.suspendBackground()
        val window = AdSegment((segment.startMs - 500).coerceAtLeast(0), minOf(manager.duration, segment.endMs + 500))
        val session = manager.adSession
        adLearningJob = scope.launch {
            val template = try {
                withTimeout(60_000) {
                    previewJob?.join()
                    NgVideoPreload.awaitPendingStop()
                    while (manager.adSession === session && !canStartBackgroundVideo()) delay(500)
                    if (manager.adSession !== session || manager.adPreviewMedia()?.identity != media.identity) return@withTimeout null
                    val audio = manager.adAudioSnapshot()?.second.orEmpty()
                    ContentAdDetector.learn(segment, audio)?.let { return@withTimeout it }
                    val cacheOnly = media.cachedWindow(window, window.endMs - window.startMs) != null
                    adLearningScanning = true
                    try {
                        adPreview.learnAudio(media, window, cacheOnly = cacheOnly)
                            ?.let { ContentAdDetector.learn(segment, it.audio) }
                    } finally {
                        adLearningScanning = false
                    }
                }
            } catch (_: TimeoutCancellationException) {
                AppLog.put("广告声音学习超时，样本未保存", toast = true)
                return@launch
            }
            if (manager.adSession !== session || manager.adPreviewMedia()?.identity != media.identity) {
                AppLog.put("片源已变化，广告声音样本未保存", toast = true)
                return@launch
            }
            if (template == null) {
                AppLog.put("广告音频缺少足够的声音特征，样本未保存", toast = true)
            } else {
                adTemplates.add(template)
                AppLog.put("已保存广告声音样本，后续播放可自动匹配", toast = true)
            }
        }
        return if (readyToScan) "$marked。正在学习广告声音" else "$marked。播放稳定后补采广告声音"
    }

    private fun inspectAdFrame() {
        val capture = captureAdFrame ?: return
        if (!canInspectAdFrame() || adFrameVisible?.invoke() != true) {
            frameAdScanner.suspendSampling()
            return
        }
        val position = manager.currentPosition
        val duration = manager.duration
        if (frameAds.any { position >= it.startMs && position < it.endMs }) return
        val onPicture: ((ContentAdDetector.Picture) -> Unit)? = if (state.value.previewAds) { picture ->
            playbackPictures = (playbackPictures.filter { it.positionMs != picture.positionMs } + picture).takeLast(120)
        } else null
        frameAdScanner.inspect(position, duration, capture, onPicture) { segment ->
            if (!canInspectAdFrame() || adFrameVisible?.invoke() != true ||
                manager.currentPosition !in segment.startMs until segment.endMs) return@inspect
            frameAds = mergeAdSegments(frameAds + segment)
            adPerformance?.detected("ocr", 1)
            rebuildAdTimeline()
        }
    }

    private fun canInspectAdFrame(): Boolean {
        val current = state.value
        return current.detectAds && current.prepared && !current.preparing && !current.buffering &&
            !current.resolvingEpisode && !framePreview.state.value.visible && firstFrameRendered &&
            current.adMarkStart == null && manager.isPlaying && manager.canSeek && !manager.isLive && manager.duration > 0
    }

    private val adScanBusy: Boolean
        get() = previewJob?.isCompleted == false || adLearningJob?.isCompleted == false

    private fun bufferAheadMs(): Long =
        AdPreviewPolicy.bufferAheadMs(manager.currentPosition, manager.bufferedPosition, manager.playbackSpeed)

    private fun backgroundVideoBlocked(headroom: Long): Boolean {
        val current = state.value
        return current.preparing || current.resolvingEpisode || framePreview.state.value.visible ||
            current.adMarkStart != null || !firstFrameRendered || !manager.isPlaying ||
            manager.isLive || manager.duration <= 0 || AdPreviewPolicy.shouldCancel(current.buffering, headroom)
    }

    private fun canStartBackgroundVideo(headroom: Long = bufferAheadMs()): Boolean {
        val stableSince = stablePlaybackSince ?: return false
        return !backgroundVideoBlocked(headroom) &&
            AdPreviewPolicy.canStart(SystemClock.elapsedRealtime() - stableSince, headroom)
    }

    private fun updateBackgroundVideo(): Boolean {
        val headroom = bufferAheadMs()
        if (backgroundVideoBlocked(headroom)) {
            interruptBackgroundVideo(coolDown = true, cancelLearning = adLearningScanning)
            return false
        }
        if (stablePlaybackSince == null) stablePlaybackSince = SystemClock.elapsedRealtime()
        return canStartBackgroundVideo(headroom)
    }

    private fun interruptBackgroundVideo(coolDown: Boolean = false, cancelLearning: Boolean = true) {
        stopCacheFill()
        stablePlaybackSince = null
        if (coolDown && previewJob?.isActive == true) {
            val retryAt = SystemClock.elapsedRealtime() + 15_000
            previewNextAttempt = maxOf(previewNextAttempt, retryAt)
            openingAudioRetryAt = maxOf(openingAudioRetryAt, retryAt)
        }
        previewJob?.cancel()
        if (cancelLearning) adLearningJob?.cancel()
        NgVideoPreload.suspendBackground()
    }

    fun markAdBoundary(): String {
        if (url.isNullOrBlank()) return "请先打开要标记的视频"
        val duration = manager.duration
        if (!state.value.prepared || !manager.canSeek || manager.isLive || duration <= 0) return "仅可标记已加载的点播视频"
        val position = manager.currentPosition.coerceIn(0, duration)
        val start = state.value.adMarkStart
        if (start == null) {
            interruptBackgroundVideo()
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
        val candidate = (detectedAds.suspected + previewSuspicions + playbackSuspicions).firstOrNull {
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
        if ((previewMatches + playbackMatches).any { position in it.startMs until it.endMs }) {
            contentSkipUndone = true
            previewMatches = emptyList()
            playbackMatches = emptyList()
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
        finishAdPerformance()
        mutableState.update { it.copy(playing = false, buffering = false, ended = true, position = it.duration) }
        VideoPlay.saveRead()
        if (!next(1)) {
            onVideoPause()
            completionEvents.tryEmit(Unit)
        }
    }
    override fun onCompletion() {
        finishAdPerformance()
        interruptBackgroundVideo()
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
    override fun onLoadingChanged(isLoading: Boolean) {
        if (isLoading) {
            stopCacheFill()
            framePreview.stopPrefetch()
        }
    }

    override fun onInfo(what: Int, extra: Int) {
        when (what) {
            701 -> {
                stopCacheFill()
                framePreview.stopPrefetch()
                adPerformance?.buffering(true)
                mutableState.update { it.copy(buffering = true) }
                if (adLearningScanning && adLearningJob?.isActive == true) AppLog.put("视频缓冲，已停止广告声音学习", toast = true)
                interruptBackgroundVideo(coolDown = true, cancelLearning = adLearningScanning)
                frameAdScanner.reset()
            }
            702 -> {
                adPerformance?.buffering(false)
                mutableState.update { it.copy(buffering = false) }
            }
            10001 -> mutableState.update { it.copy(rotation = extra) }
        }
    }
    override fun onRenderedFirstFrame() {
        firstFrameRendered = true
        adPerformance?.firstFrame()
    }

    override fun onVideoSizeChanged(rotationDegrees: Int) {
        val (width, height, rotation) = manager.videoDimensions() ?: return
        if (width <= 0 || height <= 0) return
        mutableState.update { it.copy(width = width, height = height, rotation = rotation) }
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
        captureThumbnail = null
        captureAdFrame = null
        adFrameVisible = null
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
