package io.legado.app.help.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AiCharacterCardPortraitTest {
    private val chapter = CharacterCardPortraitSource(2, "初见", "雪儿穿着一件白色长裙。")
    private val neighbor = CharacterCardPortraitSource(3, "再见", "阿雪的眼眸是紫色的。")
    private val unrelated = CharacterCardPortraitSource(1, "另一人", "窗边的人穿了红色外衣。")
    private val later = CharacterCardPortraitSource(59, "多年后", "雪儿换上了黑色礼服。")

    @Test
    fun portraitReceivesTheAnchorAndOnlyNearbyChaptersMentioningTheSelectedIdentity() {
        val input = requireNotNull(characterCardPortraitInput(
            2, "雪儿", listOf("阿雪"), listOf(chapter, neighbor, unrelated, later), 4_000,
        ))

        assertEquals(chapter.text, input.getAsJsonObject("current_chapter").get("text").asString)
        assertEquals(listOf(3), input.getAsJsonArray("neighboring_chapters").map {
            it.asJsonObject.get("chapter_index").asInt
        })
        assertFalse(input.toString().contains(later.text))
        assertNull(characterCardPortraitInput(2, "雪儿", emptyList(), listOf(later), 4_000))
    }

    @Test
    fun portraitAcceptsNonBlankDescriptionWithoutQuotes() {
        val reply = """{"description":"紫眸女孩，身穿白裙。","title":"白裙女孩"}"""
        val appearance = requireNotNull(characterCardPortraitResult(reply))

        assertEquals("紫眸女孩，身穿白裙。", appearance.description)
        assertEquals("白裙女孩", appearance.suggestedTitle)
    }

    @Test
    fun incorrectQuoteDoesNotDiscardDescription() {
        val description = "柔美清冷的小脸，微翘的鼻尖，乌黑的高马尾。"
        val reply = """{"description":"$description","quotes":["那是一个高马尾女生"]}"""

        assertEquals(description, characterCardPortraitResult(reply)?.description)
    }

    @Test
    fun portraitPreservesEditableTextAndIgnoresMalformedOptionalTitle() {
        val reply = """```json
            {"description":"外貌未提及。", "title":false}
            ```""".trimIndent()
        val appearance = requireNotNull(characterCardPortraitResult(reply))

        assertEquals("外貌未提及。", appearance.description)
        assertNull(appearance.suggestedTitle)
    }

    @Test
    fun portraitRejectsMalformedOrIncompleteReplies() {
        val invalid = listOf(
            """{description:"轮椅少年"}""",
            """{"description":"轮椅少年"} 1""",
            """[{"description":"轮椅少年"}]""",
            """{"description":42}""",
            """{"description":"   "}""",
            """{"title":"只有标题"}""",
            """{"description":"轮椅少年"""",
        )
        invalid.forEach { raw -> assertNull(raw, characterCardPortraitResult(raw)) }
    }

    @Test
    fun recommendationOptionsOnlyOfferEnabledStylesWithinTheRequestBudget() {
        val ink = PortraitStyle("ink", "古风国漫", "以水墨笔触描画。")
        val disabled = PortraitStyle("campus", "校园插画", "明亮清透。", enabled = false)
        val options = characterCardPortraitStyleOptions(listOf(disabled, ink), 200)
        val input = requireNotNull(characterCardPortraitInput(2, "雪儿", emptyList(), listOf(chapter), 4_000, options))

        val offered = input.getAsJsonArray("portrait_styles").single().asJsonObject
        assertEquals("ink", offered.get("id").asString)
        assertEquals("古风国漫", offered.get("name").asString)
        assertEquals("以水墨笔触描画。", offered.get("direction").asString)
        assertEquals(0, characterCardPortraitStyleOptions(listOf(ink), 0).size())
    }

    @Test
    fun missingOrUnlistedStyleNeverDiscardsThePrompt() {
        val reply = """{"description":"白衣少女。","style_id":"ink"}"""
        assertEquals("ink", characterCardPortraitResult(reply, setOf("ink"))?.suggestedStyleId)

        val unknown = requireNotNull(characterCardPortraitResult(reply, setOf("campus")))
        assertEquals("白衣少女。", unknown.description)
        assertNull(unknown.suggestedStyleId)
        val malformed = requireNotNull(characterCardPortraitResult("""{"description":"白衣少女。","style_id":42}"""))
        assertEquals("白衣少女。", malformed.description)
        assertNull(malformed.suggestedStyleId)
    }
}
