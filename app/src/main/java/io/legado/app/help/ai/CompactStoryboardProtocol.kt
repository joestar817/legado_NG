package io.legado.app.help.ai

/** Local speaker identifiers and assignments shared by attribution and scene rendering. */
internal object CompactStoryboardProtocol {
    const val NARRATOR = -1
    const val ANONYMOUS_MALE = -2
    const val ANONYMOUS_FEMALE = -3

    data class Role(
        val name: String,
        val gender: String,
        val isTitle: Boolean,
        val isGuest: Boolean = false,
    )

    data class Assignment(
        val unitNumber: Int,
        val roleNumber: Int,
        val isThought: Boolean,
        val style: String,
        val emotion: String,
    )

    data class Result(val roles: Map<Int, Role>, val assignments: List<Assignment>)
}
