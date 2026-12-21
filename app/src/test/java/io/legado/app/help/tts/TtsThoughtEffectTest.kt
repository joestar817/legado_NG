package io.legado.app.help.tts

import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsThoughtEffectTest {
    private fun pcm(samples: Int) = ByteBuffer.allocateDirect(samples * 2).order(ByteOrder.nativeOrder())

    private fun render(signal: ShortArray, channels: Int, blockFrames: Int, speed: Float = 1f): ShortArray {
        val fx = TtsThoughtEffect(24000, channels, speed)
        val input = pcm(signal.size)
        input.asShortBuffer().put(signal)
        val result = pcm(signal.size)
        while (input.position() < input.capacity()) {
            input.limit(minOf(input.capacity(), input.position() + blockFrames * channels * 2))
            fx.process(input, result, 1f)
            assertFalse(input.hasRemaining())
        }
        fx.finish(result, 1f)
        assertEquals(0, fx.pendingBytes)
        assertEquals(signal.size * 2, result.position())
        result.flip()
        return ShortArray(signal.size).also { result.asShortBuffer().get(it) }
    }

    @Test
    fun dryOnsetAndChannelSeparationSurviveChunking() {
        val stereo = ShortArray(24000).apply { this[0] = 24000 }
        val out = render(stereo, 2, 137)
        assertArrayEquals(render(stereo, 2, 12000), out)
        assertTrue(out[0] > 0)
        assertTrue((0 until out.size / 2).all { out[2 * it + 1] == 0.toShort() })
        assertTrue(out.drop(2 * 1200).any { it != 0.toShort() })
        val fast = render(stereo, 2, 303, 2f)
        assertTrue(fast.drop(4800).sumOf { abs(it.toInt()) } < out.drop(4800).sumOf { abs(it.toInt()) })
        for (n in listOf(0, 1, 431, 432, 433)) {
            assertEquals(n, render(ShortArray(n) { 1234 }, 1, 12).size)
        }
    }

    @Test
    fun firstThoughtPreviewUsesBookSwitchAndVoiceSettings() {
        val chain = TtsMedia3AudioProcessorChain()
        val controller = TtsProfilePlaybackController(chain)
        val thought = TtsPlaybackProfile("engine", "voice", isThought = true)
        controller.register(thought, TtsVoicePlaybackParams(speedRatio = 1.2f, volumeGain = 0.8f))
        chain.setThoughtEffectEnabled(false)
        controller.setBaseRate(1.25f)
        val params = controller.activate(thought)
        controller.queueOutputParams(params)
        chain.applyPlaybackParameters(params.playbackParameters)
        val processor = chain.audioProcessors.last() as TtsPcmGainAudioProcessor
        processor.configure(AudioProcessor.AudioFormat(24000, 1, C.ENCODING_PCM_16BIT))
        processor.flush()
        assertEquals(1.5f, processor.thoughtSpeed!!, 0.0001f)
        val source = pcm(512)
        repeat(512) { source.putShort(1000) }
        source.flip()
        processor.queueInput(source)
        val dry = processor.output
        assertEquals(512 * 2, dry.remaining())
        assertEquals(800, dry.short.toInt())
        dry.position(dry.limit())
        chain.setThoughtEffectEnabled(true)
        source.rewind()
        processor.queueInput(source)
        assertEquals((512 - 432) * 2, processor.output.remaining())
    }

    @Test
    fun endOfStreamPreservesTheLastBlockStillHeldByMedia3() {
        val processor = TtsPcmGainAudioProcessor().apply {
            thoughtSpeed = 1.5f
            configure(AudioProcessor.AudioFormat(24000, 1, C.ENCODING_PCM_16BIT))
            flush()
        }
        val signal = ShortArray(2048) { (it * 9).toShort() }
        val input = pcm(signal.size)
        input.asShortBuffer().put(signal)
        processor.queueInput(input)
        val lastBlock = processor.output
        // At a speed change, Sonic can finish before the sink consumes this block.
        processor.queueEndOfStream()
        assertFalse(processor.isEnded)
        val output = pcm(signal.size)
        output.put(lastBlock)
        output.put(processor.output)
        assertTrue(processor.isEnded)
        assertEquals(input.capacity(), output.position())
        output.flip()
        val samples = ShortArray(signal.size)
        output.asShortBuffer().get(samples)
        assertArrayEquals(render(signal, 1, 97, 1.5f), samples)
    }

    @Test
    fun sameVoiceSwitchesCleanlyAndKeepsDryAudioBitExact() {
        val chain = TtsMedia3AudioProcessorChain()
        val output = chain.audioProcessors.last()
        output.configure(AudioProcessor.AudioFormat(24000, 1, C.ENCODING_PCM_16BIT))
        fun activate(thought: Boolean) {
            chain.queueOutputParams(TtsEffectivePlaybackParams(1f, 1f, 1f, thought))
            chain.applyPlaybackParameters(PlaybackParameters.DEFAULT)
            output.flush()
        }
        fun block(signal: ShortArray): ShortArray {
            val input = pcm(signal.size)
            input.asShortBuffer().put(signal)
            output.queueInput(input)
            assertFalse(input.hasRemaining())
            val data = output.output.asShortBuffer()
            return ShortArray(data.remaining()).also { data.get(it) }
        }
        val input = ShortArray(2048) { (it * 11).toShort() }
        activate(false)
        assertArrayEquals(input, block(input))
        activate(true)
        val first = block(input)
        assertEquals(input.size - 432, first.size)
        chain.queueOutputParams(TtsEffectivePlaybackParams(1f, 1f, 1f, false))
        output.queueEndOfStream()
        assertEquals(432 * 2, output.output.remaining())
        assertTrue(output.isEnded)
        activate(false)
        assertArrayEquals(input, block(input))

        activate(true)
        block(input)
        output.flush()
        assertTrue(block(ShortArray(1024)).all { it == 0.toShort() })
        chain.setThoughtEffectEnabled(false)
        val dry = block(input)
        assertEquals(432 + input.size, dry.size)
        assertArrayEquals(input, dry.copyOfRange(432, dry.size))
        assertArrayEquals(input, block(input))
        chain.setThoughtEffectEnabled(true)
        assertArrayEquals(first, block(input))
    }
}
