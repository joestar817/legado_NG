package io.legado.app.help.video

import android.annotation.SuppressLint
import android.os.SystemClock
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import io.legado.app.constant.AppLog
import java.util.concurrent.atomic.AtomicLong

@SuppressLint("UnsafeOptInUsageError")
internal class VideoNetworkBytes : TransferListener {
    private val bytes = AtomicLong()
    val total: Long get() = bytes.get()

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        if (isNetwork) bytes.addAndGet(bytesTransferred.toLong())
    }
}

internal class VideoAdPerformance(
    private val previewEnabled: Boolean,
    private val mainBytes: () -> Long,
    private val initialMainBytes: Long,
) {
    private val startedAt = SystemClock.elapsedRealtime()
    val previewBytes = VideoNetworkBytes()
    private var firstFrameAt: Long? = null
    private var bufferingSince: Long? = null
    private var bufferingMs = 0L
    private var bufferingCount = 0
    private var reported = false

    fun firstFrame() {
        if (firstFrameAt != null) return
        val now = SystemClock.elapsedRealtime()
        firstFrameAt = now
        AppLog.putDebug("视频广告性能 [$startedAt] firstFrameMs=${now - startedAt} previewEnabled=$previewEnabled")
    }

    fun buffering(active: Boolean) {
        val firstFrame = firstFrameAt ?: return
        if (reported) return
        val now = minOf(SystemClock.elapsedRealtime(), firstFrame + 60_000)
        val since = bufferingSince
        if (active && since == null && now < firstFrame + 60_000) {
            bufferingSince = now
            bufferingCount++
        } else if (!active && since != null) {
            bufferingMs += now - since
            bufferingSince = null
        }
    }

    fun report(force: Boolean = false) {
        if (reported) return
        val now = SystemClock.elapsedRealtime()
        val firstFrame = firstFrameAt
        if (!force && (firstFrame == null || now - firstFrame < 60_000)) return
        buffering(false)
        reported = true
        val duration = firstFrame?.let { (now - it).coerceAtMost(60_000) } ?: 0
        val read = (mainBytes() - initialMainBytes).coerceAtLeast(0)
        AppLog.putDebug("视频广告性能 [$startedAt] playedWindowMs=$duration bufferingCount=$bufferingCount " +
            "bufferingMs=$bufferingMs mainNetworkBytes=$read previewNetworkBytes=${previewBytes.total}")
    }

    fun scanEvent(event: String, kind: String, cacheOnly: Boolean, now: Long = SystemClock.elapsedRealtime()) {
        AppLog.putDebug("视频广告性能 [$startedAt] scan=$kind event=$event elapsedMs=${now - startedAt} cacheOnly=$cacheOnly")
    }

    fun detected(kind: String, count: Int) {
        if (count > 0) AppLog.putDebug("视频广告性能 [$startedAt] detected=$kind count=$count " +
            "elapsedMs=${SystemClock.elapsedRealtime() - startedAt}")
    }
}
