package io.legado.app.help.ai

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.web.mcp.McpTextSanitizer

internal data class SceneImageSourceChapter(
    val number: Int,
    val title: String,
    val paragraphs: List<String>,
)

internal data class SceneImagePromptInput(val shotId: String, val json: String)

internal fun buildSceneImagePromptInput(
    chapter: SceneImageSourceChapter,
    scene: AiIllustrationScene,
    shot: AiIllustrationShot,
    aspectRatio: String,
    previousChapters: Sequence<SceneImageSourceChapter>,
    modelInputLimit: Int,
    estimateTokens: (String) -> Int,
): SceneImagePromptInput? {
    if (shot.paragraphs.isEmpty() || shot.paragraphs.first < 1 || shot.paragraphs.last > chapter.paragraphs.size ||
        shot.paragraphs.first !in scene.paragraphs || shot.paragraphs.last !in scene.paragraphs
    ) return null

    val shotId = "p${shot.paragraphs.first}_${shot.paragraphs.last}"
    val evidence = JsonArray()
    val earlier = JsonArray()
    val request = JsonObject().apply {
        addProperty("shotId", shotId)
        addProperty("chapter", chapter.title)
        addProperty("aspectRatio", aspectRatio)
        add("scene", rangeInfo(scene.title, scene.paragraphs))
        add("lockedShot", rangeInfo(shot.title, shot.paragraphs).apply { addProperty("description", shot.prompt) })
        add("evidence", evidence)
        add("previousChapters", earlier)
    }
    val selected = sortedMapOf<Int, JsonObject>()
    for (number in shot.paragraphs) {
        chapter.evidenceParagraph(number)?.let { selected[number] = it }
    }
    if (selected.isEmpty()) return null
    val required = estimateTokens(request.toString()) + selected.values.sumOf { paragraphCost(it, estimateTokens) }
    if (required > modelInputLimit) return null
    // A large context window should still only receive a bounded amount of supplemental evidence.
    var remaining = minOf(modelInputLimit, maxOf(16_000, required)) - required
    for (number in nearbyParagraphs(shot.paragraphs, 1..chapter.paragraphs.size, scene.paragraphs)) {
        if (remaining < 16) break
        val paragraph = chapter.evidenceParagraph(number) ?: continue
        val cost = paragraphCost(paragraph, estimateTokens)
        if (cost > remaining) continue
        selected[number] = paragraph
        remaining -= cost
    }
    selected.values.forEach { evidence.add(it) }

    if (remaining >= 48) {
        for (previous in previousChapters) {
            val previousEvidence = JsonArray()
            val section = JsonObject().apply {
                addProperty("number", previous.number)
                addProperty("title", previous.title)
                add("evidence", previousEvidence)
            }
            val headerCost = paragraphCost(section, estimateTokens)
            var sectionBudget = remaining - headerCost
            for (index in previous.paragraphs.indices) {
                if (sectionBudget < 16) break
                val paragraph = previous.evidenceParagraph(index + 1) ?: continue
                val cost = paragraphCost(paragraph, estimateTokens)
                if (cost > sectionBudget) continue
                previousEvidence.add(paragraph)
                sectionBudget -= cost
            }
            if (!previousEvidence.isEmpty) {
                earlier.add(section)
                remaining = sectionBudget
            }
            if (remaining < 48) break
        }
    }
    return SceneImagePromptInput(shotId, request.toString())
}

/** Read the selected scene outward from the shot, then the rest of the current chapter. */
private fun nearbyParagraphs(shot: IntRange, chapter: IntRange, scene: IntRange): Sequence<Int> = sequence {
    val sceneStart = maxOf(chapter.first, scene.first)
    val sceneEnd = minOf(chapter.last, scene.last)
    val sides = listOf(
        (shot.first - 1 downTo sceneStart) to (shot.last + 1..sceneEnd),
        (sceneStart - 1 downTo chapter.first) to (sceneEnd + 1..chapter.last),
    )
    for ((before, after) in sides) {
        val left = before.iterator()
        val right = after.iterator()
        while (left.hasNext() || right.hasNext()) {
            if (left.hasNext()) yield(left.nextInt())
            if (right.hasNext()) yield(right.nextInt())
        }
    }
}

private fun rangeInfo(title: String, paragraphs: IntRange) = JsonObject().apply {
    addProperty("title", title)
    addProperty("start", paragraphs.first)
    addProperty("end", paragraphs.last)
}

private fun SceneImageSourceChapter.evidenceParagraph(number: Int): JsonObject? {
    val text = McpTextSanitizer.forModel(paragraphs[number - 1]).trim().takeIf(String::isNotEmpty) ?: return null
    return JsonObject().apply {
        addProperty("p", number)
        addProperty("text", text)
    }
}

private fun paragraphCost(paragraph: JsonObject, estimateTokens: (String) -> Int) =
    estimateTokens(paragraph.toString()) + 2

internal fun parseSceneImagePrompt(reply: String, shotId: String): String? {
    val content = reply.trim().let { text ->
        if (text.startsWith("```")) text.substringAfter('\n', "").removeSuffix("```").trim() else text
    }
    val root = runCatching { JsonParser.parseString(content).asJsonObject }.getOrNull() ?: return null
    fun field(name: String) = root.get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    if (field("shotId") != shotId) return null
    return field("prompt")?.trim()?.takeIf(String::isNotEmpty)
}
