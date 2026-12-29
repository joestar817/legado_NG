package io.legado.app.ui.main.bookshelf.motion

import io.legado.app.help.config.BookshelfOpenStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal fun mix(from: Float, to: Float, t: Float) = from + (to - from) * t

internal fun smooth(from: Float, to: Float, value: Float): Float {
    val t = ((value - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** The cover rotates around its binding. Only the right-hand page fills the viewport. */
internal class BookMotionPose(private val style: BookshelfOpenStyle) {
    var hinge = 0f
    var centerY = 0f
    var width = 0f
    var height = 0f
    var tilt = 0f
    var turn = 0f
    var zoom = 0f
    var edgeX = 0f
    var edgeHeight = 0f
    var pageScale = 0f

    fun update(
        t: Float, screenW: Float, screenH: Float,
        left: Float, top: Float, coverW: Float, coverH: Float,
    ) {
        if (style == BookshelfOpenStyle.PUSH) {
            zoom = smooth(0f, .97f, t)
            width = mix(coverW, screenW, zoom)
            height = mix(coverH, screenH, zoom)
            hinge = mix(left, 0f, zoom)
            centerY = mix(top + coverH / 2f, screenH / 2f, zoom)
            pageScale = minOf(width / screenW, height / screenH)
            return
        }
        val leaves = style == BookshelfOpenStyle.LEAVES
        val lift = smooth(0f, if (leaves) .35f else .424f, t)
        turn = if (leaves) smooth(.105f, .486f, t) else smooth(.14f, .656f, t)
        zoom = smooth(if (leaves) .64f else .546f, 1f, t)
        val shift = if (leaves) smooth(.175f, .486f, t) else smooth(.245f, .607f, t)
        val rise = sin(PI * turn).toFloat()
        val spread = minOf(screenW * .461f, screenH * .55f)
        val openWidth = mix(coverW, spread, lift) + spread * .093f * rise
        val openHeight = openWidth * mix(coverH / coverW, 4f / 3f, lift)
        val fullWidth = maxOf(screenH * .75f, screenW)
        val fullHeight = maxOf(screenH, screenW * 4f / 3f)
        width = mix(openWidth, fullWidth, zoom)
        height = mix(openHeight, fullHeight, zoom)
        val focus = screenW * .5f - spread * .56f
        val spine = mix(left, focus, lift) + spread * .54f * shift
        hinge = mix(spine, (screenW - fullWidth) * .5f, zoom)
        centerY = mix(mix(top + coverH / 2f, screenH * .48f, lift), screenH * .5f, zoom)
        tilt = -2.6f * sin(PI * (t / .73f).coerceIn(0f, 1f)).toFloat() * (1f - zoom)
        val perspective = 1f / (1f - .244f * rise)
        edgeX = width * cos(PI * turn).toFloat() * perspective
        edgeHeight = height * perspective
        pageScale = minOf(width / screenW, height / screenH)
    }
}
