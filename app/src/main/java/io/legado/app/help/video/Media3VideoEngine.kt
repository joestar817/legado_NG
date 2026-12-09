package io.legado.app.help.video

import android.annotation.SuppressLint
import android.content.Context
import android.view.Surface
import androidx.media3.common.*
import androidx.media3.common.util.Size
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.*
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.config.AppConfig
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.integration.video.NgVideoBridge
import io.legado.app.integration.video.NgVideoDataSource
import io.legado.app.integration.video.NgVideoLoadControl
import io.legado.app.model.VideoPlay
import io.legado.features.adskip.HlsAdBreaks
import io.legado.features.adskip.HlsAdDetector
import io.legado.features.adskip.HlsAdSegment
import io.legado.features.api.video.PlaybackRequest
import io.legado.features.preload.StandbyBufferBudget
import splitties.init.appCtx
import java.io.File
import java.util.concurrent.TimeUnit

interface VideoPlaybackListener {
    fun onPrepared()
    fun onTimelineChanged() = Unit
    fun onRenderedFirstFrame() = Unit
    fun onAutoCompletion()
    fun onCompletion()
    fun onBufferingUpdate(percent: Int)
    fun onSeekComplete()
    fun onError(what: Int, extra: Int)
    fun onInfo(what: Int, extra: Int)
    fun onVideoSizeChanged(rotationDegrees: Int = 0)
    fun onBackFullscreen()
    fun onVideoPause()
    fun onVideoResume()
    fun onVideoResume(seek: Boolean)
}

/** The application owns the player, request headers, decoder policy and output lifetime. */
@SuppressLint("UnsafeOptInUsageError")
internal class Media3VideoEngine {
    private var player: ExoPlayer? = null
    private val timelineWindow = Timeline.Window()
    private var previewItem: MediaItem? = null
    private var previewData: DataSource.Factory? = null
    private var scrubData: DataSource.Factory? = null
    private var scrubSources: DefaultMediaSourceFactory? = null
    private var scrubMediaItem: MediaItem? = null
    private var previewEntity: AdPreviewEntityTag? = null
    private var adAudio: PlaybackAdAudio? = null
    private var adSegments: AdPreviewSegments? = null
    private var adSampling = false
    private var renderedFirstFrame = false
    private var samplingPlaylist: HlsMediaPlaylist? = null
    val adSession get() = player
    private var networkBytes: VideoNetworkBytes? = null
    val playbackNetworkBytes get() = networkBytes?.total ?: 0L

    fun setAdSampling(enabled: Boolean) {
        adSampling = enabled
        refreshAdSampling()
    }

    fun adAudioSnapshot(afterVersion: Long = -1) = adAudio?.snapshot(afterVersion)

    private fun refreshAdSampling() {
        val current = player
        val enabled = adSampling && renderedFirstFrame && current != null && canSeek && !isLive &&
            singlePeriodWindow(current) != null
        val playlist = if (enabled) hlsAdPlaylist() else null
        adAudio?.enable(enabled, reset = playlist !== samplingPlaylist)
        samplingPlaylist = playlist
        adSegments?.configure(if (enabled) adPreviewMedia()?.hlsSnapshot else null)
    }

