package io.legado.app.help.tts

import com.google.gson.Gson
import com.google.gson.JsonParser
import io.legado.app.data.entities.VoiceRef
import io.legado.app.help.ai.AiGenerationException
import io.legado.app.help.ai.AiGenerationFailure
import io.legado.app.help.ai.AiGenerationFailureReason
import io.legado.app.help.ai.AiModelSelection
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

class CastingRequestTest {
    private val child = RoleVoiceKey(7, "child")
    private val adult = RoleVoiceKey(7, "young_adult")
    private val target = CastingTarget(name = "林风", gender = "male", representativeTexts = listOf("你先走吧。"))
    private val first = VoiceRef("a", "01")
    private val second = VoiceRef("b", "01")
    private val two = linkedMapOf(first to TtsVoice("01", "甲"), second to TtsVoice("01", "乙"))

    private fun request(
        voices: Map<VoiceRef, TtsVoice> = two,
        targets: Map<RoleVoiceKey, CastingTarget> = mapOf(child to target),
        occupied: Set<VoiceRef> = emptySet(),
        tokens: Int? = null,
    ) = CastingRequest.create(voices, targets, occupied, "选音", tokens)

    @Test fun batchNumbersAreScopedToOneRoleAndOneAge() {
        val batch = request(targets = mapOf(child to target.copy(ageBand = "child"), adult to target.copy(ageBand = "young_adult")))
        val result = batch.parse("""{"a":[[2,1,0.42],[1,2,0.97]]}""")
        assertEquals(first, result[adult]?.ref)
        assertEquals(second, result[child]?.ref)
        assertEquals(0.42f, result.getValue(adult).confidence)
        assertEquals(listOf("child", "young_adult"),
            JsonParser.parseString(batch.json).asJsonObject["targets"].asJsonArray.map { it.asJsonObject["ageBand"].asString })
    }

    @Test fun ambiguousInvalidAndUnassignedRowsDoNotCreateBindings() {
        val keys = (1L..6L).map { RoleVoiceKey(it, "base") }
        val result = request(targets = keys.associateWith { target }).parse(
            """{"a":[[1,1,0.6],[1,2,0.9],[2,null,0.4],[3,77,0.7],[4,2,1.2],[5,1],[6,2,0.75],[7,1,1]]}"""
        )
        assertEquals(setOf(keys.last()), result.keys)
        assertEquals(second, result[keys.last()]?.ref)
    }

    @Test fun groupSharedColumnsKeepUniqueDescriptionsAndLeaveTheCatalogUnchanged() {
        val extra = JsonParser.parseString("""{"age_min":7,"age_max":11,"age_stage":"儿童","role_hints":"声音",
            "description":"低声提醒","persona":"private","provider_speaker":"secret","styles":[1,2]}""").asJsonObject
        val voice = TtsVoice("opaque", "声音", "zh-CN", "male", "声音", listOf("女扮男声", "特型"), extra = extra)
        val before = Gson().toJson(voice)
        val batch = request(mapOf(first to voice, second to voice.copy(name = "乙", style = "清亮")), occupied = setOf(second))
        val payload = JsonParser.parseString(batch.json).asJsonObject
        assertEquals("[2]", payload["occupied"].toString())
        val group = payload["groups"].asJsonArray.single().asJsonObject
        assertEquals("zh-CN", group["language"].asString)
        assertEquals("male", group["gender"].asString)
        assertEquals("儿童", group["age_stage"].asString)
        val rows = group["voices"].asJsonArray
        val fields = group["fields"].asJsonArray.map { it.asString }
        fun details(index: Int) = fields.zip(rows[index].asJsonArray.drop(2)).toMap()
        assertEquals(setOf("tags", "age_min", "age_max", "description"), details(0).keys)
        assertEquals("""["女扮男声","特型"]""", details(0)["tags"].toString())
        assertEquals(7, details(0).getValue("age_min").asInt)
        assertEquals("低声提醒", details(0).getValue("description").asString)
        assertEquals("声音", details(1).getValue("role_hints").asString)
        assertEquals("清亮", details(1).getValue("style").asString)
        assertFalse(batch.json.contains("opaque") || batch.json.contains("private") || batch.json.contains("secret"))
        assertEquals(before, Gson().toJson(voice))
    }

