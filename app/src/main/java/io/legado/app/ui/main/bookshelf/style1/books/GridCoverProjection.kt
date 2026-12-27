package io.legado.app.ui.main.bookshelf.style1.books

import io.legado.app.help.config.BookshelfCoverOptions
import io.legado.app.help.config.BookshelfScrollEffect
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** 光带位置独立于倾角，停止滚动后回到封面内。 */
internal fun gridCoverLightCenter(column: Float, row: Float, sweep: Float, pressX: Float): Float =
    .44f + row * .074f + column * .066f + sweep + pressX * .22f

internal fun gridCoverColumn(index: Int, columns: Int): Float =
    if (columns <= 1) 0f else (index % columns) * 2f / (columns - 1) - 1f

private fun smooth(start: Float, end: Float, value: Float): Float {
    val t = ((value - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** 上下沿共用同一条曲线。露出不超过四分之一时书脊朝外，露出九成后保持正面。 */
internal fun gridCoverFold(
    top: Float,
    coverHeight: Float,
    viewportStart: Float,
    viewportEnd: Float,
): Float {
    if (coverHeight <= 0f || viewportEnd <= viewportStart) return 0f
    val visible = minOf(top + coverHeight, viewportEnd) - maxOf(top, viewportStart)
    return 1f - smooth(.25f, .90f, visible / coverHeight)
}

/** 按每秒跨过的屏数衰减，避免同一手势在不同密度的屏幕上表现不同。 */
internal fun gridCoverFling(shift: Int, viewport: Int, seconds: Float): Float {
    if (viewport <= 0 || seconds <= 0f) return 0f
    return smooth(1.3f, 3.4f, abs(shift.toFloat()) / viewport / seconds)
}

/** 静态形状按列共用；滚动中的形状由每册复用，不能作为阴影缓存键。 */
internal class GridCoverPose {
    var hinge = 0f
    var leftInset = 0f
    var rightInset = 0f
    var widthFraction = 1f
    var zoom = 1f
    var tilt = 0f
}

/** 书脊与封面绕同一条竖边转动。先恢复两条垂直的水平边，再投影到原网格槽位内。 */
internal class GridCoverProjection(
    options: BookshelfCoverOptions,
    private val column: Float,
) {
    private val effect = options.scrollEffect
    private val angle = options.angleDegrees.coerceIn(BookshelfCoverOptions.ANGLE_RANGE).toFloat()
    private val percent = options.spineWidth.coerceIn(BookshelfCoverOptions.WIDTH_RANGE)
    private val side = percent / 100f
    private val back = .66f * side
    // 转向正侧面时原平面两端的高差归零，圆背仍需保留从外缘到弧顶的高度。
    val spineRise = back * .5f
    private val front = 2f * (.024f + .125f * (side - .10f))
    private val focal = sqrt((1f - side) * side / (front * back))
    private val fx = (1f - side) / (1f - front)
    private val fz = focal * front / (1f - front)
    private val bx = -side / (1f - back)
    private val bz = focal * back / (1f - back)
    private val sideYaw = -column * if (column > 0f) min(angle, percent * .55f) else angle
    private val spineYaw = atan2(fx, fz) / RADIANS
    val rest = GridCoverPose()
    private val restWidth = project(sideYaw, rest)

    private fun project(yaw: Float, pose: GridCoverPose): Float {
        if (yaw == 0f) {
            pose.hinge = side
            pose.leftInset = back * .5f
            pose.rightInset = front * .5f
            return 1f
        }
        // 转到正侧面即停止。把退化的正面直接省掉，不让矩阵越过零宽度。
        if (yaw >= spineYaw) {
            pose.hinge = 1f
            pose.leftInset = 0f
            pose.rightInset = 0f
            return sqrt(bx * bx + bz * bz)
        }
        val c = cos(yaw * RADIANS)
        val s = sin(yaw * RADIANS)
        val fk = focal / (focal + fx * s + fz * c)
        val bk = focal / (focal + bx * s + bz * c)
        val face = (fx * c - fz * s) * fk
        val cloth = (bz * s - bx * c) * bk
        pose.hinge = (cloth / (face + cloth)).coerceAtMost(1f)
        pose.leftInset = (1f - bk).coerceAtLeast(0f) * .5f
        pose.rightInset = (1f - fk) * .5f
        return face + cloth
    }

    /** 聚焦取封面中心位置，展书取收起比例。两者都不依赖滚动方向。 */
    fun pose(position: Float, fold: Float, fast: Float, out: GridCoverPose): GridCoverPose {
        val yaw: Float
        when (effect) {
            BookshelfScrollEffect.OFF -> return rest
            BookshelfScrollEffect.TURN -> {
                val strength = 1f - .74f * fast
                val turn = spineYaw * fold * strength
                if (turn == 0f) return rest
                yaw = turn + sideYaw * (1f - smooth(4f, min(69f, spineYaw), turn))
                out.zoom = 1f
                out.tilt = 0f
            }
            BookshelfScrollEffect.FOCUS -> {
                val distance = position - .47f
                val edge = smooth(.02f, .355f, abs(distance))
                val strength = 1f - .62f * fast
                yaw = sideYaw + 7.5f * edge * strength
                out.zoom = 1f + (.057f - .187f * edge) * strength
                // 轻微俯仰只改变两端的上下缩短量，保留一个连续的外轮廓。
                val pitch = (distance * 20f).coerceIn(-8f, 8f) * strength
                out.tilt = (1.5f * focal * sin(pitch * RADIANS)).coerceIn(-.96f, .96f)
            }
        }
        out.widthFraction = min(1f, project(yaw, out) / restWidth)
        return out
    }

    fun scale(row: Float, height: Float, inset: Float, pose: GridCoverPose = rest): Float {
        val limit = 1f + 2f * inset / height.coerceAtLeast(1f)
        if (effect != BookshelfScrollEffect.OFF) return min(pose.zoom, limit)
        if (angle == 0f) return 1f
        // 8° 对应原展柜的幅度，0° 时各列等大，滚动不改变大小。
        val scale = 1f + (angle / 8f) * (.024f - .064f * row * row - .036f * abs(column))
        return min(scale, limit)
    }

    fun offsetY(width: Float, height: Float, scale: Float, inset: Float, pressure: Float): Float {
        val anchor = if (effect == BookshelfScrollEffect.OFF) .5f else 1f
        val top = (1f - scale) * height * anchor
        return (top - width * scale * .012f * pressure).coerceAtLeast(-inset)
    }

    private companion object {
        const val RADIANS = 0.017453293f
    }
}
