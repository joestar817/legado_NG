package io.legado.app.help.tts

import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/** C 版心声。每个片段独立，在变速后处理交错 PCM16，不改变采样帧数。 */
internal class TtsThoughtEffect(sampleRate: Int, channelCount: Int, speed: Float) {

    private val channels = Array(channelCount) { Channel(sampleRate, speed) }
    // 保留最后 18 ms，只淡出额外的效果声。无需知道音频文件时长，也不追加静音。
    private val dry = FloatArray((sampleRate * 0.018).roundToInt().coerceAtLeast(1) * channelCount)
    private val mixed = FloatArray(dry.size)
    private var head = 0
    private var pending = 0
    val pendingBytes: Int get() = pending * 2

    fun process(input: ByteBuffer, output: ByteBuffer, volumeGain: Float) {
        val gain = volumeGain * HEADROOM
        while (input.remaining() >= channels.size * 2) {
            for (channel in channels) {
                if (pending == dry.size) {
                    output.putShort(limit(mixed[head] * gain))
                    head = (head + 1) % dry.size
                    pending--
                }
                val slot = (head + pending) % dry.size
                val x = input.short / 32768f
                dry[slot] = x
                mixed[slot] = channel.process(x)
                pending++
            }
        }
    }

    fun finish(output: ByteBuffer, volumeGain: Float) {
        val frames = pending / channels.size
        val gain = volumeGain * HEADROOM
        repeat(frames) { frame ->
            val weight = (0.5 - 0.5 * cos(PI * (frames - 1 - frame) / frames)).toFloat()
            repeat(channels.size) {
                val sample = dry[head] + (mixed[head] - dry[head]) * weight
                output.putShort(limit(sample * gain))
                head = (head + 1) % dry.size
            }
        }
        pending = 0
    }

    private fun limit(x: Float): Short {
        val excess = abs(x) - 0.90f
        val sample = if (excess <= 0f) x else {
            val peak = 0.90f + 0.098f * excess / (excess + 0.098f)
            if (x < 0f) -peak else peak
        }
        return (sample * 32768f).roundToInt().toShort()
    }

    private class Delay(val frames: Int) {
        private val data = FloatArray(frames)
        private var index = 0

        fun read() = data[index]

        fun past(offset: Int): Float {
            val i = index - offset
            return data[if (i < 0) i + frames else i]
        }

        fun push(x: Float) {
            data[index] = x
            if (++index == frames) index = 0
        }

        fun diffuse(x: Float, gain: Float): Float {
            val y = read() - gain * x
            push(x + gain * y)
            return y
        }
    }

    private class Channel(private val rate: Int, speed: Float) {
        private fun frames(ms: Double) = (ms * rate / 1000).roundToInt().coerceAtLeast(1)
        private fun filter(hz: Double) = (1 - exp(-2 * PI * hz / rate)).toFloat()
        private val highPass = filter(275.0)
        private val lowPass = filter(5300.0)
        private val damping = filter(4650.0)
        private val warmth = filter(490.0)
        private val softness = filter(3250.0)
        private val attack = (1 - exp(-1.0 / (0.0025 * rate))).toFloat()
        private val release = (1 - exp(-1.0 / (0.024 * rate))).toFloat()
        private val hold = exp(-1.0 / (0.37 * rate)).toFloat()
        private val taps = intArrayOf(frames(24.0), frames(30.6), frames(38.3), frames(48.8))
        private val history = Delay(taps.last() + 1)
        private val d1 = Delay(frames(3.91))
        private val d2 = Delay(frames(6.89))
        private val d3 = Delay(frames(11.53))
        private val lines = Array(8) { Delay(frames(DELAYS_MS[it]) or 1) }
        private val damped = FloatArray(8)
        private val mix = FloatArray(8)
        private val feedback: FloatArray
        private val level: Float
        private var bass = 0f
        private var treble = 0f
        private var body = 0f
        private var soft = 0f
        private var envelope = 0f
        private var reference = 0f

        init {
            val tempo = speed.toDouble().coerceIn(1.0, 2.5)
            val decay = 0.625 * tempo.pow(-0.70)
            level = (0.515 * tempo.pow(-0.25)).toFloat()
            feedback = FloatArray(8) { 0.001.pow(lines[it].frames / (rate * decay)).toFloat() }
        }

        fun process(x: Float): Float {
            body += warmth * (x - body)
            soft += softness * (x - soft)
            val direct = x + 0.060f * body - 0.070f * (x - soft)
            bass += highPass * (x - bass)
            treble += lowPass * (x - bass - treble)
            val first = history.past(taps[0])
            val early = 0.74f * first - 0.47f * history.past(taps[1]) +
                0.41f * history.past(taps[2]) + 0.25f * history.past(taps[3])
            history.push(treble)

            // 8 路反馈延迟线，正交混合使尾音扩散，避免单次回声重复字音。
            val input = SCALE * d3.diffuse(d2.diffuse(d1.diffuse(first, 0.61f), -0.56f), 0.52f)
            var tail = 0f
            for (i in lines.indices) {
                val value = lines[i].read()
                tail += value * SIGNS[i]
                damped[i] += damping * (value - damped[i])
                mix[i] = feedback[i] * damped[i]
            }
            var step = 1
            while (step < mix.size) {
                var start = 0
                while (start < mix.size) {
                    for (i in start until start + step) {
                        val a = mix[i]
                        val b = mix[i + step]
                        mix[i] = a + b
                        mix[i + step] = a - b
                    }
                    start += step * 2
                }
                step *= 2
            }
            for (i in lines.indices) lines[i].push(SCALE * mix[i] + input)

            val value = abs(x)
            envelope += (if (value > envelope) attack else release) * (value - envelope)
            reference = max(envelope, reference * hold)
            val duck = 1f - 0.59f * envelope / (envelope + 0.33f * reference + 0.0008f)
            return direct + (0.065f * early + level * tail) * duck
        }
    }

    private companion object {
        const val HEADROOM = 0.86596435f // −1.25 dB
        const val SCALE = 0.35355339059f // 1 / sqrt(8)
        val DELAYS_MS = doubleArrayOf(19.7, 23.9, 29.3, 31.7, 36.1, 39.7, 43.7, 49.1)
        val SIGNS = floatArrayOf(1f, -1f, 1f, 1f, -1f, 1f, -1f, -1f)
    }
}
