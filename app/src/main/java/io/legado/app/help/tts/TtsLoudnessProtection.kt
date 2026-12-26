package io.legado.app.help.tts

import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tan
import kotlin.math.PI

/** Downward-only segment gain. No makeup gain or frequency shaping. */
internal object TtsLoudnessPolicy {
    const val TARGET_LUFS = -17.6
    const val MAX_ATTENUATION_DB = 10.0
    const val PEAK_LIMIT = 0.65f
    const val COMPRESSOR_THRESHOLD = 0.38f

    fun gain(lufs: Double?): Float {
        if (lufs == null || !lufs.isFinite()) return 1f
        return 10.0.pow((TARGET_LUFS - lufs).coerceIn(-MAX_ATTENUATION_DB, 0.0) / 20).toFloat()
    }
}

/**
 * Streaming BS.1770-style K-weighted, gated integrated loudness for mono/stereo speech.
 * Only one 100 ms energy bucket plus a bounded list of 400 ms block energies is retained.
 */
internal class TtsIntegratedLoudness(sampleRate: Int, private val channels: Int) {
    init { require(sampleRate in 8000..192000 && channels in 1..2) }
    private val shelf = Array(channels) { Biquad.shelf(sampleRate) }
    private val highPass = Array(channels) { Biquad.highPass(sampleRate) }
    private val hopFrames = (sampleRate / 10).coerceAtLeast(1)
    private var frames = 0
    private var energy = 0.0
    private var sampleChannel = 0
    private var frameEnergy = 0.0
    private val hops = ArrayDeque<Double>(4)
    private val blocks = ArrayList<Double>()
    private var totalFrames = 0L
    private var totalEnergy = 0.0

    fun sample(input: Double) {
        val ch = sampleChannel
        val filtered = highPass[ch].filter(shelf[ch].filter(input))
        frameEnergy += filtered * filtered
        sampleChannel++
        if (sampleChannel != channels) return
        sampleChannel = 0
        energy += frameEnergy
        totalEnergy += frameEnergy
        totalFrames++
        frameEnergy = 0.0
        frames++
        if (frames == hopFrames) {
            if (hops.size == 4) hops.removeFirst()
            hops.addLast(energy / hopFrames)
            if (hops.size == 4) blocks += hops.average()
            frames = 0
            energy = 0.0
        }
    }

    fun integratedLufs(): Double? {
        if (totalFrames == 0L || sampleChannel != 0) return null
        val candidates = if (blocks.isEmpty()) listOf(totalEnergy / totalFrames) else blocks
        val absolute = candidates.filter { lufs(it) >= -70.0 }
        if (absolute.isEmpty()) return null
        val relativeThreshold = lufs(absolute.average()) - 10.0
        val gated = absolute.filter { lufs(it) >= relativeThreshold }
        return if (gated.isEmpty()) null else lufs(gated.average())
    }

    private fun lufs(value: Double): Double = -0.691 + 10 * log10(value.coerceAtLeast(1e-30))

    private class Biquad(
        private val b0: Double, private val b1: Double, private val b2: Double,
        private val a1: Double, private val a2: Double,
    ) {
        private var z1 = 0.0
        private var z2 = 0.0
        fun filter(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
        companion object {
            fun shelf(rate: Int): Biquad {
                val k = tan(PI * 1681.974450955533 / rate)
                val q = 0.7071752369554196
                val vh = 10.0.pow(3.999843853973347 / 20.0)
                val vb = vh.pow(0.4996667741545416)
                val a0 = 1 + k / q + k * k
                return Biquad(
                    (vh + vb * k / q + k * k) / a0,
                    2 * (k * k - vh) / a0,
                    (vh - vb * k / q + k * k) / a0,
                    2 * (k * k - 1) / a0,
                    (1 - k / q + k * k) / a0,
                )
            }
            fun highPass(rate: Int): Biquad {
                val k = tan(PI * 38.13547087602444 / rate)
                val q = 0.5003270373238773
                val a0 = 1 + k / q + k * k
                return Biquad(1.0, -2.0, 1.0, 2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0)
            }
        }
    }
}

/**
 * B-style 2:1 soft-knee compression, 2/70 ms attack/release, then a linked
 * instantaneous peak limiter with 65 ms release. No frame delay, so subtitle
 * timing, seeks, EOS and chapter boundaries keep their original PCM lengths.
 */
internal class TtsLoudnessDynamics(sampleRate: Int) {
    private val attack = exp(-1.0 / (sampleRate * 0.002)).toFloat()
    private val release = exp(-1.0 / (sampleRate * 0.070)).toFloat()
    private val limiterRelease = exp(-1.0 / (sampleRate * 0.065)).toFloat()
    private var envelope = 0f
    private var limiterGain = 1f

    fun frameGain(peak: Float): Float {
        val coefficient = if (peak > envelope) attack else release
        envelope = coefficient * envelope + (1f - coefficient) * peak
        val threshold = TtsLoudnessPolicy.COMPRESSOR_THRESHOLD
        // A factor-of-two soft knee, matching the moderate B experiment.
        val lower = threshold / 1.41421356f
        val upper = threshold * 1.41421356f
        val compressorGain = when {
            envelope <= lower -> 1f
            envelope >= upper -> kotlin.math.sqrt(threshold / envelope)
            else -> {
                val db = 20.0 * log10((envelope / threshold).toDouble())
                val kneeDb = 20.0 * log10(1.41421356)
                10.0.pow(-0.5 * (db + kneeDb).pow(2) / (4 * kneeDb) / 20).toFloat()
            }
        }
        val compressedPeak = peak * compressorGain
        val desiredLimiter = if (compressedPeak > TtsLoudnessPolicy.PEAK_LIMIT) {
            TtsLoudnessPolicy.PEAK_LIMIT / compressedPeak
        } else 1f
        limiterGain = min(desiredLimiter, limiterGain * limiterRelease + (1f - limiterRelease))
        return compressorGain * limiterGain
    }

    fun pcm(sample: Float, gain: Float): Short = (sample * gain * 32768f)
        .roundToInt().coerceIn(-21299, 21299).toShort()
}
