package io.legado.app.ui.book.character

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.min

internal data class BookCharacterAvatarCrop(
    val zoom: Float,
    val center: Offset,
) {
    fun bounds(image: Size): Rect {
        val edge = min(image.width, image.height) / zoom
        val half = edge / 2
        val x = (center.x * image.width).coerceIn(half, image.width - half)
        val y = (center.y * image.height).coerceIn(half, image.height - half)
        return Rect(Offset(x - half, y - half), Size(edge, edge))
    }

    fun transform(
        image: Size,
        diameter: Float,
        focus: Offset,
        pan: Offset,
        zoomChange: Float,
    ): BookCharacterAvatarCrop {
        val current = bounds(image)
        val nextZoom = (zoom * zoomChange).coerceIn(1f, 10f)
        val oldPixelsPerPoint = current.width / diameter
        val newPixelsPerPoint = oldPixelsPerPoint * zoom / nextZoom
        val nextCenter = current.center + focus * (oldPixelsPerPoint - newPixelsPerPoint) - pan * newPixelsPerPoint
        val next = BookCharacterAvatarCrop(
            zoom = nextZoom,
            center = Offset(nextCenter.x / image.width, nextCenter.y / image.height),
        )
        val clamped = next.bounds(image).center
        return next.copy(center = Offset(clamped.x / image.width, clamped.y / image.height))
    }

    companion object {
        fun initial(image: Size): BookCharacterAvatarCrop {
            if (image.height <= image.width) {
                return BookCharacterAvatarCrop(zoom = 1f, center = Offset(0.5f, 0.5f))
            }
            // Frame the head and shoulders near the top of a vertical character portrait.
            val edge = min(image.width, image.height * 0.28f)
            return BookCharacterAvatarCrop(zoom = image.width / edge, center = Offset(0.5f, 0.16f))
        }
    }
}
