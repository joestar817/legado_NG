package io.legado.app.help.ai

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.web.mcp.McpTextSanitizer

internal data class AiIllustrationScene(
    val title: String,
    val paragraphs: IntRange,
    val shots: List<AiIllustrationShot>,
)

internal data class AiIllustrationShot(
    val title: String,
    val paragraphs: IntRange,
    val prompt: String,
)

/** Numbers in the request and response are one-based indices into the reader's chapter text. */
internal fun sceneStoryboardInput(title: String, paragraphs: List<String>): String = buildString {
    appendLine(title)
    paragraphs.forEachIndexed { index, paragraph ->
        append('P').append(index + 1).append(" | ").appendLine(McpTextSanitizer.forModel(paragraph).trim())
    }
}

internal fun parseSceneStoryboard(reply: String, paragraphCount: Int): List<AiIllustrationScene>? {
    val scenes = storyboardJson(reply)?.array("scenes") ?: return null
    val parsed = scenes.map { row ->
        val scene = row.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val range = scene.paragraphs(1..paragraphCount) ?: return null
        val title = scene.text("title") ?: return null
        val shots = scene.array("shots") ?: return null
        val candidates = shots.map { item ->
            val shot = item.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            shot.shot(range) ?: return null
        }.distinct().sortedBy { it.paragraphs.first }
        AiIllustrationScene(title, range, candidates)
    }.sortedBy { it.paragraphs.first }
    if (parsed.zipWithNext().any { (first, second) -> first.paragraphs.last >= second.paragraphs.first }) {
        return null
    }
    return parsed.filter { it.shots.isNotEmpty() }
}

internal enum class SceneStoryboardStage(val file: String, val outputTokens: Int) {
    BOUNDARIES("boundaries.md", 4096),
    SHOTS("shots.md", 1800),
    REVIEW("review-shots.md", 6000),
}

private data class SceneBoundary(val id: String, val title: String, val paragraphs: IntRange)

internal fun parseManualSceneRanges(reply: String, selected: List<String>): List<ManualSceneRange>? =
    parseBoundaries(reply, selected)?.map { ManualSceneRange(it.title, (it.paragraphs.first - 1)..(it.paragraphs.last - 1)) }

internal suspend fun buildSceneStoryboard(
    chapter: SceneImageSourceChapter,
    request: suspend (SceneStoryboardStage, String) -> String,
): List<AiIllustrationScene>? {
    val paragraphs = chapter.paragraphs.map { McpTextSanitizer.forModel(it).trim() }
    val boundaries = parseBoundaries(
        request(SceneStoryboardStage.BOUNDARIES, sceneStoryboardInput(chapter.title, chapter.paragraphs)),
        paragraphs,
    ) ?: return null
    val reviewScenes = JsonArray()
    val candidates = boundaries.map { scene ->
        val input = JsonObject().apply {
            addProperty("chapter", chapter.title)
            addProperty("sceneId", scene.id)
            addProperty("title", scene.title)
            add("paragraphs", JsonArray().apply {
                scene.paragraphs.forEach { number ->
                    add(JsonObject().apply {
                        addProperty("p", number)
                        addProperty("text", paragraphs[number - 1])
                    })
                }
            })
        }
        val shots = parseCandidates(request(SceneStoryboardStage.SHOTS, input.toString()), scene)
            ?: return null
        input.add("candidates", JsonArray().apply {
            shots.forEachIndexed { index, shot ->
                add(shot.toJson().apply { addProperty("candidateId", candidateId(scene, index)) })
            }
        })
        reviewScenes.add(input)
        shots
    }
    if (candidates.all { it.isEmpty() }) {
        return boundaries.map { AiIllustrationScene(it.title, it.paragraphs, emptyList()) }
    }
    val reviewInput = JsonObject().apply {
        addProperty("chapter", chapter.title)
        add("scenes", reviewScenes)
    }
    return parseReview(request(SceneStoryboardStage.REVIEW, reviewInput.toString()), boundaries, candidates)
}

internal fun encodeSceneStoryboard(scenes: List<AiIllustrationScene>): String = JsonObject().apply {
    add("scenes", JsonArray().apply {
        scenes.forEach { scene ->
            add(JsonObject().apply {
                addProperty("title", scene.title)
                addProperty("start", scene.paragraphs.first)
                addProperty("end", scene.paragraphs.last)
                add("shots", JsonArray().apply { scene.shots.forEach { add(it.toJson()) } })
            })
        }
    })
}.toString()

