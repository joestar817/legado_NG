package io.legado.app.ui.book.character

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookCharacterAvatarCropTest {
    @Test
    fun defaultCropFramesTheHeadAndShouldersOfAVerticalPortrait() {
        val image = Size(1024f, 1536f)
        val bounds = BookCharacterAvatarCrop.initial(image).bounds(image)

        assertEquals(image.width / 2, bounds.center.x, 0.01f)
        assertEquals(image.height * 0.02f, bounds.top, 0.01f)
        assertEquals(image.height * 0.30f, bounds.bottom, 0.01f)
        assertEquals(bounds.width, bounds.height, 0.01f)
    }

    @Test
    fun defaultCropKeepsAnAlreadySquareAvatarInView() {
        val image = Size(512f, 512f)
        val bounds = BookCharacterAvatarCrop.initial(image).bounds(image)

        assertEquals(0f, bounds.left, 0.01f)
        assertEquals(0f, bounds.top, 0.01f)
        assertEquals(512f, bounds.width, 0.01f)
        assertEquals(512f, bounds.height, 0.01f)
    }

    @Test
    fun pinchKeepsTheImagePointUnderTheFingers() {
        val image = Size(800f, 1200f)
        val crop = BookCharacterAvatarCrop.initial(image)
        val focus = Offset(54f, -47f)
        val diameter = 280f
        val before = crop.bounds(image)
        val originalPoint = before.center + focus * (before.width / diameter)

        val after = crop.transform(image, diameter, focus, Offset.Zero, 2f).bounds(image)
        val zoomedPoint = after.center + focus * (after.width / diameter)

        assertEquals(before.width / 2f, after.width, 0.01f)
        assertEquals(originalPoint.x, zoomedPoint.x, 0.01f)
        assertEquals(originalPoint.y, zoomedPoint.y, 0.01f)
    }

    @Test
    fun draggingAgainstEdgesCannotExposeBlankSpaceInsideTheFrame() {
        for (image in listOf(Size(1200f, 600f), Size(600f, 1200f))) {
            val crop = BookCharacterAvatarCrop.initial(image)
            for (pan in listOf(Offset(5000f, 5000f), Offset(-5000f, -5000f))) {
                val zoomed = crop.transform(image, 300f, Offset.Zero, pan, 4f)
                val bounds = zoomed.bounds(image)
                assertTrue(bounds.left >= 0f && bounds.top >= 0f)
                assertTrue(bounds.right <= image.width && bounds.bottom <= image.height)
                assertEquals(bounds.width, bounds.height, 0.01f)
                val zoomedOut = zoomed.transform(image, 300f, Offset.Zero, pan, 0.01f)
                assertEquals(1f, zoomedOut.zoom, 0.01f)
                assertEquals(minOf(image.width, image.height), zoomedOut.bounds(image).width, 0.01f)
            }
        }
    }
}
