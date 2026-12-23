package io.legado.app.ui.book.manga.entities

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.annotation.IntRange
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation
import java.security.MessageDigest

/**
 * 墨水屏图片转换器。
 * 将彩色图片转换为灰度图，并可选择进行简单的二值化处理，以提高墨水屏显示效果。
 *
 * @param threshold 二值化的阈值（0-255）。低于此值的像素变为黑色，高于此值的像素变为白色。
 *                  仅当applyBinarization为true时有效。
 */
class EpaperTransformation(
    @param:IntRange(0, 255) private val threshold: Int = 128,
) : BitmapTransformation() {

    private val ID =
        "io.legado.app.model.EpaperTransformation.decoded-v2.${threshold}"
    private val ID_BYTES = ID.toByteArray(CHARSET)

    override fun transform(
        pool: BitmapPool,
        toTransform: Bitmap,
        outWidth: Int,
        outHeight: Int,
    ): Bitmap {
        val width = toTransform.width
        val height = toTransform.height
        val resultBitmap = pool.get(width, height, Bitmap.Config.ARGB_8888)
        resultBitmap.density = toTransform.density
        val canvas = Canvas(resultBitmap)
        val paint = Paint()

        val colorMatrix = ColorMatrix()
        colorMatrix.setSaturation(0f)
        val filter = ColorMatrixColorFilter(colorMatrix)
        paint.colorFilter = filter
        canvas.drawBitmap(toTransform, 0f, 0f, paint)

        // A small reusable row block avoids allocating a second full-size pixel array.
        val blockRows = minOf(height, 32)
        val pixels = IntArray(width * blockRows)
        for (y in 0 until height step blockRows) {
            val rows = minOf(blockRows, height - y)
            resultBitmap.getPixels(pixels, 0, width, 0, y, width, rows)
            for (i in 0 until width * rows) {
                pixels[i] = if (Color.red(pixels[i]) < threshold) Color.BLACK else Color.WHITE
            }
            resultBitmap.setPixels(pixels, 0, width, 0, y, width, rows)
        }

        return resultBitmap
    }

    override fun updateDiskCacheKey(messageDigest: MessageDigest) {
        messageDigest.update(ID_BYTES)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as EpaperTransformation

        if (threshold != other.threshold) return false
        if (ID != other.ID) return false

        return true
    }

    override fun hashCode(): Int {
        var result = 31 + threshold
        result = 31 * result + ID.hashCode()
        return result
    }
}