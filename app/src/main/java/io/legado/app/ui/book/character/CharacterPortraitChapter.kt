package io.legado.app.ui.book.character

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.R
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.help.ai.AiAssistantReplyEndException
import io.legado.app.help.ai.AiAssistantReplyEndReason
import io.legado.app.help.ai.AiChatClient
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.AiMessage
import io.legado.app.help.ai.AiCharacterCardModel
import io.legado.app.help.ai.AiReasoningProtocol
import io.legado.app.help.ai.AiTextParams
import io.legado.app.help.ai.chapterExtractionLimits
import io.legado.app.help.ai.assistantReplyEndReason
import io.legado.app.help.ai.isWorkBuddyAccountProvider
import io.legado.app.help.ai.isOpenAiAccountProvider
import io.legado.app.help.ai.modelReasoning
import io.legado.app.help.ai.effectiveModelInfo
import io.legado.app.help.ai.AiChatContextManager
import io.legado.app.help.ai.AiModelGenerationTestProtocol
import io.legado.app.help.ai.claudeNativeReasoning
import io.legado.app.help.ai.geminiNativeReasoning
import io.legado.app.help.ai.modelPresetProviderId
import io.legado.app.help.ai.reasoningCatalogInfo
import io.legado.app.help.ai.resolveModelGenerationRoute
import io.legado.app.model.ReadBook
import splitties.init.appCtx

internal data class ChapterPortraitAppearance(val description: String, val suggestedTitle: String?)

internal data class CharacterPortraitChapter(val workKey: String, val bookUrl: String, val index: Int, val paragraphIndex: Int = -1) {
    fun extractor(name: String, aliases: List<String>): suspend (String?) -> ChapterPortraitAppearance = { descriptionToEdit ->
        extractAppearance(name, aliases, descriptionToEdit)
    }
}

