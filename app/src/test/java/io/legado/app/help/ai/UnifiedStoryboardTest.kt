package io.legado.app.help.ai

import com.google.gson.Gson
import io.legado.app.help.ai.AiTtsStoryboardHelper.ContextParagraph
import io.legado.app.help.ai.AiTtsStoryboardHelper.StoryboardCache
import io.legado.app.help.tts.TtsEngineCapability as C
import io.legado.app.ui.book.character.StoryboardSegmentType
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class UnifiedStoryboardTest {
    private val rows = listOf(ContextParagraph(0, "甲说：“我们遵守“规则”。” 乙没有回答。 别怕，快跑！"), ContextParagraph(1, "我该怎么办？他暗想。"))
    private val units = AiTtsStoryboardHelper.buildUnifiedCandidateUnits(rows)
    private val actor = listOf(C.SCENE_CONTEXT, C.PERFORMANCE_INSTRUCTION)
    private val expressions = listOf(C.STYLE_TAGS, C.EMOTION, C.EMOTION_INTENSITY)
    private val plain = """
        R [["R1","甲"],["R2","乙"]]
        A
        D1|R1
        P []
        T [["R2","我该怎么办？"]]
        V [["R1","别怕，快跑！"]]
    """.trimIndent()
    private val expressive = """
        E [["D1",["坚定","严肃"],"happy",0.4],["T1",["犹豫"],"fear",0.2],["V1",[],"fear",0.8]]
    """.trimIndent()

    @Test fun allModesShareAttributionWithoutInventingUnsupportedFields() {
        assertEquals(1, units.size)
        assertEquals("“我们遵守“规则”。”", units.single().textPreview)
        val basic = AiTtsStoryboardHelper.decodeUnifiedResponse(plain, rows, units, capabilities = emptyList())
        assertEquals(3, basic.units.size)
        assertEquals(listOf("character", "thought", "character"), basic.assignments.map { it.roleType })
        assertTrue(basic.assignments.all { it.performanceInstruction.isEmpty() && it.performanceContext.isEmpty() && it.emotion == null })
        val mimo = AiTtsStoryboardHelper.decodeUnifiedResponse(plain + "\n" + expressive, rows, units, capabilities = expressions)
        assertEquals(basic.assignments.map { it.characterName }, mimo.assignments.map { it.characterName })
        assertEquals(listOf("坚定", "严肃"), mimo.assignments.first().styleConcepts)
        assertEquals("happy", mimo.assignments.first().emotion)
        assertEquals(0.4f, mimo.assignments.first().emotionIntensity)
        assertEquals(0.2f, mimo.assignments[1].emotionIntensity)
        assertEquals(0.8f, mimo.assignments[2].emotionIntensity)
        val next = AiTtsStoryboardHelper.decodeUnifiedResponse(plain + "\n" + expressive, rows, units, capabilities = expressions.dropLast(1))
        assertTrue(next.assignments.all { it.emotionIntensity == null })
        val full = plain.replace("D1|R1", "D1|R1|严肃地提醒").replace("我该怎么办？\"]", "我该怎么办？\",\"暗自焦虑\"]").replace("别怕，快跑！\"]", "别怕，快跑！\",\"急切催促\"]") + "\nS [[\"P1\",\"两人在危急之中讨论规则。\"]]\n" + expressive
        val mixed = AiTtsStoryboardHelper.decodeUnifiedResponse(full, rows, units, capabilities = actor + expressions)
        assertEquals(3, mixed.assignments.size)
        assertTrue(mixed.assignments.all { it.performanceInstruction.isNotBlank() && it.performanceContext.isNotEmpty() })
        assertEquals(mimo.assignments.map { it.emotionIntensity }, mixed.assignments.map { it.emotionIntensity })
        val sceneOnly = AiTtsStoryboardHelper.decodeUnifiedResponse(plain + "\nS [[\"P1\",\"两人在危急之中讨论规则。\"]]", rows, units, capabilities = listOf(C.SCENE_CONTEXT))
        assertTrue(sceneOnly.assignments.all { it.performanceContext.isNotEmpty() && it.performanceInstruction.isEmpty() })
    }

    @Test fun reversedOuterCloseKeepsNestedTermsAndSourceCoordinates() {
        val source = listOf(
            ContextParagraph(0, "　甲说：“你叫“阿甲”，也用过“小西”、“老方”这些名字吧？“　"),
            ContextParagraph(1, "“没有！”她想了想，“我的名字是“青禾”。”"),
            ContextParagraph(2, "他想：“莫非……”他又问：“你听见了吗？”"),
        )
        val candidates = AiTtsStoryboardHelper.buildUnifiedCandidateUnits(source)
        assertEquals(listOf("“你叫“阿甲”，也用过“小西”、“老方”这些名字吧？“", "“没有！”", "“我的名字是“青禾”。”",
            "“莫非……”", "“你听见了吗？”"), candidates.map { it.textPreview })
        val raw = """
            R [["R1","甲"],["R2","乙"]]
            A
            D1|R1
            D2|R2
            D3|R2
            D4|H:R1
            D5|R1
        """.trimIndent()
        val out = AiTtsStoryboardHelper.decodeUnifiedResponse(raw, source, candidates, capabilities = emptyList())
        assertEquals(listOf("character", "character", "character", "thought", "character"), out.assignments.map { it.roleType })
        assertEquals(candidates.map { it.unitId }, out.assignments.map { it.unitId })
        candidates.forEach { unit ->
            val r = unit.ranges.single()
            assertEquals(unit.textPreview, source[r.paragraphIndex].text.substring(r.start, r.end))
        }
        val corner = "「这叫『青灯』吗？「"
        assertEquals(corner.lastIndex, UnifiedStoryboardProtocol.nestedQuoteEnds(corner)[0])
        assertTrue(UnifiedStoryboardProtocol.nestedQuoteEnds("“甲。”“乙。”“").isEmpty())
        assertTrue(UnifiedStoryboardProtocol.nestedQuoteEnds("“他说“名字”，又说：“接着说").isEmpty())
    }

    @Test fun nonverbalAnimalCallsNeverCreateVoicesAndKeepOriginalText() {
        val source = listOf(
            ContextParagraph(0, "巨熊痛得仰天咆哮：“吼——！！！”"),
            ContextParagraph(1, "巨熊突然开口：“你是谁？”"),
            ContextParagraph(2, "少年说：“快走！”"),
            ContextParagraph(3, "旁边响起犬吠：“汪汪！”"),
        )
        val candidates = AiTtsStoryboardHelper.buildUnifiedCandidateUnits(source)
        assertEquals(4, candidates.size)
        val raw = """
            R [["R1","巨熊"],["R2","少年"]]
            A
            D1|X
            D2|R1|沉声询问
            D3|R2|急促催促
            D4|X
            S [["P1","森林里少年遇见会说话的巨熊。"]]
            E [["D1",["愤怒"],"angry",0.8]]
        """.trimIndent()
        val out = AiTtsStoryboardHelper.decodeUnifiedResponse(raw, source, candidates, capabilities = actor + expressions)
        assertEquals(listOf("narrator", "character", "character", "narrator"), out.assignments.map { it.roleType })
        assertEquals(listOf("巨熊", "少年"), out.assignments.filter { it.roleType == "character" }.map { it.characterName })
        listOf(out.assignments[0], out.assignments[3]).forEach {
            assertEquals("非语言发声", it.evidence)
            assertEquals("", it.characterName)
            assertEquals("", it.performanceInstruction)
            assertNull(it.emotion)
            assertEquals(0L, it.castRoleId)
        }
        val cache = StoryboardCache(paragraphs = source, units = out.units, assignments = out.assignments, scenes = out.scenes)
        val segments = with(AiTtsStoryboardHelper) { cache.toChapterStoryboard() }.scenes.flatMap { it.segments }
        assertEquals(source.joinToString("") { it.text }, segments.joinToString("") { it.text })
        assertEquals(setOf("巨熊", "少年"), segments.filter { it.type == StoryboardSegmentType.DIALOGUE }.mapNotNull { it.speakerName }.toSet())
        assertTrue(segments.filter { it.paragraphIndex in setOf(0, 3) }.all { it.type == StoryboardSegmentType.NARRATION })
        val basic = raw.replace("|沉声询问", "").replace("|急促催促", "")
        assertEquals(out.assignments.map { it.roleType }, AiTtsStoryboardHelper.decodeUnifiedResponse(basic, source, candidates, capabilities = emptyList()).assignments.map { it.roleType })
    }

    @Test fun realNonverbalChapterReplay() {
        val dir = System.getProperty("nonverbalChapterFixture")?.let(::File)
        assumeTrue("Real nonverbal chapter not configured", dir?.isDirectory == true)
        val cache = Gson().fromJson(File(dir, "chapter19-cache.json").readText(), StoryboardCache::class.java)
        val raw = File(dir, "chapter19-response.txt").readText()
        val candidates = AiTtsStoryboardHelper.buildUnifiedCandidateUnits(cache.paragraphs, cache.chapterTitle)
        assertEquals(13, candidates.size)
        assertEquals(cache.units.map { it.ranges }, candidates.map { it.ranges })
        val out = AiTtsStoryboardHelper.decodeUnifiedResponse(raw, cache.paragraphs, candidates, capabilities = actor)
        val old = cache.assignments.associateBy { it.unitId }
        val updated = out.assignments.associateBy { it.unitId }
        val formerBear = candidates.filter { old[it.unitId]?.characterName == "暗金恐爪熊" }
        assertEquals(3, formerBear.size)
        assertTrue(formerBear.all { updated[it.unitId]?.roleType == "narrator" && updated[it.unitId]?.evidence == "非语言发声" })
        val formerSpeech = candidates.filter { old[it.unitId]?.roleType == "character" && it !in formerBear }
        assertEquals(4, formerSpeech.size)
        assertTrue(formerSpeech.all { updated[it.unitId]?.characterName == old[it.unitId]?.characterName })
        val result = cache.copy(units = out.units, assignments = out.assignments, scenes = out.scenes)
        assertTrue(AiTtsStoryboardHelper.hasCompleteUnifiedCache(result, candidates, actor))
        val segments = with(AiTtsStoryboardHelper) { result.toChapterStoryboard() }.scenes.flatMap { it.segments }.groupBy { it.paragraphIndex }
        cache.paragraphs.forEach { paragraph ->
            assertEquals(paragraph.text.filterNot(Char::isWhitespace), segments[paragraph.paragraphIndex].orEmpty().joinToString("") { it.text }.filterNot(Char::isWhitespace))
        }
    }

    @Test fun nonverbalCannotBecomeThoughtOrUnquotedSpeechRole() {
        val source = listOf(ContextParagraph(0, "“吼！” 巨兽咆哮。"))
        val candidates = AiTtsStoryboardHelper.buildUnifiedCandidateUnits(source)
        val raw = "R []\nA\nD1|X\nV [[\"X\",\"巨兽咆哮\"]]"
        val out = UnifiedStoryboardProtocol.decode(raw, source, candidates, emptyList())
        assertEquals(setOf(1), out.nonverbalUnits)
        assertTrue(out.reply.thoughtUnits.isEmpty())
        assertTrue(out.optionalWarnings > 0)
        try {
            UnifiedStoryboardProtocol.decode(raw.replace("D1|X", "D1|H:X"), source, candidates, emptyList())
            fail("nonverbal cannot be a thought actor")
        } catch (_: UnifiedStoryboardProtocol.Invalid) {}
    }

    @Test fun textualReferencesMergeWithNarrationWithoutSwallowingRealSpeech() {
        val source = listOf(
            ContextParagraph(0, "少年在纸上写下“青灯”两字。"),
            ContextParagraph(1, "他想到了“青灯”这个计划。"),
            ContextParagraph(2, "“青灯？”少年低声问。"),
            ContextParagraph(3, "“我能成功吗？”少年暗想。"),
            ContextParagraph(4, "少年说：“我拿到“青灯”了。”"),
        )
        val units = AiTtsStoryboardHelper.buildUnifiedCandidateUnits(source)
        assertEquals(5, units.size)
        val raw = """
            R [["R1","少年"]]
            A
            D1|N
            D2|N
            D3|R1|低声询问
            D4|H:R1|暗自犹豫
            D5|R1|欣喜告知
            S [["P1","少年思索计划并与同伴交流。"]]
        """.trimIndent()
        val out = AiTtsStoryboardHelper.decodeUnifiedResponse(raw, source, units, capabilities = actor)
        assertEquals(listOf("narrator", "narrator", "character", "thought", "character"), out.assignments.map { it.roleType })
        val cache = StoryboardCache(paragraphs = source, units = out.units, assignments = out.assignments, scenes = out.scenes)
        val segments = with(AiTtsStoryboardHelper) { cache.toChapterStoryboard() }.scenes.flatMap { it.segments }.groupBy { it.paragraphIndex }
        for (p in source.take(2)) {
            val segment = segments.getValue(p.paragraphIndex).single()
            assertEquals(p.text, segment.text)
            assertEquals(StoryboardSegmentType.NARRATION, segment.type)
            assertNull(segment.speakerName)
        }
        assertTrue(segments.getValue(2).any { it.type == StoryboardSegmentType.DIALOGUE })
        assertTrue(segments.getValue(3).any { it.type == StoryboardSegmentType.THOUGHT })
        assertTrue(segments.getValue(4).any { it.type == StoryboardSegmentType.DIALOGUE && it.text == units.last().textPreview })
    }

    @Test fun optionalBadSpansAndExpressionsDoNotCorruptNumbers() {
        val response = plain.replace("V [[\"R1\",\"别怕，快跑！\"]]", "V [[\"R2\",\"规则\"],[\"R1\",\"别怕，快跑！\"]]") + "\nE [[\"V1\",[],\"fear\",0.2],[\"V2\",[\"紧张\"],\"fear\",0.8]]"
        val out = AiTtsStoryboardHelper.decodeUnifiedResponse(response.replace("[\"R1\",\"甲\"]", "[\"R1\",\"甲\",\"额外别称提示\"]"), rows, units, capabilities = expressions)
        assertEquals(3, out.assignments.size)
        assertEquals(0.8f, out.assignments.last().emotionIntensity)
        assertTrue(out.optionalWarnings >= 2)
    }

    @Test fun completeSourceAcrossCapabilitiesAndLiteralMarkers() {
        val source = listOf(ContextParagraph(0, "【P123】⟦D7⟧" + "正文".repeat(3500)), ContextParagraph(1, "“说话。”"))
        val candidates = AiTtsStoryboardHelper.buildUnifiedCandidateUnits(source)
        val marked = UnifiedStoryboardProtocol.chapterSource(source, candidates)
        assertTrue(marked.contains("正文".repeat(3500)))
        assertTrue(marked.startsWith("【P1】") && marked.contains("〔P123〕") && marked.contains("〔D7〕"))
        assertFalse(marked.contains("⟦D7⟧"))
        assertTrue(marked.endsWith("【P2】⟦D${candidates.size}⟧“说话。”⟦/D${candidates.size}⟧"))
    }

    @Test fun structuralRepairIsExactlyOnceAndDoesNotRetryOtherFailures() = kotlinx.coroutines.runBlocking {
        val calls = mutableListOf<String?>()
        val value = AiTtsStoryboardHelper.requestUnifiedWithRepair { reason ->
            calls.add(reason)
            if (reason == null) throw UnifiedStoryboardProtocol.Invalid("missing D")
            "ok"
        }
        assertEquals("ok", value)
        assertEquals(listOf(null, "missing D"), calls)
        var failureCalls = 0
        try {
            AiTtsStoryboardHelper.requestUnifiedWithRepair<Unit> { failureCalls++; throw UnifiedStoryboardProtocol.Invalid("bad") }
            fail("should surface second structural failure")
        } catch (_: UnifiedStoryboardProtocol.Invalid) { assertEquals(2, failureCalls) }
        var transportCalls = 0
        try {
            AiTtsStoryboardHelper.requestUnifiedWithRepair<Unit> { transportCalls++; throw java.io.IOException("network") }
            fail("should surface transport failure")
        } catch (_: java.io.IOException) { assertEquals(1, transportCalls) }
    }

    @Test fun aliasesNeedExactUnambiguousEvidenceAndExistingTarget() {
        val source = listOf(ContextParagraph(0, "大家都知道青青子衿就是沈言卿。她说：“你好。”"))
        val candidates = AiTtsStoryboardHelper.buildUnifiedCandidateUnits(source)
        val raw = """
            R [["R1","沈言卿"]]
            A
            D1|R1
            L [["R1","青青子衿","大家都知道青青子衿就是沈言卿"]]
        """.trimIndent()
        val known = listOf(io.legado.app.data.entities.BookCharacter(id = 8, name = "沈言卿"))
        val out = AiTtsStoryboardHelper.decodeUnifiedResponse(raw, source, candidates, characters = known, capabilities = emptyList())
        assertEquals("青青子衿", out.identityLinks.single().aliasName)
        assertEquals(8L, out.identityLinks.single().characterId)
        assertTrue(AiTtsStoryboardHelper.decodeUnifiedResponse(raw.replace("大家都知道青青子衿就是沈言卿", "不存在的说明"), source, candidates, characters = known, capabilities = emptyList()).identityLinks.isEmpty())
    }

    @Test fun realCasesExportAndReplay() {
        val dir = System.getProperty("unifiedStoryboardFixtures")?.let(::File)
        assumeTrue("Real chapter matrix not configured", dir?.isDirectory == true)
        val gson = Gson()
        val prompt = File(dir, "unified-base.md").readText(Charsets.UTF_8)
        val profiles = mapOf("basic" to emptyList<String>(), "next" to expressions.dropLast(1), "mimo" to expressions, "fish" to actor, "step-long" to actor, "english" to actor, "english-next" to expressions.dropLast(1), "classical" to emptyList())
        for ((label, caps) in profiles) {
            val file = File(dir, "$label-cache.json")
            if (!file.isFile) continue
            val old = gson.fromJson(file.readText(Charsets.UTF_8), StoryboardCache::class.java)
            val candidates = AiTtsStoryboardHelper.buildUnifiedCandidateUnits(old.paragraphs, old.chapterTitle)
            val english = BasicStoryboardProtocol.isEnglishSource(old.paragraphs)
            val current = old.copy(units = candidates, assignments = emptyList(), storyboardCapabilities = caps)
            File(dir, "$label-updated.json").writeText(gson.toJson(current), Charsets.UTF_8)
            File(dir, "$label-system.txt").writeText(UnifiedStoryboardProtocol.systemPrompt(prompt, caps, english), Charsets.UTF_8)
            File(dir, "$label-prompt.txt").writeText(UnifiedStoryboardProtocol.userPrompt(old.bookName, old.chapterTitle, "[]", old.paragraphs, candidates), Charsets.UTF_8)
            assertTrue(old.paragraphs.sumOf { it.text.length } > 1000)
            val oldSourceCandidates = AiTtsStoryboardHelper.buildCandidateUnits(old.paragraphs, basic = true, chapterTitle = old.chapterTitle, preserveNestedQuotes = true)
            println("Unified $label: ${old.paragraphs.size} paragraphs, ${candidates.size} required units, previous robust candidate count ${oldSourceCandidates.size}, $caps")
            val response = File(dir, "$label-response.txt")
            if (!response.isFile || System.getProperty("unifiedStoryboardExportOnly") == "true") continue
            val mapped = AiTtsStoryboardHelper.decodeUnifiedResponse(response.readText(Charsets.UTF_8), old.paragraphs, candidates, capabilities = caps)
            val result = old.copy(units = mapped.units, scenes = mapped.scenes, assignments = mapped.assignments, storyboardCapabilities = caps)
            assertTrue(AiTtsStoryboardHelper.hasCompleteUnifiedCache(result, candidates, caps))
            val board = with(AiTtsStoryboardHelper) { result.toChapterStoryboard() }
            val segments = board.scenes.flatMap { it.segments }.groupBy { it.paragraphIndex }
            old.paragraphs.forEach { p ->
                assertEquals("$label paragraph ${p.paragraphIndex}", p.text.filterNot(Char::isWhitespace), segments[p.paragraphIndex].orEmpty().joinToString("") { it.text }.filterNot(Char::isWhitespace))
            }
            val spoken = mapped.assignments.filter { it.roleType != "narrator" }
            assertTrue(spoken.isNotEmpty())
            if (C.PERFORMANCE_INSTRUCTION in caps) assertTrue(spoken.all { it.performanceInstruction.isNotBlank() })
            else assertTrue(spoken.all { it.performanceInstruction.isBlank() })
            if (C.SCENE_CONTEXT !in caps) assertTrue(spoken.all { it.performanceContext.isEmpty() })
            if (C.EMOTION_INTENSITY !in caps) assertTrue(spoken.all { it.emotionIntensity == null })
            if (C.EMOTION in caps) assertTrue(spoken.any { it.emotion != null || it.styleConcepts.isNotEmpty() })
            File(dir, "$label-mapped.json").writeText(gson.toJson(result), Charsets.UTF_8)
            println("Unified replay $label: ${spoken.size} voiced units, ${mapped.optionalWarnings} optional warnings")
        }
    }
}