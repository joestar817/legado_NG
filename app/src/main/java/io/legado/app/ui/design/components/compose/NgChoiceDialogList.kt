package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
@Composable
internal fun NgChoiceDialogList(
    maxRows: Int,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    fixedHeight: Boolean = false,
    content: LazyListScope.() -> Unit,
) {
    val scrollbar = Color(NgTheme.colors.onSurfaceVariant).copy(alpha = 0.32f)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val lineHeight = with(density) { 22.sp.toDp() }
        val rowHeight = maxOf(choiceRowHeight, lineHeight + 20.dp)
        val step = rowHeight + choiceRowGap
        val rows = ((maxHeight + choiceRowGap) / step).toInt().coerceIn(1, maxRows)
        val limit = minOf(maxHeight, step * rows - choiceRowGap)
        val height = if (fixedHeight) {
            Modifier.height(limit)
        } else {
            // 首屏有换行时，优先多留一行文字的空间，否则收至上一条的末尾。
            // 只看列表首次排出的条目，滚动和展开注释时保持视口稳定。
            val cap = minOf(maxHeight, limit + lineHeight)
            var pageHeight by remember(state, maxWidth, cap, density) { mutableStateOf<Dp?>(null) }
            Modifier.heightIn(max = pageHeight ?: limit).onSizeChanged {
                if (pageHeight != null) return@onSizeChanged
                if (state.canScrollBackward || !state.canScrollForward) {
                    pageHeight = limit
                    return@onSizeChanged
                }
                val maxEnd = with(density) { cap.roundToPx() }
                val last = state.layoutInfo.visibleItemsInfo.lastOrNull {
                    it.index < rows && it.offset + it.size <= maxEnd
                } ?: return@onSizeChanged
                pageHeight = with(density) { (last.offset + last.size).toDp() }
            }
        }
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxWidth().then(height).choiceScrollbar(state, scrollbar),
            verticalArrangement = Arrangement.spacedBy(choiceRowGap),
            content = content,
        )
    }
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
