package io.legado.app.web.mcp

internal class McpTextSearchHit(val index: Int, val title: String, val hits: Map<String, Int>) {
    val count = hits.values.sum()

    fun fields(): MutableMap<String, Any?> = linkedMapOf(
        "index" to index,
        "chapter_number" to index + 1,
        "title" to title,
        "count" to count,
        "hits" to hits,
    )
}

/** Keep a few chapters to read without retaining a row for every matched chapter. */
internal class McpTextSearchSummary(private val start: Int, end: Int) {
    private val span = (end.toLong() - start + 1).coerceAtLeast(1)
    private val peaks = arrayOfNulls<McpTextSearchHit>(3)
    private var first: McpTextSearchHit? = null
    private var last: McpTextSearchHit? = null
    var matchedChapters = 0
        private set

    fun add(hit: McpTextSearchHit) {
        matchedChapters++
        if (first == null) first = hit
        last = hit
        val stage = ((hit.index.toLong() - start) * peaks.size / span).toInt()
        if (hit.count > (peaks[stage]?.count ?: 0)) peaks[stage] = hit
    }

    fun chapters() = (listOfNotNull(first) + peaks.filterNotNull() + listOfNotNull(last))
        .distinctBy { it.index }.sortedBy { it.index }.map { it.fields() }
}
