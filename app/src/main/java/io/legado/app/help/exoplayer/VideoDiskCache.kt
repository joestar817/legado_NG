package io.legado.app.help.exoplayer

import android.annotation.SuppressLint
import androidx.media3.common.C
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import io.legado.app.utils.externalCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.Call
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import splitties.init.appCtx

@SuppressLint("UnsafeOptInUsageError")
internal object VideoDiskCache {
    private const val FILL_BYTES = 256L * 1024
    private const val MAX_SEGMENT_BYTES = 4L * 1024 * 1024

    private data class Store(val cache: SimpleCache, val budget: Long)
    private var store: Store? = null

    @Synchronized
    private fun store(): Store? {
        store?.let { return it }
        val root = appCtx.externalCache
        val budget = VideoCacheBudget.forAvailableSpace(root.usableSpace)
        if (budget == 0L) return null
        return runCatching {
            Store(SimpleCache(File(root, "video_playback"), LeastRecentlyUsedCacheEvictor(budget),
                StandaloneDatabaseProvider(appCtx)), budget)
        }.getOrNull()?.also { store = it }
    }

    fun keyFor(namespace: String, address: String) = "$namespace|$address"

    fun completeLength(key: String): Long? {
        val cache = store()?.cache ?: return null
        return ContentMetadata.getContentLength(cache.getContentMetadata(key))
            .takeIf { it > 0 && cache.isCached(key, 0, it) }
    }

    fun reader(): CacheDataSource? = store()?.let {
        CacheDataSource.Factory().setCache(it.cache).createDataSource()
    }

    fun nextRange(spec: DataSpec, allowWholeSegment: Boolean): DataSpec? {
        val store = store() ?: return null
        val key = checkNotNull(spec.key)
        val length = resourceLength(store.cache, spec)
        if (length <= 0) return spec.takeIf { allowWholeSegment && it.position == 0L }
        if (length > store.budget || allowWholeSegment && length > MAX_SEGMENT_BYTES) return null
        val prefix = store.cache.getCachedLength(key, spec.position, length).coerceAtLeast(0)
        if (prefix == length) return null
        val hole = -store.cache.getCachedLength(key, spec.position + prefix, minOf(FILL_BYTES, length - prefix))
        return if (hole > 0) spec.subrange(prefix, hole) else null
    }

    fun cachedLength(spec: DataSpec): Long? {
        val cache = store()?.cache ?: return null
        val length = resourceLength(cache, spec)
        return length.takeIf { it > 0 && cache.isCached(checkNotNull(spec.key), spec.position, it) }
    }

    private fun resourceLength(cache: SimpleCache, spec: DataSpec): Long =
        if (spec.length != C.LENGTH_UNSET.toLong()) spec.length
        else ContentMetadata.getContentLength(cache.getContentMetadata(checkNotNull(spec.key))) - spec.position

    enum class FillResult { PROGRESSED, DEFERRED, FAILED }

    class FillTransfer(client: OkHttpClient, headers: Map<String, String>) {
        private var call: Call? = null
        @Volatile private var cancelled = false
        private val http = client.newBuilder().callTimeout(8, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false)
            .addInterceptor { chain ->
                val request = chain.request()
                val expected = request.header("Range")?.substringAfter("bytes=")
                val response = chain.proceed(request)
                val range = response.header("Content-Range")?.substringBefore('/')?.substringAfter("bytes ")
                val contentLength = response.header("Content-Length")?.toLongOrNull()
                val validRange = response.code == 206 && expected != null && expected == range
                val validWhole = response.code == 200 && expected == null &&
                    contentLength != null && contentLength in 1..MAX_SEGMENT_BYTES
                val identity = (response.header("Content-Encoding") ?: "identity").equals("identity", true)
                val type = response.header("Content-Type").orEmpty().lowercase()
                if (identity && (validRange || validWhole) &&
                    !type.startsWith("text/") && "mpegurl" !in type && "json" !in type
                ) {
                    response
                } else {
                    response.close()
                    throw IOException("Video cache fill requires a matching byte range")
                }
            }.build()
        private val upstream = OkHttpDataSource.Factory(Call.Factory { request ->
            synchronized(this) {
                http.newCall(request).also {
                    call = it
                    if (cancelled) it.cancel()
                }
            }
        }).setDefaultRequestProperties(headers)

