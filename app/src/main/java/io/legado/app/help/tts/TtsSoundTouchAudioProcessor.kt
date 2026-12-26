package io.legado.app.help.tts

import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import com.tianscar.soundtouch.SoundTouch
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun applyTtsPcm16Gain(sample: Short, gain: Float): Short {
    return (sample * gain.coerceIn(0.1f, 2f))
        .roundToInt()
        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
        .toShort()
}

internal class TtsSoundTouchAudioProcessor : BaseAudioProcessor() {

    private var playbackParameters = PlaybackParameters.DEFAULT
    @Volatile
    private var volumeGain = 1f
    private var soundTouch: SoundTouch? = null

    fun setPlaybackParameters(parameters: PlaybackParameters): PlaybackParameters {
        playbackParameters = parameters
        return parameters
    }

    fun setVolumeGain(gain: Float) {
        volumeGain = gain.coerceIn(0.1f, 2f)
    }

    fun getMediaDuration(playoutDurationUs: Long): Long {
        return (playoutDurationUs * playbackParameters.speed).toLong()
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun isActive(): Boolean {
        return abs(playbackParameters.speed - 1f) >= CLOSE_THRESHOLD ||
            abs(playbackParameters.pitch - 1f) >= CLOSE_THRESHOLD ||
            abs(volumeGain - 1f) >= CLOSE_THRESHOLD
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val processor = checkNotNull(soundTouch)
        val channelCount = inputAudioFormat.channelCount
        val sampleCount = inputBuffer.remaining() / BYTES_PER_SAMPLE
        if (sampleCount == 0) return

        val inputSamples = ShortArray(sampleCount)
        inputBuffer.asShortBuffer().get(inputSamples)
        inputBuffer.position(inputBuffer.position() + sampleCount * BYTES_PER_SAMPLE)
        processor.putSamples(inputSamples, 0, sampleCount / channelCount)
        drainOutput(processor, channelCount)
    }

    override fun onQueueEndOfStream() {
        val processor = soundTouch ?: return
        processor.flush()
        drainOutput(processor, inputAudioFormat.channelCount)
    }

    override fun onFlush() {
        releaseProcessor()
        if (!isActive()) return
        soundTouch = SoundTouch().apply {
            setSampleRate(inputAudioFormat.sampleRate.toLong())
            setChannels(inputAudioFormat.channelCount.toLong())
            setTempo(playbackParameters.speed)
            setPitch(playbackParameters.pitch)
            setSetting(SoundTouch.SETTING_USE_QUICKSEEK, 0)
            setSetting(SoundTouch.SETTING_USE_AA_FILTER, 1)
            setSetting(SoundTouch.SETTING_SEQUENCE_MS, SPEECH_SEQUENCE_MS)
            setSetting(SoundTouch.SETTING_SEEKWINDOW_MS, SPEECH_SEEK_WINDOW_MS)
            setSetting(SoundTouch.SETTING_OVERLAP_MS, SPEECH_OVERLAP_MS)
        }
    }

    override fun onReset() {
        releaseProcessor()
        playbackParameters = PlaybackParameters.DEFAULT
        volumeGain = 1f
    }

    private fun drainOutput(processor: SoundTouch, channelCount: Int) {
        val availableFrames = processor.numSamples().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (availableFrames == 0) return

        val outputSamples = ShortArray(availableFrames * channelCount)
        val receivedFrames = processor.receiveSamplesI16(outputSamples, 0, availableFrames)
        if (receivedFrames == 0) return

        applyVolumeGain(outputSamples, receivedFrames * channelCount)

        val outputSize = receivedFrames * channelCount * BYTES_PER_SAMPLE
        replaceOutputBuffer(outputSize).apply {
            asShortBuffer().put(outputSamples, 0, receivedFrames * channelCount)
            position(outputSize)
            flip()
        }
    }

    private fun applyVolumeGain(samples: ShortArray, sampleCount: Int) {
        val gain = volumeGain
        if (abs(gain - 1f) < CLOSE_THRESHOLD) return
        for (index in 0 until sampleCount) {
            samples[index] = applyTtsPcm16Gain(samples[index], gain)
        }
    }

    private fun releaseProcessor() {
        soundTouch?.dispose()
        soundTouch = null
    }

    private companion object {
        const val BYTES_PER_SAMPLE = 2
        const val CLOSE_THRESHOLD = 0.0001f
        const val SPEECH_SEQUENCE_MS = 40
        const val SPEECH_SEEK_WINDOW_MS = 15
        const val SPEECH_OVERLAP_MS = 8
    }
}

internal interface TtsAdjustableAudioProcessorChain : AudioProcessorChain {

