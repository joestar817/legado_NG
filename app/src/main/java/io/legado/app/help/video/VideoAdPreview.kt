package io.legado.app.help.video

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.C
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.GlRect
import androidx.media3.common.util.Size
import androidx.media3.effect.ByteBufferGlEffect
import androidx.media3.effect.FrameDropEffect
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.video.PlaceholderSurface
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.legado.features.adskip.AdSegment
import io.legado.features.adskip.ContentAdDetector
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import splitties.init.appCtx
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.math.abs

/** Runs a single bounded, silent scan alongside the main player. */
@SuppressLint("UnsafeOptInUsageError")
internal class VideoAdPreview(private val performance: () -> VideoAdPerformance?) {
    private val worker by lazy { Handler(HandlerThread("video-ad-preview").apply { start() }.looper) }

    companion object {
        const val MIN_FORWARD_WINDOW_MS = 8_000L
        private const val DEFAULT_READ_BYTES = 12L * 1024 * 1024

        fun forwardWindow(position: Long, buffered: Long, duration: Long, coveredUntil: Long): AdSegment? {
            if (coveredUntil - position >= MIN_FORWARD_WINDOW_MS) return null
            val start = maxOf(position, coveredUntil - 2_000L)
            val end = minOf(start + 12_000L, buffered, duration)
            return if (end - start >= MIN_FORWARD_WINDOW_MS) AdSegment(start, end) else null
        }
    }

    suspend fun scanForward(
        media: VideoAdPreviewMedia, range: AdSegment, picture: Boolean, cacheOnly: Boolean,
    ): Result? = withTimeoutOrNull(8_000) {
        scan(media, range, picture, openingTemplates = emptyList(), cacheOnly = cacheOnly,
            maxReadBytes = if (cacheOnly) DEFAULT_READ_BYTES else 6L * 1024 * 1024)
    }

    suspend fun learnAudio(media: VideoAdPreviewMedia, range: AdSegment, cacheOnly: Boolean): Result? =
        scan(media, range, picture = false, openingTemplates = emptyList(), cacheOnly = cacheOnly)

    suspend fun scanOpeningAudio(
        media: VideoAdPreviewMedia, range: AdSegment, templates: List<List<Int>>, cacheOnly: Boolean,
    ): Result? = scan(media, range, picture = false, openingTemplates = templates, cacheOnly = cacheOnly)

    private suspend fun scan(
        media: VideoAdPreviewMedia, range: AdSegment, picture: Boolean, openingTemplates: List<List<Int>>,
        cacheOnly: Boolean, maxReadBytes: Long = DEFAULT_READ_BYTES,
    ): Result? {
        var scan: Scan? = null
        val trace = performance()
        val kind = when {
            picture -> "picture"
            openingTemplates.isNotEmpty() -> "opening"
            else -> "audio"
        }
        try {
            return suspendCancellableCoroutine { continuation ->
                val current = Scan(media, range, picture, openingTemplates, cacheOnly, maxReadBytes, trace?.previewBytes) { result ->
                    if (continuation.isActive) continuation.resume(result)
                }
                scan = current
                worker.post {
                    if (continuation.isActive) {
                        trace?.scanEvent("start", kind, cacheOnly)
                        current.start()
                    }
                }
            }
        } finally {
            scan?.let { current ->
                if (!currentCoroutineContext().isActive) trace?.scanEvent("cancel", kind, cacheOnly)
                val stopped = CompletableDeferred<Unit>()
                worker.post {
                    try { current.stop() } finally { stopped.complete(Unit) }
                }
                withContext(NonCancellable) { stopped.await() }
                trace?.scanEvent("release", kind, cacheOnly)
            }
        }
    }

    data class Result(
        val audio: Map<Long, Int>,
        val pictures: List<ContentAdDetector.Picture>,
        val matches: List<AdSegment> = emptyList(),
    )

