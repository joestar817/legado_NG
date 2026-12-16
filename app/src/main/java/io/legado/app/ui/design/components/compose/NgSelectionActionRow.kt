package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.design.theme.NgTheme

/** 有的页面对准“更多”的图标，有的对准整个按钮。两种尖角都随实际按钮宽度定位。 */
internal data class NgSelectionMenuAnchor(val icon: Dp, val center: Dp)

@Composable
internal fun NgManagementSelectionRow(
    status: String,
    selectionEnabled: Boolean,
    moreEnabled: Boolean,
    menuState: NgPopupToggleState,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    menu: @Composable (NgSelectionMenuAnchor) -> Unit,
) {
    NgSelectionActionRow(
        status = status,
        items = listOf(
            NgFlatActionRailItem(
                R.drawable.ic_select_all, stringResource(R.string.select_all), enabled = selectionEnabled,
            ),
            NgFlatActionRailItem(
                R.drawable.ic_refresh_black_24dp, stringResource(R.string.revert_selection), enabled = selectionEnabled,
            ),
            NgFlatActionRailItem(
                R.drawable.ic_more_horiz, stringResource(R.string.more),
                enabled = moreEnabled, emphasized = menuState.expanded,
            ),
        ),
        onItemClick = { index ->
            when (index) {
                0 -> onSelectAll()
                1 -> onInvertSelection()
                else -> menuState.onAnchorClick()
            }
        },
        menu = if (rememberNgMenuOpened(menuState.expanded)) menu else null,
    )
}

/**
 * 管理和导入页的已选数量与批量操作。优先沿用 52dp 单行，放不下时让操作独占下一行。
 * 数量使用实际 Text 的一次布局结果，连续滑选不会触发额外的文字预测量。
 */
