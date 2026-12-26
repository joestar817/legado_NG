package io.legado.app.help.ai

import com.google.gson.Gson
import com.google.gson.JsonParser
import io.legado.app.help.ai.AiTtsStoryboardHelper.StoryboardCache
import io.legado.app.ui.book.character.StoryboardSegmentType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Optional offline replay. Keep books and provider responses outside the source tree. */
class RealStoryboardReplayTest {
    @Test fun wholeChaptersUseOriginalRangesWhenCandidateNumbersChange() {
        val diagnostics = System.getProperty("legadoTtsDiagnostics")?.let(::File)
        val replay = System.getProperty("replayDir")?.let(::File)
        assumeTrue("Local chapters and recorded responses required", diagnostics != null && replay != null)
        val quotes = File(diagnostics, "tts-quote-semantics-20261225")
        val gold = JsonParser.parseString(File(quotes, "gold.json").readText()).asJsonObject
        val gson = Gson()
        val caps = UnifiedStoryboardProtocol.actorCapabilities
        val hits = mutableMapOf<String, Int>()
        val totals = mutableMapOf<String, Int>()
        for (chapter in listOf(6, 12, 20, 23, 19)) {
            val file = if (chapter == 19) File(diagnostics, "tts-nonverbal-20261225/chapter19-cache.json")
                else File(quotes, "ch$chapter-updated.json")
            val old = gson.fromJson(file.readText(), StoryboardCache::class.java)
            val units = AiTtsStoryboardHelper.buildUnifiedCandidateUnits(old.paragraphs, old.chapterTitle)
            val out = runBlocking {
                AiTtsStoryboardHelper.requestUnifiedWithRepair { reason ->
                    val suffix = if (reason == null) "response" else "repair"
                    val raw = File(replay, "ch$chapter-$suffix.txt").readText()
                    AiTtsStoryboardHelper.decodeUnifiedResponse(raw, old.paragraphs, units, capabilities = caps)
                }
            }
            assertEquals(units.map { it.ranges }, out.units.take(units.size).map { it.ranges })
            val updated = old.copy(units = out.units, assignments = out.assignments, scenes = out.scenes)
            assertTrue(AiTtsStoryboardHelper.hasCompleteUnifiedCache(updated, units, caps))
            val segments = with(AiTtsStoryboardHelper) { updated.toChapterStoryboard() }
                .scenes.flatMap { it.segments }.groupBy { it.paragraphIndex }
            for (p in old.paragraphs) {
                val reconstructed = segments[p.paragraphIndex].orEmpty().joinToString("") { it.text }
                assertEquals(p.text.filterNot(Char::isWhitespace), reconstructed.filterNot(Char::isWhitespace))
            }
            val assignments = updated.assignments.associateBy { it.unitId }
            val byRange = units.associate { it.ranges to assignments.getValue(it.unitId) }
            if (chapter == 19) {
                val former = old.assignments.associateBy { it.unitId }
                val calls = old.units.filter { former.getValue(it.unitId).characterName == "暗金恐爪熊" }
                assertEquals(3, calls.size)
                for (unit in calls) {
                    val assignment = byRange.getValue(unit.ranges)
                    assertEquals("narrator", assignment.roleType)
                    assertEquals("非语言发声", assignment.evidence)
                    assertEquals(0L, assignment.castRoleId)
                }
                assertEquals(4, assignments.values.count { it.roleType == "character" && it.characterName == "苏辰" })
                continue
            }
            val labels = gold.getAsJsonObject(chapter.toString())
            for ((group, type) in mapOf("speech" to "character", "thought" to "thought", "narration" to "narrator")) {
                for (id in labels.getAsJsonArray(group)) {
                    val original = old.units[id.asInt - 1].ranges
                    totals[group] = totals.getOrDefault(group, 0) + 1
                    if (byRange.getValue(original).roleType == type) hits[group] = hits.getOrDefault(group, 0) + 1
                }
            }
            if (chapter == 6) {
                val slices = labels.getAsJsonArray("excluded").map { old.units[it.asInt - 1].ranges.single() }
                val joined = slices.first().copy(end = slices.last().end)
                assertEquals("花臂男", byRange.getValue(listOf(joined)).characterName)
                val spoken = segments.getValue(joined.paragraphIndex).single { it.type == StoryboardSegmentType.DIALOGUE }
                assertEquals(joined.start, spoken.start)
                assertEquals(joined.end, spoken.end)
            }
        }
        assertEquals(mapOf("speech" to 150, "thought" to 5, "narration" to 37), totals)
        assertEquals(150, hits["speech"])
        assertEquals(37, hits["narration"])
        assertTrue(hits.getValue("thought") >= 4)
    }
}