private fun parseBoundaries(reply: String, paragraphs: List<String>): List<SceneBoundary>? {
    val scenes = storyboardJson(reply)?.array("scenes")?.takeIf { it.size() > 0 } ?: return null
    val starts = scenes.mapIndexed { index, item ->
        val scene = item.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val proposed = scene.number("start")?.takeIf { it in 1..paragraphs.size } ?: return null
        val title = scene.text("title") ?: return null
        val kind = scene.text("kind")
        if (index == 0) {
            if (proposed != 1 || kind != "chapter_start") return null
            return@mapIndexed proposed to title
        }
        if (kind != "location_change" && kind != "time_jump") return null
        val evidence = scene.text("evidence") ?: return null
        val start = if (evidence in paragraphs[proposed - 1]) proposed else {
            val match = paragraphs.indices.filter { evidence in paragraphs[it] }.singleOrNull() ?: return null
            (match + 1).takeIf { kotlin.math.abs(it - proposed) == 1 } ?: return null
        }
        start to title
    }
    if (starts.zipWithNext().any { (first, next) -> first.first >= next.first }) return null
    return starts.mapIndexed { index, (start, title) ->
        val end = starts.getOrNull(index + 1)?.let { it.first - 1 } ?: paragraphs.size
        SceneBoundary("scene_${index + 1}", title, start..end)
    }
}

private fun parseCandidates(reply: String, scene: SceneBoundary): List<AiIllustrationShot>? {
    val group = storyboardJson(reply) ?: return null
    if (group.text("sceneId") != scene.id) return null
    val items = group.array("shots")?.takeIf { it.size() <= 3 } ?: return null
    val shots = items.map { item ->
        item.takeIf { it.isJsonObject }?.asJsonObject?.shot(scene.paragraphs) ?: return null
    }
    if (shots.zipWithNext().any { (first, next) -> first.paragraphs.first > next.paragraphs.first }) return null
    if (shots.distinctBy { it.paragraphs }.size != shots.size) return null
    return shots
}

private fun parseReview(
    reply: String,
    boundaries: List<SceneBoundary>,
    candidates: List<List<AiIllustrationShot>>,
): List<AiIllustrationScene>? {
    val groups = storyboardJson(reply)?.array("groups")?.takeIf { it.size() == boundaries.size } ?: return null
    return boundaries.mapIndexed { index, scene ->
        val group = groups[index].takeIf { it.isJsonObject }?.asJsonObject ?: return null
        if (group.text("sceneId") != scene.id) return null
        val shots = candidates[index]
        val ids = shots.indices.map { candidateId(scene, it) }
        val keep = group.array("keep")?.strings() ?: return null
        val drop = group.array("drop")?.map {
            val item = it.takeIf { row -> row.isJsonObject }?.asJsonObject ?: return null
            if (item.text("reason") == null) return null
            item.text("candidateId") ?: return null
        } ?: return null
        if (keep.size + drop.size != ids.size || (keep + drop).toSet() != ids.toSet()) return null
        val comparisons = group.array("comparisons") ?: return null
        val unreviewedPairs = ids.flatMapIndexed { index, first ->
            ids.drop(index + 1).map { second -> setOf(first, second) }
        }.toMutableSet()
        for (item in comparisons) {
            val comparison = item.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val related = comparison.array("candidateIds")?.strings() ?: return null
            val sameObject = comparison.boolean("sameObjectInteraction") ?: return null
            val reactionOnly = comparison.boolean("reactionOnly") ?: return null
            val sameEvent = comparison.boolean("sameEvent") ?: return null
            if (comparison.text("reason") == null || related.size != 2 ||
                !unreviewedPairs.remove(related.toSet())
            ) return null
            if ((sameObject || reactionOnly || sameEvent) && related.all { it in keep }) return null
        }
        if (unreviewedPairs.isNotEmpty()) return null
        AiIllustrationScene(scene.title, scene.paragraphs, shots.filterIndexed { i, _ -> ids[i] in keep })
    }
}

private fun candidateId(scene: SceneBoundary, index: Int) = "${scene.id}_shot_${index + 1}"

private fun AiIllustrationShot.toJson() = JsonObject().apply {
    addProperty("title", title)
    addProperty("start", paragraphs.first)
    addProperty("end", paragraphs.last)
    addProperty("prompt", prompt)
}

private fun storyboardJson(reply: String): JsonObject? {
    val content = reply.trim()
    val json = if (content.startsWith("```")) {
        content.substringAfter('\n', "").removeSuffix("```").trim()
    } else {
        content
    }
    return runCatching { JsonParser.parseString(json) }.getOrNull()
        ?.takeIf { it.isJsonObject }?.asJsonObject
}

private fun JsonObject.array(field: String): JsonArray? =
    get(field)?.takeIf { it.isJsonArray }?.asJsonArray

private fun JsonObject.boolean(field: String): Boolean? =
    get(field)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

private fun JsonArray.strings(): List<String>? {
    return map { item ->
        item.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString ?: return null
    }
}

private fun JsonObject.shot(bounds: IntRange): AiIllustrationShot? {
    return AiIllustrationShot(
        title = text("title") ?: return null,
        paragraphs = paragraphs(bounds) ?: return null,
        prompt = text("prompt") ?: return null,
    )
}

private fun JsonObject.paragraphs(bounds: IntRange): IntRange? {
    val start = number("start") ?: return null
    val end = number("end") ?: return null
    return (start..end).takeIf { start <= end && start in bounds && end in bounds }
}

private fun JsonObject.number(field: String): Int? =
    get(field)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asString?.toIntOrNull()

private fun JsonObject.text(field: String): String? =
    get(field)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
        ?.asString?.trim()?.takeIf(String::isNotEmpty)
