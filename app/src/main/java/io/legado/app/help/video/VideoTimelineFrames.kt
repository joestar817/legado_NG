package io.legado.app.help.video

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.media3.datasource.DataSpec
import io.legado.app.help.exoplayer.ExoPlayerHelper
import java.io.File

@SuppressLint("UnsafeOptInUsageError")
internal object VideoTimelineFrames {
    fun fileFrame(file: File, position: Long): Bitmap? = extract(position) { setDataSource(file.path) }

    fun canReadCache(address: String) = ExoPlayerHelper.completeCacheLength(address) != null

    fun cachedFrame(address: String, position: Long): Bitmap? {
        val length = ExoPlayerHelper.completeCacheLength(address) ?: return null
        val spec = DataSpec.Builder().setUri(address).build()
        return extract(position) {
            setDataSource(object : MediaDataSource() {
                override fun getSize() = length
                override fun close() = Unit
                override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                    if (size == 0) return 0
                    if (position >= length) return -1
                    val count = minOf(size.toLong(), length - position).toInt()
                    val reader = ExoPlayerHelper.videoCacheReader()
                    try {
                        reader.open(spec.subrange(position, count.toLong()))
                        return reader.read(buffer, offset, count)
                    } finally {
                        reader.close()
                    }
                }
            })
        }
    }

    fun segmentFrame(init: ByteArray?, media: ByteArray, position: Long): Bitmap? = extract(position) {
        setDataSource(object : MediaDataSource() {
            private val initSize = init?.size ?: 0
            override fun getSize() = (initSize + media.size).toLong()
            override fun close() = Unit
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (size == 0) return 0
                if (position >= getSize()) return -1
                val data = if (position < initSize) checkNotNull(init) else media
                val start = (if (position < initSize) position else position - initSize).toInt()
                val count = minOf(size, data.size - start)
                data.copyInto(buffer, offset, start, start + count)
                return count
            }
        })
    }

    private fun extract(position: Long, setup: MediaMetadataRetriever.() -> Unit): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setup()
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
            val largest = maxOf(width, height)
            if (width <= 0 || height <= 0) return null
            val scale = (240f / largest).coerceAtMost(1f)
            val targetWidth = (width * scale).toInt().coerceAtLeast(1)
            val targetHeight = (height * scale).toInt().coerceAtLeast(1)
            val option = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            if (Build.VERSION.SDK_INT >= 27) {
                retriever.getScaledFrameAtTime(position * 1_000, option, targetWidth, targetHeight)
            } else if (largest <= 1920) {
                retriever.getFrameAtTime(position * 1_000, option)?.let {
                    Bitmap.createScaledBitmap(it, targetWidth, targetHeight, true).also { small ->
                        if (small !== it) it.recycle()
                    }
                }
            } else null
        } catch (_: Exception) {
            null
        } finally {
            runCatching(retriever::release)
        }
    }
}
