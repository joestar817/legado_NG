package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.design.theme.NgTheme

/** 标题不随右侧的搜索、分组入口偏移。 */
@Composable
internal fun NgChoiceDialogHeader(
    title: String,
    action: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxWidth().heightIn(min = 28.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.padding(horizontal = 52.dp)) {
            NgActionDialogTitle(title)
        }
        Box(Modifier.align(Alignment.CenterEnd)) { action() }
    }
}

/** 限制列表首屏的行数，给标题和操作区留出空间。长行仍可自然撑高。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NgChoiceDialogList(
    maxRows: Int,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    fixedHeight: Boolean = false,
    itemsReady: Boolean = true,
    content: LazyListScope.() -> Unit,
) {
    val scrollbar = Color(NgTheme.colors.onSurfaceVariant).copy(alpha = 0.32f)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val lineHeight = with(density) { 22.sp.toDp() }
        val rowHeight = maxOf(choiceRowHeight, lineHeight + 20.dp)
        val step = rowHeight + choiceRowGap
        val height = if (fixedHeight) {
            val bars = WindowInsets.systemBars.getBottom(density)
            fun bottom(insets: WindowInsets) = with(density) { maxOf(bars, insets.getBottom(this)).toDp() }
            val page = fixedChoiceHeight(
                maxHeight, step, maxRows,
                ime = bottom(WindowInsets.ime),
                from = bottom(WindowInsets.imeAnimationSource),
                to = bottom(WindowInsets.imeAnimationTarget),
            )
            Modifier.height(page)
        } else {
            // 首次测量多给一行文字的余量，当次就按最后一条完整选项收口。
            // 先显示估算高度再通过 onSizeChanged 修正，会让居中弹窗跳第二次。
            val rows = choiceRows(maxHeight, step, maxRows)
            val limit = minOf(maxHeight, step * rows - choiceRowGap)
            val cap = minOf(maxHeight, limit + lineHeight)
            val viewport = rememberNgStableDialogViewport(maxWidth, contentKey = state to maxRows)
            Modifier.ngStableDialogViewport(viewport, cap) { heightPx, maxEnd ->
                // 加载提示和错误提示不代表选项行高。空列表也要等待真实内容再定首屏。
                if (!itemsReady) return@ngStableDialogViewport null
                // layoutInfo 每轮测量都会更新。只取本次测量结果，避免反过来订阅下一轮测量。
                val info = Snapshot.withoutReadObservation { state.layoutInfo }
                val limitPx = limit.roundToPx()
                when {
                    info.totalItemsCount == 0 -> null
                    state.canScrollBackward || (!state.canScrollForward && heightPx <= limitPx) -> limitPx
                    else -> info.visibleItemsInfo.lastOrNull {
                        it.index < rows && it.offset + it.size <= maxEnd
                    }?.let { it.offset + it.size } ?: limitPx
                }
            }
        }
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxWidth().choiceScrollbar(state, scrollbar).then(height),
            verticalArrangement = Arrangement.spacedBy(choiceRowGap),
            content = content,
        )
    }
}

private fun choiceRows(available: Dp, step: Dp, maxRows: Int): Int =
    ((available + choiceRowGap) / step).toInt().coerceIn(1, maxRows)

/** 键盘滑动时只对两端取整行。每帧取整会让居中标题在跨过一行时反向跳动。 */
internal fun fixedChoiceHeight(
    available: Dp,
    step: Dp,
    maxRows: Int,
    ime: Dp,
    from: Dp,
    to: Dp,
): Dp {
    fun page(space: Dp): Dp =
        minOf(space, step * choiceRows(space, step, maxRows) - choiceRowGap).coerceAtLeast(0.dp)
    if (from == to || ime == from || ime == to) return page(available)
    val progress = ((ime - from) / (to - from)).coerceIn(0f, 1f)
    val full = available + ime
    return lerp(page(full - from), page(full - to), progress).coerceIn(0.dp, available)
}

private fun Modifier.choiceScrollbar(state: LazyListState, color: Color) = drawWithContent {
    drawContent()
    if (!state.canScrollForward && !state.canScrollBackward) return@drawWithContent
    val info = state.layoutInfo
    val first = info.visibleItemsInfo.firstOrNull() ?: return@drawWithContent
    val last = info.visibleItemsInfo.last()
    val step = (last.offset + last.size - first.offset + info.mainAxisItemSpacing).toFloat() /
        info.visibleItemsInfo.size
    val contentHeight = step * info.totalItemsCount - info.mainAxisItemSpacing
    if (contentHeight <= size.height) return@drawWithContent
    val thumb = (size.height * size.height / contentHeight).coerceIn(minOf(24.dp.toPx(), size.height), size.height)
    val progress = if (!state.canScrollForward) 1f else {
        ((first.index * step - first.offset) / (contentHeight - size.height)).coerceIn(0f, 1f)
    }
    val width = 2.dp.toPx()
    drawRoundRect(
        color = color,
        topLeft = Offset(size.width + 6.dp.toPx(), (size.height - thumb) * progress),
        size = Size(width, thumb),
        cornerRadius = CornerRadius(width / 2f),
    )
}

/** 只显示调用方提供的选择状态。订阅源原来的数量按钮也能切换全选。 */
@Composable
internal fun NgDialogSelectAllRow(
    style: NgGlassStyle,
    selectedCount: Int,
    allSelected: Boolean,
    countText: String,
    onToggleAll: () -> Unit,
    enabled: Boolean = true,
    countClickable: Boolean = false,
) {
    val muted = style.contentColor.copy(alpha = 0.76f)
    val state = when {
        selectedCount == 0 -> ToggleableState.Off
        allSelected -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }
    val toggle = Modifier.triStateToggleable(
        state = state,
        enabled = enabled,
        role = Role.Checkbox,
        onClick = onToggleAll,
    )
    HorizontalDivider(
        modifier = Modifier.padding(top = 8.dp),
        color = style.contentColor.copy(alpha = 0.2f),
        thickness = 0.6.dp,
    )
    Row(
        modifier = Modifier.fillMaxWidth().then(if (countClickable) toggle else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.then(if (countClickable) Modifier else toggle)
                .heightIn(min = 44.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NgCircularSelectionIndicator(state, Modifier.size(24.dp), enabled = enabled, diameter = 17.dp)
            Text(
                text = stringResource(if (allSelected) R.string.unselect_all else R.string.select_all),
                color = if (enabled) ngChoiceSelectedColor(style, ngChoiceSelectedBackground()) else muted,
                fontSize = 14.sp,
                lineHeight = 18.sp,
            )
        }
        Text(
            text = countText,
            modifier = Modifier.padding(end = 12.dp),
            color = muted,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
    }
}
