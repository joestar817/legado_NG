package io.legado.app.ui.book.read.aloud

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.lerp
import com.materialkolor.hct.Hct
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min

/** 只采样一次已加载的封面。切换背景、动效和抽屉材质不重新取色。 */
@Composable
internal fun rememberReadAloudCoverPalette(artwork: ImageBitmap?): SoftLightPalette {
    val palette by key(artwork) {
        produceState(initialValue = SoftLightPalette.neutral) {
            if (artwork != null) {
                value = withContext(Dispatchers.Default) {
                    val sample = Bitmap.createScaledBitmap(artwork.asAndroidBitmap(), 32, 48, true)
                    val pixels = IntArray(sample.width * sample.height)
                    sample.getPixels(pixels, 0, sample.width, 0, 0, sample.width, sample.height)
                    SoftLightPalette.from(pixels)
                }
            }
        }
    }
    return palette
}

/** 只使用书封颜色，原图中的字和人物不会投射到背景。 */
@Composable
internal fun ReadAloudSoftLightBackground(palette: SoftLightPalette) {
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val colors = palette
            val base = Brush.verticalGradient(
                0f to colors.top,
                .22f to colors.halo,
                .42f to colors.body,
                .79f to colors.base,
                1f to colors.bottom,
            )
            // 光斑互相叠加，亮部集中在封面两侧，书名和控制区只保留少量色差。
            fun glow(x: Float, y: Float, radius: Float, tint: Color): Brush {
                val u = if (colors.mirror) 1f - x else x
                return Brush.radialGradient(
                    0f to tint,
                    .25f to tint.copy(alpha = tint.alpha * .88f),
                    .50f to tint.copy(alpha = tint.alpha * .50f),
                    .78f to tint.copy(alpha = tint.alpha * .11f),
                    1f to tint.copy(alpha = 0f),
                    center = Offset(size.width * u, size.height * y),
                    radius = min(size.width, size.height * .55f) * radius,
                )
            }
            val primary = glow(.23f, .182f, .54f, colors.primary)
            val secondary = glow(.84f, .21f, .55f, colors.secondary)
            val upperReflection = glow(.04f, .54f, .43f, colors.primary.copy(alpha = .22f))
            val lowerReflection = glow(.86f, .68f, .50f, colors.secondary.copy(alpha = .25f))
            onDrawBehind {
                drawRect(base)
                drawRect(primary)
                drawRect(secondary)
                drawRect(upperReflection)
                drawRect(lowerReflection)
            }
        }
    )
}

/** HCT 的明度与色相独立，浅色书封也能保留白字所需的暗底。 */
internal data class SoftLightPalette(
    val primary: Color,
    val secondary: Color,
    val top: Color,
    val halo: Color,
    val body: Color,
    val base: Color,
    val bottom: Color,
    val mirror: Boolean,
) {
    companion object {
        val neutral = SoftLightPalette(
            Color(0xFF7790AC), Color(0xFF696B86), Color(0xFF1C3046), Color(0xFF475A70),
            Color(0xFF263449), Color(0xFF1A2739), Color(0xFF111B2B), false,
        )

        fun from(pixels: IntArray): SoftLightPalette {
            val hues = Array(24) { HueGroup() }
            val hsv = FloatArray(3)
            for (pixel in pixels) {
                if (AndroidColor.alpha(pixel) < 180) continue
                AndroidColor.colorToHSV(pixel, hsv)
                val range = hsv[1] * hsv[2] * 255f
                if (hsv[2] < .15f || range < 20f) continue
                // 合并相邻的 15° 色相区间，限制小面积高饱和标志对结果的影响。
                val bin = ((hsv[0] + 7.5f) / 15f).toInt()
                for (index in bin - 1..bin + 1) {
                    hues[(index + hues.size) % hues.size].add(pixel, min(range.toInt(), 128))
                }
            }
            val first = hues.indices.maxBy { hues[it].weight }
            val main = hues[first]
            if (main.count * 25 < pixels.size || main.weight == 0) return neutral
            val second = hues.indices.filter {
                abs(it - first) in 4..20 && hues[it].count * 25 >= pixels.size
            }.maxByOrNull { hues[it].weight }
            val accent = second?.let { hues[it] }?.takeIf { it.weight * 5 >= main.weight }

            val seed = main.color()
            val other = accent?.color()
            val warm = seed.hue in 20.0..105.0
            // 墨色、灰白底书封只借一点辅色，不把印章或纸张色放大成整块光斑。
            val strength = (main.weight / (pixels.size * 24f)).coerceIn(.25f, 1f)
            val hue = seed.hue - if (warm) 12.0 else (1f - strength) * 22.0
            val accentHue = other?.hue ?: (hue + if (warm) -20.0 else 30.0)
            val chroma = (seed.chroma * 1.3).coerceIn(18.0, 54.0)
            val bodyHue = if (warm && other != null) other.hue else hue
            val baseChroma = if (warm && other == null) 9.0 else (chroma * .64).coerceIn(14.0, 31.0)
            fun tone(h: Double, c: Double, t: Double) = Color(Hct.from((h + 360.0) % 360.0, c, t).toInt())
            fun shade(t: Double) = lerp(
                Color(0xFF0B172A), tone(bodyHue, baseChroma, t), .78f,
            )
            val lift = (1f - strength) * 6.0
            return SoftLightPalette(
                primary = tone(hue, chroma, 77.0),
                secondary = lerp(
                    tone(hue, chroma * .68, 66.0),
                    tone(accentHue, (other?.chroma ?: chroma) * .8, 63.0),
                    strength,
                ),
                top = shade(22.0),
                halo = tone(bodyHue, baseChroma, 46.0),
                body = shade(24.0 + lift),
                base = shade(19.0 + lift),
                bottom = shade(14.0 + lift),
                mirror = warm,
            )
        }
    }
}

private class HueGroup {
    var count = 0
    var weight = 0
    private var red = 0
    private var green = 0
    private var blue = 0

    fun add(color: Int, amount: Int) {
        count++
        weight += amount
        red += AndroidColor.red(color) * amount
        green += AndroidColor.green(color) * amount
        blue += AndroidColor.blue(color) * amount
    }

    fun color() = Hct.fromInt(AndroidColor.rgb(red / weight, green / weight, blue / weight))
}