    private inner class Scan(
        private val media: VideoAdPreviewMedia,
        private val range: AdSegment,
        private val picture: Boolean,
        private val openingTemplates: List<List<Int>>,
        private val cacheOnly: Boolean,
        private val maxReadBytes: Long,
        private val networkBytes: VideoNetworkBytes?,
        private val complete: (Result?) -> Unit,
    ) : Player.Listener {
        private val openingScan = openingTemplates.isNotEmpty()
        private var lastCheckedSample = -1L
        private var player: ExoPlayer? = null
        private var surface: PlaceholderSurface? = null
        private var finished = false
        private val audio = PreviewAudio()
        private val frames = PreviewPictures()
        private val checkCompletion = object : Runnable {
            override fun run() {
                val current = player ?: return
                if (openingScan) {
                    val samples = audio.snapshot()
                    val latest = samples.keys.lastOrNull() ?: -1L
                    if (latest > lastCheckedSample) {
                        lastCheckedSample = latest
                        val matches = ContentAdDetector.match(openingTemplates, samples)
                        if (matches.isNotEmpty()) {
                            stop()
                            complete(Result(samples, emptyList(), matches))
                            return
                        }
                    }
                } else if (current.currentPosition >= range.endMs - range.startMs + 750 &&
                    audio.hasCoverage(range) && frames.hasFrames()) {
                    // Video effects can keep the renderer active after the clipped input is exhausted.
                    finish(true)
                    return
                }
                worker.postDelayed(this, if (openingScan) 100 else 200)
            }
        }

        fun start() {
            try {
                val renderers = object : DefaultRenderersFactory(appCtx) {
                    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink {
                        return audio.wrap(checkNotNull(super.buildAudioSink(context, false, false)))
                    }
                }
                val loadControl = DefaultLoadControl.Builder().setTargetBufferBytes(3 * 1024 * 1024)
                if (openingScan) loadControl.setBufferDurationsMs(2_000, 12_000, 0, 0)
                else loadControl.setBufferDurationsMs(2_000, 5_000, 150, 500)
                val created = ExoPlayer.Builder(appCtx, renderers)
                    .setLooper(worker.looper)
                    .setLoadControl(loadControl.build())
                    .build()
                player = created
                created.addListener(this)
                created.trackSelectionParameters = created.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !picture)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .setForceLowestBitrate(true).build()
                if (picture) {
                    val output = PlaceholderSurface.newInstance(appCtx, false)
                    surface = output
                    created.setVideoEffects(listOf(
                        FrameDropEffect.createDefaultFrameDropEffect(5f),
                        ByteBufferGlEffect(frames),
                    ))
                    created.setVideoSurface(output)
                    for (index in 0 until created.rendererCount) {
                        if (created.getRendererType(index) == C.TRACK_TYPE_VIDEO) {
                            created.createMessage(created.getRenderer(index)).setType(Renderer.MSG_SET_VIDEO_OUTPUT_RESOLUTION)
                                .setPayload(Size(32, 24)).send()
                        }
                    }
                }
                created.volume = 0f
                if (openingScan) {
                    val speed = DefaultAudioSink.MAX_PLAYBACK_SPEED
                    created.playbackParameters = PlaybackParameters(speed, speed)
                } else {
                    created.setPlaybackSpeed(if (picture) 3f else 6f)
                }
                val source = ClippingMediaSource.Builder(media.createSource(cacheOnly, networkBytes, maxReadBytes))
                    .setStartPositionMs(range.startMs).setEndPositionMs(range.endMs).build()
                created.setMediaSource(source)
                created.prepare()
                created.playWhenReady = true
                if (openingScan || picture) worker.post(checkCompletion)
            } catch (_: RuntimeException) {
                finish(false)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) finish(true)
        }

        override fun onPlayerError(error: PlaybackException) = finish(false)

        private fun finish(success: Boolean) {
            if (finished) return
            stop()
            if (!success) {
                complete(null)
                return
            }
            val signatures = audio.snapshot()
            // Audio uses the media period clock. Video effects use the clipped window clock.
            val pictures = frames.snapshot().map { it.copy(positionMs = it.positionMs + range.startMs) }
            if (signatures.isEmpty() || abs(signatures.keys.first() - range.startMs) > 1_000 ||
                signatures.keys.last() < range.endMs - 1_000) {
                complete(null)
                return
            }
            complete(Result(signatures, pictures, ContentAdDetector.match(openingTemplates, signatures)))
        }

        fun stop() {
            if (finished) return
            finished = true
            worker.removeCallbacks(checkCompletion)
            try {
                player?.removeListener(this)
                player?.release()
            } finally {
                player = null
                surface?.release()
                surface = null
            }
        }
    }

    private class PreviewAudio {
        private val reader = AdPcmTap.Fingerprinter()
        private val signatures = linkedMapOf<Long, Int>()
        private val tap = AdPcmTap({ 1L }) { block ->
            reader.read(block) { at, bits -> synchronized(signatures) { signatures[at] = bits } }
        }

        fun snapshot(): Map<Long, Int> = synchronized(signatures) { signatures.toMap() }

        fun hasCoverage(range: AdSegment): Boolean = synchronized(signatures) {
            val first = signatures.keys.firstOrNull() ?: return@synchronized false
            abs(first - range.startMs) <= 1_000 && signatures.keys.last() >= range.endMs - 1_000
        }

        fun wrap(output: AudioSink): AudioSink = tap.wrap(output, forcePcm = true)
    }

    private class PreviewPictures : ByteBufferGlEffect.Processor<Unit> {
        private val pictures = mutableListOf<ContentAdDetector.Picture>()

        fun snapshot(): List<ContentAdDetector.Picture> = synchronized(pictures) { pictures.toList() }
        fun hasFrames(): Boolean = synchronized(pictures) { pictures.isNotEmpty() }
        private var region = GlRect(0, 0)
        private var lastPictureMs = -1_000L

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            region = GlRect(inputWidth, inputHeight)
            return Size(9, 8)
        }

        override fun getScaledRegion(presentationTimeUs: Long): GlRect = region

        override fun processImage(image: ByteBufferGlEffect.Image, presentationTimeUs: Long): ListenableFuture<Unit> {
            val position = presentationTimeUs / 1_000
            if (position - lastPictureMs >= 240) {
                lastPictureMs = position
                val pixels = image.pixelBuffer
                val picture = adPicture(position) { x, y -> luma(pixels, y * 9 + x) }
                synchronized(pictures) { pictures += picture }
            }
            return Futures.immediateFuture(Unit)
        }

        private fun luma(pixels: ByteBuffer, index: Int): Int {
            val offset = 4 * index
            return adLuma(pixels[offset].toInt() and 255, pixels[offset + 1].toInt() and 255,
                pixels[offset + 2].toInt() and 255)
        }

        override fun finishProcessingAndBlend(outputFrame: GlTextureInfo, presentationTimeUs: Long, result: Unit) = Unit
        override fun release() = Unit
    }
}
