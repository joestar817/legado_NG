package io.legado.app.help.ai

import com.google.gson.Gson
import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.data.entities.BookTtsVoiceChapter
import io.legado.app.data.entities.BookTtsVoiceEvent
import io.legado.app.help.ai.AiTtsStoryboardHelper.StoryboardCache
import io.legado.app.help.ai.VoiceStageProtocol.State
import io.legado.app.help.tts.ReadAloudTtsRouter
import io.legado.app.help.tts.TtsEngineSetting
import io.legado.app.help.tts.TtsEngineType
import io.legado.app.help.tts.TtsVoice
import io.legado.app.help.tts.roleBindings
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Real cached chapters, independent of Android, the provider and the voice catalog. */
class RealStageReplayTest {
    @Test fun reviewSurvivesMentionsAndBackwardSeeks() = replay(null)

    @Test fun recordedReappearanceResponsesUseTheNewPeriodFromTheFirstLine() {
        val dir = System.getProperty("replayDir")?.let(::File)
        assumeTrue("Recorded reappearance responses required", dir != null)
        replay(requireNotNull(dir))
    }

    private fun replay(replies: File?) {
        val root = System.getProperty("legadoTtsDiagnostics")?.let(::File)
        assumeTrue("Local stage fixtures required", root != null)
        val dir = File(root, "tts-maturity-20261225/ch31-investigation")
        val chapters = (27..34).associateWith { n ->
            Gson().fromJson(File(dir, "ch$n.json").readText(), StoryboardCache::class.java)
        }
        val roles = chapters.values.flatMap { it.assignments }.filter { it.castRoleId > 0 }
            .associate { it.characterName to it.castRoleId }
        val children = listOf("苏辰", "娜儿", "唐舞麟", "慕曦").map(roles::getValue)
        val tang = roles.getValue("唐舞麟")
        val mu = roles.getValue("慕曦")
        var state = State(children.associateWith { "child" })
        val legacy = mutableListOf<BookTtsVoiceChapter>()
        val durable = mutableListOf<BookTtsVoiceEvent>()
        var opening = emptyMap<Long, String>()
        val timelines = mutableMapOf<Int, VoiceStageTimeline>()
        for ((n, cache) in chapters) {
            val facts = if (replies != null && n in 31..32) {
                val byId = cache.assignments.associateBy { it.unitId }
                val spoken = cache.units.mapIndexedNotNull { i, unit ->
                    val actor = byId[unit.unitId]?.takeIf { it.castRoleId > 0 } ?: return@mapIndexedNotNull null
                    "D" + (i + 1) to (actor.characterName to unit.ranges)
                }.toMap()
                val raw = File(replies, "stage$n-response.txt").readText()
                VoiceStageProtocol.decodeMaturity(raw, cache.paragraphs, roles.keys, spoken)
            } else requireNotNull(VoiceStageStore.readFacts(cache.voiceFactsJson))
            val board = with(AiTtsStoryboardHelper) { cache.toChapterStoryboard() }
            val segments = board.scenes.flatMap { it.segments }
            fun matches(f: VoiceStageProtocol.Fact, id: Long) = segments.any {
                it.castRoleId == id && it.paragraphIndex == f.paragraph && it.start == f.start && it.end == f.end
            }
            val result = VoiceStageProtocol.resolve("fixture", cache.chapterIndex, facts, state,
                opening, roles::get, ::matches, contiguous = n != 27)
            val timeline = VoiceStageTimeline(opening, result.events)
            timelines[n] = timeline
            state = result.state
            opening = opening + result.events.filter { it.endParagraph == null }.associate { it.roleId to it.band }
            if (n in 27..30) assertTrue(state.pending.containsAll(listOf(tang, mu)))
            if (n <= 30) {
                // Emulate old memos losing both pending flags in chapter 30. Keep actual chapter 28 changes.
                val old = if (n == 30) state.copy(pending = emptySet()) else state
                val prefix = requireNotNull(cache.voiceFactsJson).substringBefore('[')
                legacy.add(BookTtsVoiceChapter("work", cache.bookUrl, cache.chapterIndex, "url$n",
                    "facts2:" + prefix + cache.identityCacheKey, cache.generatedAt, Gson().toJson(old)))
                durable.addAll(result.events.filter { it.endParagraph == null })
            }
            if (n == 30) {
                val prior = upgradeAtReappearance(legacy, durable, chapters)
                assertEquals(setOf(tang, mu), prior.pending)
                assertEquals(state.pending, prior.pending)
                state = prior
                assertTrue(segments.none { it.castRoleId == tang || it.castRoleId == mu })
                assertTrue(result.events.isEmpty())
            }
            if (n == 31) {
                assertTrue(segments.any { it.castRoleId == tang })
                assertTrue(mu in state.pending)
                if (replies == null) {
                    assertTrue(tang in state.pending)
                    assertNull(timeline.at(tang, 0, 0)) // No evidence in the old response.
                } else {
                    assertFalse(tang in state.pending)
                    assertEquals("teen", timeline.at(tang, 0, 0))
                    val lines = timeline.applyTo(board).scenes.flatMap { it.segments }.filter { it.castRoleId == tang }
                    assertTrue(lines.all { it.voiceStage == "teen" })
                }
            }
            if (n >= 32) {
                assertFalse(mu in state.pending)
                val lines = timeline.applyTo(board).scenes.flatMap { it.segments }.filter { it.castRoleId == mu }
                assertTrue(lines.isNotEmpty() && lines.all { it.voiceStage == "teen" })
            }
        }
        // Exercise the production read-aloud router with real utterances and isolated test bindings.
        val engine = TtsEngineSetting(
            id = "fixture", name = "fixture", type = TtsEngineType.SCRIPT, enabled = true,
            voices = listOf("original", "next", "fixed").map { TtsVoice(it, it) }, activeVoiceId = "original"
        )
        fun router(manual: Boolean): ReadAloudTtsRouter {
            val bindings = children.flatMap { id ->
                val base = BookCharacterTtsBinding.castRole("fixture", id).copy(
                    engineId = engine.id, voiceId = "original", bindingMode = "auto", slot = "base"
                )
                buildList {
                    add(base)
                    add(base.copy(voiceId = "next", slot = "teen"))
                    if (manual) add(base.copy(voiceId = "fixed", bindingMode = "manual", slot = "all"))
                }
            }
            return ReadAloudTtsRouter(bindings.roleBindings(), engine.id, mapOf(engine.id to engine), children.toSet())
        }
        val automatic = router(false)
        val manual = router(true)
        val checked = mutableSetOf<Pair<Int, Long>>()
        for (n in listOf(34, 28, 32, 30, 27, 33, 31, 32)) {
            assertEquals(if (replies != null && n >= 31) "teen" else null, timelines.getValue(n).at(tang, 0, 0))
            assertEquals(if (n >= 32) "teen" else null, timelines.getValue(n).at(mu, 0, 0))
            assertEquals(if (n >= 28) "teen" else null, timelines.getValue(n).at(roles.getValue("娜儿"), 0, 0))
            val board = with(AiTtsStoryboardHelper) { chapters.getValue(n).toChapterStoryboard() }
            for (line in timelines.getValue(n).applyTo(board).scenes.flatMap { it.segments }) {
                val id = line.castRoleId?.takeIf { it in children } ?: continue
                val changed = when (id) {
                    tang -> replies != null && n >= 31
                    mu -> n >= 32
                    else -> n >= 28
                }
                val route = automatic.route(line, engine)
                assertEquals(id, route.roleId)
                assertFalse(route.bindingUnavailable)
                assertEquals(if (changed) "next" else "original", route.voiceId)
                val fixed = manual.route(line, engine)
                assertFalse(fixed.bindingUnavailable)
                assertEquals("fixed", fixed.voiceId)
                assertNull(fixed.voiceStage)
                checked.add(n to id)
            }
        }
        assertTrue(checked.containsAll(listOf(31 to tang, 32 to mu, 33 to mu, 34 to mu)))
        assertTrue(checked.any { it.first == 27 })
        assertTrue(checked.any { it.first == 28 })
    }

    private fun upgradeAtReappearance(
        legacy: List<BookTtsVoiceChapter>,
        durable: List<BookTtsVoiceEvent>,
        chapters: Map<Int, StoryboardCache>,
    ): State {
        var origin: BookTtsVoiceChapter? = null
        val prior = VoiceStageStore.priorState(legacy.last(), chapters.getValue(31).chapterIndex, durable,
            { origin = it }) { legacy.dropLast(1).asReversed() }
        val record = requireNotNull(origin)
        assertEquals(legacy.first(), record)
        val source = chapters.getValue(27)
        val excerpt = VoiceStageStore.legacyJumpText(record) { key ->
            assertEquals(source.identityCacheKey, key)
            source
        }
        assertEquals(source.paragraphs.single { it.paragraphIndex == 56 }.text.trim(), excerpt)
        assertNull(VoiceStageStore.legacyJumpText(record) { null })
        assertNull(VoiceStageStore.legacyJumpText(record.copy(revision = 1)) { source })
        assertNull(VoiceStageStore.legacyJumpText(record.copy(bookUrl = "other")) { source })
        assertNull(VoiceStageStore.legacyJumpText(legacy.last()) { chapters.getValue(30) })
        return prior.copy(jumpText = excerpt)
    }
}