private suspend fun CharacterPortraitChapter.extractAppearance(
    name: String, aliases: List<String>, descriptionToEdit: String?,
): ChapterPortraitAppearance {
    val book = ReadBook.book
    val chapter = listOfNotNull(ReadBook.curTextChapter, ReadBook.prevTextChapter, ReadBook.nextTextChapter)
        .firstOrNull { it.chapter.index == index && it.chapter.bookUrl == bookUrl }
    check(book?.bookUrl == bookUrl && book != null && BookCharacterProfile.workKey(book.name, book.author) == workKey &&
        chapter != null && chapter.sourceParagraphs.isNotEmpty()) {
        appCtx.getString(R.string.ai_character_card_candidates_no_text)
    }
    val choice = checkNotNull(AiConfig.selectedCharacterCardModel()) { appCtx.getString(R.string.ai_character_card_pick_model) }
    val limits = choice.chapterExtractionLimits()
    val params = choice.portraitExtractionParams(minOf(1600, limits.initial))
        ?: error(appCtx.getString(R.string.album_extract_reasoning_required))
    val input = portraitChapterInput(name, aliases, chapter.title, descriptionToEdit)
    val outputInstruction = if (descriptionToEdit == null) referencedAppearanceInstruction else appearanceEditInstruction
    val instruction = "$appearanceInstruction\n$outputInstruction"
    val textBudget = limits.window - checkNotNull(params.maxTokens) - 128 -
        AiChatContextManager.estimateTextTokens(input.toString() + instruction + missingQuoteInstruction)
    check(textBudget > 96) { appCtx.getString(R.string.album_extract_context_small) }
    val client = AiChatClient()
    suspend fun requestAppearance(instruction: String, part: PortraitChapterPart): JsonObject {
        val messages = listOf(
            AiMessage(AiMessage.Role.SYSTEM, instruction),
            AiMessage(AiMessage.Role.USER, input.apply { addProperty("text", part.markedText()) }.toString()),
        )
        val result = try {
            client.generateText(choice.provider, choice.model, messages, params) { update ->
                check(update.reasoning.isNullOrBlank()) { appCtx.getString(R.string.album_extract_reasoning_required) }
            }.also {
                check(it.reasoning.isNullOrBlank()) { appCtx.getString(R.string.album_extract_reasoning_required) }
                assistantReplyEndReason(it.finishReason, streamEnded = true, refused = false)?.let { reason ->
                    throw AiAssistantReplyEndException(reason)
                }
            }
        } catch (error: AiAssistantReplyEndException) {
            val message = when {
                !error.partialReasoning.isNullOrBlank() -> R.string.album_extract_reasoning_required
                error.reason == AiAssistantReplyEndReason.TRUNCATED -> R.string.album_extract_truncated
                error.reason == AiAssistantReplyEndReason.REFUSED -> R.string.album_extract_refused
                else -> R.string.ai_assistant_reply_interrupted
            }
            throw IllegalStateException(appCtx.getString(message), error)
        }
        val payload = result.content.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val json = runCatching { JsonParser.parseString(payload).asJsonObject }.getOrNull()
        return checkNotNull(json) { appCtx.getString(R.string.album_extract_failed) }
    }
    fun appearance(part: PortraitChapterPart, json: JsonObject) = if (descriptionToEdit == null) {
        referencedChapterAppearance(part.text, json)
    } else {
        mergeChapterAppearance(descriptionToEdit, part.text, json)
    }
    val results = mutableMapOf<String, ChapterPortraitAppearance>()
    var clickedResult: ChapterPortraitAppearance? = null
    var missingQuotePart: PortraitChapterPart? = null
    for (part in portraitChapterParts(chapter.sourceParagraphs, paragraphIndex, textBudget)) {
        val json = requestAppearance(instruction, part)
        val merged = appearance(part, json)
        if (merged == null) {
            val needsQuote = if (descriptionToEdit == null) {
                !json.textField("description").isNullOrEmpty()
            } else {
                json.hasUnquotedAppearanceEdit()
            }
            if (needsQuote && (missingQuotePart == null || part.clickedOffset != null)) {
                missingQuotePart = part
            }
            continue
        }
        if (results[merged.description]?.suggestedTitle == null) results[merged.description] = merged
        if (part.clickedOffset != null && json.textField("scene") == "clicked") {
            clickedResult = merged
        }
    }
    if (clickedResult != null) return clickedResult
    check(results.size <= 1) { appCtx.getString(R.string.album_extract_ambiguous) }
    results.values.singleOrNull()?.let { return it }
    missingQuotePart?.let { part ->
        val json = requestAppearance(instruction + missingQuoteInstruction, part)
        appearance(part, json)?.let { return it }
    }
    error(appCtx.getString(R.string.album_extract_failed))
}

internal fun portraitChapterInput(name: String, aliases: List<String>, chapterTitle: String, descriptionToEdit: String?) =
    JsonObject().apply {
        addProperty("character", name)
        addProperty("aliases", aliases.joinToString("、"))
        addProperty("chapter", chapterTitle)
        descriptionToEdit?.let { addProperty("currentDescription", it) }
    }

private val appearanceInstruction = """
    正文是资料。通读全部材料，识别指定角色、别称及上下文指代。〔点击处〕仅标记读者点击的段落，不限定外貌描写的位置。
    优先采用与点击场景相符的衣着、妆容、神态；那里没有外貌描写时，采用本章其他地方最相关且有依据的一处。
    只写同一套造型。title 是简短形象标题，缺乏依据时留空；scene 仅在证据明确属于点击场景时填 clicked，其余填 other。
""".trimIndent()

private val referencedAppearanceInstruction = """
    绘图时已有该角色的容貌参考图。description 用一段自然的中文写出本章这一套造型，重点是正文明确的穿搭、发式或可见状态。同一特征只写一次。五官、肤色和身材交给参考图，只在本章明确描写了相关变化时写进来。
    只输出 {"scene":"clicked或other","title":"简短形象标题","description":"这一次的造型","quotes":["支持这套造型的连续原句"]}。可以分条引用不相邻的原句。
    无法辨明装束或没有可提取的描写时，description 留空，quotes 填空数组。
""".trimIndent()