@Composable
internal fun NgSelectionActionRow(
    status: String,
    items: List<NgFlatActionRailItem>,
    onItemClick: (Int) -> Unit,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp),
    statusColor: Color = Color(NgTheme.colors.onSurface),
    statusWeight: FontWeight? = null,
    variant: NgFlatActionRailVariant = NgFlatActionRailVariant.INLINE_DIVIDED,
    primaryAction: (@Composable BoxWithConstraintsScope.() -> Unit)? = null,
    menu: (@Composable (NgSelectionMenuAnchor) -> Unit)? = null,
) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val style = LocalTextStyle.current
    val labelStyle = remember(style) {
        style.copy(
            fontSize = NgInlineActionDefaults.fontSize,
            lineHeight = NgInlineActionDefaults.lineHeight,
            fontWeight = NgInlineActionDefaults.weight,
        )
    }
    // 只依赖标签文字及字体环境。启用、选中和弹出状态都不影响宽度。
    val labels = items.map { item ->
        remember(measurer, labelStyle, item.label) {
            measurer.measure(item.label.orEmpty(), labelStyle, maxLines = 1, softWrap = false).size
        }
    }
    val density = LocalDensity.current
    val contentWidth = with(density) {
        NgInlineActionDefaults.iconSize.roundToPx() + NgInlineActionDefaults.gap.roundToPx() + labels.maxOf { it.width }
    }
    Layout(
        modifier = Modifier.fillMaxWidth().padding(
            top = contentPadding.calculateTopPadding(),
            bottom = contentPadding.calculateBottomPadding(),
        ),
        content = {
            Text(
                text = status,
                color = statusColor,
                fontSize = 12.sp,
                fontWeight = statusWeight,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            BoxWithConstraints {
                val vertical = constraints.maxWidth / items.size < contentWidth
                val labelHeight = with(density) { labels.maxOf { it.height }.toDp() }
                val minHeight = if (vertical) {
                    val wraps = labels.maxOf { it.width } > constraints.maxWidth / items.size
                    NgInlineActionDefaults.iconSize + 4.dp + labelHeight * if (wraps) 2 else 1
                } else {
                    labelHeight
                }
                val actionVariant = when {
                    !vertical -> variant
                    variant == NgFlatActionRailVariant.INLINE_ACTIONS -> NgFlatActionRailVariant.INLINE_ACTIONS_VERTICAL
                    else -> NgFlatActionRailVariant.INLINE_DIVIDED_VERTICAL
                }
                val center = maxWidth / items.size / 2
                NgFlatActionRail(
                    modifier = Modifier.heightIn(min = minHeight),
                    items = items,
                    onItemClick = onItemClick,
                    variant = actionVariant,
                    trailingOverlay = {
                        if (menu != null) {
                            val width = with(density) { labels.last().width.toDp() }
                            val icon = if (vertical) center else center - (NgInlineActionDefaults.gap + width) / 2
                            menu(NgSelectionMenuAnchor(icon, center))
                        }
                    },
                )
            }
            if (primaryAction != null) BoxWithConstraints(content = primaryAction)
        },
    ) { children, bounds ->
        val start = contentPadding.calculateStartPadding(layoutDirection).roundToPx()
        val end = contentPadding.calculateEndPadding(layoutDirection).roundToPx()
        val width = (bounds.maxWidth - start - end).coerceAtLeast(0)
        val loose = bounds.copy(minWidth = 0, minHeight = 0)
        val text = children[0].measure(loose.copy(maxWidth = width))
        val buttonGap = 6.dp.roundToPx()
        val button = children.getOrNull(2)?.measure(loose.copy(maxWidth = ((width - buttonGap) / 2).coerceAtLeast(0)))
        val buttonSpace = if (button == null) 0 else button.width + buttonGap
        val standardWidth = if (items.size == 2) 146.dp else 220.dp
        val segmentWidth = contentWidth + 4.dp.roundToPx()
        val preferredWidth = maxOf(standardWidth.roundToPx(), segmentWidth * items.size)
        // 导入页的长按钮若会挤掉“全选、反选”，把主按钮放到数量所在行的末端。
        val buttonAbove = button != null && preferredWidth + buttonSpace > width &&
            text.width + 4.dp.roundToPx() + button.width <= width
        val stacked = text.width + preferredWidth + buttonSpace > width
        val remaining = if (buttonAbove) width else (width - buttonSpace).coerceAtLeast(0)
        // 较长的翻译在独立操作行中可以使用两侧留白，尽量避免拆开单词。
        val useFullRow = stacked && remaining == width && labels.maxOf { it.width } * items.size > width
        val railWidth = when {
            useFullRow -> bounds.maxWidth
            stacked -> remaining
            else -> preferredWidth
        }
        val rail = children[1].measure(loose.copy(minWidth = railWidth, maxWidth = railWidth))
        val buttonHeight = button?.height ?: 0
        val topHeight = maxOf(text.height, if (buttonAbove) buttonHeight else 0)
        val actionsHeight = maxOf(rail.height, if (buttonAbove) 0 else buttonHeight)
        val gap = 2.dp.roundToPx()
        val body = if (stacked) topHeight + gap + actionsHeight else maxOf(topHeight, actionsHeight)
        val height = bounds.constrainHeight(maxOf(52.dp.roundToPx(), body + if (stacked) 12.dp.roundToPx() else 0))
        layout(bounds.maxWidth, height) {
            val top = if (stacked) (height - body) / 2 else 0
            val actionsTop = if (stacked) top + topHeight + gap else 0
            val firstRow = if (stacked) topHeight else height
            val lastRow = if (stacked) actionsHeight else height
            val center = Alignment.CenterVertically
            text.placeRelative(start, top + center.align(text.height, firstRow))
            val railStart = if (useFullRow) 0 else start + remaining - rail.width
            rail.placeRelative(railStart, actionsTop + center.align(rail.height, lastRow))
            if (button != null) {
                val y = if (buttonAbove) top + center.align(button.height, firstRow)
                    else actionsTop + center.align(button.height, lastRow)
                button.placeRelative(start + width - button.width, y)
            }
        }
    }
}
