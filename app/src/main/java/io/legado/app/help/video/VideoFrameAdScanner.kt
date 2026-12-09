package io.legado.app.help.video

import android.graphics.Bitmap
import android.os.SystemClock
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import io.legado.features.adskip.AdCountdownDetector
import io.legado.features.adskip.AdSegment

/** Samples the attached player output. ML Kit runs recognition off the playback thread. */
internal class VideoFrameAdScanner {
    private val detector = AdCountdownDetector()
    private val recognizer by lazy { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) }
    private var inFlight = false
    private var nextSampleAt = 0L
    private var generation = 0L

    fun readyForSample(): Boolean = !inFlight && SystemClock.elapsedRealtime() >= nextSampleAt

    fun inspect(positionMs: Long, durationMs: Long, capture: () -> Bitmap?, onAd: (AdSegment) -> Unit) {
        val now = SystemClock.elapsedRealtime()
        nextSampleAt = now + 1_500
        val bitmap = runCatching(capture).getOrNull() ?: return
        val sampleGeneration = generation
        inFlight = true
        try {
            recognizer.process(InputImage.fromBitmap(bitmap, 0)).addOnCompleteListener { task ->
                inFlight = false
                bitmap.recycle()
                if (sampleGeneration != generation) return@addOnCompleteListener
                if (!task.isSuccessful) {
                    detector.reset()
                    nextSampleAt = SystemClock.elapsedRealtime() + 15_000
                    return@addOnCompleteListener
                }
                val lines = task.result.textBlocks.flatMap { block ->
                    val text = block.lines.map { it.text }
                    text + text.zipWithNext { first, second -> "$first $second" }
                }
                detector.inspect(positionMs, durationMs, lines)?.let(onAd)
            }
        } catch (_: RuntimeException) {
            bitmap.recycle()
            inFlight = false
            detector.reset()
            nextSampleAt = now + 15_000
        }
    }

    fun reset() {
        generation++
        detector.reset()
    }
}
