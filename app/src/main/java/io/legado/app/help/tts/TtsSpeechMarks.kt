package io.legado.app.help.tts

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import kotlin.math.roundToInt

private const val MAX_MARKS = 32_768

/** 每次合成独立收集时间戳。只接受与实际发音文字逐字对应、顺序和时刻均可信的结果。 */
internal class TtsSpeechMarks(private val text: String) {
    private val offsets = spokenOffsets(text)
    private val starts = IntArray(offsets.size.coerceAtMost(MAX_MARKS))
    private var count = 0

    fun reset() {
        count = 0
    }

    fun accept(value: JsonElement) {
        if (!value.isJsonObject || count < 0 || offsets.size !in 1..MAX_MARKS) return
        try {
            val root = value.asJsonObject
            if (read(root)) return
            for (key in listOf("data", "result", "metadata")) {
                val child = root.get(key) ?: continue
                if (child.isJsonObject && read(child.asJsonObject)) return
            }
        } catch (_: RuntimeException) {
            // 元数据可选，畸形或不完整的对齐信息不能中断音频下载。
            count = -1
        }
    }

    fun complete(): IntArray? = starts.takeIf { count > 0 && count == offsets.size }

    private fun read(root: JsonObject): Boolean {
        val alignment = root.get("alignment")?.takeIf { it.isJsonObject }?.asJsonObject ?: root
        val chars = alignment.get("characters") ?: alignment.get("chars")
        val seconds = alignment.get("character_start_times_seconds")
        val times = seconds ?: alignment.get("charStartTimesMs")
        if (chars != null && times != null) {
            val letters = chars.asJsonArray
            val start = times.asJsonArray
            require(letters.size() == start.size() && letters.size() <= MAX_MARKS)
            val scale = if (seconds == null) 1.0 else 1000.0
            for (i in 0 until letters.size()) {
                val label = letters[i].asString
                require(label.length <= 2 && label.codePointCount(0, label.length) == 1)
                add(label, start[i].asDouble * scale, null)
            }
            return true
        }
        val words = root.get("words") ?: root.get("word_timestamps") ?: root.get("timestamps")
            ?: return false
        if (!words.isJsonArray) return false
        require(words.asJsonArray.size() <= MAX_MARKS)
        for (entry in words.asJsonArray) {
            val word = entry.asJsonObject
            val label = (word.get("word") ?: word.get("text")).asString
            val startMs = word.get("start_ms") ?: word.get("startTimeMs")
            val endMs = word.get("end_ms") ?: word.get("endTimeMs")
            if (startMs != null) add(label, startMs.asDouble, endMs?.asDouble)
            else add(label, word.get("start").asDouble * 1000.0, word.get("end")?.asDouble?.times(1000.0))
        }
        return true
    }

    private fun add(label: String, start: Double, end: Double?) {
        require(start in 0.0..3_600_000.0 && label.length <= 4096)
        require(end == null || end in start..3_600_000.0)
        val units = spokenOffsets(label)
        if (units.isEmpty()) return
        // 有整词起止时刻时仅在词内均分，词间停顿不摊到相邻文字上。
        val step = if (units.size == 1) 0.0 else {
            require(end != null && end > start)
            (end - start) / units.size
        }
        units.forEachIndexed { index, position ->
            require(count < offsets.size && label.codePointAt(position) == text.codePointAt(offsets[count]))
            val millis = (start + index * step).roundToInt()
            require(count == 0 || millis > starts[count - 1])
            starts[count++] = millis
        }
    }
}

internal fun File.speechMarksFile() = File(parentFile, name + ".timing")

/** 只和实际发布的音频配对，不保存正文、原始响应或凭据。 */
internal class TtsMarkedAudioStream(input: InputStream, private val marks: TtsSpeechMarks) : FilterInputStream(input) {
    fun publish(audio: File) {
        val times = marks.complete() ?: return
        runCatching {
            val key = TtsLoudnessAnalyzer.contentKey(audio) ?: return
            val part = File.createTempFile(audio.name, ".part", audio.parentFile)
            try {
                DataOutputStream(part.outputStream().buffered()).use { out ->
                    out.writeUTF(key)
                    out.writeInt(times.size)
                    times.forEach(out::writeInt)
                }
                part.renameTo(audio.speechMarksFile())
            } finally {
                part.delete()
            }
        }
    }
}

internal fun readSpeechMarks(audio: File, key: String): IntArray? {
    val file = audio.speechMarksFile()
    if (!file.isFile) return null
    return runCatching {
        DataInputStream(file.inputStream().buffered()).use { input ->
            if (input.readUTF() != key) return null
            val count = input.readInt()
            if (count !in 1..MAX_MARKS) return null
            IntArray(count) { input.readInt() }
        }
    }.getOrNull()
}
