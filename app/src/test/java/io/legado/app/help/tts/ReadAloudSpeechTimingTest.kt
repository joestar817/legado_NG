package io.legado.app.help.tts

import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class ReadAloudSpeechTimingTest {
    private val text = "甲乙，丙丁。"

    private fun speech(): TtsSpeechWindow {
        val meter = TtsSpeechMeter(24000, 1)
        fun frames(count: Int, value: Double) = repeat(count * 240) { meter.sample(value) }
        frames(10, 0.0)
        frames(40, .15)
        frames(30, 0.0)
        frames(40, .15)
        frames(10, 0.0)
        return requireNotNull(meter.finish())
    }

    @Test fun pauseHoldsPreviousGlyphAndSeeksUseTheSameMediaClock() {
        val timing = requireNotNull(ReadAloudSpeechTiming.create(text, null, speech(), 1300))
        assertEquals(-1, timing.offset(0, 1300))
        assertEquals(-1, timing.offset(79, 1300))
        assertEquals(0, timing.offset(80, 1300))
        assertEquals(1, timing.offset(510, 1300))
        assertEquals(1, timing.offset(770, 1300))
        assertEquals(3, timing.offset(780, 1300))
        assertEquals(4, timing.offset(1240, 1300))
        assertEquals(1, timing.offset(630, 1300))
        assertEquals(3, timing.offset(1560, 2600))
    }

    @Test fun seekingIntoPreparedAudioUsesActualStartsAndKeepsSilenceAtTheBeginning() {
        val spoken = "甲乙丙丁"
        val range = ReadAloudSpeechRange(spoken, spoken)
        val timing = requireNotNull(ReadAloudSpeechTiming.create(spoken, intArrayOf(400, 600, 2000, 2150), null, 2400))
        assertEquals(0L, range.seekMs(0, 2400, timing))
        assertEquals(ReadAloudCursor(7), range.cursor(7, 399, 2400, 1f, timing))
        assertEquals(ReadAloudCursor(7, 8), range.cursor(7, 400, 2400, 1f, timing))
        assertEquals(8, range.cursor(7, 1200, 2400, 1f, timing).start)
        val seek = range.seekMs(2, 2400, timing)
        assertEquals(2000L, seek)
        assertEquals(9, range.cursor(7, seek, 2400, 2f, timing).start)
        assertEquals(1200L, range.seekMs(2, 2400, null))
    }

    @Test fun wordOffsetsRoundTripAcrossQuotesPunctuationAndSurrogates() {
        val spoken = "甲，𠀀乙"
        val raw = "  “$spoken” "
        val range = ReadAloudSpeechRange(raw, spoken)
        val timing = requireNotNull(ReadAloudSpeechTiming.create(spoken, intArrayOf(100, 650, 900), null, 1200))
        val at = raw.indexOf("𠀀")
        for (target in listOf(at - 1, at, at + 1)) {
            assertEquals(650L, range.seekMs(target, 1200, timing))
        }
        val cursor = range.cursor(9, 650, 1200, 1f, timing)
        assertEquals(9 + at, cursor.start)
        assertEquals("𠀀", raw.substring(cursor.start - 9, cursor.endExclusive - 9))
        assertEquals(cursor, readAloudCharacter(raw, at + 1, 9))
    }

    @Test fun waveformReverseLookupRoundsUpToTheSameSpokenCharacter() {
        val timing = requireNotNull(ReadAloudSpeechTiming.create(text, null, speech(), 2601))
        val start = timing.positionMs(3, 2601)
        assertEquals(1561L, start)
        assertEquals(1, timing.offset(start - 1, 2601))
        assertEquals(3, timing.offset(start, 2601))
    }

    @Test fun unknownMediaLengthDoesNotMakeBadMarksPermanent() {
        val marks = intArrayOf(0, 100, 2100, 2400)
        assertNull(ReadAloudSpeechTiming.create(text, marks, null, -1))
        assertNull(ReadAloudSpeechTiming.create(text, marks, null, 1300))
        val waveform = requireNotNull(ReadAloudSpeechTiming.create(text, marks, speech(), 1300))
        assertEquals(4, waveform.offset(1299, 1300))
    }

    @Test fun fasterPlaybackShortensOnlyTheVisualTransition() {
        val timing = requireNotNull(ReadAloudSpeechTiming.create(text, intArrayOf(0, 200, 850, 1000), null, 1300))
        val normal = timing.cursor(text, 0, 100, 1300, 1f)
        val fast = timing.cursor(text, 0, 100, 1300, 2f)
        assertEquals(100, normal.transitionMs)
        assertEquals(normal.copy(transitionMs = 68), fast)
        assertEquals(0, readAloudTransitionMs(45, 2f))
    }

    @Test fun narrationStaysWithClauseBreaksAtFasterPlayback() {
        // 取用户 1.2 倍速录屏中各短句间的静音位置，只模拟分布，不依赖本地录音。
        val line = "一般炼丹只能一枚一枚的炼，效率很低。只有高水准的丹师炼制相对简易的丹药时，敢尝试一炉同时开炼多枚，"
        val meter = TtsSpeechMeter(24000, 1)
        for (ms in 3870 until 12510 step 10) {
            val quiet = ms < 3990 || ms in 5850 until 6070 || ms in 6490 until 6630 ||
                ms in 6740 until 7130 || ms in 10100 until 10330 || ms >= 12390
            repeat(288) { meter.sample(if (quiet) 0.0 else .15) }
        }
        val timing = requireNotNull(ReadAloudSpeechTiming.create(line, null, meter.finish(), 10368))
        fun highlighted(ms: Int) = line[timing.offset((ms - 3870) * 12L / 10, 10368)]
        assertEquals('炼', highlighted(6010))
        assertEquals('效', highlighted(6130))
        assertEquals('低', highlighted(6960))
        assertEquals('只', highlighted(7140))
        assertEquals('敢', highlighted(10360))
    }

    @Test fun realCharacterTimesOverridePauseEstimatesAndPreserveSourceOffsets() {
        val original = "「甲乙，𠀀丁。」"
        val marks = TtsSpeechMarks(original)
        val payload = """{"audio":"AQI=","alignment":{"characters":["甲","乙","，","𠀀","丁"],
            "character_start_times_seconds":[0.05,0.2,0.32,0.44,0.95]}}"""
        assertEquals("AQI=", TtsScriptEngineClient.extractAudioValue(payload, null, marks))
        assertArrayEquals(intArrayOf(50, 200, 440, 950), marks.complete())
        val timing = requireNotNull(ReadAloudSpeechTiming.create(original, marks.complete(), speech(), 1300))
        assertEquals(2, timing.offset(439, 1300))
        assertEquals(4, timing.offset(440, 1300))
        assertEquals(6, timing.offset(950, 1300))
    }

    @Test fun wordsCanArriveInSeparateStreamingEventsWithoutChangingAudio() {
        val marks = TtsSpeechMarks(text)
        val body = Buffer().writeUtf8(
            """
            data: {"words":[{"word":"甲乙","start":0.04,"end":0.52}],"audio":"AQI="}

            data: {"data":{"words":[{"text":"丙丁","start_ms":900,"end_ms":1280}]}}

            data: [DONE]

            """.trimIndent()
        )
        val rule = TtsWebSocketTextRule(matchPath = "audio", audioPath = "audio")
        val stream = TtsSseAudioInputStream(body, TtsSseConfig(textRules = listOf(rule)), marks)
        assertArrayEquals(byteArrayOf(1, 2), stream.readBytes())
        assertArrayEquals(intArrayOf(40, 280, 900, 1090), marks.complete())
    }

    @Test fun partialMismatchedOrOutOfOrderTimingsCannotMoveTheCursor() {
        for (payload in listOf(
            """{"words":[{"word":"甲","start":0}]}""",
            """{"words":[{"word":"乙甲丙丁","start":0,"end":1}]}""",
            """{"alignment":{"chars":["甲","乙","丙","丁"],"charStartTimesMs":[100,90,800,920]}}""",
            """{"timestamps":[{"text":"甲乙丙丁","start_ms":14}]}""",
            """{"words":[null]}""",
        )) {
            val marks = TtsSpeechMarks(text)
            TtsWebSocketProtocol(TtsWebSocketConfig(), marks).onText(payload)
            assertNull(marks.complete())
        }
        val invalid = intArrayOf(0, 10, 40, 1800)
        val fallback = requireNotNull(ReadAloudSpeechTiming.create(text, invalid, speech(), 1300))
        assertEquals(1, fallback.offset(600, 1300))
        assertNull(ReadAloudSpeechTiming.create(text, invalid, null, 1300))
        assertNull(ReadAloudSpeechTiming.create("……", null, speech(), 1300))
        assertNull(TtsSpeechMeter(16000, 1).apply { repeat(16000) { sample(0.0) } }.finish())
    }

    @Test fun marksAreBoundToThePublishedAudioAndEvictedWithIt() {
        val dir = createTempDirectory("spoken-marks").toFile()
        try {
            val file = File(dir, "0123456789abcdef_0123456789abcdef.mp3")
            val marks = TtsSpeechMarks("甲乙")
            marks.accept(JsonParser.parseString("""{"words":[{"word":"甲乙","start":0.1,"end":0.5}]}"""))
            runBlocking {
                val input = TtsMarkedAudioStream(byteArrayOf(1, 2, 3).inputStream(), marks)
                writeReadAloudAudioAtomically(file, input)
            }
            val key = requireNotNull(TtsLoudnessAnalyzer.contentKey(file))
            assertArrayEquals(intArrayOf(100, 300), readSpeechMarks(file, key))
            file.writeBytes(byteArrayOf(3, 2, 1))
            assertNull(readSpeechMarks(file, requireNotNull(TtsLoudnessAnalyzer.contentKey(file))))
            val budget = ReadAloudAudioCacheRetention(0)
            assertEquals(file.length() + file.speechMarksFile().length(), budget.usageBytes(dir))
            assertEquals(0L, budget.trimIfIdle(dir).afterBytes)
            assertFalse(file.speechMarksFile().exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
