package io.legado.app.utils

import android.app.ActivityManager
import android.content.Context
import kotlin.math.floor
import kotlin.math.sqrt

/** Per displayed raster, not a limit on the original downloaded file.
 * Keep both dimensions and allocation bounded, including unusually tall strips.
 */
internal data class ReaderBitmapBudget(val maxPixels: Long, val maxEdge: Int) {
    init {
        require(maxPixels > 0 && maxEdge > 0)
    }

    data class Size(val width: Int, val height: Int)

    fun scale(sourceWidth: Int, sourceHeight: Int, width: Int, height: Int): Double {
        require(sourceWidth > 0 && sourceHeight > 0)
        val w = sourceWidth.toDouble()
        val h = sourceHeight.toDouble()
        return minOf(
            1.0,
            if (width > 0) width / w else 1.0,
            if (height > 0) height / h else 1.0,
            maxEdge / w,
            maxEdge / h,
            sqrt(maxPixels / (w * h)),
        )
    }

    fun fit(sourceWidth: Int, sourceHeight: Int, width: Int, height: Int): Size {
        val scale = scale(sourceWidth, sourceHeight, width, height)
        var w = floor(sourceWidth * scale).toInt().coerceIn(1, maxEdge)
        var h = floor(sourceHeight * scale).toInt().coerceIn(1, maxEdge)
        // Rounding a subpixel side up to one can otherwise exceed the area cap.
        if (w.toLong() * h > maxPixels) {
            if (w >= h) w = (maxPixels / h).toInt().coerceAtLeast(1)
            else h = (maxPixels / w).toInt().coerceAtLeast(1)
        }
        return Size(w, h)
    }

    fun allows(width: Int, height: Int): Boolean =
        width in 1..maxEdge && height in 1..maxEdge && width.toLong() * height <= maxPixels

    /** BitmapFactory only reliably supports power-of-two samples. Preserve detail when possible,
     * but never choose a sample whose decoded dimensions exceed the allocation budget.
     */
    fun inSampleSize(sourceWidth: Int, sourceHeight: Int, width: Int, height: Int): Int {
        val scale = scale(sourceWidth, sourceHeight, width, height)
        var sample = 1
        fun sampled(value: Int): Int = ((value.toLong() + sample - 1L) / sample).toInt()
        while (sample <= Int.MAX_VALUE / 2 && sample.toDouble() * 2 * scale <= 1.0) sample *= 2
        while (!allows(sampled(sourceWidth), sampled(sourceHeight)) && sample <= Int.MAX_VALUE / 2) {
            sample *= 2
        }
        return sample
    }

    enum class Use { MANGA, PREVIEW, FILTERED_MANGA, INLINE }

    companion object {
        private const val MIB = 1024L * 1024L

        fun forContext(context: Context, use: Use): ReaderBitmapBudget {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            return forMemoryClass(manager?.memoryClass ?: 128, manager?.isLowRamDevice ?: true, use)
        }

        fun forMemoryClass(memoryClassMb: Int, lowRam: Boolean, use: Use): ReaderBitmapBudget {
            val (limitMb, divisor) = when (use) {
                Use.PREVIEW -> 24 to 12
                Use.FILTERED_MANGA -> 8 to 32
                Use.MANGA, Use.INLINE -> 16 to 16
            }
            val lowRamLimit = if (lowRam) limitMb / 2 else limitMb
            val mb = (memoryClassMb.coerceAtLeast(16) / divisor).coerceIn(1, lowRamLimit)
            return ReaderBitmapBudget(mb * MIB / 4, if (lowRam) 4096 else 8192)
        }
    }
}
