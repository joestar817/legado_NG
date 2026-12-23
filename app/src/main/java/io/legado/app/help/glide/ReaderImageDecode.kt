package io.legado.app.help.glide

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.load.DecodeFormat
import com.bumptech.glide.load.MultiTransformation
import com.bumptech.glide.load.PreferredColorSpace
import com.bumptech.glide.load.Transformation
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool
import com.bumptech.glide.load.resource.bitmap.BitmapDrawableTransformation
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import com.bumptech.glide.load.resource.bitmap.Downsampler
import com.bumptech.glide.load.resource.gif.GifDrawable
import com.bumptech.glide.load.resource.gif.GifDrawableTransformation
import io.legado.app.utils.ReaderBitmapBudget
import java.security.MessageDigest

internal data class ReaderImageDownsampleStrategy(private val budget: ReaderBitmapBudget) : DownsampleStrategy() {
    override fun getScaleFactor(sourceWidth: Int, sourceHeight: Int, requestedWidth: Int, requestedHeight: Int): Float =
        budget.scale(sourceWidth, sourceHeight, requestedWidth, requestedHeight).toFloat()

    override fun getSampleSizeRounding(sourceWidth: Int, sourceHeight: Int, requestedWidth: Int, requestedHeight: Int) =
        SampleSizeRounding.QUALITY
}

/** A final sizing guard for decoder rounding or formats whose decoder ignores DownsampleStrategy.
 * Transform only raster resources; an arbitrary vector Drawable must not be rasterized at its intrinsic size.
 */
internal data class ReaderBitmapLimitTransformation(private val budget: ReaderBitmapBudget) : BitmapTransformation() {
    override fun transform(pool: BitmapPool, toTransform: Bitmap, outWidth: Int, outHeight: Int): Bitmap {
        val size = budget.fit(toTransform.width, toTransform.height, outWidth, outHeight)
        if (size.width == toTransform.width && size.height == toTransform.height &&
            toTransform.byteCount.toLong() <= budget.maxPixels * 4L) return toTransform
        val output = pool.get(size.width, size.height, Bitmap.Config.ARGB_8888)
        output.density = toTransform.density
        output.setHasAlpha(toTransform.hasAlpha())
        Canvas(output).drawBitmap(toTransform, null, Rect(0, 0, size.width, size.height),
            Paint(Paint.FILTER_BITMAP_FLAG))
        return output
    }

    override fun updateDiskCacheKey(messageDigest: MessageDigest) {
        messageDigest.update("reader-bitmap-limit-v1:${budget.maxPixels}:${budget.maxEdge}".toByteArray(Charsets.UTF_8))
    }
}

internal fun <T> RequestBuilder<T>.withReaderDecodeBudget(
    budget: ReaderBitmapBudget,
    width: Int,
    height: Int,
    colorTransform: Transformation<Bitmap>? = null,
): RequestBuilder<T> {
    val limit = ReaderBitmapLimitTransformation(budget)
    val transformation = if (colorTransform == null) limit else MultiTransformation(limit, colorTransform)
    return override(width.coerceIn(1, budget.maxEdge), height.coerceIn(1, budget.maxEdge))
        .downsample(ReaderImageDownsampleStrategy(budget))
        .format(DecodeFormat.PREFER_ARGB_8888)
        .set(Downsampler.PREFERRED_COLOR_SPACE, PreferredColorSpace.SRGB)
        .disallowHardwareConfig()
        .optionalTransform(Bitmap::class.java, transformation)
        .optionalTransform(BitmapDrawable::class.java, BitmapDrawableTransformation(transformation))
        .optionalTransform(GifDrawable::class.java, GifDrawableTransformation(transformation))
}
