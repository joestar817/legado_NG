package io.legado.app.help.video

import io.legado.features.adskip.ContentAdDetector

internal fun adLuma(red: Int, green: Int, blue: Int): Int = (3 * red + 6 * green + blue) / 10

internal inline fun adPicture(positionMs: Long, luma: (Int, Int) -> Int): ContentAdDetector.Picture {
    var dark = 0
    var hash = 0L
    for (row in 0 until 8) {
        var previous = luma(0, row)
        if (previous < 25) dark++
        for (column in 1..8) {
            val current = luma(column, row)
            if (current < 25) dark++
            hash = (hash shl 1) or if (current > previous + 4) 1L else 0L
            previous = current
        }
    }
    return ContentAdDetector.Picture(positionMs, dark >= 68, hash)
}
