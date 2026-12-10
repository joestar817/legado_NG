package io.legado.app.ui.book.read.page.provider

/** Preserves page identity after an endpoint leaves the three views owned by the pager. */
internal class NativeSelectionPages<T : Any>(current: T) {
    private val pages = mutableMapOf(0 to current)
    private var origin = 0

    fun remember(relativeIndex: Int, page: T) {
        pages[origin + relativeIndex] = page
    }

    fun page(relativeIndex: Int): T? = pages[origin + relativeIndex]

    fun moveTo(page: T): Int? {
        val target = (-1..2).firstOrNull { page(it) === page } ?: return null
        origin += target
        return target
    }

    fun forEach(action: (T) -> Unit) = pages.values.forEach(action)

    fun find(predicate: (T) -> Boolean): T? = pages.values.firstOrNull(predicate)
}