    private var previewSupported = false
    private var failed = false
    private var preparationNotified = false
    private var standbyBudget: StandbyBufferBudget? = null
    // A TextureView can become available before prepare creates the decoder.
    // Preserve its output across player recreation instead of waiting for STATE_READY.
    private var output: Surface? = null
    private var outputWidth = 0
    private var outputHeight = 0
    private var listener: VideoPlaybackListener? = null
    fun setListener(value: VideoPlaybackListener?) { listener = value }
    val currentPosition get() = player?.currentPosition ?: 0L
    val duration get() = player?.duration?.coerceAtLeast(0) ?: 0L
    val bufferedPercentage get() = player?.bufferedPercentage ?: 0
    val bufferedPosition get() = player?.bufferedPosition?.coerceAtLeast(0) ?: 0L
    val isPlaying get() = player?.isPlaying == true
    val ready get() = player?.playbackState == Player.STATE_READY
    val canSeek get() = player?.isCurrentMediaItemSeekable == true
    val isLive get() = player?.isCurrentMediaItemLive == true
    val reusable get() = player != null && !failed && !isLive
    val warming get() = player?.let { !failed && (it.isLoading || it.playbackState == Player.STATE_BUFFERING) } == true
    val playbackSpeed get() = player?.playbackParameters?.speed ?: 1f
    fun adPreviewMedia(): VideoAdPreviewMedia? {
        val current = player ?: return null
        if (!previewSupported || !canSeek || isLive || current.currentTimeline.isEmpty) return null
        val data = previewData ?: return null
        val item = previewItem ?: return null
        val window = singlePeriodWindow(current) ?: return null
        val manifest = window.manifest
        if (manifest is HlsManifest) {
            val playlist = manifest.mediaPlaylist
            val multivariant = manifest.multivariantPlaylist
            if (playlist.protectionSchemes != null || !playlist.hasEndTag || playlist.durationUs != window.durationUs ||
                multivariant.variants.size > 1 || multivariant.audios.isNotEmpty() || multivariant.videos.isNotEmpty()) return null
            val remote = playlist.baseUri.startsWith("https://", ignoreCase = true) ||
                playlist.baseUri.startsWith("http://", ignoreCase = true)
            return VideoAdPreviewMedia(item, data, playlist,
                segments = adSegments.takeIf { remote && multivariant.subtitles.isEmpty() })
        }
        val uri = item.localConfiguration?.uri ?: return null
        if (uri.lastPathSegment?.substringAfterLast('.')?.equals("mp4", ignoreCase = true) != true) return null
        if (uri.scheme == "file" || uri.scheme == "content") return VideoAdPreviewMedia(item, data)
        val entity = previewEntity?.value ?: return null
        return VideoAdPreviewMedia(item, data, entityTag = entity)
    }

    private fun singlePeriodWindow(current: ExoPlayer): Timeline.Window? {
        val timeline = current.currentTimeline
        if (timeline.isEmpty) return null
        return timeline.getWindow(current.currentMediaItemIndex, timelineWindow).takeIf {
            it.positionInFirstPeriodUs == 0L && it.firstPeriodIndex == it.lastPeriodIndex
        }
    }

    fun hlsAdPlaylist(): HlsMediaPlaylist? {
        val current = player ?: return null
        val timeline = current.currentTimeline
        if (timeline.isEmpty || current.isCurrentMediaItemLive) return null
        val manifest = timeline.getWindow(current.currentMediaItemIndex, timelineWindow).manifest as? HlsManifest
        return manifest?.mediaPlaylist?.takeIf { it.hasEndTag }
    }

    val currentVideoWidth get() = player?.videoSize?.let { (it.width * it.pixelWidthHeightRatio).toInt() } ?: 0
    val currentVideoHeight get() = player?.videoSize?.height ?: 0
    val videoSarNum get() = 1
    val videoSarDen get() = 1

