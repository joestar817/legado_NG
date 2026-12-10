package io.legado.app.help.exoplayer

/** Disk-only budget for video playback cache; deliberately separate from audio and generic caches. */
internal object VideoCacheBudget {
    const val MAX_BYTES = 2L * 1024 * 1024 * 1024
    const val MIN_BYTES = 64L * 1024 * 1024
    const val RESERVED_BYTES = 1024L * 1024 * 1024
    const val AVAILABLE_SPACE_PERCENT = 15

    fun forAvailableSpace(availableBytes: Long): Long {
        if (availableBytes <= RESERVED_BYTES) return 0L
        val usableAfterReserve = availableBytes - RESERVED_BYTES
        val proportionalLimit = (availableBytes / 100L) * AVAILABLE_SPACE_PERCENT
        val budget = minOf(MAX_BYTES, usableAfterReserve, proportionalLimit)
        return budget.takeIf { it >= MIN_BYTES } ?: 0L
    }
}
