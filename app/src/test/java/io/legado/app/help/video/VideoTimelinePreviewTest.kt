package io.legado.app.help.video

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import io.legado.features.api.source.VideoThumbnail
import io.legado.app.help.exoplayer.VideoCacheBudget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, application = Application::class)
class VideoTimelinePreviewTest {
    @Before
    fun setUp() {
        RuntimeEnvironment.getApplication().injectAsAppCtx()
    }

    @Test
    fun draggingOutOfCoveredBucketKeepsPreviousImageAndReturningRestoresExactImage() {
        // A cancelled worker scope isolates the synchronous memory lookup.
        val preview = VideoFramePreview(CoroutineScope(Job().apply { cancel() }))
        preview.open("https://example.com/episode.mp4", emptyMap(), 90_000, null, null, null)
        val bitmap = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888)
        preview.sample(1_500) { bitmap }

        preview.begin(10, 1_500)
        assertSame(bitmap, preview.state.value.bitmap)
        preview.move(10, 10_000)
        assertSame(bitmap, preview.state.value.bitmap)
        assertTrue(preview.state.value.nearby)
        preview.move(10, 45_000)
        assertTrue(preview.state.value.visible)
        assertSame(bitmap, preview.state.value.bitmap)
        assertTrue(preview.state.value.nearby)
        preview.move(10, 2_900)
        assertSame(bitmap, preview.state.value.bitmap)
        assertFalse(preview.state.value.nearby)
        preview.cancel(10)
        assertFalse(preview.state.value.visible)
        preview.begin(11, 45_000)
        assertNull(preview.state.value.bitmap)

