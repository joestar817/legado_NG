package io.legado.app.ui.book.read.page.api

/** A pointer must stay at one edge before it can drive the viewport. */
internal class SelectionEdgeHold {
    var direction = 0
        private set
    private var readyAt = Long.MAX_VALUE

    fun update(direction: Int, now: Long) {
        if (this.direction == direction) return
        this.direction = direction
        readyAt = if (direction == 0) Long.MAX_VALUE else now + INITIAL_DELAY_MS
    }

    fun canAdvance(now: Long): Boolean = direction != 0 && now >= readyAt

    fun advanced(now: Long, continuous: Boolean) {
        readyAt = if (continuous) now else now + PAGE_INTERVAL_MS
    }

    private companion object {
        const val INITIAL_DELAY_MS = 350L
        const val PAGE_INTERVAL_MS = 900L
    }
}
