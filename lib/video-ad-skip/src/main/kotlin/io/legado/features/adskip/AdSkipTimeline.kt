package io.legado.features.adskip

data class AdSegment(val startMs: Long, val endMs: Long) {
    init { require(startMs >= 0 && endMs > startMs) }
}

fun mergeAdSegments(segments: List<AdSegment>): List<AdSegment> {
    val merged = mutableListOf<AdSegment>()
    for (segment in segments.sortedBy(AdSegment::startMs)) {
        val previous = merged.lastOrNull()
        if (previous != null && segment.startMs <= previous.endMs) {
            merged[merged.lastIndex] = AdSegment(previous.startMs, maxOf(previous.endMs, segment.endMs))
        } else merged += segment
    }
    return merged
}

class AdSkipTimeline(segments: List<AdSegment> = emptyList()) {
    private var segments = mergeAdSegments(segments)
    private val skipped = mutableSetOf<AdSegment>()

    fun replace(segments: List<AdSegment>) {
        this.segments = mergeAdSegments(segments)
        skipped.retainAll(this.segments.toSet())
    }

    fun segmentAt(positionMs: Long): AdSegment? = segments.firstOrNull {
        positionMs >= it.startMs && positionMs < it.endMs && it !in skipped
    }?.also { skipped += it }

    fun reset() = skipped.clear()
}
