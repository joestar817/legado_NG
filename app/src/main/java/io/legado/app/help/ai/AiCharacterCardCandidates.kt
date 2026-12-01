package io.legado.app.help.ai

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.R
import io.legado.app.ui.book.read.CharacterCardSelection
import io.legado.app.web.mcp.McpTextSanitizer
import splitties.init.appCtx

private const val MAX_CANDIDATES = 10
private val candidateWhitespace = Regex("[\\s\\u3000]+")

/** A typical chapter needs a single text request to find the names. */
internal suspend fun discoverCharacterCardCandidates(
    paragraphs: List<String>,
    selection: AiModelSelection,
    onProgress: (AiCharacterCardProgress) -> Unit,
): List<String> {
    val text = characterCardCandidateText(paragraphs)
    check(text.isNotBlank()) { appCtx.getString(R.string.ai_character_card_candidates_no_text) }
    val choice = resolveBuiltinTextModel(AiBuiltinFeature.CHARACTER_CARD, selection).requireModel()
    val tracker = AiCharacterCardProgressTracker()
    val client = AiChatClient(
        onModelRequestUsage = { onProgress(tracker.recordUsage(it)) },
        clientForTimeout = ::aiHttpClient,
    )
    val limits = choice.chapterExtractionLimits()
    val blockSize = ((limits.window - limits.retry - 400) / 2).coerceIn(1024, 16_000)
    val names = linkedMapOf<String, String>()
    val instructions = AiSkillRegistry.readSkillFile(AiSkillRegistry.SKILL_READER_CHARACTER_CARD, "candidates.md")
        .replace("{limit}", MAX_CANDIDATES.toString())
    for (block in characterCardCandidateBlocks(text, blockSize)) {
        val chapter = JsonObject().apply { addProperty("text", block) }
        val messages = listOf(
            AiMessage(AiMessage.Role.SYSTEM, instructions),
            AiMessage(AiMessage.Role.USER, chapter.toString()),
        )
        val result = try {
            requestChapterExtractionText(limits.initial, limits.retry) { budget ->
                client.generateText(
                    setting = choice.provider,
                    model = choice.model,
                    messages = messages,
                    params = AiTextParams(
                        maxTokens = budget,
                        disableThinking = true,
                        networkLogSource = "AI角色卡候选",
                    ),
                )
            }
        } catch (error: AiAssistantReplyEndException) {
            if (error.reason != AiAssistantReplyEndReason.TRUNCATED) throw error
            throw IllegalStateException(appCtx.getString(R.string.ai_character_card_candidates_truncated), error)
        }
        val parsed = parseCharacterCardCandidates(result, block)
            ?: error(appCtx.getString(R.string.ai_character_card_candidates_invalid))
        parsed.forEach { name ->
            names.putIfAbsent(name.normalizedCandidateText().lowercase(), name)
        }
    }
    return names.values.take(MAX_CANDIDATES)
}

internal fun characterCardCandidateText(paragraphs: List<String>): String =
    McpTextSanitizer.forModel(paragraphs.joinToString("\n") { it.trim() }).trim()

/** Keep a short overlap only when an exceptionally long paragraph has to be split. */
internal fun characterCardCandidateBlocks(text: String, blockSize: Int): Sequence<String> = sequence {
    require(blockSize > 96)
    var start = 0
    while (start < text.length) {
        val limit = start + minOf(blockSize, text.length - start)
        if (limit == text.length) {
            yield(text.substring(start))
            break
        }
        val lineEnd = text.lastIndexOf('\n', limit - 1).takeIf { it > start + blockSize / 2 }
        val end = lineEnd?.plus(1) ?: text.utf16Boundary(limit)
        yield(text.substring(start, end))
        start = if (lineEnd != null) end else text.utf16Boundary(end - 80)
    }
}

internal fun parseCharacterCardCandidates(result: AiTextResult, source: String): List<String>? {
    if (assistantReplyEndReason(result.finishReason, streamEnded = true, refused = false) != null) return null
    val content = result.content.trim()
    val from = content.indexOf('{')
    val end = content.lastIndexOf('}')
    if (from < 0 || end <= from) return null
    val rows = runCatching { JsonParser.parseString(content.substring(from, end + 1)).asJsonObject }
        .getOrNull()?.arrayOrNull("names") ?: return null
    val chapter = source.normalizedCandidateText()
    val names = rows.mapNotNull { element ->
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) return@mapNotNull null
        CharacterCardSelection.normalizeSelectedName(element.asString)
            ?.takeUnless { name -> name.any { it.isISOControl() } }
            ?.takeIf { name -> chapter.contains(name.normalizedCandidateText(), ignoreCase = true) }
    }
    if (rows.size() > 0 && names.isEmpty()) return null
    return names.distinctBy { it.normalizedCandidateText().lowercase() }.take(MAX_CANDIDATES)
}

private fun String.normalizedCandidateText() = replace(candidateWhitespace, " ").trim()

private fun String.utf16Boundary(offset: Int): Int =
    if (offset in 1 until length && this[offset].isLowSurrogate() && this[offset - 1].isHighSurrogate()) {
        offset - 1
    } else {
        offset
    }
