package io.legado.app.ui.main.bookshelf.style1.books

import android.graphics.drawable.Drawable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.help.config.BookshelfCoverOptions
import io.legado.app.help.config.BookshelfScrollEffect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import kotlin.math.asin
import kotlin.math.sin

/** 视口中的书共用一次滚动采样和各列投影。静止不请求新帧。 */
internal class GridCoverMotion(
    val cover: BookshelfCoverOptions,
    private val state: LazyGridState,
    columns: Int,
    sampler: GridSpineSampler,
) {
    val materials = GridCoverMaterials(cover.lighting, sampler)
    private val projections = if (cover.angleDegrees > 0) {
        Array(columns) { GridCoverProjection(cover, gridCoverColumn(it, columns)) }
    } else {
        arrayOf(GridCoverProjection(cover, 0f))
    }
    var sweep by mutableFloatStateOf(0f)
        private set

    var fast by mutableFloatStateOf(0f)
        private set

    fun projection(index: Int) = projections[index % projections.size]

    private fun LazyGridLayoutInfo.item(index: Int) = visibleItemsInfo.let { items ->
        val first = items.firstOrNull()?.index ?: return@let null
        items.getOrNull(index - first)?.takeIf { it.index == index }
    }

    fun row(index: Int): Float {
        val layout = state.layoutInfo
        val item = layout.item(index) ?: return 0f
        val height = (layout.viewportEndOffset - layout.viewportStartOffset).coerceAtLeast(1)
        val center = item.offset.y + item.size.height * .5f - layout.viewportStartOffset
        return ((center / height - .5f) * 2.35f).coerceIn(-1f, 1f)
    }

    /** 每本书只在尺寸或绑定变化时创建一次。绘制时才读取位置，不触发布局或组合。 */
    fun poseReader(index: Int, topOffset: Float, coverHeight: Float): () -> GridCoverPose {
        val column = projection(index)
        if (cover.scrollEffect == BookshelfScrollEffect.OFF) return { column.rest }
        val out = GridCoverPose()
        if (cover.scrollEffect == BookshelfScrollEffect.TURN) {
            // 只观察标量，不把逐帧复用的可变投影放进快照。完整可见时也不订阅速度。
            val fold = derivedStateOf(structuralEqualityPolicy()) {
                val layout = state.layoutInfo
                val item = layout.item(index) ?: return@derivedStateOf 0f
                val start = layout.viewportStartOffset
                val end = layout.viewportEndOffset - layout.afterContentPadding
                if (end <= start) return@derivedStateOf 0f
                val top = item.offset.y + topOffset
                gridCoverFold(
                    top, coverHeight,
                    viewportStart = if (state.canScrollBackward) start.toFloat() else top,
                    viewportEnd = if (state.canScrollForward) end.toFloat() else top + coverHeight,
                )
            }
            return {
                val amount = fold.value
                if (amount == 0f) column.rest else column.pose(0f, amount, fast, out)
            }
        }
        val centerOffset = topOffset + coverHeight * .5f
        return focus@{
            if (!state.canScrollBackward && !state.canScrollForward) return@focus column.rest
            val layout = state.layoutInfo
            val item = layout.item(index) ?: return@focus column.rest
            val start = layout.viewportStartOffset
            val end = layout.viewportEndOffset - layout.afterContentPadding
            if (end <= start) return@focus column.rest
            val position = (item.offset.y + centerOffset - start) / (end - start)
            column.pose(position, 0f, fast, out)
        }
    }

    suspend fun observeScroll() {
        snapshotFlow { state.isScrollInProgress }.collectLatest { scrolling ->
            if (!scrolling) {
                val light = sweep
                val speed = fast
                if (light != 0f || speed != 0f) {
                    animate(1f, 0f, animationSpec = tween(210)) { remaining, _ ->
                        sweep = light * remaining
                        fast = speed * remaining
                    }
                }
                return@collectLatest
            }
            var phase = asin((sweep / .47f).coerceIn(-1f, 1f))
            // 网格滚动时可能原地更新已有条目的 offset，只留上一帧的坐标值。
            var anchorIndex = -1
            var anchorKey: Any? = null
            var anchorY = 0
            var previousTime = 0L
            while (state.isScrollInProgress) {
                val now = withFrameNanos { it }
                val current = state.layoutInfo
                val items = current.visibleItemsInfo
                val anchor = current.item(anchorIndex)
                val shift = if (anchor != null && anchor.key == anchorKey) anchor.offset.y - anchorY else 0
                if (cover.lighting && anchor != null && shift != 0) {
                    phase = (phase + shift * 1.6f / anchor.size.height.coerceAtLeast(1)) % 6.2831855f
                    sweep = .47f * sin(phase)
                }
                if (cover.scrollEffect != BookshelfScrollEffect.OFF && previousTime > 0L) {
                    val dt = (now - previousTime).coerceAtLeast(1L) * 1e-9f
                    val viewport = current.viewportEndOffset - current.viewportStartOffset
                    val target = gridCoverFling(shift, viewport, dt)
                    val duration = if (target > fast) .072f else .145f
                    fast += (target - fast) * (dt / (dt + duration))
                }
                val middle = items.getOrNull(items.size / 2)
                anchorIndex = middle?.index ?: -1
                anchorKey = middle?.key
                anchorY = middle?.offset?.y ?: 0
                previousTime = now
            }
        }
    }
}

