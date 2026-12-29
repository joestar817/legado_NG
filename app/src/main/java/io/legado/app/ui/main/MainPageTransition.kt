package io.legado.app.ui.main

import io.legado.app.help.config.MainPageSwipeStyle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Remember which page is on top until the pair changes, including a drag back to the start.
 * ViewPager may select the destination before the settling animation has drawn a single frame. */
internal class MainPageTransition {
    var position = 0f
        private set
    var fromLeft = true
        private set
    private var pair = -1

    fun move(left: Int, fraction: Float) {
        val next = left + fraction
        if (fraction <= 0f || fraction >= 1f) {
            pair = -1
        } else if (left != pair) {
            fromLeft = next >= position
            pair = left
        }
        position = next
    }
}

/** Dimensions are fractions of a page. Both the live pager and the small settings preview use
 * the existing page displacement as their only clock. No per-frame snapshots or layout changes. */
internal class MainPagePose {
    var scale = 1f
        private set
    var shift = 0f
        private set
    var rotation = 0f
        private set
    var rounding = 0f
        private set
    var shade = 0f
        private set
    var reveal = false
        private set

    fun update(style: MainPageSwipeStyle, offset: Float, fromLeft: Boolean) {
        val distance = abs(offset).coerceIn(0f, 1f)
        scale = 1f
        shift = 0f
        rotation = 0f
        rounding = 0f
        shade = 0f
        reveal = false
        if (distance == 0f) return
        when (style) {
            MainPageSwipeStyle.FLOAT -> {
                rounding = sin(PI * distance).toFloat()
                scale = 1f - .044f * rounding
            }
            MainPageSwipeStyle.STACK -> {
                reveal = (offset > 0) == fromLeft
                if (reveal) {
                    // Only the strip exposed by the departing page is visible.
                    shift = -.925f * offset
                    scale = 1f - .062f * distance
                    shade = .2f * distance
                } else {
                    rounding = sin(PI * distance).toFloat()
                }
            }
            MainPageSwipeStyle.ROTATE -> {
                rotation = 35f * offset
                shade = .2f * distance
            }
            MainPageSwipeStyle.CLASSIC, MainPageSwipeStyle.PARALLAX -> Unit
        }
    }
}

internal fun mainPageHeaderShift(offset: Float): Float =
    if (abs(offset) >= 1f) 0f else .067f * sin(offset * PI).toFloat()

internal fun mainWallpaperOffset(position: Float, count: Int): Float =
    ((count - 1) * .5f - position) * .043f

internal fun mainWallpaperScale(count: Int): Float = 1f + .043f * (count - 1).coerceAtLeast(0)
