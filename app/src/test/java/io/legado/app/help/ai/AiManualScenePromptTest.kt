package io.legado.app.help.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AiManualScenePromptTest {
    @Test
    fun onlySelectedTextCanAnchorAnImage() {
        val selected = listOf("盛元瑶拍桌", "陆行舟抬眼")
        val reply = """{"selectionId":"s","anchorParagraph":1,"anchorQuote":"盛元瑶拍桌",
            "characters":["盛元瑶","陆行舟"],"prompt":"女子一掌拍在木桌上"}"""
        assertEquals(0, parseManualScenePrompt(reply, "s", selected)?.anchor)
        assertNull(parseManualScenePrompt(reply, "other", selected))
        assertNull(parseManualScenePrompt(reply.replace("anchorParagraph\":1", "anchorParagraph\":2"), "s", selected))
        assertNull(parseManualScenePrompt(reply.replace("盛元瑶拍桌", "邻段的动作"), "s", selected))
    }

    @Test
    fun acceptsACompletedSentenceThatMostlyOverlapsTheSelectedExcerpt() {
        val selected = listOf("萌样就想笑，却终究没再说什么反对的话。小道童便知道")
        val source = listOf("陆行舟看那萌样就想笑，却终究没再说什么反对的话。小道童便知道了他的意思，乐滋滋地推着轮椅飞奔过去。")
        val reply = """{"selectionId":"s","anchorParagraph":1,
            "anchorQuote":"陆行舟看那萌样就想笑，却终究没再说什么反对的话。","prompt":"陆行舟忍住笑意"}"""
        val parsed = parseManualScenePrompt(reply, "s", selected, selectedSourceParagraphs = source)
        assertEquals(0, parsed?.anchor)
        assertEquals("陆行舟忍住笑意", parsed?.prompt)
    }

    @Test
    fun rejectsCompletedQuotesThatMostlyUseUnselectedWordsOrHaveAmbiguousBounds() {
        val selected = listOf("停下毛笔。")
        val reply = """{"selectionId":"s","anchorParagraph":1,"anchorQuote":"她停下毛笔。","prompt":"女子停笔"}"""
        fun parse(quote: String, source: String) = parseManualScenePrompt(
            reply.replace("她停下毛笔。", quote), "s", selected, selectedSourceParagraphs = listOf(source),
        )
        val source = "她停下毛笔。对面的少年缓缓抬起头。"
        assertNull(parse("对面的少年缓缓抬起头。", source))
        assertNull(parse(source, source))
        assertNull(parse("她停下毛笔。", "她停下毛笔。又停下毛笔。"))
        assertNull(parse("她停下毛笔。", "他停下毛笔。"))
    }

    @Test
    fun separatesSelectedActionFromAppearanceContext() {
        val input = requireNotNull(buildManualScenePrompt(
            "s", listOf("盛元瑶拍桌"), sequenceOf("陆行舟白衣银带"), "3:4", 600, String::length,
        ))
        assertEquals("盛元瑶拍桌", input.getAsJsonArray("selectedParagraphs")[0].asJsonObject["text"].asString)
        assertEquals("陆行舟白衣银带", input.getAsJsonArray("contextParagraphs")[0].asJsonObject["text"].asString)
        assertNull(buildManualScenePrompt("s", listOf("盛元瑶拍桌"), emptySequence(), "3:4", 20, String::length))
    }

    @Test
    fun offersEnabledStylesWithinTheInputBudget() {
        val selected = listOf("盛元瑶拍桌")
        val styles = listOf(
            AiImageStyle("film", "二维国漫·电影感", "古风光影"),
            AiImageStyle("ink", "水墨", "墨色晕染", enabled = false),
        )
        val input = requireNotNull(buildManualScenePrompt(
            "s", selected, emptySequence(), "3:4", 600, String::length, styles = styles,
        ))
        val options = input.getAsJsonArray("scene_styles")
        assertEquals(listOf("film"), options.map { it.asJsonObject["id"].asString })
        val selectionOnly = input.deepCopy().apply { remove("scene_styles") }
        assertEquals(selectionOnly, buildManualScenePrompt(
            "s", selected, emptySequence(), "3:4", selectionOnly.toString().length, String::length, styles = styles,
        ))
    }

    @Test
    fun treatsTheRecommendationAsOptionalAndKeepsItSeparateFromTheImagePrompt() {
        val selected = listOf("盛元瑶拍桌")
        val reply = """{"selectionId":"s","anchorParagraph":1,"anchorQuote":"盛元瑶拍桌",
            "prompt":"女子一掌拍在木桌上","style_id":"film"}"""
        val offered = setOf("film")
        val result = requireNotNull(parseManualScenePrompt(reply, "s", selected, offered))
        assertEquals("film", result.suggestedStyleId)
        assertEquals("女子一掌拍在木桌上", result.prompt)
        val unsupported = parseManualScenePrompt(reply, "s", selected, setOf("ink"))
        assertNotNull(unsupported)
        assertNull(unsupported?.suggestedStyleId)
        val omitted = parseManualScenePrompt(reply.replace(",\"style_id\":\"film\"", ""), "s", selected, offered)
        assertEquals(result.copy(suggestedStyleId = null), omitted)
    }

    @Test
    fun validatesSourceBoundaryAndCoversTheSelectedRange() {
        val selected = listOf("盛元瑶拍桌", "出了镇魔司", "进入主丹房", "小道童拨出了烤红薯")
        val reply = """{"scenes":[{"title":"镇魔司","start":1,"kind":"chapter_start","evidence":""},
            {"title":"主丹房","start":3,"kind":"location_change","evidence":"进入主丹房"}]}"""
        assertEquals(listOf(0..1, 2..3), parseManualSceneRanges(reply, selected)?.map { it.paragraphs })
        assertNull(parseManualSceneRanges(reply.replace("进入主丹房", "山上来客"), selected))
    }
}