        @Synchronized
        fun cancel() {
            cancelled = true
            call?.cancel()
        }

        fun write(spec: DataSpec): FillResult {
            val cache = store()?.cache ?: return FillResult.DEFERRED
            if (cancelled || !hasWriteSpace()) return FillResult.DEFERRED
            val key = checkNotNull(spec.key)
            // Leave cache ranges already being loaded by playback to the foreground reader.
            val span = cache.startReadWriteNonBlocking(key, spec.position, spec.length)
                ?: return FillResult.DEFERRED
            if (span.isCached) return FillResult.PROGRESSED
            try {
                if (cancelled) return FillResult.DEFERRED
                val request = when {
                    span.isOpenEnded -> spec
                    spec.length == C.LENGTH_UNSET.toLong() -> return FillResult.DEFERRED
                    else -> spec.subrange(0, minOf(spec.length, span.length))
                }
                val source = upstream.createDataSource()
                val sink = guardedSink(cache)
                try {
                    val length = source.open(request)
                    if (length <= 0) return FillResult.FAILED
                    if (request.length == C.LENGTH_UNSET.toLong()) {
                        val metadata = ContentMetadataMutations()
                        ContentMetadataMutations.setContentLength(metadata, request.position + length)
                        cache.applyContentMetadataMutations(key, metadata)
                    }
                    sink.open(request.subrange(0, length))
                    val buffer = ByteArray(64 * 1024)
                    while (!cancelled) {
                        val count = source.read(buffer, 0, buffer.size)
                        if (count < 0) break
                        sink.write(buffer, 0, count)
                    }
                } finally {
                    try {
                        sink.close()
                    } finally {
                        source.close()
                    }
                }
                return when {
                    cancelled || !hasWriteSpace() -> FillResult.DEFERRED
                    cachedLength(request) != null -> FillResult.PROGRESSED
                    else -> FillResult.FAILED
                }
            } finally {
                cache.releaseHoleSpan(span)
            }
        }
    }

    fun playbackFactory(upstream: DataSource.Factory, namespace: String): DataSource.Factory {
        val store = store() ?: return upstream
        return CacheDataSource.Factory()
            .setCache(store.cache)
            .setUpstreamDataSourceFactory(upstream)
            .setCacheKeyFactory { keyFor(namespace, it.uri.toString()) }
            .setCacheWriteDataSinkFactory { guardedSink(store.cache) }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    private fun guardedSink(cache: SimpleCache): DataSink {
        val sink = CacheDataSink(cache, CacheDataSink.DEFAULT_FRAGMENT_SIZE)
        return object : DataSink {
            private var writing = false
            private var bytesUntilCheck = 0

            override fun open(dataSpec: DataSpec) {
                bytesUntilCheck = 0
                writing = hasWriteSpace()
                if (writing) {
                    try {
                        sink.open(dataSpec.buildUpon()
                            .setFlags(dataSpec.flags or DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build())
                    } catch (_: IOException) {
                        close()
                    }
                }
            }

            override fun write(buffer: ByteArray, offset: Int, length: Int) {
                if (!writing) return
                if (bytesUntilCheck < length) {
                    if (!hasWriteSpace()) {
                        close()
                        return
                    }
                    bytesUntilCheck = 256 * 1024
                }
                try {
                    sink.write(buffer, offset, length)
                    bytesUntilCheck -= length
                } catch (_: IOException) {
                    close()
                }
            }

            override fun close() {
                if (!writing) return
                writing = false
                try { sink.close() } catch (_: IOException) { }
            }
        }
    }

    private fun hasWriteSpace() =
        appCtx.externalCache.usableSpace > VideoCacheBudget.RESERVED_BYTES + CacheDataSink.DEFAULT_FRAGMENT_SIZE
}
