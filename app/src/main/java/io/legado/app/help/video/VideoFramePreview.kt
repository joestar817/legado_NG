package io.legado.app.help.video

import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import android.os.SystemClock
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import io.legado.app.utils.MD5Utils
import io.legado.features.api.source.VideoThumbnail
import okhttp3.HttpUrl
import okhttp3.Request
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

internal data class VideoFramePreviewState(
    val revision: Int? = null,
    val bitmap: Bitmap? = null,
) {
    val visible get() = revision != null
}

internal class VideoFramePreview(private val scope: CoroutineScope) {
    private val mutableState = MutableStateFlow(VideoFramePreviewState())
    val state = mutableState.asStateFlow()
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    private class Media(
        val key: String,
        val local: File?,
        val cachedAddress: String?,
        val coarseInterval: Long,
        var storyboard: VideoStoryboard?,
        var loadThumbnails: (suspend () -> List<VideoThumbnail>?)?,
        val address: String,
        val duration: Long,
        val headers: Map<String, String>,
    ) {
        val triedImages = mutableSetOf<HttpUrl>()
        var nextPrefetchAt = 0L
        var coarseCursor = 0L
        var nextGenerationAt = 0L
        var consecutiveFailures = 0
        val failedSegments = mutableMapOf<Long, Int>()
    }

    private var media: Media? = null
    private var target: Pair<String, String?>? = null
    private var load: Job? = null
    private var save: Job? = null
    private var generate: Job? = null
    private var prefetch: Job? = null
    private val generationWorker = Dispatchers.IO.limitedParallelism(1)
    private val imageReader = Dispatchers.IO.limitedParallelism(1)

    fun open(address: String, headers: Map<String, String>, duration: Long, diskCached: Boolean,
             thumbnails: List<VideoThumbnail>?, loadThumbnails: (suspend () -> List<VideoThumbnail>?)?) {
        val uri = Uri.parse(address)
        val local = when (uri.scheme) {
            "file" -> uri.path?.let(::File)
            null -> address.takeIf { it.startsWith("/") }?.let(::File)
            else -> null
        }
        val key = MD5Utils.md5Encode(buildString {
            append(address)
            append('|').append(duration)
            local?.let { append('|').append(it.lastModified()).append('|').append(it.length()) }
            headers.toSortedMap(String.CASE_INSENSITIVE_ORDER).forEach { (name, value) ->
                append('|').append(name.length).append(':').append(name)
                append('|').append(value.length).append(':').append(value)
            }
        })
        val coarseInterval = maxOf(12_000, (duration / 240 + 2_999) / 3_000 * 3_000)
        val cachedAddress = address.takeIf { diskCached && local == null && uri.scheme in setOf("http", "https") }
        if (media?.key != key) {
            clear()
            media = Media(key, local, cachedAddress, coarseInterval,
                thumbnails?.takeIf { it.isNotEmpty() }?.let { VideoStoryboard(address, it, duration) },
                loadThumbnails, address, duration, headers)
        }
    }

    fun begin(revision: Int, position: Long) {
        cancel()
        generate?.cancel()
        stopPrefetch()
        moveTo(revision, position)
    }

    fun move(revision: Int, position: Long) {
        if (state.value.revision == revision) moveTo(revision, position)
    }

    private fun moveTo(revision: Int, position: Long) {
        val current = media
        if (current == null) {
            mutableState.value = VideoFramePreviewState(revision)
            return
        }
        val fine = fineSlot(position)
        val source = current.storyboard?.at(position)?.slot
        val requested = fine to source
        if (state.value.revision == revision && target == requested) return
        target = requested
        val coarse = coarseSlot(current, position)
        load?.cancel()
        val fineImage = cache[fine]
        mutableState.value = VideoFramePreviewState(revision, fineImage ?: source?.let(cache::get) ?: cache[coarse])
        if (fineImage != null) return
        load = scope.launch {
            val result = withContext(imageReader) {
                ensureActive()
                VideoTimelineImages.read(current.key, fine)?.let { fine to it }
                    ?: source?.let { VideoTimelineImages.read(current.key, it)?.let { bitmap -> it to bitmap } }
                    ?: VideoTimelineImages.read(current.key, coarse)?.let { coarse to it }
            } ?: return@launch
            if (media === current && state.value.revision == revision && target == requested) {
                cache.put(result.first, result.second)
                mutableState.value = VideoFramePreviewState(revision, result.second)
            }
        }
    }

    val hasMedia get() = media != null

    fun sample(position: Long, capture: () -> Bitmap?) {
        val current = media ?: return
        if (state.value.visible) return
        val slot = fineSlot(position)
        if (cache[slot] != null) return
        val frame = runCatching(capture).getOrNull() ?: return
        cache.put(slot, frame)
        if (save?.isActive != true) {
            save = scope.launch(Dispatchers.IO) {
                VideoTimelineImages.write(current.key, slot, frame)
            }
        }
    }

