package io.legado.app.web.mcp

import org.junit.Assert.assertEquals
import org.junit.Test

class McpTextSearchSummaryTest {
    @Test
    fun countsEveryHitButOnlyReturnsEdgesAndOnePeakPerStage() {
        val summary = McpTextSearchSummary(10, 21)
        val counts = listOf(1, 4, 4, 2, 3, 2, 5, 2, 2, 1, 6, 1)
        counts.forEachIndexed { offset, count ->
            summary.add(McpTextSearchHit(10 + offset, "章", mapOf("姓名" to count)))
        }
        val samples = summary.chapters()
        assertEquals(12, summary.matchedChapters)
        assertEquals(listOf(10, 11, 16, 20, 21), samples.map { it["index"] })
        assertEquals(listOf(1, 4, 5, 6, 1), samples.map { it["count"] })
    }

    @Test
    fun emptyAndSingleChapterRangesHaveNoDuplicateSamples() {
        val summary = McpTextSearchSummary(4, 4)
        assertEquals(0, summary.chapters().size)
        summary.add(McpTextSearchHit(4, "同章", mapOf("主名" to 2, "别称" to 1)))
        assertEquals(1, summary.matchedChapters)
        assertEquals(mapOf("主名" to 2, "别称" to 1), summary.chapters().single()["hits"])
    }
}