    @Suppress("UNUSED_PARAMETER")
    fun prepare(url: String, headers: Map<String, String>?, loop: Boolean, speed: Float, cache: Boolean, cachePath: File?,
                startPositionMs: Long, playWhenReady: Boolean, request: PlaybackRequest? = NgVideoBridge.currentRequest(),
                warmup: Boolean = false, discardLiveWarmup: Boolean = false) {
        releaseMediaPlayer()
        failed = false
        val policy = VideoBufferPolicy.fromId(VideoPlay.bufferPolicy)
        val client = okHttpClient.newBuilder().connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS).build()
        val http = OkHttpDataSource.Factory(client).setDefaultRequestProperties(headers.orEmpty())
        val item = NgVideoBridge.mediaItem(url)
        previewSupported = request?.audio.isNullOrEmpty()
        if (previewSupported) {
            previewItem = item
            previewData = DefaultDataSource.Factory(appCtx, http)
            val uri = checkNotNull(item.localConfiguration).uri
            if (uri.lastPathSegment?.substringAfterLast('.')?.equals("mp4", ignoreCase = true) == true) {
                previewEntity = AdPreviewEntityTag(uri).also(http::setTransferListener)
            }
        }
        val cached = ExoPlayerHelper.createCacheDataSourceFactory(http)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val upstream = if (cache) DataSource.Factory { NgVideoDataSource(cached.createDataSource(), http.createDataSource()) } else http
        val segments = AdPreviewSegments().also { adSegments = it }
        val observed = DataSource.Factory { segments.observe(upstream.createDataSource()) }
        networkBytes = if (AppConfig.recordLog) VideoNetworkBytes() else null
        val playbackData = DefaultDataSource.Factory(appCtx, observed)
        networkBytes?.let(playbackData::setTransferListener)
        val playbackSources = DefaultMediaSourceFactory(appCtx)
            .setDataSourceFactory(playbackData)
            .setLiveTargetOffsetMs(5000)
        scrubData = DefaultDataSource.Factory(appCtx, upstream)
        scrubMediaItem = item
        val baseLoadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(policy.minMs, policy.maxMs, policy.startMs, policy.resumeMs)
            .setPrioritizeTimeOverSizeThresholds(true).build()
        val budget = StandbyBufferBudget().also { if (!warmup) it.activate() }
        standbyBudget = budget
        val loadControl = NgVideoLoadControl(baseLoadControl, budget)
        val audio = PlaybackAdAudio().also { adAudio = it }
        val renderers = object : DefaultRenderersFactory(appCtx) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink? =
                super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams)?.let { audio.tap.wrap(it) }
        }.setEnableDecoderFallback(VideoPlay.decoderFallback)
        val created = ExoPlayer.Builder(appCtx, renderers)
            .setAudioAttributes(AudioAttributes.Builder().setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).setUsage(C.USAGE_MEDIA).build(), false)
            .setMediaSourceFactory(playbackSources)
            .setLoadControl(loadControl)
            .setHandleAudioBecomingNoisy(true)
            .build()
        player = created
        var liveRecoveryUsed = false
        created.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (player !== created) return
                listener?.onInfo(if (playbackState == Player.STATE_BUFFERING) 701 else 702, 0)
                if (created.isCurrentMediaItemLive) created.setSeekParameters(SeekParameters.DEFAULT)
                if (playbackState == Player.STATE_READY && !preparationNotified && listener != null) {
                    preparationNotified = true
                    listener?.onPrepared()
                } else if (playbackState == Player.STATE_ENDED) listener?.onAutoCompletion()
            }
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (player !== created) return
                refreshAdSampling()
                if (discardLiveWarmup && standbyBudget?.standby == true && created.isCurrentMediaItemLive) {
                    releaseMediaPlayer()
                    return
                }
                listener?.onTimelineChanged()
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (player === created) listener?.onVideoSizeChanged(videoSize.unappliedRotationDegrees)
            }
            override fun onRenderedFirstFrame() {
                if (player !== created) return
                renderedFirstFrame = true
                refreshAdSampling()
                listener?.onVideoSizeChanged(created.videoSize.unappliedRotationDegrees)
                listener?.onRenderedFirstFrame()
            }
            override fun onPlayerError(error: PlaybackException) {
                if (player !== created) return
                failed = true
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && !liveRecoveryUsed) {
                    liveRecoveryUsed = true
                    failed = false
                    created.seekToDefaultPosition()
                    created.prepare()
                } else listener?.onError(error.errorCode, 0)
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (player === created && !playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                    listener?.onVideoPause()
                }
            }
        })
        created.setSeekParameters(if (policy == VideoBufferPolicy.LIVE) SeekParameters.DEFAULT else SeekParameters.CLOSEST_SYNC)
        created.setPlaybackSpeed(speed)
        created.repeatMode = if (loop) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
        if (!warmup) NgVideoBridge.enhance(created)
        NgVideoBridge.selectAudio(created, request)
        setDisplay(output, outputWidth, outputHeight)
        created.setMediaSource(NgVideoBridge.source(appCtx, playbackSources.createMediaSource(item), request), startPositionMs.coerceAtLeast(0))
        created.playWhenReady = playWhenReady
        if (warmup) created.volume = 0f
        created.prepare()
    }

    /** Creates a muted, independently seekable player for timeline frame previews. */
    fun createFramePreviewPlayer(position: Long): ExoPlayer? {
        val item = scrubMediaItem ?: return null
        val data = scrubData ?: return null
        val sources = scrubSources ?: DefaultMediaSourceFactory(appCtx).setDataSourceFactory(data)
            .setLiveTargetOffsetMs(5000).also { scrubSources = it }
        val preview = ExoPlayer.Builder(appCtx, DefaultRenderersFactory(appCtx)
            .setEnableDecoderFallback(VideoPlay.decoderFallback))
            .setMediaSourceFactory(sources)
            .setSeekParameters(SeekParameters.EXACT)
            .setLoadControl(DefaultLoadControl.Builder()
                .setBufferDurationsMs(1_000, 5_000, 250, 500)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build())
            .build()
        return try {
            preview.trackSelectionParameters = preview.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .setMaxVideoSize(640, 360)
                .build()
            preview.volume = 0f
            preview.setScrubbingModeEnabled(true)
            preview.setMediaSource(sources.createMediaSource(item), position)
            preview
        } catch (error: Exception) {
            preview.release()
            throw error
        }
    }

    fun activate(value: VideoPlaybackListener, speed: Float, playWhenReady: Boolean) {
        val current = checkNotNull(player)
        check(!failed)
        listener = value
        standbyBudget?.activate()
        NgVideoBridge.enhance(current)
        updateVideoOutputResolution(current)
        current.volume = 1f
        current.setPlaybackSpeed(speed)
        value.onInfo(if (current.playbackState == Player.STATE_BUFFERING) 701 else 702, 0)
        if (ready) {
            preparationNotified = true
            value.onPrepared()
        }
        value.onVideoSizeChanged(current.videoSize.unappliedRotationDegrees)
        current.playWhenReady = playWhenReady
    }

    fun setDisplay(surface: Surface?, width: Int = 0, height: Int = 0) {
        output = surface
        outputWidth = width
        outputHeight = height
        val current = player ?: return
        current.setVideoSurface(surface)
        updateVideoOutputResolution(current)
    }

    private fun updateVideoOutputResolution(current: ExoPlayer) {
        if (outputWidth > 0 && outputHeight > 0) {
            for (index in 0 until current.rendererCount) if (current.getRendererType(index) == C.TRACK_TYPE_VIDEO) {
                current.createMessage(current.getRenderer(index)).setType(Renderer.MSG_SET_VIDEO_OUTPUT_RESOLUTION)
                    .setPayload(Size(outputWidth, outputHeight)).send()
            }
        }
    }
    fun start() { player?.play() }
    fun pause() { player?.pause() }
    fun seekTo(position: Long, exact: Boolean = false) {
        val current = player ?: return
        if (!exact) {
            current.seekTo(position)
            return
        }
        val previous = current.seekParameters
        current.setSeekParameters(SeekParameters.EXACT)
        try {
            current.seekTo(position)
        } finally {
            current.setSeekParameters(previous)
        }
    }
    @Suppress("UNUSED_PARAMETER")
    fun setSpeed(speed: Float, soundTouch: Boolean) { player?.setPlaybackSpeed(speed) }
    fun releaseMediaPlayer() {
        adAudio?.close()
        adAudio = null
        adSegments?.configure(null)
        adSegments = null
        samplingPlaylist = null
        renderedFirstFrame = false
        previewSupported = false
        previewItem = null
        previewData = null
        scrubData = null
        scrubSources = null
        scrubMediaItem = null
        previewEntity = null
        val previous = player
        player = null
        preparationNotified = false
        previous?.release()
    }
}

@SuppressLint("UnsafeOptInUsageError")
internal fun HlsMediaPlaylist.detectAds(): HlsAdBreaks = HlsAdDetector.detect(tags, segments.map { segment ->
    HlsAdSegment(segment.relativeStartTimeUs / 1_000,
        (segment.relativeStartTimeUs + segment.durationUs) / 1_000, segment.url)
}, startTimeUs.takeIf { hasProgramDateTime }?.div(1_000))
