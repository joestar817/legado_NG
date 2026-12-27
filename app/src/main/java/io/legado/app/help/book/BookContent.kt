package io.legado.app.help.book

import io.legado.app.data.entities.ReplaceRule

data class BookContent(
    val sameTitleRemoved: Boolean,
    val textList: List<String>,
    //起效的替换规则
    val effectiveReplaceRules: List<ReplaceRule>?
) {
    /** Current preparation only; never serialized or a second content cache. */
    @Transient
    internal var positionMap: ContentPositionMap? = null

    override fun toString(): String {
        return textList.singleOrNull() ?: textList.joinToString("\n")
    }

}
