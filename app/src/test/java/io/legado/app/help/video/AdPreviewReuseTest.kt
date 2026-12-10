package io.legado.app.help.video

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import io.legado.features.adskip.AdSegment
import io.legado.features.adskip.ContentAdDetector
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.FileNotFoundException
import java.io.IOException
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, application = Application::class)
class AdPreviewReuseTest {
    @Test
    fun mainAudioTapDoesNotRejectPassthroughOrTouchDisabledBuffers() {
        var generation = 0L
        val blocks = mutableListOf<AdPcmTap.Block>()
        val sink = AdPcmTap({ generation }, blocks::add).wrap(output())
        val encoded = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AC3).build()
        assertTrue(sink.supportsFormat(encoded))
        assertEquals(AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY, sink.getFormatSupport(encoded))
        sink.configure(AudioSink.AudioSinkConfig.Builder(pcmFormat()).build())
        val buffer = pcm()
        assertFalse(sink.handleBuffer(buffer, 0, 1))
        assertTrue(blocks.isEmpty())
        generation++
        buffer.position(2)
        assertFalse(sink.handleBuffer(buffer, 0, 1))
        assertTrue(blocks.isEmpty())
        sink.configure(AudioSink.AudioSinkConfig.Builder(encoded).build())
        assertFalse(sink.handleBuffer(pcm(), 0, 1))
        assertTrue(blocks.isEmpty())
    }

    @Test
    fun pcmProbePreservesByteBufferAndDoesNotRepeatOnSinkRetry() {
        val blocks = mutableListOf<AdPcmTap.Block>()
        val sink = AdPcmTap({ 1L }, blocks::add).wrap(output())
        sink.configure(AudioSink.AudioSinkConfig.Builder(pcmFormat()).build())
        sink.setOutputStreamOffsetUs(1_000_000)
        val buffer = pcm()
        val limit = buffer.limit()
        sink.handleBuffer(buffer, 1_125_000, 1)
        assertEquals(0, buffer.position())
        assertEquals(limit, buffer.limit())
        buffer.position(2)
        sink.handleBuffer(buffer, 1_125_000, 1)
        assertEquals(1, blocks.size)
        assertEquals(125_000L, blocks.single().startUs)
        assertEquals(0.25, blocks.single().samples[0], 0.000001)
        sink.flush()
        sink.handleBuffer(pcm(), 1_150_000, 1)
        assertNotEquals(blocks[0].epoch, blocks[1].epoch)
    }

    @Test
    fun fingerprintDoesNotSpanSeekOrCaptureToggle() {
        val reader = AdPcmTap.Fingerprinter()
        val signatures = mutableMapOf<Long, Int>()
        fun read(generation: Long, epoch: Long, startUs: Long, size: Int) {
            reader.read(AdPcmTap.Block(generation, epoch, startUs, DoubleArray(size), size)) { time, bits ->
                signatures[time] = bits
            }
        }
        read(1, 1, 0, 300)
        read(1, 2, 75_000, 200)
        read(2, 2, 125_000, 300)
        assertTrue(signatures.isEmpty())
        read(2, 2, 200_000, 200)
        assertEquals(mapOf(125L to 0), signatures)
    }

    @Test
    fun cachedByteRangeCannotReadAnotherRangeOrAnotherPlaylist() {
        val manifest = playlist("""
            #EXTINF:6,
            #EXT-X-BYTERANGE:4@2
            media.ts?token=aaa
            #EXTINF:6,
            #EXT-X-BYTERANGE:4@6
            media.ts?token=aaa
        """)
        val store = AdPreviewSegments().also { it.configure(manifest) }
        val bytes = byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9)
        val first = spec("media.ts?token=aaa", 2, 4)
        val second = spec("media.ts?token=aaa", 6, 4)
        drain(store.observe(ByteArrayDataSource(bytes)), first)
        val cache = store.factory(manifest, fallback = null)
        assertArrayEquals(byteArrayOf(2, 3, 4, 5), drain(cache.createDataSource(), first))
        assertThrows(FileNotFoundException::class.java) { drain(cache.createDataSource(), second) }
        assertThrows(FileNotFoundException::class.java) { drain(cache.createDataSource(), spec("media.ts?token=bbb", 2, 4)) }
        assertNull(store.cachedWindow(manifest, AdSegment(0, 12_000), 12_000, allowLaterStart = false))
        drain(store.observe(ByteArrayDataSource(bytes)), second)
        assertEquals(AdSegment(0, 12_000), store.cachedWindow(manifest, AdSegment(0, 12_000), 12_000, allowLaterStart = false))
        store.configure(playlist("#EXTINF:6,\nother.ts"))
        assertThrows(FileNotFoundException::class.java) { drain(cache.createDataSource(), first) }
    }

    @Test
    fun abortedOrAmbiguousSegmentsAreNeverReusedAndFallbackIsExplicit() {
        val manifest = playlist("""
            #EXTINF:6,
            repeated.ts
            #EXTINF:6,
            repeated.ts
            #EXTINF:6,
            unique.ts
            #EXT-X-KEY:METHOD=AES-128,URI="secret.key"
            #EXTINF:6,
            encrypted.ts
        """)
        val store = AdPreviewSegments().also { it.configure(manifest) }
        val bytes = byteArrayOf(1, 2, 3, 4)
        val unique = spec("unique.ts")
        drain(store.observe(ByteArrayDataSource(bytes)), spec("repeated.ts"))
        drain(store.observe(ByteArrayDataSource(bytes)), spec("secret.key"))
        drain(store.observe(ByteArrayDataSource(bytes)), spec("encrypted.ts"))
        val interrupted = store.observe(ByteArrayDataSource(bytes))
        interrupted.open(unique)
        interrupted.read(ByteArray(1), 0, 1)
        interrupted.close()
        val cacheOnly = store.factory(manifest, fallback = null)
        for (request in listOf(unique, spec("repeated.ts"), spec("secret.key"), spec("encrypted.ts"))) {
            assertThrows(FileNotFoundException::class.java) { drain(cacheOnly.createDataSource(), request) }
        }
        val withFallback = store.factory(manifest) { ByteArrayDataSource(bytes) }
        assertArrayEquals(bytes, drain(withFallback.createDataSource(), unique))
        assertThrows(FileNotFoundException::class.java) { drain(cacheOnly.createDataSource(), unique) }
        drain(store.observe(ByteArrayDataSource(bytes)), unique)
        assertEquals(AdSegment(12_000, 18_000), store.cachedWindow(manifest, AdSegment(0, 24_000), 6_000, true))
        store.configure(null)
        store.configure(manifest)
        val inProgress = store.observe(ByteArrayDataSource(bytes))
        assertEquals(4L, inProgress.open(unique))
        assertEquals(4, inProgress.read(ByteArray(4), 0, 4))
        store.configure(null)
        store.configure(manifest)
        inProgress.close()
        assertThrows(FileNotFoundException::class.java) { drain(cacheOnly.createDataSource(), unique) }
    }

    @Test
    fun reusingSparseOcrFramesDoesNotWidenTheShotDetectionThreshold() {
        val black = adPicture(0) { _, _ -> 0 }
        val bright = adPicture(1_500) { x, _ -> 50 + x * 8 }
        assertTrue(black.black)
        assertFalse(bright.black)
        assertEquals(-1L, bright.signature)
        val sparse = List(9) { index ->
            when (index) {
                0, 8 -> black.copy(positionMs = index * 1_500L)
                else -> bright.copy(positionMs = index * 1_500L, signature = if (index % 2 == 0) 0 else -1L)
            }
        }
        assertTrue(ContentAdDetector.suggest(sparse, (0L..12_000 step 125).associateWith { 0 }).isEmpty())
    }

    @Test
    fun playbackThumbnailsSupplyBlackFramesAndCutEvidenceBetweenOcrSamples() {
        val scanner = VideoFrameAdScanner()
        val pictures = mutableListOf<ContentAdDetector.Picture>()
        repeat(17) { index ->
            scanner.reset()
            val position = index * 500L
            scanner.inspect(position, 30_000, capture = { maxEdge ->
                assertEquals(48, maxEdge)
                Bitmap.createBitmap(maxEdge, 27, Bitmap.Config.ARGB_8888).also { bitmap ->
                    if (index in 1..15) {
                        for (x in 0 until bitmap.width) {
                            val luma = if (index % 2 == 0) 48 + 4 * x else 240 - 4 * x
                            for (y in 0 until bitmap.height) {
                                bitmap.setPixel(x, y, Color.rgb(luma, luma, luma))
                            }
                        }
                    }
                }
            }, onPicture = { pictures.add(it) }, onAd = { fail("A picture sample alone cannot confirm an ad") })
        }
        val audio = (0L..8_250 step 125).associateWith { 0 }
        assertEquals(listOf(AdSegment(500, 7_500)), ContentAdDetector.suggest(pictures, audio))
    }

    @Test
    fun forwardWindowRetainsOverlapWithoutScanningPastBufferOrMediaEnd() {
        assertEquals(AdSegment(10_000, 22_000), VideoAdPreview.forwardWindow(10_000, 70_000, 90_000, 0))
        assertNull(VideoAdPreview.forwardWindow(14_000, 70_000, 90_000, 22_000))
        assertEquals(AdSegment(20_000, 30_000), VideoAdPreview.forwardWindow(15_000, 30_000, 90_000, 22_000))
        assertEquals(AdSegment(20_000, 29_000), VideoAdPreview.forwardWindow(15_000, 30_000, 29_000, 22_000))
        assertNull(VideoAdPreview.forwardWindow(15_000, 27_999, 90_000, 22_000))
    }

    @Test
    fun previewReadLimitIsSharedAcrossDataSourcesAndRefundsShortReads() {
        val budget = AtomicLong(6)
        val request = spec("clip.ts")
        val buffer = ByteArray(10)
        val first = BoundedAdPreviewDataSource(ByteArrayDataSource(ByteArray(2)), budget, null)
        val second = BoundedAdPreviewDataSource(ByteArrayDataSource(ByteArray(10)), budget, null)
        try {
            first.open(request)
            assertEquals(2, first.read(buffer, 0, buffer.size))
            assertEquals(C.RESULT_END_OF_INPUT, first.read(buffer, 0, buffer.size))
            second.open(request)
            assertEquals(4, second.read(buffer, 0, buffer.size))
            assertThrows(IOException::class.java) { second.read(buffer, 0, buffer.size) }
            assertThrows(IOException::class.java) { first.open(request) }
        } finally {
            first.close()
            second.close()
        }
    }

    private fun output() = Proxy.newProxyInstance(AudioSink::class.java.classLoader, arrayOf(AudioSink::class.java)) { _, method, _ ->
        when (method.name) {
            "supportsFormat" -> true
            "getFormatSupport" -> AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
            "handleBuffer" -> false
            "reset" -> error("Fingerprint sampling must not reset the playback sink")
            else -> null
        }
    } as AudioSink

    private fun pcmFormat() = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW)
        .setSampleRate(4_000).setChannelCount(1).setPcmEncoding(C.ENCODING_PCM_16BIT).build()

    private fun pcm(): ByteBuffer = ByteBuffer.allocate(160).order(ByteOrder.LITTLE_ENDIAN).also { buffer ->
        repeat(80) { buffer.putShort(8192) }
        buffer.flip()
    }

    private fun playlist(lines: String): HlsMediaPlaylist = HlsPlaylistParser().parse(
        Uri.parse("https://example.test/playlist.m3u8"),
        ("#EXTM3U\n#EXT-X-VERSION:4\n#EXT-X-TARGETDURATION:6\n" + lines.trimIndent() + "\n#EXT-X-ENDLIST\n").byteInputStream(),
    ) as HlsMediaPlaylist

    private fun spec(path: String, position: Long = 0, length: Long = C.LENGTH_UNSET.toLong()): DataSpec =
        DataSpec.Builder().setUri("https://example.test/$path").setPosition(position).setLength(length).build()

    private fun drain(source: DataSource, spec: DataSpec): ByteArray = try {
        val size = source.open(spec).toInt()
        val buffer = ByteArray(size)
        var at = 0
        while (at < size) {
            val read = source.read(buffer, at, size - at)
            if (read <= 0) break
            at += read
        }
        assertEquals(size, at)
        buffer
    } finally {
        source.close()
    }
}
