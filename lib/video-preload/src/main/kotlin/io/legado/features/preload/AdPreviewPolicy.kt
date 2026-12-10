package io.legado.features.preload

/** Conservative foreground-buffer thresholds for optional background ad scans. */
object AdPreviewPolicy {
    const val MIN_STABLE_PLAYBACK_MS = 3_000L
    const val START_BUFFER_AHEAD_MS = 20_000L
    const val STOP_BUFFER_AHEAD_MS = 10_000L

    fun bufferAheadMs(positionMs: Long, bufferedPositionMs: Long, speed: Float): Long =
        ((bufferedPositionMs - positionMs).coerceAtLeast(0) / speed.coerceAtLeast(0.1f).toDouble()).toLong()

    fun canStart(stablePlaybackMs: Long, bufferedAheadMs: Long): Boolean =
        stablePlaybackMs >= MIN_STABLE_PLAYBACK_MS && bufferedAheadMs >= START_BUFFER_AHEAD_MS

    fun shouldCancel(isBuffering: Boolean, bufferedAheadMs: Long): Boolean =
        isBuffering || bufferedAheadMs < STOP_BUFFER_AHEAD_MS
}
