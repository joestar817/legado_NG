package io.legado.app.help.ai

/** Bracketed editorial asides are excluded when locating source ranges. */
internal object StoryboardNarrationEvidence {
    private const val asidePattern =
        """〈(?:（[^〈〉]{1,1200}）|\([^〈〉]{1,1200}\))〉|""" +
            """（[\p{sc=Han}]{1,8}[：:](?:即|指|意[为為])[^（）]{1,88}(?:[后後]文|下文|文中|[编編]者)[^（）]{0,90}）"""

    private val editorialAside = Regex(asidePattern)

    fun editorialAsideRanges(text: String): List<IntRange> = editorialRanges(text, editorialAside)

    private fun editorialRanges(text: String, pattern: Regex): List<IntRange> =
        if ('〈' in text || '（' in text) pattern.findAll(text).map { it.range }.toList() else emptyList()
}
