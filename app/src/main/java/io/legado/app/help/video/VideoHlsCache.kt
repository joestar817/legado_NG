package io.legado.app.help.video

import android.annotation.SuppressLint
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UriUtil
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import io.legado.app.help.exoplayer.VideoDiskCache

@SuppressLint("UnsafeOptInUsageError")
internal class VideoHlsCache private constructor(val frames: List<Frame>, val resources: List<DataSpec>) {
    data class Frame(val startMs: Long, val endMs: Long, val segment: DataSpec, val init: DataSpec?)
    private data class Range(val uri: Uri, val offset: Long, val length: Long)
    private val allowed = resources.mapTo(HashSet()) { Range(it.uri, it.position, it.length) }

    fun frameAt(position: Long): Frame? {
        val match = frames.binarySearchBy(position) { it.startMs }
        val index = if (match < 0) -match - 2 else match
        return frames.getOrNull(index)?.takeIf { position < it.endMs }
    }

    fun allows(spec: DataSpec): Boolean = spec.httpMethod == DataSpec.HTTP_METHOD_GET &&
        spec.httpBody == null && spec.httpRequestHeaders.isEmpty() && Range(spec.uri, spec.position, spec.length) in allowed

    companion object {
        fun create(playlist: HlsMediaPlaylist, namespace: String, playbackUri: Uri): VideoHlsCache? {
            if (!playlist.hasEndTag || playlist.protectionSchemes != null || playlist.segments.size !in 1..1_200 ||
                playlist.trailingParts.isNotEmpty()
            ) return null
            val excluded = HashSet<Uri>()
            excluded += Uri.parse(playlist.baseUri)
            excluded += playbackUri
            val mediaUris = HashSet<Range>()
            val initRanges = HashSet<Range>()
            val frames = ArrayList<Frame>(playlist.segments.size)
            val resources = LinkedHashMap<Range, DataSpec>()

            fun resource(segment: HlsMediaPlaylist.Segment): DataSpec? {
                if (segment.fullSegmentEncryptionKeyUri != null || segment.drmInitData != null || segment.hasGapTag ||
                    segment.byteRangeOffset < 0 || segment.byteRangeLength != C.LENGTH_UNSET.toLong() && segment.byteRangeLength <= 0
                ) return null
                val uri = UriUtil.resolveToUri(playlist.baseUri, segment.url)
                if (uri.scheme !in setOf("http", "https") || uri in excluded ||
                    !uri.host.equals(playbackUri.host, true) || uri.scheme != playbackUri.scheme || uri.port != playbackUri.port
                ) return null
                val range = Range(uri, segment.byteRangeOffset, segment.byteRangeLength)
                return resources.getOrPut(range) {
                    DataSpec.Builder().setUri(uri).setKey(VideoDiskCache.keyFor(namespace, uri.toString()))
                        .setPosition(range.offset).setLength(range.length).build()
                }
            }

            for (segment in playlist.segments) {
                if (segment.parts.isNotEmpty()) return null
                val init = segment.initializationSegment?.let { resource(it) ?: return null }
                if (init != null) initRanges += Range(init.uri, init.position, init.length)
                val media = resource(segment) ?: return null
                if (!mediaUris.add(Range(media.uri, media.position, media.length))) return null
                val start = segment.relativeStartTimeUs / 1_000
                val end = (segment.relativeStartTimeUs + segment.durationUs) / 1_000
                frames += Frame(start, end, media, init)
            }
            // Shared fMP4 files are safe only when every occurrence has an explicit, disjoint byte range.
            for ((_, entries) in resources.keys.groupBy { it.uri }) {
                if (entries.size > 1) {
                    var end = 0L
                    for (range in entries.sortedBy { it.offset }) {
                        if (range.length <= 0 || range.offset < end || range.offset > Long.MAX_VALUE - range.length) return null
                        end = range.offset + range.length
                    }
                }
            }
            if (mediaUris.any { it in initRanges }) return null
            return VideoHlsCache(frames, resources.values.toList())
        }
    }
}
