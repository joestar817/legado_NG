package io.legado.app.help.tts

import kotlin.math.abs
import kotlin.math.roundToInt

/** 音频时间一律使用原始媒体毫秒。offset 是合成文本中当前字的 UTF-16 起点。 */
internal class ReadAloudSpeechTiming private constructor(
    private val offsets: IntArray,
    private val starts: IntArray,
    private val measuredDuration: Int,
) {
    /** -1 表示句首静音，尚无已发音的字。 */
    fun offset(positionMs: Long, durationMs: Long): Int =
        offsets.getOrNull(indexAt(positionMs, durationMs)) ?: -1

    private fun indexAt(positionMs: Long, durationMs: Long): Int {
        val time = if (measuredDuration > 0 && durationMs > 0) {
            positionMs.coerceIn(0L, durationMs) * measuredDuration / durationMs
        } else positionMs
        val index = starts.binarySearch(time.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
        return if (index >= 0) index else -index - 2
    }

    private fun startMs(index: Int, durationMs: Long): Long {
        val time = starts[index].toLong()
        // 正向查表向下取整，反查向上取整，避免正好落到前一字。
        return if (measuredDuration > 0 && durationMs > 0) {
            (time * durationMs + measuredDuration - 1) / measuredDuration
        } else time
    }

    /** 标点或空白定位到其后的发音字，句尾则保留最后一个字。 */
    fun positionMs(offset: Int, durationMs: Long): Long {
        val index = offsets.binarySearch(offset)
        return startMs(if (index >= 0) index else (-index - 1).coerceAtMost(offsets.lastIndex), durationMs)
    }

    fun cursor(text: String, base: Int, ms: Long, durationMs: Long, speed: Float): ReadAloudCursor {
        val index = indexAt(ms, durationMs)
        if (index < 0) return ReadAloudCursor(base)
        val next = if (index < starts.lastIndex) startMs(index + 1, durationMs) else durationMs
        val interval = next - startMs(index, durationMs)
        return readAloudCharacter(text, offsets[index], base, readAloudTransitionMs(interval, speed))
    }

    companion object {
        fun create(
            text: String,
            marks: IntArray?,
            speech: TtsSpeechWindow?,
            durationMs: Long,
        ): ReadAloudSpeechTiming? {
            val offsets = spokenOffsets(text)
            if (offsets.isEmpty()) return null
            if (marks != null && marks.size == offsets.size && marks.first() >= 0 &&
                marks.last() < durationMs &&
                (1 until marks.size).all { marks[it] > marks[it - 1] }
            ) {
                return ReadAloudSpeechTiming(offsets, marks, 0)
            }
            if (speech == null || speech.durationMs < offsets.size) return null
            val starts = speech.align(text, offsets) ?: return null
            return ReadAloudSpeechTiming(offsets, starts, speech.durationMs)
        }
    }
}

internal const val SUBTITLE_TICK_MS = 32L

// 播放器本身已按倍速推进。倍速只用于计算可用的屏幕动画时间，留出一次采样间隔。
internal fun readAloudTransitionMs(intervalMs: Long, speed: Float): Int =
    ((intervalMs / speed.coerceAtLeast(.1f)).toLong() - SUBTITLE_TICK_MS).coerceIn(0L, 100L).toInt()

/** 音频按去除排版引号、空白后的文本合成，两种方向都在同一段文字上定位。 */
internal class ReadAloudSpeechRange(raw: String, val spoken: String) {
    private val prefix = raw.indexOf(spoken).coerceAtLeast(0)

    fun seekMs(itemOffset: Int, durationMs: Long, timing: ReadAloudSpeechTiming?): Long {
        if (itemOffset <= 0 || spoken.isEmpty()) return 0L
        val offset = spoken.readAloudCharStart(itemOffset - prefix)
        return timing?.positionMs(offset, durationMs)
            ?: readAloudSeekPositionMs(durationMs, spoken.length, offset)
    }

    fun cursor(base: Int, ms: Long, durationMs: Long, speed: Float, timing: ReadAloudSpeechTiming?): ReadAloudCursor {
        val start = base + prefix
        if (timing != null) return timing.cursor(spoken, start, ms, durationMs, speed)
        if (durationMs <= 0L || spoken.isEmpty()) return ReadAloudCursor(start)
        val offset = estimateReadAloudSpeechOffset(spoken.length, ms, durationMs)
        return readAloudCharacter(spoken, offset, start, readAloudTransitionMs(durationMs / spoken.length, speed))
    }
}

internal fun spokenOffsets(text: String): IntArray {
    val offsets = IntArray(text.length)
    var count = 0
    var i = 0
    while (i < text.length) {
        val code = text.codePointAt(i)
        if (Character.isLetterOrDigit(code)) offsets[count++] = i
        i += Character.charCount(code)
    }
    return offsets.copyOf(count)
}

internal data class TtsPause(val startMs: Int, val endMs: Int) {
    val length get() = endMs - startMs
}

/** 用实测的无声区间分隔语音。短停顿只扣除时间，足够长且接近标点的停顿才用作分句边界。 */
internal class TtsSpeechWindow(
    val durationMs: Int,
    private val firstMs: Int,
    private val lastMs: Int,
    private val pauses: List<TtsPause>,
) {
    fun align(text: String, offsets: IntArray): IntArray? {
        val voiced = lastMs - firstMs - pauses.sumOf { it.length }
        if (offsets.isEmpty() || voiced < offsets.size) return null
        val boundaries = (1 until offsets.size).filter { index ->
            val before = offsets[index - 1]
            val after = before + Character.charCount(text.codePointAt(before))
            (after until offsets[index]).any { text[it] in "，。！？、；：…—,.!?;:\n" }
        }
        // 先在扣除停顿的时间轴上分配每个字，再把静音加回去。静音期间保持上一字。
        val starts = IntArray(offsets.size)
        var left = 0
        var time = 0
        fun fillTo(right: Int, end: Int) {
            for (i in left until right) {
                starts[i] = time + ((end - time).toLong() * (i - left) / (right - left)).toInt()
            }
            left = right
            time = end
        }
        val average = voiced.toDouble() / offsets.size
        val pauseTimes = IntArray(pauses.size)
        var removed = firstMs
        pauses.forEachIndexed { i, pause ->
            val at = pause.startMs - removed
            pauseTimes[i] = at
            removed += pause.length
            if (pause.length < 130 || boundaries.isEmpty()) return@forEachIndexed
            val expected = at.toDouble() * offsets.size / voiced
            val insertion = boundaries.binarySearch(expected.roundToInt()).let { if (it < 0) -it - 1 else it }
            val next = (insertion - 1..insertion + 1).mapNotNull { boundaries.getOrNull(it) }
                .filter { it > left }.minByOrNull { abs(it - expected) } ?: return@forEachIndexed
            val span = (at - time).toDouble() / (next - left)
            if (abs(next - expected) <= 4 && abs(next - expected) * average <= 750 &&
                span in average * .55..average * 1.8 && (voiced - at) >= (offsets.size - next) * average * .5
            ) fillTo(next, at)
        }
        fillTo(offsets.size, voiced)
        var p = 0
        var shift = firstMs
        for (i in starts.indices) {
            while (p < pauses.size && starts[i] >= pauseTimes[p]) shift += pauses[p++].length
            starts[i] += shift
        }
        return starts
    }
}

/** 和响度分析共用 PCM。每 10ms 只保留一个能量值，解码结束后仅缓存起止点和停顿。 */
internal class TtsSpeechMeter(rate: Int, channels: Int) {
    private val samplesPerFrame = (rate / 100) * channels
    private var frames = DoubleArray(256)
    private var size = 0
    private var samples = 0
    private var energy = 0.0

    fun sample(value: Double) {
        if (size >= 12_000) return
        energy += value * value
        if (++samples < samplesPerFrame) return
        if (size == frames.size) frames = frames.copyOf(size * 2)
        frames[size++] = energy / samples
        samples = 0
        energy = 0.0
    }

    fun finish(): TtsSpeechWindow? {
        if (size < 6 || size >= 12_000) return null
        val reference = frames.copyOf(size).apply { sort() }[size * 95 / 100]
        if (reference < 1e-8) return null
        val threshold = (reference * .0025).coerceIn(1e-9, .00016)
        var first = 0
        var last = size
        val pauses = ArrayList<TtsPause>()
        var i = 0
        while (i < size) {
            if (frames[i] >= threshold) {
                i++
                continue
            }
            val from = i
            while (i < size && frames[i] < threshold) i++
            // 起音、尾音各留 20ms，避免把轻辅音裁成停顿。
            when {
                from == 0 -> first = (i - 2).coerceAtLeast(0)
                i == size -> last = (from + 2).coerceAtMost(size)
                i - from >= 10 -> pauses += TtsPause((from + 2) * 10, (i - 2) * 10)
            }
        }
        return TtsSpeechWindow(size * 10, first * 10, last * 10, pauses)
    }
}
