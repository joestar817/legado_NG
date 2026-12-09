package io.legado.app.help.video

import android.annotation.SuppressLint
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.ParsingLoadable
import io.legado.features.adskip.AdSegment
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

@SuppressLint("UnsafeOptInUsageError")
internal class VideoAdPreviewMedia(
    private val item: MediaItem,
    private val data: DataSource.Factory,
    private val playlist: HlsMediaPlaylist? = null,
    private val entityTag: String? = null,
    private val segments: AdPreviewSegments? = null,
) {
    // Compare by identity. A different playlist snapshot can have a different advertisement timeline.
    val identity: Any = playlist ?: entityTag ?: item

    val hlsSnapshot get() = playlist
    val hasSegmentCache get() = playlist != null && segments != null

    fun cachedWindow(range: AdSegment, minimumMs: Long, allowLaterStart: Boolean = false): AdSegment? =
        playlist?.let { segments?.cachedWindow(it, range, minimumMs, allowLaterStart) }

    fun createSource(cacheOnly: Boolean, networkBytes: VideoNetworkBytes?, maxReadBytes: Long): MediaSource {
        val remainingBytes = AtomicLong(maxReadBytes)
        val network = DataSource.Factory {
            data.createDataSource().also { source -> networkBytes?.let(source::addTransferListener) }
        }
        val upstream = if (playlist != null && segments != null) segments.factory(playlist, network.takeUnless { cacheOnly }) else network
        val boundedData = DataSource.Factory { BoundedAdPreviewDataSource(upstream.createDataSource(), remainingBytes, entityTag) }
        val snapshot = playlist ?: return DefaultMediaSourceFactory(boundedData).createMediaSource(item)
        // Reuse precisely the playlist used for playback. Refetching the master could return different ads.
        val parser = ParsingLoadable.Parser<HlsPlaylist> { _, _ -> snapshot }
        val mediaItem = item.buildUpon().setUri(snapshot.baseUri).build()
        return HlsMediaSource.Factory { type ->
            when (type) {
                C.DATA_TYPE_MANIFEST -> ByteArrayDataSource(byteArrayOf(0))
                C.DATA_TYPE_MEDIA -> boundedData.createDataSource()
                else -> if (cacheOnly) boundedData.createDataSource()
                    else BoundedAdPreviewDataSource(network.createDataSource(), remainingBytes, entityTag = null)
            }
        }.setPlaylistParserFactory(object : HlsPlaylistParserFactory {
            override fun createPlaylistParser() = parser
            override fun createPlaylistParser(
                multivariantPlaylist: HlsMultivariantPlaylist,
                previousMediaPlaylist: HlsMediaPlaylist?,
            ) = parser
        }).createMediaSource(mediaItem)
    }
}

@SuppressLint("UnsafeOptInUsageError")
internal class BoundedAdPreviewDataSource(
    private val upstream: DataSource,
    private val remaining: AtomicLong,
    private val entityTag: String?,
) : DataSource by upstream {
    override fun open(dataSpec: DataSpec): Long {
        if (remaining.get() <= 0) throw IOException("Ad preview byte limit reached")
        val request = if (entityTag == null) dataSpec else dataSpec.withAdditionalHeaders(mapOf("If-Match" to entityTag))
        val length = upstream.open(request)
        if (entityTag != null && upstream.responseHeaders.entityTag() != entityTag) {
            throw IOException("Ad preview response differs from the playing video")
        }
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val allowed = reserve(length)
        var consumed = 0
        try {
            return upstream.read(buffer, offset, allowed).also { consumed = it.coerceAtLeast(0) }
        } finally {
            remaining.addAndGet((allowed - consumed).toLong())
        }
    }

    private fun reserve(length: Int): Int {
        while (true) {
            val budget = remaining.get()
            if (budget <= 0) throw IOException("Ad preview byte limit reached")
            val allowed = minOf(budget, length.toLong()).toInt()
            if (remaining.compareAndSet(budget, budget - allowed)) return allowed
        }
    }
}

/** A strong validator lets the preview reject a fresh response that carries a different edit. */
@SuppressLint("UnsafeOptInUsageError")
internal class AdPreviewEntityTag(private val address: Uri) : TransferListener {
    @Volatile var value: String? = null
        private set
    private var initialized = false

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) = Unit
    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    @Synchronized
    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (!isNetwork || dataSpec.uri != address) return
        val current = source.responseHeaders.entityTag()
        value = if (!initialized || current == value) current else null
        initialized = true
    }
}

private fun Map<String, List<String>>.entityTag(): String? = entries.firstOrNull { it.key.equals("ETag", true) }
    ?.value?.singleOrNull()?.takeIf { it.length >= 2 && it.first() == '"' && it.last() == '"' }
