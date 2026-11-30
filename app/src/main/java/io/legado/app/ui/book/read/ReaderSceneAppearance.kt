package io.legado.app.ui.book.read

import android.graphics.Color
import androidx.core.graphics.ColorUtils
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.utils.dpToPx

internal fun readerSceneGap(paragraphSpacingPx: Float): Float =
    paragraphSpacingPx.coerceIn(6f.dpToPx(), 14f.dpToPx())

internal data class ReaderScenePalette(val background: Int, val text: Int, val dots: Int, val error: Int)

internal fun readerScenePalette(): ReaderScenePalette {
    val night = ReadBookConfig.isNightTheme
    val page = ReadBookConfig.bgMeanColor.takeIf { Color.alpha(it) != 0 }
        ?: if (night) 0xff151719.toInt() else 0xfff4f2ef.toInt()
    val pageColor = ColorUtils.setAlphaComponent(page, 255)
    val readingText = ColorUtils.setAlphaComponent(ReadBookConfig.textColor, 255)
    val background = ColorUtils.blendARGB(pageColor, readingText, if (night) .12f else .08f)
    val highContrast = if (ColorUtils.calculateContrast(Color.BLACK, background) >= 4.5) Color.BLACK else Color.WHITE
    val text = readingText.takeIf { ColorUtils.calculateContrast(it, background) >= 4.5 } ?: highContrast
    val accent = ReadBookConfig.textAccentColor
    val dots = if (Color.alpha(accent) == 0) text else ColorUtils.blendARGB(text, accent, .55f)
    val error = (if (highContrast == Color.BLACK) 0xffa13129.toInt() else 0xffffb4aa.toInt())
        .takeIf { ColorUtils.calculateContrast(it, background) >= 4.5 } ?: text
    return ReaderScenePalette(background, text, dots, error)
}
