package io.legado.app.utils

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.os.Build
import java.io.File

/** Inline reader decoder: choose a safe sample before allocating pixels, unlike a post-decode resize. */
internal fun decodeReaderRaster(file: File, width: Int, height: Int?, budget: ReaderBitmapBudget): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, options)
    if (options.outWidth <= 0 || options.outHeight <= 0) return null
    var sample = budget.inSampleSize(options.outWidth, options.outHeight, width, height ?: 0)
    options.inJustDecodeBounds = false
    options.inScaled = false
    options.inPreferredConfig = Bitmap.Config.ARGB_8888
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        options.inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
    }
    while (true) {
        options.inSampleSize = sample
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
        if (budget.allows(bitmap.width, bitmap.height) && bitmap.byteCount.toLong() <= budget.maxPixels * 4) {
            return bitmap
        }
        // Handle codec-specific rounding without ever returning an oversized image to the Canvas.
        bitmap.recycle()
        if (sample > Int.MAX_VALUE / 2) return null
        sample *= 2
    }
}
