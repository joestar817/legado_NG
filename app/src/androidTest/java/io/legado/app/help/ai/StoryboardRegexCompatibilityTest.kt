package io.legado.app.help.ai

import io.legado.app.help.ai.AiTtsStoryboardHelper.ContextParagraph
import io.legado.app.help.tts.ReadAloudTtsRouter
import io.legado.app.help.tts.TtsEngineSetting
import io.legado.app.help.tts.TtsEngineType
import io.legado.app.ui.book.character.StoryboardSegmentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// 在 Android 9 上运行，确保首次使用分镜时所有规则都能初始化。
class StoryboardRegexCompatibilityTest {
    @Test
    fun singleVoiceKeepsTheOriginalTextAndNarratorWithoutAStoryboard() {
        val text = "　林航说：“明天见！”"
        val segment = AiTtsStoryboardHelper.segmentsForParagraph(null, 3, text).single()
        assertEquals(StoryboardSegmentType.NARRATION, segment.type)
        assertEquals(3, segment.paragraphIndex)
        assertEquals(text, segment.text)
        assertEquals(0, segment.start)
        assertEquals(text.length, segment.end)

        val router = ReadAloudTtsRouter(emptyMap(), null, emptyMap(), emptySet())
        for (type in listOf(TtsEngineType.SCRIPT, TtsEngineType.OFFLINE)) {
            val engine = TtsEngineSetting(id = "fixture", name = "fixture", type = type, activeVoiceId = "narrator")
            assertTrue(engine.usesGeneratedAudio)
            val route = router.route(segment, engine)
            assertEquals(engine, route.engine)
            assertEquals("narrator", route.voiceId)
        }
    }

    @Test
    fun keepsAccentedLatinLettersInARecitalAndStopsAtANonLatinLetter() {
        val rows = listOf("大家齐声念：a、é、b。", "大家齐声念：a、甲、b。").mapIndexed(::ContextParagraph)
        val group = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
            .single { it.kind == "unquoted_group_voice" }
        val range = group.ranges.single()
        assertEquals(0, range.paragraphIndex)
        assertEquals("a、é、b", rows.first().text.substring(range.start, range.end))
    }

    @Test
    fun punctuationSeparatesAReflectionCueFromTheFollowingSentence() {
        val questions = "交给谁？究竟该不该交？"
        val rows = listOf(
            "柳伯一个人靠窗沉思。$questions",
            "柳伯一个人靠窗。沉思。$questions",
        ).mapIndexed(::ContextParagraph)
        val thought = AiTtsStoryboardHelper.buildCandidateUnits(rows, basic = true)
            .single { it.roleHint == "thought" }
        val range = thought.ranges.single()
        assertEquals(0, range.paragraphIndex)
        assertEquals(questions, rows.first().text.substring(range.start, range.end))
    }

    @Test
    fun quotedSpeechKeepsItsOriginalRangesOnBothSidesOfAnEditorialNote() {
        val note = "（东台：指旧时码头，下文同）"
        val text = "许兰说道：「我去东台${note}一趟。」"
        val unit = AiTtsStoryboardHelper.buildUnifiedCandidateUnits(listOf(ContextParagraph(0, text))).single()
        assertEquals(listOf("「我去东台", "一趟。」"), unit.ranges.map { text.substring(it.start, it.end) })
    }
}
