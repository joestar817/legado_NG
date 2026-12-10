package io.legado.app.help.video

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import io.legado.app.help.http.okHttpClient
import io.legado.app.utils.MD5Utils
import io.legado.features.api.source.VideoThumbnail
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal class VideoStoryboard(address: String, thumbnails: List<VideoThumbnail>, duration: Long) {
    data class Tile(val image: HttpUrl, val start: Long, val end: Long, val crop: Rect?) {
        val slot = "s" + MD5Utils.md5Encode("$image|$start|$end|$crop")
    }

    private val base = address.toHttpUrlOrNull()
    private val tiles = thumbnails.asSequence().take(1_000).mapNotNull { item ->
        val image = base?.resolve(item.url) ?: item.url.toHttpUrlOrNull() ?: return@mapNotNull null
        if (item.startMs !in 0 until duration || item.endMs <= item.startMs) return@mapNotNull null
        val crop = when {
            item.width == 0 && item.height == 0 && item.x == 0 && item.y == 0 -> null
            item.x >= 0 && item.y >= 0 && item.width in 1..4096 && item.height in 1..4096 &&
                item.x <= 16_384 - item.width && item.y <= 16_384 - item.height ->
                Rect(item.x, item.y, item.x + item.width, item.y + item.height)
            else -> return@mapNotNull null
        }
        Tile(image, item.startMs, item.endMs.coerceAtMost(duration), crop)
    }.sortedBy { it.start }.toList()

    val images = tiles.groupBy { it.image }

    fun at(position: Long): Tile? {
        val index = tiles.binarySearchBy(position) { it.start }
        return tiles.getOrNull(if (index < 0) -index - 2 else index)?.takeIf { position < it.end }
    }

    fun sameOrigin(image: HttpUrl) = base?.let {
        it.scheme == image.scheme && it.host == image.host && it.port == image.port
    } == true

    companion object {
        private const val MAX_IMAGE_BYTES = 4L * 1024 * 1024
        private val client by lazy {
            okHttpClient.newBuilder().followRedirects(false).followSslRedirects(false)
                .callTimeout(8, TimeUnit.SECONDS).build()
        }

        suspend fun download(request: Request): ByteArray? = suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resume(null)
                }

                override fun onResponse(call: Call, response: Response) {
                    val bytes = runCatching {
                        response.use {
                            if (!it.isSuccessful) return@use null
                            val body = it.body ?: return@use null
                            if (body.contentLength() > MAX_IMAGE_BYTES) return@use null
                            val source = body.source()
                            if (source.request(MAX_IMAGE_BYTES + 1)) null else source.readByteArray()
                        }
                    }.getOrNull()
                    continuation.resume(bytes)
                }
            })
        }

        @Suppress("DEPRECATION")
        fun decode(bytes: ByteArray, crop: Rect?): Bitmap? = runCatching {
            val decoder = BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false) ?: return null
            try {
                val bounds = Rect(0, 0, decoder.width, decoder.height)
                val region = crop ?: bounds
                if (!bounds.contains(region) || bounds.width().toLong() * bounds.height() > 64_000_000L) return null
                var sample = 1
                while (maxOf(region.width(), region.height()) / sample > 480) sample *= 2
                decoder.decodeRegion(region, BitmapFactory.Options().apply { inSampleSize = sample })
            } finally {
                decoder.recycle()
            }
        }.getOrNull()
    }
}
