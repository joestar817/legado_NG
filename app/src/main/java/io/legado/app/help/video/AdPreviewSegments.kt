package io.legado.app.help.video

import android.annotation.SuppressLint
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UriUtil
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import io.legado.features.adskip.AdSegment
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException

/** Ephemeral, read-only to preview. Never consult this for playback or share it across prepares. */
@SuppressLint("UnsafeOptInUsageError")
internal class AdPreviewSegments {
    private data class Key(val uri: Uri, val position: Long, val length: Long)

    private class Session(val playlist: HlsMediaPlaylist) {
        val entries = LinkedHashMap<Key, ByteArray>()
        var bytes = 0
        val allowed by lazy(LazyThreadSafetyMode.PUBLICATION) {
            val media = HashSet<Key>()
            val repeated = HashSet<Key>()
            val init = HashSet<Key>()
            val excludedUris = hashSetOf(Uri.parse(playlist.baseUri))
            fun excludeKey(segment: HlsMediaPlaylist.Segment) {
                segment.fullSegmentEncryptionKeyUri?.let { excludedUris += UriUtil.resolveToUri(playlist.baseUri, it) }
            }
            for (segment in playlist.segments) {
                excludeKey(segment)
                val mediaKey = key(segment)
                if (!media.add(mediaKey) || segment.fullSegmentEncryptionKeyUri != null || segment.drmInitData != null || segment.hasGapTag) repeated += mediaKey
                segment.initializationSegment?.let {
                    excludeKey(it)
                    if (it.fullSegmentEncryptionKeyUri == null && it.drmInitData == null) init += key(it)
                }
            }
            // A reused media URI/range may represent different time ranges in a server-stitched playlist.
            buildSet {
                media.filterTo(this) { it !in repeated && it !in init && it.uri !in excludedUris }
                init.filterTo(this) { it !in media && it.uri !in excludedUris }
            }
        }

        fun key(segment: HlsMediaPlaylist.Segment) = Key(UriUtil.resolveToUri(playlist.baseUri, segment.url),
            segment.byteRangeOffset, segment.byteRangeLength)
    }

    private class Capture(expected: Long) {
        private val fixed = if (expected > 0) ByteArray(expected.toInt()) else null
        private val stream = if (fixed == null) ByteArrayOutputStream(16_384) else null
        var size = 0
            private set
        var ended = false

        fun append(buffer: ByteArray, offset: Int, count: Int): Boolean {
            if (count > (fixed?.size ?: MAX_SEGMENT) - size) return false
            if (fixed != null) buffer.copyInto(fixed, size, offset, offset + count)
            else stream?.write(buffer, offset, count)
            size += count
            return true
        }

        fun complete(): ByteArray? = when {
            fixed != null -> fixed.takeIf { size == it.size }
            ended && size > 0 -> stream?.toByteArray()
            else -> null
        }
    }

    @Volatile private var current: Session? = null

    fun configure(playlist: HlsMediaPlaylist?) {
        if (current?.playlist !== playlist) current = playlist?.let(::Session)
    }

    fun observe(upstream: DataSource): DataSource = object : DataSource by upstream {
        private var session: Session? = null
        private var key: Key? = null
        private var data: Capture? = null

        override fun open(dataSpec: DataSpec): Long {
            val length = upstream.open(dataSpec)
            val active = current ?: return length
            val request = dataSpec.mediaKey() ?: return length
            val expected = if (request.length != C.LENGTH_UNSET.toLong()) request.length else length
            if (expected > MAX_SEGMENT || expected == 0L || request !in active.allowed ||
                synchronized(active) { request in active.entries }) return length
            session = active
            key = request
            data = Capture(expected)
            return length
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = upstream.read(buffer, offset, length)
            val output = data ?: return read
            if (session !== current || read > 0 && !output.append(buffer, offset, read)) data = null
            else if (read == C.RESULT_END_OF_INPUT) output.ended = true
            return read
        }

        override fun close() {
            try {
                upstream.close()
                val active = session
                val request = key
                if (active != null && active === current && request != null) {
                    val bytes = data?.complete() ?: return
                    synchronized(active) {
                        if (active === current && request !in active.entries) {
                            active.entries[request] = bytes
                            active.bytes += bytes.size
                            while (active.bytes > MAX_TOTAL || active.entries.size > 32) {
                                val iterator = active.entries.values.iterator()
                                active.bytes -= iterator.next().size
                                iterator.remove()
                            }
                        }
                    }
                }
            } finally {
                data = null
                session = null
                key = null
            }
        }
    }