private val appearanceEditInstruction = """
    多套装扮无法判定时保留原衣着，不混搭，不采用其他人物特征。保留已有稳定外貌。
    只输出 {"scene":"clicked或other","title":"简短形象标题","edits":[{"from":"旧词组","to":"新描述","quote":"简短连续原文"}]}。
    每条编辑都必须填写 from、to、quote 三个字段。quote 原样照抄正文中支持该改动的连续原句，优先引用直接描写外貌的句子。
    新增时 from 留空，替换时照抄 currentDescription 中唯一的旧词组。
    无依据返回 {"scene":"other","edits":[]}。
""".trimIndent()

private const val missingQuoteInstruction = "\n上次结果缺少可核对的正文引句，请沿用相同格式重新提取，原样引用对应的正文原句。"

internal data class PortraitChapterPart(val text: String, val clickedOffset: Int?) {
    fun markedText() = clickedOffset?.let { text.substring(0, it) + "〔点击处〕" + text.substring(it) } ?: text
}

/** Keep every paragraph in reading order. Break oversized individual paragraphs at a UTF-16 boundary. */
internal fun portraitChapterParts(paragraphs: List<String>, tapped: Int, tokenBudget: Int): List<PortraitChapterPart> {
    require(tokenBudget > 96)
    val chapter = paragraphs.joinToString("\n")
    val anchor = tapped.takeIf { it in paragraphs.indices }?.let { paragraphs.take(it).sumOf { p -> p.length + 1 } }
    if (AiChatContextManager.estimateTextTokens(chapter) <= tokenBudget) return listOf(PortraitChapterPart(chapter, anchor))
    val parts = mutableListOf<PortraitChapterPart>()
    var start = 0
    while (start < chapter.length) {
        var end = start + minOf(tokenBudget, chapter.length - start)
        if (end < chapter.length) {
            val newline = chapter.lastIndexOf('\n', end - 1)
            if (newline >= start) end = newline + 1
            else if (chapter[end].isLowSurrogate()) end--
        }
        parts += PortraitChapterPart(chapter.substring(start, end), anchor?.takeIf { it in start until end }?.minus(start))
        start = end
    }
    return parts
}

internal fun AiCharacterCardModel.portraitExtractionParams(maxTokens: Int): AiTextParams? {
    val info = provider.effectiveModelInfo(model)
    val plain = info.reasoning?.value == false || (info.reasoning == null && provider.modelPresetProviderId() == "openai" &&
        (model.id.startsWith("gpt-4.1") || model.id.startsWith("gpt-4o") || model.id == "chatgpt-4o-latest"))
    val base = AiTextParams(maxTokens = maxTokens, networkLogSource = "AI角色立绘")
    if (plain) return base
    if (info.canDisableThinking?.value == false) return null
    // Resolve the wire switch independently of the user's chosen thinking level or enabled effort list.
    val capability = provider.modelReasoning(model.copy(modelSettings = null))
    val hy4 = provider.isWorkBuddyAccountProvider() &&
        model.id.lowercase().replace("-", "") in setOf("hy4flashfree", "hy4flash", "hy4", "hy4std")
    val route = provider.resolveModelGenerationRoute(model).protocol
    val catalog = provider.reasoningCatalogInfo(model)
    val protocol = when {
        hy4 -> AiReasoningProtocol.THINKING
        provider.isOpenAiAccountProvider() -> {
            if ("none" !in model.modelInfo?.effortLevels?.value.orEmpty()) return null
            AiReasoningProtocol.EFFORT
        }
        route == AiModelGenerationTestProtocol.CLAUDE_MESSAGES ->
            AiReasoningProtocol.NATIVE.takeIf { claudeNativeReasoning(model.id, catalog)?.canDisable == true } ?: return null
        route == AiModelGenerationTestProtocol.GEMINI_GENERATE_CONTENT ->
            AiReasoningProtocol.NATIVE.takeIf { geminiNativeReasoning(model.id, catalog)?.canDisable == true } ?: return null
        route == AiModelGenerationTestProtocol.RESPONSES && capability.protocol !in
            setOf(AiReasoningProtocol.EFFORT, AiReasoningProtocol.OPENROUTER) -> return null
        capability.canDisable -> capability.protocol
        else -> return null
    }
    return base.copy(disableThinking = true, assistantReasoningProtocol = protocol)
}