    fun applyPlaybackAdjustments(params: TtsEffectivePlaybackParams): Boolean
}

internal class TtsSoundTouchAudioProcessorChain : TtsAdjustableAudioProcessorChain {

    private val processor = TtsSoundTouchAudioProcessor()
    private val processors = arrayOf<AudioProcessor>(processor)

    override fun getAudioProcessors(): Array<AudioProcessor> = processors

    override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters {
        return processor.setPlaybackParameters(playbackParameters)
    }

    override fun applyPlaybackAdjustments(params: TtsEffectivePlaybackParams): Boolean {
        val wasActive = processor.isActive()
        processor.setVolumeGain(params.volumeGain)
        processor.setPlaybackParameters(params.playbackParameters)
        return wasActive != processor.isActive()
    }

    override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean = false

    override fun getMediaDuration(playoutDuration: Long): Long {
        return processor.getMediaDuration(playoutDuration)
    }

    override fun getSkippedOutputFrameCount(): Long = 0L
}

/**
 * Keeps multi-role playlists on Media3's format-change-safe Sonic processor while applying
 * voice-specific volume after time stretching.
 */
internal class TtsMedia3AudioProcessorChain(
    loudnessProtection: Boolean = false,
) : TtsAdjustableAudioProcessorChain {

    private val sonicProcessor = SonicAudioProcessor()
    private val gainProcessor = TtsPcmGainAudioProcessor(loudnessProtection)
    private val processors = arrayOf<AudioProcessor>(sonicProcessor, gainProcessor)
    private var playbackParameters = PlaybackParameters.DEFAULT
    private var volumeGain = 1f
    @Volatile
    private var pendingVolumeGain = 1f
    private var pendingThought = false
    @Volatile
    private var pendingLoudnessGain = 1f

    override fun getAudioProcessors(): Array<AudioProcessor> = processors

    override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters {
        this.playbackParameters = playbackParameters
        volumeGain = pendingVolumeGain
        gainProcessor.setVolumeGain(volumeGain)
        gainProcessor.setLoudnessGain(pendingLoudnessGain)
        gainProcessor.thoughtSpeed = playbackParameters.speed.takeIf { pendingThought }
        sonicProcessor.setSpeed(playbackParameters.speed)
        sonicProcessor.setPitch(playbackParameters.pitch)
        return playbackParameters
    }

    override fun applyPlaybackAdjustments(params: TtsEffectivePlaybackParams): Boolean {
        val wasSonicActive = isSonicLogicallyActive()
        val wasGainActive = isGainLogicallyActive()
        queueOutputParams(params)
        applyPlaybackParameters(params.playbackParameters)
        return wasSonicActive != isSonicLogicallyActive() ||
            wasGainActive != isGainLogicallyActive()
    }

    fun setVoiceVolumeGain(gain: Float) {
        pendingVolumeGain = gain.coerceIn(0.1f, 2f)
        volumeGain = pendingVolumeGain
        gainProcessor.setVolumeGain(volumeGain)
    }

    fun queueOutputParams(params: TtsEffectivePlaybackParams) {
        pendingVolumeGain = params.volumeGain.coerceIn(0.1f, 2f)
        pendingThought = params.isThought
        pendingLoudnessGain = params.loudnessGain
    }

    fun setThoughtEffectEnabled(enabled: Boolean) {
        gainProcessor.thoughtEffectEnabled = enabled
    }

    override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean = false

    override fun getMediaDuration(playoutDuration: Long): Long {
        return sonicProcessor.getMediaDuration(playoutDuration)
    }

    override fun getSkippedOutputFrameCount(): Long = 0L

    private fun isSonicLogicallyActive(): Boolean {
        return abs(playbackParameters.speed - 1f) >= CLOSE_THRESHOLD ||
            abs(playbackParameters.pitch - 1f) >= CLOSE_THRESHOLD
    }

    private fun isGainLogicallyActive(): Boolean =
        abs(volumeGain - 1f) >= CLOSE_THRESHOLD
}

internal class TtsPcmGainAudioProcessor(
    private val loudnessProtection: Boolean = false,
) : BaseAudioProcessor() {

    @Volatile
    private var loudnessGain = 1f
    private var dynamics: TtsLoudnessDynamics? = null

    fun setLoudnessGain(gain: Float) {
        loudnessGain = gain.coerceIn(0.31622776f, 1f)
    }

    @Volatile
    var thoughtEffectEnabled = true
    var thoughtSpeed: Float? = null
    private var thoughtEffect: TtsThoughtEffect? = null

    @Volatile
    private var volumeGain = 1f

    fun setVolumeGain(gain: Float) {
        volumeGain = gain.coerceIn(0.1f, 2f)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    // The multi-role player changes gain at stream boundaries. This processor is intentionally
    // always present so crossing 1.0 never changes the AudioSink topology. It is PCM pass-through
    // while gain is neutral.
    override fun isActive(): Boolean = true

    override fun queueInput(inputBuffer: ByteBuffer) {
        // Media3 supplies complete PCM frames. A malformed tail must neither stall the sink
        // nor pass half a stereo frame into the linked limiter or the thought effect.
        if (loudnessProtection && inputBuffer.hasRemaining()) {
            val tailBytes = inputBuffer.remaining() % inputAudioFormat.bytesPerFrame
            if (tailBytes != 0) {
                val frames = inputBuffer.duplicate().order(inputBuffer.order())
                frames.limit(inputBuffer.limit() - tailBytes)
                processFrames(frames)
                inputBuffer.position(inputBuffer.limit())
                return
            }
        }
        processFrames(inputBuffer)
    }

    private fun processFrames(inputBuffer: ByteBuffer) {
        val sampleCount = inputBuffer.remaining() / BYTES_PER_SAMPLE
        if (sampleCount == 0) return

        val gain = volumeGain * if (loudnessProtection) loudnessGain else 1f
        val speed = thoughtSpeed
        if (speed != null && thoughtEffectEnabled) {
            val effect = thoughtEffect ?: TtsThoughtEffect(
                inputAudioFormat.sampleRate, inputAudioFormat.channelCount, speed
            ).also { thoughtEffect = it }
            val output = replaceOutputBuffer(inputBuffer.remaining())
            effect.process(inputBuffer, output, gain)
            protectOutput(output)
            output.flip()
            return
        }

        // The book switch can turn off mid-item. Keep the pending original frames.
        val tail = thoughtEffect
        val output = replaceOutputBuffer(inputBuffer.remaining() + (tail?.pendingBytes ?: 0))
        tail?.finish(output, gain)
        thoughtEffect = null
        if (loudnessProtection) {
            protectOutput(output)
            val processor = dynamics ?: TtsLoudnessDynamics(inputAudioFormat.sampleRate).also { dynamics = it }
            val channels = inputAudioFormat.channelCount
            repeat(sampleCount / channels) {
                val offset = inputBuffer.position()
                var peak = 0f
                repeat(channels) { ch ->
                    peak = maxOf(peak, abs(inputBuffer.getShort(offset + ch * 2) / 32768f * gain))
                }
                val attenuation = processor.frameGain(peak)
                repeat(channels) { output.putShort(processor.pcm(inputBuffer.short / 32768f * gain, attenuation)) }
            }
        } else if (abs(gain - 1f) < CLOSE_THRESHOLD) {
            output.put(inputBuffer)
        } else {
            repeat(sampleCount) { output.putShort(applyTtsPcm16Gain(inputBuffer.short, gain)) }
        }
        output.flip()
    }

    override fun isEnded(): Boolean = super.isEnded() && thoughtEffect == null

    override fun getOutput(): ByteBuffer {
        // Sonic can signal EOS while Media3 still holds the previous output buffer.
        // Only reuse that buffer when the pipeline asks for the next block.
        val tail = thoughtEffect
        if (tail != null && super.isEnded()) {
            val output = replaceOutputBuffer(tail.pendingBytes)
            tail.finish(output, volumeGain * if (loudnessProtection) loudnessGain else 1f)
            protectOutput(output)
            output.flip()
            thoughtEffect = null
        }
        return super.getOutput()
    }

    private fun protectOutput(output: ByteBuffer) {
        if (!loudnessProtection || output.position() == 0) return
        val processor = dynamics ?: TtsLoudnessDynamics(inputAudioFormat.sampleRate).also { dynamics = it }
        val channels = inputAudioFormat.channelCount
        var offset = 0
        while (offset + channels * 2 <= output.position()) {
            var peak = 0f
            repeat(channels) { ch -> peak = maxOf(peak, abs(output.getShort(offset + ch * 2) / 32768f)) }
            val attenuation = processor.frameGain(peak)
            repeat(channels) { ch ->
                val pos = offset + ch * 2
                output.putShort(pos, processor.pcm(output.getShort(pos) / 32768f, attenuation))
            }
            offset += channels * 2
        }
    }

    override fun onFlush() {
        thoughtEffect = null
        dynamics = null
    }

    override fun onReset() {
        thoughtEffect = null
        thoughtSpeed = null
        volumeGain = 1f
        loudnessGain = 1f
        dynamics = null
    }
}

private const val BYTES_PER_SAMPLE = 2
private const val CLOSE_THRESHOLD = 0.0001f