    fun fill(duration: Long, segments: Pair<AdPreviewSegments, HlsMediaPlaylist>?) {
        val current = media ?: return
        if (state.value.visible || generate?.isActive == true ||
            (current.consecutiveFailures >= 3 || current.local == null && current.cachedAddress == null) && segments == null) return
        val now = SystemClock.elapsedRealtime()
        if (now < current.nextGenerationAt) return
        current.nextGenerationAt = now + 1_500
        generate = scope.launch {
            val result = withContext(generationWorker) {
                val interval = current.coarseInterval
                val segment = segments?.let { (store, playlist) ->
                    store.frameSegment(playlist, 3_000) {
                        current.failedSegments.getOrDefault(it, 0) < 2 &&
                            !VideoTimelineImages.contains(current.key, fineSlot(it))
                    }
                }
                if (segment != null) {
                    val slot = fineSlot(segment.position)
                    val bitmap = VideoTimelineFrames.segmentFrame(segment.init, segment.media, segment.offset)
                    if (bitmap == null) {
                        current.failedSegments[segment.position] = (current.failedSegments[segment.position] ?: 0) + 1
                        return@withContext null
                    }
                    ensureActive()
                    VideoTimelineImages.write(current.key, slot, bitmap)
                    return@withContext slot to bitmap
                }
                if (segments != null || current.consecutiveFailures >= 3 || current.local == null &&
                    (current.cachedAddress == null || !VideoTimelineFrames.canReadCache(current.cachedAddress))) return@withContext null
                val total = (duration - 1) / interval + 1
                val groups = minOf(12, total)
                val stride = (total + groups - 1) / groups
                // Visit distant regions first, then fill the gaps.
                while (current.coarseCursor < groups * stride) {
                    val cursor = current.coarseCursor
                    val at = ((cursor % groups) * stride + cursor / groups) * interval
                    if (at >= duration) {
                        current.coarseCursor++
                        continue
                    }
                    val slot = coarseSlot(current, at)
                    if (VideoTimelineImages.contains(current.key, slot)) {
                        current.coarseCursor++
                        continue
                    }
                    val bitmap = current.local?.let { VideoTimelineFrames.fileFrame(it, at) }
                        ?: current.cachedAddress?.let { VideoTimelineFrames.cachedFrame(it, at) }
                    ensureActive()
                    current.coarseCursor++
                    if (bitmap == null) {
                        current.consecutiveFailures++
                        return@withContext null
                    }
                    current.consecutiveFailures = 0
                    VideoTimelineImages.write(current.key, slot, bitmap)
                    return@withContext slot to bitmap
                }
                null
            } ?: return@launch
            if (media === current) cache.put(result.first, result.second)
        }
    }

    fun prefetchSource() {
        val current = media ?: return
        if (current.storyboard == null && current.loadThumbnails == null) return
        if (state.value.visible || prefetch?.isActive == true) return
        val now = SystemClock.elapsedRealtime()
        if (now < current.nextPrefetchAt) return
        current.nextPrefetchAt = now + 1_500
        prefetch = scope.launch {
            val storyboard = current.storyboard ?: run {
                val load = current.loadThumbnails
                val thumbnails = try {
                    withTimeoutOrNull(8_000) { withContext(Dispatchers.IO) { load?.invoke() } }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                current.loadThumbnails = null
                thumbnails?.let { VideoStoryboard(current.address, it, current.duration) }
                    ?.also { current.storyboard = it } ?: return@launch
            }
            val next = withContext(Dispatchers.IO) {
                storyboard.images.entries.firstOrNull { (image, tiles) ->
                    image !in current.triedImages && tiles.any { !VideoTimelineImages.contains(current.key, it.slot) }
                }
            } ?: return@launch
            val request = Request.Builder().url(next.key)
            if (storyboard.sameOrigin(next.key)) {
                current.headers.forEach { (name, value) ->
                    if (name.lowercase() in storyboardHeaders) runCatching { request.header(name, value) }
                }
            }
            val bytes = VideoStoryboard.download(request.build())
            if (bytes != null) withContext(Dispatchers.IO) {
                for (tile in next.value) {
                    ensureActive()
                    if (VideoTimelineImages.contains(current.key, tile.slot)) continue
                    val decoded = VideoStoryboard.decode(bytes, tile.crop) ?: continue
                    VideoTimelineImages.write(current.key, tile.slot, decoded)
                    decoded.recycle()
                }
            }
            current.triedImages.add(next.key)
        }
    }

    fun stopPrefetch() {
        prefetch?.cancel()
    }

    fun cancel(revision: Int? = null) {
        if (revision != null && state.value.revision != revision) return
        load?.cancel()
        load = null
        target = null
        mutableState.value = VideoFramePreviewState()
    }

    fun clear() {
        cancel()
        generate?.cancel()
        stopPrefetch()
        media = null
        cache.evictAll()
    }

    private companion object {
        val storyboardHeaders = setOf("authorization", "cookie", "origin", "referer", "user-agent")
    }

    private fun fineSlot(position: Long) = "f${position / 3_000}"
    private fun coarseSlot(media: Media, position: Long) = "c${position / media.coarseInterval}"
}
