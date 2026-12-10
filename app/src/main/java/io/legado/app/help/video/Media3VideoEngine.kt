package io.legado.app.help.video

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.Surface
import androidx.media3.common.*
import androidx.media3.common.util.Size
import androidx.media3.common.util.Util
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.*
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.config.AppConfig
import io.legado.app.help.exoplayer.VideoDiskCache
import io.legado.app.utils.MD5Utils
import io.legado.features.adapter.WebVideoFeatures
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
    fun onLoadingChanged(isLoading: Boolean) = Unit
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
        val captureTimeline = VideoPlay.framePreviewEnabled && standbyBudget?.standby == false
        val preview = if (enabled || captureTimeline) adPreviewMedia() else null
        adSegments?.configure(preview?.hlsSnapshot?.takeIf { preview.hasSegmentCache })
    }

    var diskCacheKey: String? = null
        private set

    var progressiveCacheUri: Uri? = null
        private set

    private var cacheNamespace: String? = null
    @Volatile var hlsDiskCache: VideoHlsCache? = null
        private set
    private var cachedHlsPlaylist: HlsMediaPlaylist? = null

    private fun refreshHlsDiskCache(uri: Uri) {
        val current = player ?: return
        val window = singlePeriodWindow(current)
        val manifest = window?.manifest as? HlsManifest
        val playlist = manifest?.mediaPlaylist
        if (playlist === cachedHlsPlaylist) return
        cachedHlsPlaylist = playlist
        hlsDiskCache = null
        val namespace = cacheNamespace ?: return
        if (manifest == null || playlist == null || isLive || !canSeek || playlist.durationUs != window.durationUs) return
        val master = manifest.multivariantPlaylist
        if (master.variants.size != 1 || master.audios.isNotEmpty() || master.videos.isNotEmpty() || master.subtitles.isNotEmpty()) return
        hlsDiskCache = VideoHlsCache.create(playlist, namespace, uri)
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

    fun timelineSegments(): Pair<AdPreviewSegments, HlsMediaPlaylist>? {
        val segments = adSegments ?: return null
        val media = adPreviewMedia() ?: return null
        val playlist = media.hlsSnapshot?.takeIf { media.hasSegmentCache } ?: return null
        return segments to playlist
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

    private val renderedVideoSize get() = player?.videoSize?.takeIf { it.width > 0 && it.height > 0 }

    private val selectedVideoFormat: Format?
        get() {
            val current = player ?: return null
            current.videoFormat?.takeIf { it.width > 0 && it.height > 0 }?.let { return it }
            for (group in current.currentTracks.groups) {
                if (group.type != C.TRACK_TYPE_VIDEO || !group.isSelected) continue
                for (index in 0 until group.length) {
                    if (!group.isTrackSelected(index)) continue
                    val format = group.getTrackFormat(index)
                    if (format.width > 0 && format.height > 0) return format
                }
            }
            return null
        }

    fun videoDimensions(): Triple<Int, Int, Int>? {
        renderedVideoSize?.let {
            return Triple((it.width * it.pixelWidthHeightRatio).toInt(), it.height, it.unappliedRotationDegrees)
        }
        val format = selectedVideoFormat ?: return null
        val ratio = format.pixelWidthHeightRatio.takeIf { it > 0f } ?: 1f
        return Triple((format.width * ratio).toInt(), format.height, format.rotationDegrees)
    }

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
        val configuration = checkNotNull(item.localConfiguration)
        val contentType = Util.inferContentTypeForUriAndMimeType(configuration.uri, configuration.mimeType)
        val upstream = if (cache && WebVideoFeatures.isNetwork(url)) {
            val namespace = MD5Utils.md5Encode(buildString {
                if (contentType == C.CONTENT_TYPE_HLS) append(url.length).append(':').append(url)
                headers.orEmpty().toSortedMap(String.CASE_INSENSITIVE_ORDER).forEach { (name, value) ->
                    append(name.length).append(':').append(name)
                    append(value.length).append(':').append(value)
                }
            })
            cacheNamespace = namespace
            if (contentType == C.CONTENT_TYPE_OTHER && !WebVideoFeatures.streamResource(url)) {
                diskCacheKey = VideoDiskCache.keyFor(namespace, url)
                if (configuration.drmConfiguration == null && request?.audio.isNullOrEmpty()) {
                    progressiveCacheUri = configuration.uri
                }
            }
            val cached = VideoDiskCache.playbackFactory(http, namespace)
            DataSource.Factory {
                NgVideoDataSource(cached.createDataSource(), http.createDataSource()) { spec ->
                    when (contentType) {
                        C.CONTENT_TYPE_HLS -> hlsDiskCache?.allows(spec) == true
                        C.CONTENT_TYPE_OTHER -> spec.uri == configuration.uri && diskCacheKey != null
                        else -> false
                    }
                }
            }
        } else http
        val segments = AdPreviewSegments().also { adSegments = it }
        val observed = DataSource.Factory { segments.observe(upstream.createDataSource()) }
        networkBytes = if (AppConfig.recordLog) VideoNetworkBytes() else null
        val playbackData = DefaultDataSource.Factory(appCtx, observed)
        networkBytes?.let(playbackData::setTransferListener)
        val playbackSources = DefaultMediaSourceFactory(appCtx)
            .setDataSourceFactory(playbackData)
            .setLiveTargetOffsetMs(5000)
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
            override fun onIsLoadingChanged(isLoading: Boolean) {
                if (player === created) listener?.onLoadingChanged(isLoading)
            }
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (player !== created) return
                refreshAdSampling()
                refreshHlsDiskCache(configuration.uri)
                if (discardLiveWarmup && standbyBudget?.standby == true && created.isCurrentMediaItemLive) {
                    releaseMediaPlayer()
                    return
                }
                listener?.onTimelineChanged()
            }
            override fun onTracksChanged(tracks: Tracks) {
                if (player === created && renderedVideoSize == null) {
                    listener?.onVideoSizeChanged()
                }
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

    fun activate(value: VideoPlaybackListener, speed: Float, playWhenReady: Boolean) {
        val current = checkNotNull(player)
        check(!failed)
        listener = value
        standbyBudget?.activate()
        refreshAdSampling()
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
        diskCacheKey = null
        progressiveCacheUri = null
        cacheNamespace = null
        hlsDiskCache = null
        cachedHlsPlaylist = null
        previewSupported = false
        previewItem = null
        previewData = null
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
