package io.legado.app.help.video

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import java.util.concurrent.atomic.AtomicReference

@SuppressLint("UnsafeOptInUsageError")
internal class VideoFramePreviewEngine(
    val surface: Surface,
    private val onFrame: (VideoFrameThumbnail) -> Unit,
    private val onFailure: () -> Unit,
) {
    private var player: ExoPlayer? = null
    private val frameTimeUs = AtomicReference<Long?>(null)
    private val period = Timeline.Period()
    private var pending = false

    fun prepare(position: Long, createPlayer: (Long) -> ExoPlayer?) {
        try {
            val created = createPlayer(position)
            if (created == null) {
                fail()
                return
            }
            player = created
            pending = true
            created.setVideoFrameMetadataListener { timeUs, _, _, _ -> frameTimeUs.set(timeUs) }
            created.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    if (player === created) fail()
                }
            })
            created.setVideoSurface(surface)
            created.prepare()
        } catch (_: Exception) {
            fail()
        }
    }

    fun seekTo(position: Long, exact: Boolean) {
        val current = player ?: return
        pending = true
        frameTimeUs.set(null)
        try {
            current.setSeekParameters(if (exact) SeekParameters.EXACT else quickSeek)
            current.seekTo(position)
        } catch (_: Exception) {
            fail()
        }
    }

    fun onTextureUpdated(capture: () -> Bitmap?) {
        val current = player ?: return
        if (!pending) return
        val timeUs = frameTimeUs.getAndSet(null) ?: return
        if (timeUs == C.TIME_UNSET) return
        val timeline = current.currentTimeline
        val periodIndex = current.currentPeriodIndex
        if (periodIndex !in 0 until timeline.periodCount) return
        val windowTimeMs = (timeUs + timeline.getPeriod(periodIndex, period).positionInWindowUs) / 1_000
        val bitmap = runCatching(capture).getOrNull() ?: return
        pending = false
        onFrame(VideoFrameThumbnail(windowTimeMs.coerceAtLeast(0), bitmap))
    }

    private fun fail() {
        release()
        onFailure()
    }

    fun release() {
        val previous = player
        player = null
        pending = false
        frameTimeUs.set(null)
        previous?.release()
    }

    private companion object {
        val quickSeek = SeekParameters(750_000, 750_000)
    }
}
