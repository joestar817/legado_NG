package io.legado.app.ui.book.character

import com.google.gson.JsonParser
import io.legado.app.help.ai.AiCharacterCardModel
import io.legado.app.help.ai.AiChatClient
import io.legado.app.help.ai.AiDefaultProviders
import io.legado.app.help.ai.AiModel
import io.legado.app.help.ai.AiModelSettings
import io.legado.app.help.ai.AiGeminiContentCodec
import io.legado.app.help.ai.AiClaudeMessagesCodec
import io.legado.app.help.ai.AiOpenAiResponsesCodec
import io.legado.app.help.ai.modelConfigurationKey
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CharacterPortraitChapterTest {
    private val current = "黑发，肤色略深，穿校服。"
    private val chapter = "陈升换上浅蓝衬衫，抬手扯了扯领口。"

    @Test fun referencePictureSuppliesTheFaceAndTheChapterSuppliesOneOutfit() {
        val aliases = listOf("校花姐")
        val withReference = portraitChapterInput("沈言卿", aliases, "秋日", descriptionToEdit = null)
        assertFalse(withReference.has("currentDescription"))
        assertEquals(current, portraitChapterInput("沈言卿", aliases, "秋日", current).get("currentDescription").asString)

        val excerpt = "她换了橙色长款卫衣，上面印着一只卡通熊。\n　　下身搭着白色百褶裙。"
        val reply = JsonParser.parseString("""
            {"description":"橙色长款卡通熊卫衣搭白色百褶裙。","title":"卡通熊卫衣",
             "quotes":["橙色长款卫衣，上面印着一只卡通熊","下身搭着白色百褶裙"]}
        """).asJsonObject
        val result = ChapterPortraitAppearance("橙色长款卡通熊卫衣搭白色百褶裙。", "卡通熊卫衣")
        assertEquals(result, referencedChapterAppearance(excerpt, reply))
        assertNull(referencedChapterAppearance("这是其他人的章节。", reply))
        reply.remove("quotes")
        assertNull(referencedChapterAppearance(excerpt, reply))
    }

    private fun merge(description: String, vararg edits: String) = mergeChapterAppearance(
        description, chapter, JsonParser.parseString("""{"edits":[${edits.joinToString()}]}""").asJsonObject,
    )?.description

    @Test fun changesOnlyTheMatchedOutfitAndAddsTheEvidencedPoseOnce() {
        val pose = """{"from":"","to":"抬手扯领口。","quote":"抬手扯了扯领口"}"""
        val expected = "黑发，肤色略深，穿浅蓝衬衫。\n抬手扯领口。"
        assertEquals(expected, merge(current, """{"from":"校服","to":"浅蓝衬衫","quote":"换上浅蓝衬衫"}""", pose))
        assertEquals(expected, merge(expected, pose))
    }

    @Test fun missingEvidenceOrUnmatchedReplacementLeavesTheEditorUntouched() {
        assertNull(merge(current))
        assertNull(merge(current, """{"from":"","to":"戴墨镜","quote":"他戴上墨镜"}"""))
        assertNull(merge(current, """{"from":"西装","to":"浅蓝衬衫","quote":"浅蓝衬衫"}"""))
    }

    @Test fun yangJunxueChapter20RecordedReplyMatchesAcrossThreeParagraphs() {
        val original = "陵县少见的一米七高挑少女，娇媚有辨识度的脸，苹果肌饱满、下颌线精致、一双迷人凤眼，唇角微扬、御姐气质；穿白T恤牛仔裤或白色连衣裙，丰满有女人味。"
        val excerpt = listOf(
            "今天杨君雪穿着白色露肩T恤，搭配纯黑色淑女百褶裙。",
            "膝盖以上小半截大腿露在外面，白皙粉嫩。",
            "还化了淡妆，长长的睫毛，闪着光泽的红唇，让本就娇媚的脸蛋更加耀目。",
        ).joinToString("\n")
        val reply = JsonParser.parseString("""
            {"scene":"clicked","edits":[{"from":"穿白T恤牛仔裤或白色连衣裙","to":"穿白色露肩T恤搭配纯黑色淑女百褶裙，膝盖以上露出白皙粉嫩的大腿，化淡妆、长睫毛、红唇","quote":"今天杨君雪穿着白色露肩T恤，搭配纯黑色淑女百褶裙。膝盖以上小半截大腿露在外面，白皙粉嫩。还化了淡妆，长长的睫毛，闪着光泽的红唇"}]}
        """).asJsonObject
        val expected = "陵县少见的一米七高挑少女，娇媚有辨识度的脸，苹果肌饱满、下颌线精致、一双迷人凤眼，唇角微扬、御姐气质；穿白色露肩T恤搭配纯黑色淑女百褶裙，膝盖以上露出白皙粉嫩的大腿，化淡妆、长睫毛、红唇，丰满有女人味。"
        assertEquals(ChapterPortraitAppearance(expected, null), mergeChapterAppearance(original, excerpt, reply))
    }

    @Test fun suggestedTitleFollowsTheValidatedAppearance() {
        val reply = JsonParser.parseString("""
            {"title":"  蓝衫报到  ","scene":"clicked","edits":[{"from":"校服","to":"浅蓝衬衫","quote":"换上浅蓝衬衫"}]}
        """).asJsonObject
        val description = "黑发，肤色略深，穿浅蓝衬衫。"
        assertEquals(ChapterPortraitAppearance(description, "蓝衫报到"), mergeChapterAppearance(current, chapter, reply))
        assertNull(mergeChapterAppearance(current, "这一段没有衣着描写。", reply))
        reply.addProperty("title", " ")
        assertEquals(ChapterPortraitAppearance(description, null), mergeChapterAppearance(current, chapter, reply))
    }

    @Test fun shenYanqingChapter83RecordedRepliesMatchFromEitherEntryWhenQuoted() {
        val original = "陵县高中校花，已成年少女，乌黑高马尾，柔美清冷的小脸，微翘鼻尖，眼眸清亮有光泽，曲线优美的红唇，五官近乎完美，清冷中带俏皮可爱"
        val excerpt = listOf(
            "他转头看去，校花姐果然换了身装扮。",
            "一件橙色的长款卫衣，上面印着个卡通熊，衣摆盖到了大腿。",
            "配上白色的中长百褶裙，脚下白色板鞋，长筒小白袜。",
            "她的目光充满了妒忌，沈言卿这种程度的颜值，很难不遭到同性排斥。",
        ).joinToString("\n") { "　　$it" }
        val missingQuote = JsonParser.parseString("""
            {"scene":"clicked","title":"橙卫衣白裙清冷校花","edits":[{"from":"乌黑高马尾，柔美清冷的小脸","to":"乌黑高马尾，橙色长款卫衣印卡通熊，衣摆盖至大腿，配白色中长百褶裙、白色板鞋与长筒小白袜，柔美清冷的小脸"}]}
        """).asJsonObject
        val aliasReply = JsonParser.parseString("""
            {"scene":"clicked","title":"橙卫衣白裙校园","edits":[{"from":"乌黑高马尾","to":"乌黑高马尾，身穿橙色长款卡通熊卫衣，下配白色中长百褶裙，白色板鞋与长筒小白袜","quote":"校花姐果然换了身装扮。 一件橙色的长款卫衣"}]}
        """).asJsonObject
        val nameReply = JsonParser.parseString("""
            {"scene":"clicked","title":"橙卫衣清冷校花","edits":[{"from":"乌黑高马尾","to":"乌黑高马尾，身穿印卡通熊的橙色长款卫衣，白色中长百褶裙，白色板鞋配长筒小白袜","quote":"一件橙色的长款卫衣，上面印着个卡通熊"}]}
        """).asJsonObject
        assertNull(mergeChapterAppearance(original, excerpt, missingQuote))
        assertTrue(missingQuote.hasUnquotedAppearanceEdit())
        assertFalse(JsonParser.parseString("""{"edits":[]}""").asJsonObject.hasUnquotedAppearanceEdit())
        for (reply in listOf(aliasReply, nameReply)) {
            assertFalse(reply.hasUnquotedAppearanceEdit())
            val edit = reply.getAsJsonArray("edits").single().asJsonObject
            val expected = original.replace("乌黑高马尾", edit.get("to").asString)
            assertEquals(ChapterPortraitAppearance(expected, reply.get("title").asString), mergeChapterAppearance(original, excerpt, reply))
        }
    }

    @Test fun onlyLineBreaksAndIndentationMayDifferInEvidence() {
        val excerpt = "她穿着T shirt。\r\n　　\n\t  抬眼，\n　　微笑。"
        fun withQuote(quote: String): String? {
            val edit = JsonParser.parseString("""{"edits":[{"from":"校服","to":"T shirt"}]}""").asJsonObject
            edit.getAsJsonArray("edits").single().asJsonObject.addProperty("quote", quote)
            return mergeChapterAppearance(current, excerpt, edit)?.description
        }
        val expected = "黑发，肤色略深，穿T shirt。"
        assertEquals(expected, withQuote("T shirt。抬眼，微笑。"))
        assertEquals(expected, withQuote("T shirt。抬眼，\n　 微笑。"))
        assertEquals(expected, withQuote("T shirt。 抬眼，微笑。"))
        for (invalid in listOf(
            "Tshirt。抬眼，微笑。", "T shirt。抬眼,微笑。", "T shirt。抬眼微笑。",
            "T shirt。抬头，微笑。", "T shirt。微笑，抬眼。", "T shirt。微笑。", "\n\t　",
            "T shirt。 抬 眼，微笑。", "T  shirt。 抬眼，微笑。", "Tshirt。 抬眼，微笑。",
        )) {
            assertNull(invalid, withQuote(invalid))
        }
    }

    @Test fun tapMarksOneParagraphWithoutFilteringRemoteOrUnnamedDescriptions() {
        val paragraphs = MutableList(89) { "寝室里的三人面面相觑。" }
        paragraphs[6] = "她早上穿着白色连衣裙。"
        paragraphs[31] = "杨君雪走进寝室。"
        paragraphs[80] = "她换了一件衬衫。"
        val part = portraitChapterParts(paragraphs, 31, 8192).single()
        assertEquals(paragraphs.joinToString("\n"), part.text)
        assertEquals(part.text.replace("杨君雪", "〔点击处〕杨君雪"), part.markedText())
    }

    @Test fun longChapterSplitKeepsAllTextInOrderAndMarksOnlyTheTappedBlock() {
        val paragraphs = listOf("天".repeat(88), "𠮷".repeat(260), "这位姑娘低头不语。")
        val parts = portraitChapterParts(paragraphs, 2, 101)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { !it.text.first().isLowSurrogate() && !it.text.last().isHighSurrogate() })
        assertEquals(paragraphs.joinToString("\n"), parts.joinToString("") { it.text })
        assertTrue(parts.single { it.clickedOffset != null }.markedText().contains("〔点击处〕这位姑娘"))
        assertTrue(portraitChapterParts(paragraphs, -1, 101).all { it.clickedOffset == null })
    }

    @Test fun mandatoryAndUnverifiedThinkingModesCannotBeUsedForExtraction() {
        val gemini = AiDefaultProviders.all().single { it.id == "gemini" }
        assertNull(AiCharacterCardModel(gemini, AiModel("gemini-2.5-pro")).portraitExtractionParams(1600))
        assertNull(AiCharacterCardModel(gemini, AiModel("unknown")).portraitExtractionParams(1600))
        val flash = checkNotNull(AiCharacterCardModel(gemini, AiModel("gemini-2.5-flash")).portraitExtractionParams(1600))
        assertTrue(flash.disableThinking)
        assertFalse(flash.enableThinking)
    }

    @Test fun hy4PortraitExtractionSendsAnExplicitThinkingSwitchOnTheActualWireBody() {
        val provider = AiDefaultProviders.all().single { it.id == "workbuddy" }
        val model = AiModel("hy4flash-free")
        val params = checkNotNull(AiCharacterCardModel(provider, model).portraitExtractionParams(4096))
        val body = AiChatClient().buildRequestBody(provider, model, emptyList(), emptyList(), params, true)
        assertEquals("disabled", body.getAsJsonObject("thinking").get("type").asString)
        assertEquals(4096, body.get("max_tokens").asInt)
    }

    @Test fun nativeAndResponsesRequestsOverrideHighReasoningAtTheWire() {
        fun body(request: Request) = JsonParser.parseString(Buffer().apply {
            checkNotNull(request.body).writeTo(this)
        }.readUtf8()).asJsonObject
        for ((id, modelId) in listOf("gemini" to "gemini-2.5-flash", "claude" to "claude-sonnet-4-5", "openai" to "gpt-5.4")) {
            val provider = AiDefaultProviders.all().single { it.id == id }.copy(apiKey = "fixture")
            val model = AiModel(modelId, modelSettings = AiModelSettings(
                catalogEndpoint = provider.modelConfigurationKey(), reasoningEffort = "high",
            ))
            val params = checkNotNull(AiCharacterCardModel(provider, model).portraitExtractionParams(1600))
            val codec = when (id) {
                "gemini" -> AiGeminiContentCodec(provider, modelId)
                "claude" -> AiClaudeMessagesCodec(provider, modelId)
                else -> AiOpenAiResponsesCodec(provider, modelId, "/responses")
            }
            val wire = body(codec.request(emptyList(), emptyList(), params, false, null))
            when (id) {
                "gemini" -> assertEquals(0, wire.getAsJsonObject("generationConfig").getAsJsonObject("thinkingConfig").get("thinkingBudget").asInt)
                "claude" -> assertEquals("disabled", wire.getAsJsonObject("thinking").get("type").asString)
                else -> assertEquals("none", wire.getAsJsonObject("reasoning").get("effort").asString)
            }
        }
    }
}
