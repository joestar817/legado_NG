package io.legado.app.help.video

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.LruCache
import android.view.Surface
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

internal data class VideoFrameThumbnail(val position: Long, val bitmap: Bitmap)

internal data class VideoFramePreviewState(
    val visible: Boolean = false,
    val thumbnail: VideoFrameThumbnail? = null,
    val landingPosition: Long? = null,
)

internal class VideoFramePreview(private val scope: CoroutineScope) {
    private val mutableState = MutableStateFlow(VideoFramePreviewState())
    val state = mutableState.asStateFlow()
    private val cache = object : LruCache<Long, VideoFrameThumbnail>(8 * 1024 * 1024) {
        override fun sizeOf(key: Long, value: VideoFrameThumbnail) = value.bitmap.allocationByteCount
    }

    private data class Request(val position: Long, val directionRevision: Int, val exact: Boolean)

    private var engine: VideoFramePreviewEngine? = null
    private var revision: Int? = null
    private var target = 0L
    private var tolerance = 0L
    private var direction = 0
    private var directionRevision = 0
    private var lastMove = 0L
    private var lastRequestTime = 0L
    private var pending: Request? = null
    private var completed: Request? = null
    private var scheduled: Job? = null
    private var timeout: Job? = null

    fun begin(revision: Int, position: Long, tolerance: Long) {
        cancel()
        this.revision = revision
        this.tolerance = tolerance.coerceIn(250, 2_000)
        target = position
        direction = 0
        directionRevision = 0
        lastMove = SystemClock.elapsedRealtime()
        lastRequestTime = 0
        mutableState.value = VideoFramePreviewState(visible = true, thumbnail = cachedFrame())
    }

    fun attach(revision: Int, surface: Surface, createPlayer: (Long) -> ExoPlayer?) {
        if (this.revision != revision || !state.value.visible || engine != null) return
        val preview = VideoFramePreviewEngine(surface, ::onFrame, ::onFailure)
        engine = preview
        val request = Request(target, directionRevision, exact = true)
        start(request) { preview.prepare(request.position, createPlayer) }
    }

    fun onTextureUpdated(surface: Surface, capture: () -> Bitmap?) {
        engine?.takeIf { it.surface === surface }?.onTextureUpdated(capture)
    }

    fun detach(surface: Surface) {
        if (engine?.surface === surface) stopDecoding()
    }

    fun move(revision: Int, position: Long) {
        if (this.revision != revision || target == position) return
        val nextDirection = position.compareTo(target)
        if (direction != 0 && nextDirection != direction) directionRevision++
        direction = nextDirection
        target = position
        lastMove = SystemClock.elapsedRealtime()
        cachedFrame()?.let { show(it) }
        schedule()
    }

    private fun cachedFrame(): VideoFrameThumbnail? {
        val earliest = (target - tolerance).coerceAtLeast(0) / CACHE_BUCKET_MS
        val latest = (target + tolerance) / CACHE_BUCKET_MS
        return (earliest..latest).mapNotNull(cache::get)
            .filter { abs(it.position - target) <= tolerance }
            .minByOrNull { abs(it.position - target) }
    }

    private fun show(frame: VideoFrameThumbnail) {
        val current = state.value
        val previous = current.thumbnail
        if (previous == null || abs(frame.position - target) < abs(previous.position - target)) {
            mutableState.value = current.copy(thumbnail = frame)
        }
    }

    private fun onFrame(frame: VideoFrameThumbnail) {
        val request = pending ?: return
        timeout?.cancel()
        timeout = null
        pending = null
        completed = request
        cache.put(frame.position / CACHE_BUCKET_MS, frame)
        if (request.directionRevision == directionRevision) {
            if (request.exact && request.position == target && abs(frame.position - target) <= 100) {
                mutableState.value = state.value.copy(thumbnail = frame)
            } else if (abs(request.position - target) <= tolerance * 2 || state.value.thumbnail != null) {
                show(frame)
            }
        }
        schedule()
    }

    private fun schedule() {
        scheduled?.cancel()
        scheduled = null
        val preview = engine ?: return
        if (revision == null) return
        val now = SystemClock.elapsedRealtime()
        val idleAt = lastMove + 150
        val currentFrame = state.value.thumbnail
        val hasNearbyFrame = currentFrame != null && abs(currentFrame.position - target) <= tolerance
        val last = completed
        if (last?.position == target && last.exact) return
        val canSeekFast = !hasNearbyFrame && last?.position != target
        val seekAt = if (canSeekFast) minOf(lastRequestTime + 70, idleAt) else idleAt
        // During motion, use an available thumbnail and coalesce cache misses until the decoder is free.
        scheduled = scope.launch {
            delay((seekAt - now).coerceAtLeast(0))
            val request = Request(target, directionRevision, SystemClock.elapsedRealtime() >= idleAt)
            start(request) { preview.seekTo(request.position, request.exact) }
        }
    }

    private fun start(request: Request, decode: () -> Unit) {
        lastRequestTime = SystemClock.elapsedRealtime()
        pending = request
        timeout = scope.launch {
            delay(5_000)
            onFailure()
        }
        decode()
    }

    private fun onFailure() {
        stopDecoding()
        if (state.value.thumbnail == null) mutableState.value = VideoFramePreviewState()
    }

    fun finish(position: Long) {
        revision = null
        stopDecoding()
        if (!state.value.visible) return
        mutableState.value = state.value.copy(landingPosition = position)
        timeout = scope.launch {
            delay(3_000)
            cancel()
        }
    }

    fun mainFrameRendered() {
        if (state.value.landingPosition != null) cancel()
    }

    fun cancel() {
        revision = null
        stopDecoding()
        mutableState.value = VideoFramePreviewState()
    }

    fun clear() {
        cancel()
        cache.evictAll()
    }

    private fun stopDecoding() {
        scheduled?.cancel()
        scheduled = null
        timeout?.cancel()
        timeout = null
        val previous = engine
        engine = null
        pending = null
        completed = null
        previous?.release()
    }

    private companion object {
        const val CACHE_BUCKET_MS = 500L
    }
}
