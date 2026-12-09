package io.legado.app.help.video

import android.app.Application
import android.graphics.Bitmap
import io.legado.features.api.source.VideoThumbnail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, application = Application::class)
class VideoTimelinePreviewTest {
    @Test
    fun draggingOutOfCoveredBucketClearsImageAndReturningRestoresIt() {
        // A cancelled worker scope isolates the synchronous memory lookup.
        val preview = VideoFramePreview(CoroutineScope(Job().apply { cancel() }))
        preview.open("https://example.com/episode.mp4", emptyMap(), 90_000, false, null, null)
        val bitmap = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888)
        preview.sample(1_500) { bitmap }

        preview.begin(10, 1_500)
        assertSame(bitmap, preview.state.value.bitmap)
        preview.move(10, 45_000)
        assertTrue(preview.state.value.visible)
        assertNull(preview.state.value.bitmap)
        preview.move(10, 2_900)
        assertSame(bitmap, preview.state.value.bitmap)

        preview.clear()
        preview.open("https://example.com/next.mp4", emptyMap(), 90_000, false, null, null)
        preview.begin(11, 1_500)
        preview.cancel(10)
        assertTrue(preview.state.value.visible)
        assertNull(preview.state.value.bitmap)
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
}
