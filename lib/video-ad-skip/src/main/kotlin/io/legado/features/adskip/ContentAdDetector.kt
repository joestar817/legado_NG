package io.legado.features.adskip

import kotlin.math.abs

/** Both the saved template and the scan describe media content on a fixed time grid. */
object ContentAdDetector {
    const val AUDIO_STEP_MS = 125L
    const val MAX_AD_MS = 45_000L
    private const val MIN_AD_MS = 5_000L
    private const val EDGE_MS = 500L
    private const val NO_SOUND = 0
    private const val MISSING_AUDIO = -1
    private val allBands = 0..6

    data class Picture(val positionMs: Long, val black: Boolean, val signature: Long)

    fun learn(segment: AdSegment, audio: Map<Long, Int>): List<Int>? {
        if (segment.endMs - segment.startMs !in MIN_AD_MS..MAX_AD_MS) return null
        val start = ((segment.startMs + EDGE_MS + AUDIO_STEP_MS - 1) / AUDIO_STEP_MS) * AUDIO_STEP_MS
        val end = segment.endMs - EDGE_MS
        val template = (start until end step AUDIO_STEP_MS).map { audio[it] ?: MISSING_AUDIO }
        if (!isValidTemplate(template)) return null
        if (template.filter { it > NO_SOUND }.distinct().size < 12) return null
        if (template.count { it == NO_SOUND } > template.size / 5) return null
        if (template.take(8).count { it > NO_SOUND } < 6 || template.takeLast(8).count { it > NO_SOUND } < 6) return null
        return template
    }

    fun isValidTemplate(sample: List<Int>): Boolean =
        sample.size in 32..(MAX_AD_MS / AUDIO_STEP_MS).toInt() &&
            sample.first() != MISSING_AUDIO && sample.last() != MISSING_AUDIO &&
            sample.all { it in MISSING_AUDIO..0x0fffffff } &&
            sample.count { it == MISSING_AUDIO } <= sample.size / 32 &&
            sample.take(8).count { it == MISSING_AUDIO } <= 1 &&
            sample.takeLast(8).count { it == MISSING_AUDIO } <= 1

    fun match(templates: List<List<Int>>, audio: Map<Long, Int>): List<AdSegment> {
        if (audio.isEmpty()) return emptyList()
        val matches = mutableListOf<AdSegment>()
        val starts = audio.keys.sorted()
        for (sample in templates) {
            if (!isValidTemplate(sample)) continue
            var nextStart = 0L
            for (start in starts) {
                val last = start + (sample.size - 1) * AUDIO_STEP_MS
                if (last > starts.last()) break
                if (start < nextStart || !agrees(sample.first(), audio.getValue(start)) || last !in audio) continue
                // Reject partial matches, including windows that have not reached the far boundary yet.
                if (!matchesPart(sample, audio, start, 0, 8) ||
                    !matchesPart(sample, audio, start, sample.size - 8, sample.size)) continue
                if (!matchesPart(sample, audio, start, 0, sample.size)) continue
                // Leave an extra sample inside each matched edge for rounding and seek accuracy.
                val range = AdSegment(start + AUDIO_STEP_MS, start + (sample.size - 1) * AUDIO_STEP_MS)
                matches += range
                nextStart = range.endMs
            }
        }
        return mergeAdSegments(matches)
    }

    fun suggest(pictures: List<Picture>, audio: Map<Long, Int>): List<AdSegment> {
        val candidates = mutableListOf<AdSegment>()
        var boundary: Long? = null
        var cuts = 0
        for ((previous, next) in pictures.zipWithNext()) {
            if (next.positionMs - previous.positionMs !in 1..650) {
                boundary = null
                cuts = 0
                continue
            }
            if (!previous.black && !next.black && (previous.signature xor next.signature).countOneBits() >= 20) cuts++
            if (previous.black == next.black || !quietNear(next.positionMs, audio)) continue
            if (next.black) {
                val start = boundary ?: continue
                val length = previous.positionMs - start
                if (length in 6_000..MAX_AD_MS && cuts >= 3) candidates += AdSegment(start, previous.positionMs)
            } else {
                boundary = next.positionMs
                cuts = 0
            }
        }
        return candidates
    }

    private fun quietNear(positionMs: Long, audio: Map<Long, Int>): Boolean {
        val center = positionMs / AUDIO_STEP_MS * AUDIO_STEP_MS
        return (-2L..2L).count { audio[center + it * AUDIO_STEP_MS] == NO_SOUND } >= 2
    }

    private fun matchesPart(sample: List<Int>, audio: Map<Long, Int>, start: Long, from: Int, to: Int): Boolean {
        var misses = 0
        val allowed = (to - from) / 8
        for (i in from until to) {
            val observed = audio[start + i * AUDIO_STEP_MS]
            val matches = observed != null && sample[i] != MISSING_AUDIO && agrees(sample[i], observed)
            if (!matches && ++misses > allowed) return false
        }
        return true
    }

    private fun agrees(expected: Int, actual: Int): Boolean {
        if (expected == NO_SOUND || actual == NO_SOUND) return expected == actual
        return allBands.sumOf { band -> abs((expected shr (4 * band) and 15) - (actual shr (4 * band) and 15)) } <= 9
    }
}
