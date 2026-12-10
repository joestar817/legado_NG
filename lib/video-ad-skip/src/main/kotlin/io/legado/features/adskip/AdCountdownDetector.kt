package io.legado.features.adskip

import kotlin.math.abs

class AdCountdownDetector {
    private data class Reading(val positionMs: Long, val seconds: Int)

    private val countdown = "(\\d{1,2}[:：][0-5]\\d|\\d{1,2}(?:秒|s|secs?|seconds?))"
    private val labels = listOf(
        Regex("^(?:广告|廣告)(?:[:：]|剩余|剩餘|倒计时|倒計時|还剩|還剩)*$countdown$"),
        Regex("^(?:广告|廣告)(?:将于|將於|将在|將在)?${countdown}后(?:结束|結束)$"),
        Regex("^(?:ad|advertisement)(?:endsin|timeleft|remaining|:)?$countdown$", RegexOption.IGNORE_CASE),
    )
    private var previous: Reading? = null
    val hasCandidate: Boolean get() = previous != null

    fun inspect(positionMs: Long, durationMs: Long, lines: Iterable<String>): AdSegment? {
        val values = lines.mapNotNull(::readSeconds).distinct()
        val seconds = values.singleOrNull()
        if (seconds == null || seconds !in 2..90) {
            reset()
            return null
        }
        val first = previous
        val elapsed = positionMs - (first?.positionMs ?: positionMs)
        if (first != null && first.seconds == seconds && elapsed in 1..1_500) return null
        previous = Reading(positionMs, seconds)
        if (first == null || elapsed !in 700..7_000 || seconds >= first.seconds ||
            abs(elapsed - (first.seconds - seconds) * 1_000L) > 1_150) return null

        // A displayed whole second can be rounded up. Stop on the ad side of the boundary.
        val remainingMs = (seconds - 1) * 1_000L
        if (positionMs < 0 || positionMs >= durationMs - remainingMs || remainingMs < 2_000) return null
        reset()
        return AdSegment(positionMs, positionMs + remainingMs)
    }

    fun reset() { previous = null }

    private fun readSeconds(line: String): Int? {
        val compact = line.filterNot(Char::isWhitespace)
        val value = labels.firstNotNullOfOrNull { it.matchEntire(compact)?.groupValues?.get(1) } ?: return null
        val parts = value.split(':', '：')
        return if (parts.size == 2) parts[0].toInt() * 60 + parts[1].toInt()
        else value.takeWhile(Char::isDigit).toIntOrNull()
    }
}
