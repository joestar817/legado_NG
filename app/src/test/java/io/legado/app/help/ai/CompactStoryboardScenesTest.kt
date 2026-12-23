package io.legado.app.help.ai

import io.legado.app.help.ai.AiTtsStoryboardHelper.CandidateUnit
import io.legado.app.help.ai.AiTtsStoryboardHelper.ContextParagraph
import io.legado.app.help.ai.AiTtsStoryboardHelper.TextRange
import io.legado.app.help.ai.BasicStoryboardProtocol.SceneStart
import io.legado.app.help.ai.BasicStoryboardProtocol.Voice
import io.legado.app.help.ai.BasicStoryboardSource.Actor
import io.legado.app.help.ai.CompactStoryboardProtocol.Assignment
import io.legado.app.help.tts.TtsEngineCapability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactStoryboardScenesTest {
    @Test
    fun compactRouteOnlyDependsOnExpressionCapabilities() {
        assertTrue(ReadAloudStoryboardRouting.legacyExplicitSourceCache(listOf(TtsEngineCapability.SCENE_CONTEXT)))
        assertTrue(ReadAloudStoryboardRouting.legacyExplicitSourceCache(
            listOf(TtsEngineCapability.SCENE_CONTEXT, TtsEngineCapability.STYLE_TAGS, TtsEngineCapability.EMOTION),
        ))
        assertTrue(ReadAloudStoryboardRouting.legacyExplicitSourceCache(listOf(TtsEngineCapability.EMOTION)))
        assertFalse(ReadAloudStoryboardRouting.legacyExplicitSourceCache(
            listOf(TtsEngineCapability.SCENE_CONTEXT, TtsEngineCapability.PERFORMANCE_INSTRUCTION),
        ))
        assertFalse(ReadAloudStoryboardRouting.legacyExplicitSourceCache(
            listOf(TtsEngineCapability.SCENE_CONTEXT, TtsEngineCapability.EMOTION_INTENSITY),
        ))
    }

    @Test
    fun numbersOriginalParagraphsIndependentlyOfTheDialogue() {
        val text = "秋平抬头：“是谁？”"
        val paragraphs = listOf(ContextParagraph(0, "前情【段9】"), ContextParagraph(1, text))
        val units = listOf(quote(1, text, "“是谁？”"))
        val compact = BasicStoryboardProtocol.chapterSource(paragraphs, units, numberParagraphs = true)
        assertEquals("【段1】前情〔段9〕\n【段2】秋平抬头：⟦1⟧“是谁？”⟦/1⟧", compact.body)
        assertFalse(BasicStoryboardProtocol.chapterSource(paragraphs, units).body.startsWith("【段"))
    }

    @Test
    fun readsSceneStartsAndExpressionsFromTheSameReply() {
        val parsed = BasicStoryboardProtocol.parse(
            """{"a":[[1,"秋平"]],"e":[[1,"轻声",""]],"p":[],"s":[[1,"两人在屋内交谈。"],[3,"他们来到庭院。"]]}""",
            unitCount = 1,
            includeExpressions = true,
            sceneParagraphCount = 4,
        )
        assertEquals(listOf(Voice("秋平")), parsed.voices)
        assertEquals("轻声", parsed.expressions.getValue(1).style)
        assertEquals(listOf(SceneStart(1, "两人在屋内交谈。"), SceneStart(3, "他们来到庭院。")), parsed.scenes)
    }

    @Test
    fun invalidOrTruncatedScenesKeepTheValidatedAttribution() {
        val badScenes = listOf(
            """[[0,"从无效段开始。"]]""",
            """[[1,"屋里。"],[1,"门外。"]]""",
            """[[1,"屋里。"],[5,"门外。"]]""",
            """[[1,""]]""",
        )
        for (scenes in badScenes) {
            val parsed = BasicStoryboardProtocol.parse(
                """{"a":[[1,"秋平"]],"p":[],"s":$scenes}""", unitCount = 1, sceneParagraphCount = 4,
            )
            assertEquals(listOf(Voice("秋平")), parsed.voices)
            assertTrue(parsed.scenes.isEmpty())
        }
        val truncated = BasicStoryboardProtocol.parse(
            """{"a":[[1,"秋平"]],"s":[[1,"屋里。"]""", unitCount = 1, sceneParagraphCount = 4,
        )
        assertEquals(listOf(Voice("秋平")), truncated.voices)
        assertTrue(truncated.scenes.isEmpty())
    }

    @Test
    fun handlesTheHeadingBeforeTheFirstReturnedSceneWithoutLeakingIntoEarlierSpeech() {
        val paragraphs = listOf(ContextParagraph(0, "第一章"), ContextParagraph(1, "两人在屋里谈话。"))
        val units = listOf(CandidateUnit(ranges = listOf(TextRange(0, 0, 3))))
        val hints = listOf(SceneStart(2, "屋里，两人在谈话。"))
        val context = CompactStoryboardScenes(paragraphs, units, emptyList(), english = false)
        val parsed = BasicStoryboardProtocol.parse(
            """{"a":[[1,"秋平"]],"s":[[2,"屋里，两人在谈话。"]]}""", unitCount = 1, sceneParagraphCount = 2,
        )
        assertEquals(hints, parsed.scenes)
        val heading = context.ranges(parsed.scenes, emptyList()).single()
        assertEquals(0, heading.startParagraphIndex)
        assertEquals(hints.single().background, heading.title)

        val speech = context.ranges(parsed.scenes, listOf(Assignment(1, 1, false, "", "")))
        assertEquals(listOf(0, 1), speech.map { it.startParagraphIndex })
        assertEquals("", speech.first().title)
    }

    @Test
    fun keepsNeutralBackgroundAndAttachesOnlyTheAdjacentSource() {
        val first = "“叫什么名字？”"
        val second = "秋平有些奇怪地抬头：“是真名？”"
        val third = "“你是说他是被害的？”季禾神情反倒恢复淡然：“我已经走了。”"
        val fourth = "“别担心。”秋平推开门。"
        val paragraphs = listOf(first, second, third, fourth).mapIndexed(::ContextParagraph)
        val units = listOf(
            quote(0, first, first),
            quote(1, second, "“是真名？”"),
            quote(2, third, "“你是说他是被害的？”"),
            quote(2, third, "“我已经走了。”"),
            quote(3, fourth, "“别担心。”"),
        )
        val context = CompactStoryboardScenes(paragraphs, units, listOf(Actor("秋平", emptyList())), english = false)
        val scene = context.ranges(listOf(SceneStart(1, "两人在屋里谈话。")), emptyList()).single()
        assertEquals(listOf(scene.title), context.context(units[0], scene, "秋平", thought = false))
        assertEquals(listOf(scene.title, "秋平有些奇怪地抬头"), context.context(units[1], scene, "秋平", thought = false))
        assertEquals(listOf(scene.title, "季禾神情反倒恢复淡然"), context.context(units[2], scene, "季禾", thought = false))
        assertEquals(listOf(scene.title), context.context(units[4], scene, "季禾", thought = false))
    }

    @Test
    fun findsThoughtAndAliasFromTheCurrentParagraph() {
        val first = "季禾心跳突然加剧：“怎么会这样？”"
        val second = "“师父！”小徒弟一蹦而起。"
        val paragraphs = listOf(first, second).mapIndexed(::ContextParagraph)
        val units = listOf(quote(0, first, "“怎么会这样？”"), quote(1, second, "“师父！”"))
        val context = CompactStoryboardScenes(
            paragraphs, units, listOf(Actor("阿叶", listOf("小徒弟"))), english = false,
        )
        assertEquals(
            listOf("这是角色的心声。", "季禾心跳突然加剧"),
            context.context(units[0], null, "季禾", thought = true),
        )
        assertEquals(listOf("小徒弟一蹦而起"), context.context(units[1], null, "阿叶", thought = false))
    }

    @Test
    fun keepsModelSceneChangesAtTheSameLocationWithoutSplittingASpokenPassage() {
        val paragraphs = (0..6).map { ContextParagraph(it, "段落") }
        val units = listOf(CandidateUnit(ranges = listOf(TextRange(0, 0, 2), TextRange(1, 0, 2))))
        val context = CompactStoryboardScenes(paragraphs, units, emptyList(), english = false)
        val ranges = context.ranges(
            listOf(
                SceneStart(1, "室内，两人谈话。"),
                SceneStart(2, "室内，两人继续。"),
                SceneStart(5, "门口，外面有声响。"),
                SceneStart(6, "门口，有人出声。"),
            ),
            listOf(Assignment(1, 1, false, "", "")),
        )
        assertEquals(listOf(0..3, 4..4, 5..6), ranges.map { it.startParagraphIndex..it.endParagraphIndex })
    }

    private fun quote(paragraph: Int, source: String, text: String): CandidateUnit {
        val start = source.indexOf(text)
        return CandidateUnit(ranges = listOf(TextRange(paragraph, start, start + text.length)))
    }
}