    @Test fun checkEachRoleEvenWhenAnotherRoleAllowsTheVoice() {
        val voices = mapOf(
            first to TtsVoice("01", "外语", "en-US", "Male"),
            second to TtsVoice("01", "女声", "zh-CN", "female"),
            VoiceRef("a", "03") to TtsVoice("03", "男声", "zh-CN", "男"),
            VoiceRef("a", "04") to TtsVoice("04", "机械提示", tags = listOf("系统")),
            VoiceRef("a", "05") to TtsVoice("05", "多语种", "en-US/zh-CN"),
        )
        val male = request(voices, occupied = setOf(first, second))
        assertEquals(3, male.voiceCount)
        assertFalse(male.json.contains("外语"))
        assertEquals("[]", JsonParser.parseString(male.json).asJsonObject["occupied"].toString())
        assertTrue(male.parse("""{"a":[[1,1,1]]}""").isEmpty())
        assertEquals("03", male.parse("""{"a":[[1,3,0.9]]}""")[child]?.ref?.voiceId)
        val unknown = target.copy(gender = "unknown", voiceGenderHint = "male", representativeTexts = listOf("Hello!"))
        val mixed = request(voices, mapOf(child to target, adult to unknown))
        assertEquals(5, mixed.voiceCount)
        assertEquals(setOf(adult), mixed.parse("""{"a":[[1,2,1],[2,2,1]]}""").keys)
        assertEquals(setOf(adult), mixed.parse("""{"a":[[1,1,1],[2,1,1]]}""").keys)
        assertEquals(2, mixed.parse("""{"a":[[1,4,1],[2,4,1]]}""").size)
    }

    @Test fun tinyPoolAllowsReusingOneUnknownVoiceButNeverAnExplicitMismatch() {
        val one = request(mapOf(first to two.getValue(first)), mapOf(child to target, adult to target), setOf(first))
        assertEquals(2, one.parse("""{"a":[[1,1,1],[2,1,0.1]]}""").size)
        assertThrows(IllegalStateException::class.java) { request(emptyMap()) }
        assertThrows(IllegalStateException::class.java) { request(mapOf(first to TtsVoice("01", "乙", gender = "female"))) }
        assertThrows(IllegalStateException::class.java) { request(tokens = 10) }
    }

    @Test fun oversizedCatalogKeepsOtherGroupsAndLimitsEscapedBytesAndIndexes() {
        val many = (1..5_000).associate { n ->
            val gender = if (n == 5_000) null else "male"
            VoiceRef("a", n.toString()) to TtsVoice(n.toString(), "第"+n+"声\\\"引号", gender = gender)
        }
        val batch = request(many)
        assertTrue(batch.voiceCount in 2..4_999)
        assertTrue(Gson().toJson(batch.json).toByteArray().size <= 62 * 1024)
        assertEquals("5000", batch.parse("""{"a":[[1,5000,0.5]]}""")[child]?.ref?.voiceId)
        assertTrue(batch.parse("""{"a":[[1,4999,0.5]]}""").isEmpty())
        val small = request(many, tokens = 1500)
        assertTrue(small.voiceCount in 2 until batch.voiceCount)
    }

    @Test fun hugeAnnotationsDoNotCrowdOutUnknownSpecialOrRequestedAgeGroups() {
        val annotation = "长画像".repeat(40_000)
        val profile = JsonParser.parseString("""{"age_stage":"teen","description":"$annotation"}""").asJsonObject
        val teen = TtsVoice("9999", "青涩少年", gender = "male", extra = profile)
        val machine = TtsVoice("10000", "系统提示", gender = "male", tags = listOf("系统"))
        val voices = (1..10_000).associate { n ->
            val id = n.toString()
            val voice = when (n) {
                9_998 -> TtsVoice(id, "未知")
                9_999 -> teen
                10_000 -> machine
                else -> TtsVoice(id, "青年$id", gender = "male")
            }
            VoiceRef("a", id) to voice
        }
        val batch = request(voices, mapOf(child to target.copy(ageBand = "teen")), tokens = 2000)
        assertTrue(batch.voiceCount in 3 until voices.size)
        for (id in 9_998..10_000) {
            assertEquals(id.toString(), batch.parse("""{"a":[[1,$id,0.93]]}""")[child]?.ref?.voiceId)
        }
        assertEquals(annotation, profile["description"].asString)
        assertThrows(IllegalStateException::class.java) { batch.parse("""{"a":{}}""") }
        assertThrows(IllegalStateException::class.java) { batch.parse("{") }
    }