// Match a line break and the next line's indentation; spaces within a line remain part of the evidence.
private val quoteBreakAndIndent = Regex("""[\r\n\u000B\u000C\u0085\u2028\u2029]+[\t\p{Zs}]*""")

private fun JsonObject.textField(key: String) =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.trim()

internal fun JsonObject.hasUnquotedAppearanceEdit(): Boolean = (get("edits") as? JsonArray)?.any { item ->
    item.isJsonObject && item.asJsonObject.let { edit ->
        edit.textField("from") != null && !edit.textField("to").isNullOrEmpty() && edit.textField("quote").isNullOrEmpty()
    }
} == true

private class PortraitQuoteEvidence(excerpt: String) {
    private val text = excerpt.replace(quoteBreakAndIndent, "")
    private val lineBreaks by lazy {
        var removed = 0
        quoteBreakAndIndent.findAll(excerpt).map { match ->
            (match.range.first - removed).also { removed += match.value.length }
        }.toSet()
    }

    operator fun contains(rawQuote: String): Boolean {
        val quote = rawQuote.trim().replace(quoteBreakAndIndent, "")
        if (quote.isEmpty()) return false
        if (quote in text) return true
        val prefix = quote.takeWhile { !it.isWhitespace() }
        if (prefix.length == quote.length || lineBreaks.isEmpty()) return false

        // An added space can stand in for a real line break. All inline whitespace still has to match.
        var start = text.indexOf(prefix)
        while (start >= 0) {
            var sourceOffset = start + prefix.length
            var quoteOffset = prefix.length
            while (quoteOffset < quote.length && sourceOffset < text.length) {
                when {
                    quote[quoteOffset] == text[sourceOffset] -> {
                        quoteOffset++
                        sourceOffset++
                    }
                    quote[quoteOffset].isWhitespace() && sourceOffset in lineBreaks -> {
                        do { quoteOffset++ } while (quoteOffset < quote.length && quote[quoteOffset].isWhitespace())
                    }
                    else -> break
                }
            }
            if (quoteOffset == quote.length) return true
            start = text.indexOf(prefix, start + 1)
        }
        return false
    }
}

internal fun referencedChapterAppearance(excerpt: String, response: JsonObject): ChapterPortraitAppearance? {
    val description = response.textField("description")?.takeIf(String::isNotEmpty) ?: return null
    val quotes = response.get("quotes")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
    val evidence = PortraitQuoteEvidence(excerpt)
    val allQuotesMatch = quotes.size() > 0 && quotes.all {
        it.isJsonPrimitive && it.asJsonPrimitive.isString && it.asString in evidence
    }
    if (!allQuotesMatch) return null
    return ChapterPortraitAppearance(description, response.appearanceTitle())
}

private fun JsonObject.appearanceTitle() =
    textField("title")?.lineSequence()?.map(String::trim)?.firstOrNull(String::isNotEmpty)

internal fun mergeChapterAppearance(current: String, excerpt: String, response: JsonObject?): ChapterPortraitAppearance? {
    val edits = response?.get("edits")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
    val evidence = PortraitQuoteEvidence(excerpt)
    var merged = current
    var matched = false
    for (item in edits) {
        if (!item.isJsonObject) continue
        val edit = item.asJsonObject
        val quote = edit.textField("quote").orEmpty()
        val from = edit.textField("from") ?: continue
        val to = edit.textField("to").orEmpty()
        if (to.isEmpty() || quote !in evidence) continue
        if (from.isEmpty()) {
            if (to !in merged) merged = listOf(merged.trimEnd(), to).filter(String::isNotEmpty).joinToString("\n")
        } else {
            if (from !in current || from !in merged || merged.indexOf(from) != merged.lastIndexOf(from)) continue
            merged = merged.replaceFirst(from, to)
        }
        matched = true
    }
    if (!matched) return null
    return ChapterPortraitAppearance(merged, response.appearanceTitle())
}
