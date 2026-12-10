package io.legado.features.adskip

import java.time.Instant

/** The segment boundaries supplied by the actual HLS media playlist used for playback. */
data class HlsAdSegment(val startMs: Long, val endMs: Long, val uri: String)

data class HlsAdBreaks(
    val confirmed: List<AdSegment> = emptyList(),
    val suspected: List<AdSegment> = emptyList(),
)

object HlsAdDetector {
    private data class Cue(val startMs: Long, val durationMs: Long?)

    private val attribute = Regex("(?:^|,)\\s*([A-Z0-9-]+)=(?:\"([^\"]*)\"|([^,]*))")
    private val adPath = Regex("(?:^|[/._-])(?:ad|ads|advert|advertisement|guanggao|tuiguang|sponsor)(?:[/._-]|$)", RegexOption.IGNORE_CASE)
    private val hashedAdPath = Regex("(?:^|[/._-])ad[a-f0-9]{4,}(?:[/._-]|$)", RegexOption.IGNORE_CASE)
    private val adHosts = setOf("g.doubleclick.net", "googleads.g.doubleclick.net")
    private val adClasses = setOf("ad", "ads", "advertisement", "com.apple.hls.ad")

    fun detect(tags: List<String>, segments: List<HlsAdSegment>, programStartMs: Long?): HlsAdBreaks {
        val duration = segments.lastOrNull()?.endMs ?: return HlsAdBreaks()
        // Media3 retains EXTINF lines in order. Ignore lists whose tags omit segment positions (e.g. delta updates).
        val hasCueTags = tags.count { it.startsWith("#EXTINF:") } == segments.size
        val ranges = linkedMapOf<String, Map<String, String>>()
        val confirmed = mutableListOf<AdSegment>()
        val suspected = mutableListOf<AdSegment>()
        val discontinuities = mutableSetOf<Long>()
        var segmentIndex = 0
        var cue: Cue? = null
        for (tag in tags) {
            val position = segments.getOrNull(segmentIndex)?.startMs ?: duration
            when {
                tag.startsWith("#EXTINF:") -> segmentIndex++
                tag == "#EXT-X-DISCONTINUITY" -> discontinuities += position
                tag.startsWith("#EXT-X-DATERANGE:") && programStartMs != null -> {
                    val fields = attributes(tag.substringAfter(':'))
                    fields["ID"]?.takeIf(String::isNotBlank)?.let { id -> ranges[id] = ranges[id].orEmpty() + fields }
                }
                hasCueTags && (tag == "#EXT-X-CUE-OUT" || tag.startsWith("#EXT-X-CUE-OUT:")) -> {
                    cue?.let { addUnpairedCue(it, duration, suspected) }
                    val value = tag.substringAfter(':', "")
                    cue = Cue(position, seconds(attributes(value)["DURATION"] ?: value))
                }
                hasCueTags && tag == "#EXT-X-CUE-IN" -> {
                    cue?.let { marker ->
                        val declaredEnd = marker.durationMs?.let { boundedEnd(marker.startMs, it, duration) }
                        val range = interval(marker.startMs, position, duration)
                        if (range != null) {
                            // A conflicting duration may indicate a missing or mispaired splice marker.
                            if (declaredEnd == null || kotlin.math.abs(declaredEnd - position) <= 1_000) confirmed += range
                            else interval(marker.startMs, minOf(declaredEnd, position), duration)?.let(suspected::add)
                        }
                    }
                    cue = null
                }
            }
        }
        cue?.let { addUnpairedCue(it, duration, suspected) }

        if (programStartMs != null) {
            for (fields in ranges.values) {
                if ("SCTE35-OUT" !in fields && fields["CLASS"]?.lowercase() !in adClasses) continue
                val start = date(fields["START-DATE"])?.minus(programStartMs) ?: continue
                val end = date(fields["END-DATE"])?.minus(programStartMs)
                    ?: seconds(fields["DURATION"])?.let { boundedEnd(start, it, duration) }
                if (end != null) interval(start, end, duration)?.let(confirmed::add)
                else seconds(fields["PLANNED-DURATION"])?.let {
                    interval(start, boundedEnd(start, it, duration), duration)?.let(suspected::add)
                }
            }
        }

        val keywordRanges = segments.asSequence().filter { segment ->
            val path = segmentPath(segment.uri)
            val authorityAndPath = segment.uri.substringBefore('?').substringBefore('#').substringAfter("://", "")
            adPath.containsMatchIn(path) || hashedAdPath.containsMatchIn(path) ||
                authorityAndPath.substringBefore('/').lowercase() in adHosts
        }.mapNotNull { interval(it.startMs, it.endMs, duration) }.toList()

        // Some stitched VOD playlists expose a pre-roll as a hashed `adXXXX` path
        // followed by an explicit discontinuity, but omit CUE/DATERANGE metadata.
        // Only auto-confirm such a block when both splice boundaries are explicit.
        val hashedAdBlocks = segments.groupBy { segmentPath(it.uri) }
            .filterKeys(hashedAdPath::containsMatchIn).values
            .mapNotNull { block ->
                val start = block.first().startMs
                val end = block.last().endMs
                interval(start, end, duration)?.takeIf {
                    block.zipWithNext().all { (first, next) -> first.endMs == next.startMs } &&
                        end - start in 5_000..120_000 &&
                        (start == 0L || start in discontinuities) && end in discontinuities
                }
            }
        confirmed += hashedAdBlocks
        val verified = mergeAdSegments(confirmed)
        val candidates = mergeAdSegments(suspected + keywordRanges).filter { candidate ->
            (candidate.startMs > 0 || candidate.endMs < duration) &&
                verified.none { it.startMs < candidate.endMs && candidate.startMs < it.endMs }
        }
        return HlsAdBreaks(verified, candidates)
    }

    private fun addUnpairedCue(cue: Cue, duration: Long, suspected: MutableList<AdSegment>) {
        val length = cue.durationMs ?: return
        interval(cue.startMs, boundedEnd(cue.startMs, length, duration), duration)?.let(suspected::add)
    }

    private fun interval(start: Long, end: Long, duration: Long): AdSegment? {
        val first = start.coerceAtLeast(0)
        // Explicit/misconfigured tags must not skip the entire item or continue past its end.
        return if (end > first && end <= duration && (first > 0 || end < duration)) AdSegment(first, end) else null
    }

    private fun boundedEnd(start: Long, length: Long, duration: Long): Long =
        if (start <= duration && start >= -duration && length <= duration - start) start + length
        else Long.MAX_VALUE

    private fun segmentPath(uri: String): String {
        val location = uri.substringBefore('?').substringBefore('#')
        val authorityAndPath = location.substringAfter("://", "")
        return if (authorityAndPath.isEmpty()) location else authorityAndPath.substringAfter('/', "")
    }

    private fun attributes(value: String): Map<String, String> = attribute.findAll(value).associate {
        it.groupValues[1] to (it.groups[2]?.value ?: it.groupValues[3].trim())
    }

    private fun seconds(value: String?): Long? = value?.toDoubleOrNull()
        ?.takeIf { it.isFinite() && it > 0 && it < Long.MAX_VALUE / 1000.0 }
        ?.let { (it * 1_000).toLong() }

    private fun date(value: String?): Long? = value?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
}