        preview.clear()
        preview.open("https://example.com/next.mp4", emptyMap(), 90_000, null, null, null)
        preview.begin(11, 1_500)
        preview.cancel(10)
        assertTrue(preview.state.value.visible)
        assertNull(preview.state.value.bitmap)
    }

    @Test
    fun scrubLoadsUnbufferedSheetAndReusesItAcrossTiles() = runBlocking<Unit> {
        val work = CoroutineScope(coroutineContext + Job())
        val requests = Channel<Request>(Channel.UNLIMITED)
        val sheet = CompletableDeferred<ByteArray>()
        val first = Bitmap.createBitmap(8, 4, Bitmap.Config.ARGB_8888)
        val second = Bitmap.createBitmap(8, 4, Bitmap.Config.ARGB_8888)
        val preview = VideoFramePreview(work, { request ->
            requests.send(request)
            sheet.await()
        }, { _, crop -> if (crop?.left == 0) first else second })
        try {
            preview.open("https://example.com/reuse.mp4", mapOf("Authorization" to "Bearer test"),
                90_000, null, listOf(
                    VideoThumbnail("sprite.jpg", 30_000, 40_000, 0, 0, 8, 4),
                    VideoThumbnail("sprite.jpg", 40_000, 50_000, 8, 0, 8, 4),
                ), null)
            withTimeout(5_000) {
                preview.begin(10, 32_000)
                val request = requests.receive()
                assertEquals("https://example.com/sprite.jpg", request.url.toString())
                assertEquals("Bearer test", request.header("Authorization"))
                preview.move(10, 42_000)
                sheet.complete(byteArrayOf(1))
                assertSame(second, preview.state.first { it.bitmap != null }.bitmap)
                assertFalse(preview.state.value.nearby)
                preview.move(10, 32_000)
                preview.state.first { it.bitmap === first }
                assertTrue(requests.tryReceive().isFailure)
            }
        } finally {
            preview.clear()
            work.cancel()
        }
    }

    @Test
    fun scrubLoadsLazyIndexForLatestPositionAndCancelsOldSheet() = runBlocking<Unit> {
        val work = CoroutineScope(coroutineContext + Job())
        val requests = Channel<Request>(Channel.UNLIMITED)
        val index = CompletableDeferred<List<VideoThumbnail>>()
        val indexStarted = CompletableDeferred<Unit>()
        val oldCancelled = CompletableDeferred<Unit>()
        val bitmap = Bitmap.createBitmap(8, 4, Bitmap.Config.ARGB_8888)
        val preview = VideoFramePreview(work, { request ->
            requests.send(request)
            if (request.url.encodedPath == "/old.jpg") {
                try {
                    CompletableDeferred<ByteArray>().await()
                } finally {
                    oldCancelled.complete(Unit)
                }
            } else byteArrayOf(2)
        }, { _, _ -> bitmap })
        try {
            preview.open("https://example.com/lazy.mp4", mapOf("Cookie" to "session=test"),
                90_000, null, null) {
                indexStarted.complete(Unit)
                index.await()
            }
            withTimeout(5_000) {
                preview.begin(20, 0)
                indexStarted.await()
                preview.move(20, 32_000)
                index.complete(listOf(
                    VideoThumbnail("never.jpg", 0, 10_000, 0, 0, 0, 0),
                    VideoThumbnail("old.jpg", 30_000, 40_000, 0, 0, 0, 0),
                    VideoThumbnail("https://images.example.net/new.jpg", 60_000, 70_000, 0, 0, 0, 0),
                ))
                assertEquals("/old.jpg", requests.receive().url.encodedPath)
                preview.move(20, 62_000)
                val latest = requests.receive()
                assertEquals("https://images.example.net/new.jpg", latest.url.toString())
                assertNull(latest.header("Cookie"))
                oldCancelled.await()
                assertSame(bitmap, preview.state.first { it.bitmap != null }.bitmap)
                assertFalse(preview.state.value.nearby)
            }
        } finally {
            preview.clear()
            work.cancel()
        }
    }

    @Test
    fun storyboardUsesExplicitCoverageAndKeepsGaps() {
        val storyboard = VideoStoryboard("https://example.com/watch/video.mp4", listOf(
            VideoThumbnail("sheet.jpg", 20_000, 30_000, 80, 0, 80, 45),
            VideoThumbnail("sheet.jpg", 0, 10_000, 0, 0, 80, 45),
            VideoThumbnail("broken.jpg", 10_000, 20_000, -1, 0, 80, 45),
        ), 25_000)

        assertEquals("https://example.com/watch/sheet.jpg", storyboard.at(0)?.image.toString())
        assertEquals(0, storyboard.at(9_999)?.crop?.left)
        assertNull(storyboard.at(10_000))
        assertEquals(80, storyboard.at(20_000)?.crop?.left)
        assertNull(storyboard.at(25_000))
    }

    @Test
    fun hlsDiskCacheAcceptsOnlyStableUnencryptedVodRanges() {
        val uri = Uri.parse("https://example.com/watch/video.m3u8")
        fun parse(vararg lines: String) = HlsPlaylistParser().parse(uri,
            (listOf("#EXTM3U", "#EXT-X-TARGETDURATION:6") + lines).joinToString("\n")
                .byteInputStream()) as HlsMediaPlaylist

        val vod = parse("#EXT-X-MAP:URI=\"init.mp4\"", "#EXTINF:6,", "first.m4s",
            "#EXTINF:6,", "second.m4s", "#EXT-X-ENDLIST")
        val plan = checkNotNull(VideoHlsCache.create(vod, "session", uri))
        assertEquals(3, plan.resources.size)
        assertEquals("https://example.com/watch/second.m4s", plan.frameAt(6_000)?.segment?.uri.toString())
        assertTrue(plan.allows(DataSpec.Builder().setUri("https://example.com/watch/first.m4s").build()))
        assertFalse(plan.allows(DataSpec(uri)))
        assertNull(plan.frameAt(12_000))
        assertNull(VideoHlsCache.create(parse("#EXTINF:6,", "first.ts"), "session", uri))
        assertNull(VideoHlsCache.create(parse("#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"",
            "#EXTINF:6,", "first.ts", "#EXT-X-ENDLIST"), "session", uri))
        assertNull(VideoHlsCache.create(parse("#EXTINF:6,", "same.ts", "#EXTINF:6,", "same.ts",
            "#EXT-X-ENDLIST"), "session", uri))
    }

    @Test
    fun videoCacheBudgetProtectsReservedSpaceAndHasAnAbsoluteLimit() {
        assertEquals(0L, VideoCacheBudget.forAvailableSpace(VideoCacheBudget.RESERVED_BYTES))
        assertEquals(0L, VideoCacheBudget.forAvailableSpace(
            VideoCacheBudget.RESERVED_BYTES + VideoCacheBudget.MIN_BYTES - 1
        ))
        val available = 10L * 1024 * 1024 * 1024
        assertEquals(available / 100 * VideoCacheBudget.AVAILABLE_SPACE_PERCENT,
            VideoCacheBudget.forAvailableSpace(available))
        assertEquals(VideoCacheBudget.MAX_BYTES,
            VideoCacheBudget.forAvailableSpace(32L * 1024 * 1024 * 1024))
    }
}