    internal data class FrameSegment(val position: Long, val offset: Long, val init: ByteArray?, val media: ByteArray)

    fun frameSegment(playlist: HlsMediaPlaylist, interval: Long, needsFrame: (Long) -> Boolean): FrameSegment? {
        val session = current?.takeIf { it.playlist === playlist } ?: return null
        val entries = synchronized(session) { session.entries.toMap() }
        if (entries.isEmpty()) return null
        for (segment in playlist.segments) {
            val media = entries[session.key(segment)] ?: continue
            val initialization = segment.initializationSegment
            val init = if (initialization == null) null else entries[session.key(initialization)] ?: continue
            val startMs = segment.relativeStartTimeUs / 1_000
            val endMs = (segment.relativeStartTimeUs + segment.durationUs) / 1_000
            val position = ((startMs + interval - 1) / interval) * interval
            if (position + interval <= endMs && needsFrame(position)) return FrameSegment(position, position - startMs, init, media)
        }
        return null
    }

    fun factory(playlist: HlsMediaPlaylist, fallback: DataSource.Factory?): DataSource.Factory = DataSource.Factory {
        object : DataSource {
            private var active: DataSource? = null
            private val listeners = mutableListOf<TransferListener>()
            override fun addTransferListener(transferListener: TransferListener) { listeners.add(transferListener) }
            override fun getUri() = active?.uri
            override fun getResponseHeaders() = active?.responseHeaders.orEmpty()
            override fun open(dataSpec: DataSpec): Long {
                val session = current?.takeIf { it.playlist === playlist }
                val bytes = session?.let { synchronized(it) { it.entries[dataSpec.mediaKey()] } }
                val source = if (bytes != null) ByteArrayDataSource(bytes) else fallback?.createDataSource()
                    ?: throw FileNotFoundException("Ad preview segment is not buffered")
                active = source
                listeners.forEach(source::addTransferListener)
                return source.open(if (bytes == null) dataSpec else dataSpec.buildUpon()
                    .setPosition(0).setUriPositionOffset(0).setLength(bytes.size.toLong()).build())
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int) = checkNotNull(active).read(buffer, offset, length)
            override fun close() {
                val source = active
                active = null
                source?.close()
            }
        }
    }

    fun cachedWindow(playlist: HlsMediaPlaylist, range: AdSegment, minimumMs: Long, allowLaterStart: Boolean): AdSegment? {
        val session = current?.takeIf { it.playlist === playlist } ?: return null
        val segments = playlist.segments
        val first = segments.binarySearchBy(range.startMs * 1_000) { it.relativeStartTimeUs }
            .let { if (it < 0) (-it - 2).coerceAtLeast(0) else it }
        // Check only the requested window. Do URI work outside the small lock shared with the loader.
        val present = synchronized(session) { session.entries.keys.toSet() }
        var startUs: Long? = null
        var endUs = 0L
        for (index in first until segments.size) {
            val segment = segments[index]
            if (segment.relativeStartTimeUs >= range.endMs * 1_000) break
            val init = segment.initializationSegment
            if (session.key(segment) !in present || init != null && session.key(init) !in present) {
                if (!allowLaterStart) return null
                if (startUs != null && (endUs - startUs) / 1_000 >= minimumMs) break
                startUs = null
                continue
            }
            if (startUs == null) startUs = maxOf(segment.relativeStartTimeUs, range.startMs * 1_000)
            endUs = minOf(segment.relativeStartTimeUs + segment.durationUs, range.endMs * 1_000)
        }
        val start = startUs ?: return null
        val endMs = endUs / 1_000
        val startMs = (start + 999) / 1_000
        if (endMs - startMs < minimumMs || !allowLaterStart && (startMs != range.startMs || endMs != range.endMs)) return null
        return AdSegment(startMs, endMs)
    }

    private fun DataSpec.mediaKey(): Key? = if (httpMethod == DataSpec.HTTP_METHOD_GET &&
        httpRequestHeaders.isEmpty() && httpBody == null && flags == 0) Key(uri, position, length) else null

    private companion object {
        const val MAX_SEGMENT = 4 * 1024 * 1024
        const val MAX_TOTAL = 12 * 1024 * 1024
    }
}