@Composable
internal fun rememberGridCoverMotion(
    cover: BookshelfCoverOptions,
    state: LazyGridState,
    columns: Int,
    isEInk: Boolean,
): GridCoverMotion? {
    if (!cover.enabled || isEInk) return null
    val sampler = remember(state, cover.spineWidth, cover.scrollEffect) {
        GridSpineSampler(cover.normalized().spineWidth, cover.scrollEffect)
    }
    val motion = remember(cover, state, columns) {
        GridCoverMotion(cover.normalized(), state, columns.coerceIn(2, 6), sampler)
    }
    if (cover.lighting || cover.scrollEffect != BookshelfScrollEffect.OFF) {
        LaunchedEffect(motion) { motion.observeScroll() }
    }
    return motion
}

internal class GridCoverLayers(
    val book: Modifier,
    val artwork: Modifier,
    val reflection: Modifier?,
    val onArtworkChanged: (Drawable?) -> Unit,
)

@Composable
internal fun gridCoverLayers(
    motion: GridCoverMotion?,
    index: Int,
    columns: Int,
    coverRadius: Int,
    interactions: InteractionSource,
    bookName: String,
    topPadding: Dp,
): GridCoverLayers? {
    if (motion == null) return null
    val projection = motion.projection(index)
    val title = bookName.takeIf { motion.cover.showTitle }
    val painter = remember(motion, projection, coverRadius, title) {
        GridCoverPainter(motion.materials, projection, coverRadius, title)
    }
    val pressure = remember { Animatable(0f) }
    var touch by remember { mutableStateOf(Offset.Unspecified) }
    // 只读取原 combinedClickable 的按压反馈，不消费滑动、长按或分组切换。
    LaunchedEffect(interactions) {
        interactions.interactions.filterIsInstance<PressInteraction>().collectLatest { event ->
            if (event is PressInteraction.Press) {
                touch = event.pressPosition
                pressure.animateTo(1f, tween(90))
            } else {
                pressure.animateTo(0f, tween(155))
            }
        }
    }
    val column = gridCoverColumn(index, columns)
    val useRowScale = motion.cover.scrollEffect == BookshelfScrollEffect.OFF && motion.cover.angleDegrees > 0
    val book = Modifier.drawWithCache {
        val inset = 8.dp.toPx()
        val pose = motion.poseReader(index, topPadding.toPx() + inset, size.height)
        onDrawWithContent {
            val row = if (useRowScale) motion.row(index) else 0f
            with(painter) { drawBoundCover(pose(), row, inset, pressure.value) }
        }
    }
    // 光带在封面与书名之间独立录制。扫光和快速滑动时只更新这层，不重录原图和暖色油墨。
    val reflection = if (!motion.cover.lighting) null else Modifier.graphicsLayer().drawBehind {
        val pos = touch
        val x = if (pos.isSpecified && size.width > 0f) {
            ((pos.x - 8.dp.toPx()) * 2f / size.width - 1f).coerceIn(-1f, 1f)
        } else 0f
        val center = gridCoverLightCenter(column, motion.row(index), motion.sweep, x * pressure.value)
        painter.drawFinish(drawContext.canvas.nativeCanvas, size.width, size.height, center)
    }
    // 仅裁原图，保留竖排书名和更新失败图标在正面的位置。
    val artwork = Modifier.drawWithContent { with(painter) { drawFrontArtwork() } }
    return GridCoverLayers(book, artwork, reflection, painter.onArtworkChanged)
}
