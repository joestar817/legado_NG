package io.legado.app.help.ai

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.web.mcp.McpTextSanitizer

internal data class ManualSceneRange(val title: String, val paragraphs: IntRange)
internal data class ManualScenePrompt(
    val anchor: Int,
    val characters: List<String>,
    val prompt: String,
    val suggestedStyleId: String?,
)

internal fun manualSceneText(input: String): String = McpTextSanitizer.forModel(input).trim()

internal fun buildManualScenePrompt(
    selectionId: String,
    selected: List<String>,
    context: Sequence<String>,
    aspectRatio: String,
    budget: Int,
    estimate: (String) -> Int,
    appearance: Map<String, String> = emptyMap(),
    styles: List<AiImageStyle> = emptyList(),
): JsonObject? {
    if (selected.isEmpty() || selected.any(String::isBlank)) return null
    val nearby = JsonArray()
    val hints = JsonArray()
    val request = JsonObject().apply {
        addProperty("selectionId", selectionId)
        addProperty("aspectRatio", aspectRatio)
        add("selectedParagraphs", JsonArray().apply {
            selected.forEachIndexed { index, text ->
                add(JsonObject().apply { addProperty("p", index + 1); addProperty("text", text) })
            }
        })
        add("contextParagraphs", nearby)
        add("appearanceReferences", hints)
    }
    val required = estimate(request.toString())
    if (required > budget) return null
    val limit = minOf(budget, maxOf(16_000, required))
    val styleOptions = imageStyleRecommendationOptions(styles, (limit - required - 24).coerceIn(0, 1_200), estimate)
    if (!styleOptions.isEmpty) request.add("scene_styles", styleOptions)
    var remaining = limit - estimate(request.toString())
    for (text in context.map(::manualSceneText).filter(String::isNotBlank).distinct()) {
        if (remaining < 16) break
        val encoded = JsonObject().apply { addProperty("text", text) }
        val cost = estimate(encoded.toString()) + 2
        if (cost > remaining) continue
        nearby.add(encoded)
        remaining -= cost
    }
    for ((name, description) in appearance) {
        val hint = JsonObject().apply { addProperty("name", name); addProperty("description", description) }
        val cost = estimate(hint.toString()) + 3
        if (cost > remaining) continue
        hints.add(hint)
        remaining -= cost
    }
    return request
}

internal fun parseManualScenePrompt(
    reply: String,
    selectionId: String,
    selected: List<String>,
    offeredStyleIds: Set<String> = emptySet(),
    selectedSourceParagraphs: List<String> = emptyList(),
): ManualScenePrompt? {
    val content = reply.trim().let {
        if (it.startsWith("```")) it.substringAfter('\n', "").removeSuffix("```").trim() else it
    }
    val root = runCatching { JsonParser.parseString(content).asJsonObject }.getOrNull() ?: return null
    fun text(name: String) = root.get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
        ?.asString?.trim()?.takeIf(String::isNotEmpty)
    if (text("selectionId") != selectionId) return null
    val index = root.get("anchorParagraph")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
        ?.asString?.toIntOrNull()?.minus(1)?.takeIf { it in selected.indices } ?: return null
    val quote = text("anchorQuote") ?: return null
    val excerpt = selected[index]
    if (quote !in excerpt) {
        val source = selectedSourceParagraphs.getOrNull(index)?.let(::manualSceneText) ?: return null
        if (!matchesCompletedSelectionQuote(excerpt, quote, source)) return null
    }
    val characters = root.get("characters")?.takeIf { it.isJsonArray }?.asJsonArray
        ?.mapNotNull { it.takeIf { value -> value.isJsonPrimitive && value.asJsonPrimitive.isString }?.asString?.trim() }.orEmpty()
        .filter { it.isNotEmpty() && it.length <= 60 }.distinct()
    return ManualScenePrompt(index, characters, text("prompt") ?: return null,
        text("style_id")?.takeIf { it in offeredStyleIds })
}

private fun matchesCompletedSelectionQuote(excerpt: String, quote: String, source: String): Boolean {
    val excerptStart = source.indexOf(excerpt)
    val quoteStart = source.indexOf(quote)
    if (excerptStart < 0 || quoteStart < 0) return false
    if (excerptStart != source.lastIndexOf(excerpt) || quoteStart != source.lastIndexOf(quote)) return false

    val overlap = minOf(excerptStart + excerpt.length, quoteStart + quote.length) - maxOf(excerptStart, quoteStart)
    // Accept a completed sentence only when most of the quote is grounded in the selected excerpt.
    return overlap > quote.length / 2
}
