package io.legado.app.help.ai

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import io.legado.app.data.appDb
import io.legado.app.help.book.BookHelp
import io.legado.app.utils.GSONStrict
import io.legado.app.web.mcp.McpTextSanitizer
import kotlinx.coroutines.CancellationException
import splitties.init.appCtx

internal data class CharacterCardPortraitSource(val index: Int, val title: String, val text: String)

internal data class CharacterCardPortrait(
    val description: String,
    val suggestedTitle: String?,
    val suggestedStyleId: String?,
)

/** A separate text request whose inputs are the selected identity and nearby book text. */
internal suspend fun generateCharacterCardPortrait(
    client: AiChatClient,
    choice: AiCharacterCardModel,
    context: JsonObject,
    name: String,
    aliases: List<String>,
): CharacterCardPortrait? {
    try {
        val bookUrl = context.stringOrNull("book_url") ?: return null
        val chapterIndex = context.intOrNull("current_chapter_index") ?: return null
        val book = appDb.bookDao.getBook(bookUrl) ?: return null
        val instructions = AiSkillRegistry.readSkillFile(AiSkillRegistry.SKILL_READER_CHARACTER_CARD, "portrait.md")
        val limits = choice.chapterExtractionLimits()
        val outputBudget = minOf(limits.initial, 1600)
        val inputBudget = limits.window - outputBudget - AiChatContextManager.estimateTextTokens(instructions) - 512
        if (inputBudget < 768) return null
        val styles = runCatching { PortraitStyleStore.list(appCtx) }.getOrDefault(emptyList())
        val styleOptions = characterCardPortraitStyleOptions(styles, minOf(1_200, inputBudget - 768))
        val styleTokens = if (styleOptions.isEmpty) 0 else AiChatContextManager.estimateTextTokens(styleOptions.toString())
        val textBudget = (inputBudget - styleTokens).coerceIn(768, 18_000)

        val chapters = appDb.bookChapterDao.getChapterList(bookUrl, (chapterIndex - 1).coerceAtLeast(0), chapterIndex + 1)
            .mapNotNull { chapter ->
                if (chapter.isVolume) return@mapNotNull null
                val content = BookHelp.getContent(book, chapter)?.let(McpTextSanitizer::forModel) ?: return@mapNotNull null
                CharacterCardPortraitSource(chapter.index, chapter.title, content)
            }
        val input = characterCardPortraitInput(chapterIndex, name, aliases, chapters, textBudget, styleOptions) ?: return null
        val result = client.generateText(
            setting = choice.provider,
            model = choice.model,
            messages = listOf(
                AiMessage(AiMessage.Role.SYSTEM, instructions),
                AiMessage(AiMessage.Role.USER, input.toString()),
            ),
            params = AiTextParams(maxTokens = outputBudget, disableThinking = true, networkLogSource = "AI角色卡立绘"),
        )
        val offeredStyleIds = styleOptions.mapTo(hashSetOf()) { it.asJsonObject.get("id").asString }
        return characterCardPortraitResult(result.content, offeredStyleIds)
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        return null
    }
}

internal fun characterCardPortraitInput(
    currentIndex: Int,
    name: String,
    aliases: List<String>,
    chapters: List<CharacterCardPortraitSource>,
    textBudget: Int,
    styleOptions: JsonArray = JsonArray(),
): JsonObject? {
    val current = chapters.firstOrNull { it.index == currentIndex && it.text.isNotBlank() } ?: return null
    val names = (listOf(name) + aliases).filter(String::isNotBlank).distinct()
    val currentBudget = textBudget * 2 / 3
    val neighborBudget = (textBudget - currentBudget) / 2
    val neighbors = chapters.filter { chapter ->
        (chapter.index == currentIndex - 1 || chapter.index == currentIndex + 1) &&
            names.any { chapter.text.contains(it) }
    }
    return JsonObject().apply {
        addProperty("character", name)
        add("aliases", JsonArray().apply { aliases.filter { it.isNotBlank() && it != name }.forEach { add(it) } })
        add("current_chapter", current.sourceJson(names, currentBudget))
        add("neighboring_chapters", JsonArray().apply { neighbors.forEach { add(it.sourceJson(names, neighborBudget)) } })
        add("portrait_styles", styleOptions)
    }
}

internal fun characterCardPortraitStyleOptions(styles: List<PortraitStyle>, tokenBudget: Int): JsonArray = JsonArray().apply {
    var remaining = tokenBudget
    for (style in styles) {
        if (!style.enabled) continue
        val option = JsonObject().apply {
            addProperty("id", style.id)
            addProperty("name", style.name)
            addProperty("direction", style.prompt.take(160))
        }
        val cost = AiChatContextManager.estimateTextTokens(option.toString()) + 1
        if (cost > remaining) continue
        add(option)
        remaining -= cost
    }
}

private fun CharacterCardPortraitSource.sourceJson(names: List<String>, limit: Int): JsonObject = JsonObject().apply {
    val excerpt = if (text.length <= limit) text else {
        val blocks = characterCardCandidateBlocks(text, limit)
        blocks.firstOrNull { block -> names.any { block.contains(it) } } ?: blocks.first()
    }
    addProperty("chapter_index", index)
    addProperty("title", title)
    addProperty("text", excerpt)
}

internal fun characterCardPortraitResult(reply: String, offeredStyleIds: Set<String> = emptySet()): CharacterCardPortrait? {
    val content = reply.trim()
    val json = if (content.startsWith("```") && content.endsWith("```")) {
        content.removeSurrounding("```").removePrefix("json").trim()
    } else content
    val response = runCatching { GSONStrict.fromJson(json, JsonObject::class.java) }.getOrNull() ?: return null
    val description = response.portraitText("description") ?: return null
    val title = response.portraitText("title")
    val suggestedStyleId = response.portraitText("style_id")?.takeIf { it in offeredStyleIds }
    return CharacterCardPortrait(description, title, suggestedStyleId)
}

private fun JsonObject.portraitText(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.asString?.trim()?.takeIf(String::isNotEmpty)
