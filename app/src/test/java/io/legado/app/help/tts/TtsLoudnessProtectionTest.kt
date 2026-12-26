package io.legado.app.help.tts

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class TtsLoudnessProtectionTest {
    @Test
    fun targetNeverRaisesQuietAudioAndCapsAttenuation() {
        assertEquals(1f, TtsLoudnessPolicy.gain(null), 0f)
        assertEquals(1f, TtsLoudnessPolicy.gain(-21.0), 0f)
        assertEquals(1f, TtsLoudnessPolicy.gain(Double.NaN), 0f)
        assertEquals(0.31622776f, TtsLoudnessPolicy.gain(-1.0), 0.00001f)
        assertEquals(0.41687f, TtsLoudnessPolicy.gain(-10.0), 0.0001f)
    }

    @Test
    fun kWeightedIntegratedLoudnessMatchesReferenceOneKhz() {
        for (rate in listOf(24000, 44100, 48000)) {
            val meter = TtsIntegratedLoudness(rate, 1)
            repeat(rate * 2) { meter.sample(0.1 * sin(2 * PI * 1000 * it / rate)) }
            assertEquals(-23.0, meter.integratedLufs()!!, 0.35)
        }
        val silence = TtsIntegratedLoudness(24000, 1)
        repeat(24000) { silence.sample(0.0) }
        assertNull(silence.integratedLufs())
    }

    @Test
    fun preparedVolumeIsItemSpecificEvenForSameVoice() {
        val chain = TtsMedia3AudioProcessorChain(loudnessProtection = true)
        val controller = TtsProfilePlaybackController(chain)
        val quiet = TtsPlaybackProfile("engine", "voice", sourceLufs = -30.0)
        val loud = quiet.copy(sourceLufs = -7.0)
        controller.register(quiet, TtsVoicePlaybackParams(volumeGain = 0.8f))
        assertEquals(1f, controller.activate(quiet).loudnessGain, 0f)
        val params = controller.activate(loud)
        assertEquals(0.31622776f, params.loudnessGain, 0.00001f)
        assertEquals(0.8f, params.volumeGain, 0f)
        assertEquals(1f, controller.activate(quiet).loudnessGain, 0f)
    }

    @Test
    fun limiterKeepsFrameLengthAndLinkedStereoAndLeavesQuietSamplesAlone() {
        val processor = TtsPcmGainAudioProcessor(loudnessProtection = true)
        processor.configure(AudioProcessor.AudioFormat(24000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()
        val input = ByteBuffer.allocateDirect(8 * 2).order(ByteOrder.nativeOrder())
        for (v in shortArrayOf(1000, -1000, 32767, -16384, 20000, -10000, 40, -40)) input.putShort(v)
        input.flip()
        processor.queueInput(input)
        assertFalse(input.hasRemaining())
        val output = processor.output
        assertEquals(16, output.remaining())
        assertEquals(1000, output.short.toInt())
        assertEquals(-1000, output.short.toInt())
        val left = output.short.toInt()
        val right = output.short.toInt()
        assertTrue(abs(left) <= 21299)
        assertTrue(abs(right * 2 + left) <= 2)
        while (output.hasRemaining()) assertTrue(abs(output.short.toInt()) <= 21299)
        processor.queueEndOfStream()
        assertTrue(processor.isEnded)
    }

    @Test
    fun malformedPcmConsumesTheTailAndEmitsOnlyCompleteFrames() {
        for (channels in 1..2) for (thought in listOf(false, true)) {
            val frameBytes = channels * 2
            for (size in 1..frameBytes * 2) {
                val processor = TtsPcmGainAudioProcessor(loudnessProtection = true)
                processor.configure(AudioProcessor.AudioFormat(24000, channels, C.ENCODING_PCM_16BIT))
                processor.flush()
                if (thought) processor.thoughtSpeed = 1.3f
                val input = ByteBuffer.allocateDirect(size + 1).order(ByteOrder.nativeOrder())
                input.put(0)
                repeat(size) { input.put(0x7f) }
                input.flip()
                input.position(1)
                processor.queueInput(input)
                assertFalse(input.hasRemaining())
                val body = processor.output.remaining()
                processor.queueEndOfStream()
                assertEquals(size - size % frameBytes, body + processor.output.remaining())
                assertTrue(processor.isEnded)
            }
        }
    }

    @Test
    fun incompleteStereoMeasurementFallsBackToNeutralGain() {
        val meter = TtsIntegratedLoudness(24000, 2)
        repeat(24000) { meter.sample(if (it % 4 < 2) 0.5 else -0.5) }
        assertNotNull(meter.integratedLufs())
        meter.sample(1.0)
        assertNull(meter.integratedLufs())
        assertEquals(1f, TtsLoudnessPolicy.gain(meter.integratedLufs()), 0f)
    }

    @Test
    fun nextVoiceAfterDrainMatchesFreshSeekAtSameRate() {
        val chain = TtsMedia3AudioProcessorChain(loudnessProtection = true)
        val controller = TtsProfilePlaybackController(chain)
        val loud = TtsPlaybackProfile("engine", "loud", sourceLufs = -10.0)
        val quiet = TtsPlaybackProfile("engine", "quiet", sourceLufs = -21.0)
        controller.register(loud, TtsVoicePlaybackParams())
        controller.register(quiet, TtsVoicePlaybackParams())
        controller.setBaseRate(1.3f)
        val processor = chain.audioProcessors.last() as TtsPcmGainAudioProcessor
        processor.configure(AudioProcessor.AudioFormat(24000, 1, C.ENCODING_PCM_16BIT))
        fun activate(profile: TtsPlaybackProfile) {
            val params = controller.activate(profile)
            controller.queueOutputParams(params)
            chain.applyPlaybackParameters(params.playbackParameters)
            processor.flush()
        }
        fun render(value: Short): ShortArray {
            val input = ByteBuffer.allocateDirect(4800).order(ByteOrder.nativeOrder())
            repeat(2400) { input.putShort(value) }
            input.flip()
            processor.queueInput(input)
            val pcm = processor.output.asShortBuffer()
            return ShortArray(pcm.remaining()).also { pcm.get(it) }
        }
        activate(loud)
        val loudOutput = render(32767)
        assertTrue(loudOutput.all { abs(it.toInt()) <= 21299 })
        activate(quiet)
        val continuous = render(1000)
        processor.flush() // position reset on a fresh seek into the same quiet item
        val seek = render(1000)
        assertArrayEquals(seek, continuous)
        assertTrue(continuous.all { it == 1000.toShort() })
    }
}
