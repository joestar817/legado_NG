package io.legado.app.help.video

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import io.legado.features.adskip.AdCountdownDetector
import io.legado.features.adskip.AdSegment
import io.legado.features.adskip.ContentAdDetector

/** Samples the attached player output. ML Kit runs recognition off the playback thread. */
internal class VideoFrameAdScanner {
    private val detector = AdCountdownDetector()
    private val recognizer by lazy { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) }
    private var inFlight = false
    private var nextSampleAt = 0L
    private var generation = 0L
    private var sampling = false

    fun inspect(
        positionMs: Long, durationMs: Long, capture: (Int) -> Bitmap?,
        onPicture: ((ContentAdDetector.Picture) -> Unit)?, onAd: (AdSegment) -> Unit,
    ) {
        sampling = true
        val now = SystemClock.elapsedRealtime()
        val recognizeText = !inFlight && now >= nextSampleAt
        if (!recognizeText && onPicture == null) return
        if (recognizeText) scheduleNext(now)
        val bitmap = runCatching { capture(if (recognizeText) 720 else 48) }.getOrNull() ?: return
        if (onPicture != null) runCatching {
            adPicture(positionMs) { x, y ->
                val color = bitmap.getPixel((x * 2 + 1) * bitmap.width / 18, (y * 2 + 1) * bitmap.height / 16)
                adLuma(Color.red(color), Color.green(color), Color.blue(color))
            }
        }.getOrNull()?.let(onPicture)
        if (!recognizeText) {
            bitmap.recycle()
            return
        }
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
                val segment = detector.inspect(positionMs, durationMs, lines)
                scheduleNext(now)
                segment?.let(onAd)
            }
        } catch (_: RuntimeException) {
            bitmap.recycle()
            inFlight = false
            detector.reset()
            nextSampleAt = now + 15_000
        }
    }

    private fun scheduleNext(sampledAt: Long) {
        nextSampleAt = sampledAt + if (detector.hasCandidate) 1_000L else 2_500L
    }

    fun suspendSampling() {
        if (sampling) reset()
    }

    fun reset() {
        sampling = false
        generation++
        nextSampleAt = maxOf(nextSampleAt, SystemClock.elapsedRealtime() + 1_000)
        detector.reset()
    }
}
