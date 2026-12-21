package io.legado.app.help.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceStageProtocolTest {
    @Test
    fun flashbackEndsAtNextRowEvenWithoutTheSameSpeaker() {
        val result = VoiceStageProtocol.parse(
            """{"v":[[1,"主线","",{}],[8,"往事","",{"林舟":"0-11"}],[15,"主线","",{}],
                [26,"主线","",{"林舟":"36-59"}],[30,"往事","",{"林舟":"12-17"}]],"m":"青年变中年"}""",
            32
        )
        val events = result.events("edition", 1, 32) { 7L }
        assertEquals(3, events.size)
        val timeline = VoiceStageTimeline(mapOf(7L to "young_adult"), events)
        val positions = listOf(29, 25, 14, 13, 7, 6, 0, 30, 14)
        assertEquals(
            listOf("teen", "middle_aged", "young_adult", "child", "child", "young_adult", "young_adult", "teen", "young_adult"),
            positions.map { timeline.at(7, it, 0) }
        )
        assertNull(timeline.at(8, 8, 0))
        val next = VoiceStageTimeline(events.filter { it.endParagraph == null }.associate { it.roleId to it.band }, emptyList())
        assertEquals("middle_aged", next.at(7, 0, 0))
    }

    @Test
    fun malformedRowsCannotPublishAnEmptySuccessfulCache() {
        for (table in listOf("null", """[[0,"主线","",{}]]""", """[[4,"主线","",{}]]""",
            """[[1,"主线","",{}],[1,"往事","",{}]]""", """[[1,"往事","",{"林舟":"未知"}]]""")) {
            assertTrue(runCatching { VoiceStageProtocol.parse("""{"v":$table}""", 3) }.isFailure)
        }
        assertTrue(VoiceStageProtocol.parse("""{"v":[]}""", 3).turns.isEmpty())
    }

    @Test
    fun unmappedNamesAndConflictingAliasesDoNotChangeRoleAge() {
        val result = VoiceStageProtocol.parse(
            """{"v":[[1,"主线","",{"林舟":"18-35","小舟":"0-11","陌生人":"60+"}]]}""", 1
        )
        assertTrue(result.events("edition", 1, 1) { if (it == "陌生人") null else 7L }.isEmpty())
    }
}