    @Test fun uniqueTagsInOneGroupCannotHideAnotherRolesOnlySuitableVoice() {
        val teen = JsonParser.parseString("""{"age_stage":"teen"}""").asJsonObject
        val many = (1..2_000).associate { n ->
            val id = n.toString()
            VoiceRef("a", id) to TtsVoice(id, "少年$id", "zh", "male", tags = listOf("特征$id"), extra = teen)
        } + (second to TtsVoice("01", "女声", gender = "female"))
        val woman = RoleVoiceKey(8, "base")
        val batch = request(many, mapOf(
            child to target.copy(ageBand = "teen"),
            woman to target.copy(name = "小可", gender = "female")
        ), tokens = 1500)
        assertTrue(batch.voiceCount in 2 until many.size)
        val result = batch.parse("""{"a":[[1,1,0.8],[2,2001,0.9]]}""")
        assertEquals("1", result[child]?.ref?.voiceId)
        assertEquals(second, result[woman]?.ref)
    }

    @Test fun multilingualLabelsAndUnknownLanguageRetainRecall() {
        val voices = mapOf(
            first to TtsVoice("01", "中文播报", "en-US", gender = "unknown"),
            second to TtsVoice("01", "多语种", "en-US", gender = "male"),
            VoiceRef("b", "02") to TtsVoice("02", "方言", language = "local-custom"),
            VoiceRef("b", "03") to TtsVoice("03", "多种台词", language = "en-US", tags = listOf("zh-CN")),
        )
        assertEquals(4, request(voices).voiceCount)
        val mixed = target.copy(representativeTexts = listOf("我说 Hello。"))
        assertEquals(1, request(mapOf(first to TtsVoice("01", "English", "en-US")), mapOf(child to mixed)).voiceCount)
    }

    @Test fun rejectedRequestsStopUntilExplicitRetryAndNeverLeakToOtherStagesOrEngines() {
        var time = 0L
        val gate = CastingFailures { time }
        val scope = CastingFailures.Scope("work", "fish", AiModelSelection("provider", "model"))
        val keys = setOf(child)
        val ticket = gate.retryTicket()
        gate.record(scope, keys, null, http(413))
        time += 60_000
        assertThrows(IllegalStateException::class.java) { gate.allowed(scope, keys, null) }
        assertThrows(IllegalStateException::class.java) { gate.allowed(scope, keys, ticket) }
        gate.allowed(scope, keys, gate.retryTicket())
        assertEquals(setOf(adult), gate.allowed(scope, setOf(child, adult), null))
        gate.allowed(scope.copy(workKey = "another"), keys, null)
        gate.allowed(scope.copy(engineId = "edge"), keys, null)
        gate.allowed(scope.copy(model = AiModelSelection("provider", "other")), keys, null)
        gate.clear(scope, keys)
        gate.allowed(scope, keys, null)
    }

    @Test fun retryAfterIsHonoredAndRecoverableFailuresGetAtMostOneLaterAttempt() {
        var time = 0L
        val gate = CastingFailures { time }
        val scope = CastingFailures.Scope("work", "fish", AiModelSelection("provider", "model"))
        val keys = setOf(child)
        gate.record(scope, keys, null, http(429, 90))
        time += 89_999
        assertThrows(IllegalStateException::class.java) { gate.allowed(scope, setOf(adult), null) }
        time++
        gate.allowed(scope, keys, null)
        gate.record(scope, keys, null, SocketTimeoutException())
        time += 120_000
        assertThrows(IllegalStateException::class.java) { gate.allowed(scope, keys, null) }
        gate.allowed(scope, keys, gate.retryTicket())
        gate.clear(scope, keys)
        gate.allowed(scope, keys, null)
    }

    @Test fun credentialsErrorsStopOtherChaptersAndServerErrorsHaveACooldown() {
        var time = 0L
        val scope = CastingFailures.Scope("work", "fish", AiModelSelection("provider", "model"))
        for (code in listOf(400, 401, 403, 404, 413, 422, 408, 429, 500, 503)) {
            val gate = CastingFailures { time }
            val keys = setOf(child)
            gate.record(scope, keys, null, http(code))
            assertThrows(IllegalStateException::class.java) { gate.allowed(scope, keys, null) }
            if (code in setOf(401, 403, 404, 429)) {
                assertThrows(IllegalStateException::class.java) { gate.allowed(scope, setOf(adult), null) }
            }
            time += 30_000
            if (code in setOf(408, 429, 500, 503)) gate.allowed(scope, keys, null)
            else assertThrows(IllegalStateException::class.java) { gate.allowed(scope, keys, null) }
            gate.allowed(scope, keys, gate.retryTicket())
        }
    }

    private fun http(status: Int, after: Long? = null) = AiGenerationException(
        AiGenerationFailure(AiGenerationFailureReason.HTTP, httpStatus = status, retryAfterSeconds = after)
    )
}
