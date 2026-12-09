package io.legado.features.adskip

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToInt

/** 4 kHz mono input, 125 ms frames. Scores encode the shape of the spectrum, independent of gain. */
class AdAudioSignature {
    private val input = DoubleArray(500)
    private val window = DoubleArray(input.size) { 0.5 - 0.5 * cos(2 * PI * it / (input.size - 1)) }
    private val frequencies = listOf(90, 135, 190, 270, 360, 470, 610, 770, 940, 1_140, 1_360, 1_550, 1_730, 1_900)
    private val factors = frequencies.map { 2 * cos(2 * PI * it / 4_000) }
    private val totals = DoubleArray(7)
    private val weighted = DoubleArray(input.size)
    private var nextIndex = 0
    private var available = 0
    private var lastSample = -1L

    fun add(positionUs: Long, pcm: Double, onSignature: (Long, Int) -> Unit) {
        if (positionUs < 0) return
        val sample = positionUs / 250
        if (sample != lastSample + 1) reset()
        lastSample = sample
        input[nextIndex] = pcm
        nextIndex = (nextIndex + 1) % input.size
        if (available < input.size) available++
        val start = sample + 1 - input.size
        // Overlap the fingerprints so an ad shifted between two sample boundaries can still match.
        if (available == input.size && start % 100 == 0L) onSignature(start / 4, signature())
    }

    fun reset() {
        nextIndex = 0
        available = 0
        lastSample = -1L
    }

    private fun signature(): Int {
        var energy = 0.0
        for (i in input.indices) {
            val value = input[(nextIndex + i) % input.size] * window[i]
            weighted[i] = value
            energy += value * value
        }
        if (energy < input.size * 0.000025) return 0
        totals.fill(0.0)
        for ((band, factor) in factors.withIndex()) {
            var last = 0.0
            var before = 0.0
            for (value in weighted) {
                val next = value + factor * last - before
                before = last
                last = next
            }
            totals[band / 2] += (last * last + before * before - factor * last * before).coerceAtLeast(0.0)
        }
        val peak = totals.maxOrNull()?.takeIf { it > 0 } ?: return 0
        return totals.foldIndexed(0) { i, packed, power ->
            val level = (15 + 3 * ln((power / peak).coerceAtLeast(1e-6))).roundToInt().coerceIn(0, 15)
            packed or (level shl (4 * i))
        }
    }
}
