package io.legado.app.ui.book.read.epub

import io.legado.app.ui.book.read.page.api.SelectionEdgeHold

/** Transient pointer/viewport coordination; the controller still owns the only logical range. */
internal class EpubSelectionDrag(var x: Float, var y: Float) {
    var pressed = true
        private set
    var pointerRevision = 0L
        private set
    var moved = false
        private set
    var inFlight = false
    var awaitingViewport = false
    var chapterTarget: Int? = null
    private val edgeHold = SelectionEdgeHold()
    val edge get() = edgeHold.direction
    private var lastScrollAt = 0L
    var finalHit = false
    var initialHit = false

    fun update(x: Float, y: Float) {
        if (!pressed) return
        this.x = x
        this.y = y
        moved = true
        pointerRevision++
    }

    fun updateEdge(direction: Int, now: Long) {
        val next = direction.coerceIn(-1, 1)
        if (next != edge) lastScrollAt = 0L
        edgeHold.update(next, now)
    }

    fun canAdvance(now: Long) = pressed && !inFlight && !awaitingViewport && edgeHold.canAdvance(now)

    fun didAdvance(now: Long, continuous: Boolean = false) = edgeHold.advanced(now, continuous)

    fun scrollDistance(now: Long): Float {
        val elapsed = if (lastScrollAt == 0L) 16L else (now - lastScrollAt).coerceIn(1L, 40L)
        lastScrollAt = now
        return edge * elapsed * 0.40f
    }

    fun finish() {
        pressed = false
        finalHit = moved
    }
}
