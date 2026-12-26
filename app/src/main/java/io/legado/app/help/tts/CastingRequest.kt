package io.legado.app.help.tts

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.google.gson.annotations.SerializedName
import io.legado.app.data.entities.BookCharacter.Gender
import io.legado.app.data.entities.VoiceRef
import io.legado.app.help.ai.AiChatContextManager
import io.legado.app.help.ai.VoiceStageProtocol

internal data class CastingTarget(
    @SerializedName("targetId") val targetId: Int = 0,
    @SerializedName("name") val name: String,
    @SerializedName("gender") val gender: String,
    @SerializedName("summary") val summary: String? = null,
    @SerializedName("occurrenceCount") val occurrenceCount: Int = 0,
    @SerializedName("representativeTexts") val representativeTexts: List<String>,
    @SerializedName("context") val context: List<String> = emptyList(),
    @SerializedName("ageBand") val ageBand: String? = null,
    @SerializedName("voiceGenderHint") val voiceGenderHint: String? = null,
)

internal data class VoiceChoice(val ref: VoiceRef, val confidence: Float)

/** 编号属于本次目录快照。分组、裁剪都不能让一个编号指向另一位发音人。 */
internal class CastingRequest private constructor(
    val json: String,
    private val targets: List<RoleVoiceKey>,
    private val requirements: List<Requirements>,
    private val voices: Map<Int, Candidate>,
) {
    val voiceCount get() = voices.size

    // 一批角色共用候选并集，不能把“对另一人合法”当成“对本角色合法”。
    fun parse(content: String): Map<RoleVoiceKey, VoiceChoice> {
        val raw = content.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val parsed = try {
            JsonParser.parseString(raw)
        } catch (e: JsonParseException) {
            throw IllegalStateException("自动选音返回的格式无效", e)
        }
        check(parsed.isJsonObject && parsed.asJsonObject["a"]?.isJsonArray == true) { "自动选音返回缺少分配结果" }
        val rows = parsed.asJsonObject.getAsJsonArray("a")
        val seen = hashSetOf<RoleVoiceKey>()
        return buildMap {
            for (entry in rows) {
                if (!entry.isJsonArray) continue
                val row = entry.asJsonArray
                if (row.size() == 0 || !row[0].isJsonPrimitive) continue
                val index = (row[0].asString.toIntOrNull() ?: continue) - 1
                val key = targets.getOrNull(index) ?: continue
                if (!seen.add(key)) {
                    remove(key)
                    continue
                }
                if (row.size() != 3 || !row[1].isJsonPrimitive || !row[2].isJsonPrimitive) continue
                val candidate = voices[row[1].asString.toIntOrNull()] ?: continue
                if (!requirements[index].accepts(candidate)) continue
                val confidence = row[2].asString.toFloatOrNull()?.takeIf { it in 0f..1f } ?: continue
                put(key, VoiceChoice(candidate.ref, confidence))
            }
        }
    }

    private data class Requirements(val gender: String?, val chinese: Boolean) {
        fun accepts(candidate: Candidate) =
            (gender == null || candidate.gender == null || gender == candidate.gender) &&
                (!chinese || !candidate.foreignOnly)
    }

    private class Candidate(val number: Int, val ref: VoiceRef, val voice: TtsVoice) {
        // 外部导入的备注和样例可能很长。只限制发给模型的展示字段，原始目录和 VoiceRef 不变。
        val name = voice.name.take(160)
        private val stageValue = metadata("age_stage")
        val stage = stageValue?.takeIf { it.isJsonPrimitive }?.asString
        val gender = knownGender(voice.gender)
        val foreignOnly = foreignLanguage.matches(voice.language.orEmpty().trim()) &&
            !voice.id.contains("multilingual", true) && !supportsChinese.containsMatchIn(voice.name) &&
            voice.tags.none(supportsChinese::containsMatchIn)
        val tags = voice.tags.asSequence().filter { it.isNotBlank() && it != voice.name && it != voice.language }
            .distinct().take(24).map { it.take(64) }.toList()

        private fun metadata(key: String): JsonElement? {
            val value = voice.extra?.get(key) ?: return null
            return when {
                value.isJsonNull || value.isJsonArray && value.asJsonArray.size() == 0 -> null
                !value.isJsonPrimitive -> value.takeIf { it.toString().length <= 1024 }
                value.asJsonPrimitive.isString -> value.asString.takeIf { it.isNotBlank() }?.let { JsonPrimitive(it.take(512)) }
                else -> value
            }
        }

        // 相同的列名只写一次；姓名、有效风格和独立画像的值都保留，永不修改引擎的 extra。
        val details: Map<String, Any> by lazy(LazyThreadSafetyMode.NONE) {
            buildMap {
                voice.style?.takeUnless { it.isBlank() || it == voice.name || it in tags }?.let { put("style", it.take(256)) }
                for (key in profileKeys) {
                    val value = metadata(key) ?: continue
                    if (value.isJsonPrimitive && value.asJsonPrimitive.isString) {
                        val text = value.asString
                        if (key == "gender" && text == voice.gender) continue
                        if (key in descriptiveKeys && (text == name || text == voice.style || text in tags)) continue
                    }
                    put(key, value)
                }
            }
        }

        fun group(shareTags: Boolean) = JsonObject().apply {
            voice.language?.takeIf(String::isNotBlank)?.let { addProperty("language", it.take(64)) }
            voice.gender?.takeIf(String::isNotBlank)?.let { addProperty("gender", it.take(64)) }
            stageValue?.let { add("age_stage", it) }
            metadata("accent")?.let { add("accent", it) }
            if (shareTags && tags.isNotEmpty()) add("tags", gson.toJsonTree(tags))
        }
    }

    companion object {
        private val gson = GsonBuilder().disableHtmlEscaping().create()
        private val descriptiveKeys = setOf("profile", "role_hints", "description", "timbre", "personality")
        private val profileKeys = listOf("profile", "role_hints", "age_min", "age_max", "description",
            "timbre", "personality", "gender")
        private val supportsChinese = Regex("多语|中文|普通话|国语|粤语|multilingual|^zh([-_]|$)", RegexOption.IGNORE_CASE)
        // 仅排除明确的非中文单语目录。混合语种、方言、无标签、未知代码保留给模型。
        private val foreignLanguage = Regex(
            "(?:en|ja|jp|ko|kr|fr|de|es|pt|ru|it|ar|hi|th|vi)(?:[-_][a-z]{2})?", RegexOption.IGNORE_CASE
        )

        private fun knownGender(value: String?): String? = when (value?.trim()?.lowercase()) {
            "male", "man", "男", "男声" -> Gender.MALE
            "female", "woman", "女", "女声" -> Gender.FEMALE
            else -> null
        }

        private fun CastingTarget.requirements(): Requirements {
            val letters = representativeTexts.joinToString("").filter(Char::isLetter)
            return Requirements(knownGender(gender), letters.length >= 2 && letters.all { it in '\u4e00'..'\u9fff' })
        }

        // 计算嵌入消息后的 UTF-8 大小（含 JSON 转义），另外给供应商的外层协议留空间。
        private const val MAX_MESSAGE_BYTES = 62 * 1024

        fun create(
            catalog: Map<VoiceRef, TtsVoice>,
            targets: Map<RoleVoiceKey, CastingTarget>,
            occupied: Set<VoiceRef>,
            system: String,
            inputTokens: Int?,
        ): CastingRequest {
            val rows = targets.values.mapIndexed { i, target -> target.copy(targetId = i + 1) }
            val requirements = rows.map { it.requirements() }
            val filters = requirements.distinct()
            val candidates = catalog.entries.mapIndexedNotNull { index, (ref, voice) ->
                Candidate(index + 1, ref, voice).takeIf { filters.any { filter -> filter.accepts(it) } }
            }
            check(candidates.isNotEmpty()) { "没有符合角色性别和台词语言的发音人，请手动指定或更换引擎" }
            val bytes = MAX_MESSAGE_BYTES - gson.toJson(system).toByteArray().size
            val tokens = inputTokens?.minus(AiChatContextManager.estimateTextTokens(system))
            fun encode(list: List<Candidate>): CastingRequest? {
                // 先用不共享的行内容做下界检查，避免为数千条长画像组装完整的 JSON 树。
                var remaining = bytes
                for (voice in list) {
                    remaining -= 7 + voice.name.length
                    for (value in voice.details.values) {
                        if (value is String) remaining -= value.length
                        if (value is JsonPrimitive) remaining -= value.asString.length
                    }
                    if (remaining < 0) return null
                }
                val json = encodeGroups(list, rows, occupied)
                if (gson.toJson(json).toByteArray().size > bytes ||
                    tokens != null && AiChatContextManager.estimateTextTokens(json) > tokens
                ) return null
                return CastingRequest(json, targets.keys.toList(), requirements, list.associateBy { it.number })
            }

            // 常规目录一次保留所有适用音色。超预算才轮流取各性别、声龄和未知组，避免只取目录前缀。
            // 每行最少需要 8 字节；不为超大导入目录先构造一份无限制的 JSON。
            val upper = minOf(candidates.size, (bytes / 8).coerceAtLeast(0))
            if (upper == candidates.size) encode(candidates)?.let { return it }
            val bands = rows.mapNotNullTo(hashSetOf()) { it.ageBand }
            // 标签是自由文本。先在性别、语言和标准声龄之间轮取，再在组内轮取标签，
            // 避免上千种不同备注挤掉另一位角色唯一可用的候选。非标准声龄仍随原资料发给模型。
            val buckets = candidates.groupBy {
                Triple(it.gender, it.foreignOnly, it.stage?.takeIf(VoiceStageProtocol.labels::containsKey))
            }.values.sortedByDescending { it.first().stage in bands }.map { compatible ->
                val tags = compatible.groupBy { it.tags.firstOrNull() }.values.map { group ->
                    group.sortedBy { it.ref in occupied }
                }
                interleave(tags, upper)
            }
            val ordered = interleave(buckets, upper)
            var best: CastingRequest? = null
            var low = 1
            var high = upper
            while (low <= high) {
                val mid = (low + high) / 2
                val part = encode(ordered.subList(0, mid))
                if (part == null) high = mid - 1 else {
                    best = part
                    low = mid + 1
                }
            }
            return checkNotNull(best) { "本次选音资料超出请求上限，请减少待配音角色或更换模型" }
        }

        private fun interleave(groups: List<List<Candidate>>, limit: Int) = buildList {
            val active = ArrayDeque(groups.map { it.iterator() })
            while (active.isNotEmpty() && size < limit) {
                val group = active.removeFirst()
                add(group.next())
                if (group.hasNext()) active.addLast(group)
            }
        }

        private fun encodeGroups(
            candidates: List<Candidate>, targets: List<CastingTarget>, occupied: Set<VoiceRef>
        ): String {
            val tagCounts = candidates.groupingBy { it.tags }.eachCount()
            // 少见的标签留在行内，避免为零散标签重复整个分组头。
            val groups = candidates.groupBy { it.group(tagCounts.getValue(it.tags) >= 4) }.map { (common, members) ->
                val fields = buildSet {
                    if (!common.has("tags") && members.any { it.tags.isNotEmpty() }) add("tags")
                    members.forEach { addAll(it.details.keys) }
                }
                val rows = members.map { candidate ->
                    val values = fields.map { if (it == "tags") candidate.tags else candidate.details[it] }
                    listOf(candidate.number, candidate.name) + values.dropLastWhile { it == null }
                }
                common.deepCopy().apply {
                    if (fields.isNotEmpty()) add("fields", gson.toJsonTree(fields))
                    add("voices", gson.toJsonTree(rows))
                }
            }
            return gson.toJson(JsonObject().apply {
                add("groups", gson.toJsonTree(groups))
                add("occupied", gson.toJsonTree(candidates.filter { it.ref in occupied }.map { it.number }))
                add("targets", gson.toJsonTree(targets))
            })
        }
    }
}
