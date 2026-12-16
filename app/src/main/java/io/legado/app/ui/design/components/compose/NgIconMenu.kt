package io.legado.app.ui.design.components.compose

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/** 图标、文字、留白和尾部状态分别取整。多留 2dp 后按 4dp 取整，最后遵守窗口上限。 */
internal fun fitNgMenuWidth(content: Dp, minWidth: Dp, maxWidth: Dp): Dp =
    (ceil((content.value + 2f) / 4f) * 4f).dp.coerceAtLeast(minWidth).coerceAtMost(maxWidth)

/**
 * 行内下拉首次点开才创建，随后随该行保留，交给弹层自行完成退场和快速重开。
 * 侧滑菜单需要在收起时初始化位移，不经过这里。
 */
@Composable
internal fun rememberNgMenuOpened(expanded: Boolean): Boolean {
    val opened = remember { mutableStateOf(false) }
    if (expanded) SideEffect { opened.value = true }
    return expanded || opened.value
}

/** 列表滚动时不测量未打开的菜单。退出动画继续使用最后一次显示的宽度。 */
@Composable
internal fun rememberOpenMenuWidth(expanded: Boolean, minimum: Dp, measure: @Composable () -> Dp): Dp {
    val lastWidth = remember { mutableStateOf(minimum) }
    if (!expanded) return lastWidth.value
    val width = measure()
    SideEffect { lastWidth.value = width }
    return width
}

/** 阅读玻璃菜单、图片角标等需要保留宿主的单行操作。 */
@Composable
internal fun NgIconMenuItem(
    text: String,
    @DrawableRes iconRes: Int,
    onClick: () -> Unit,
    enabled: Boolean = true,
    minHeight: Dp = 44.dp,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    color: Color = LocalContentColor.current,
) {
    val tint = if (enabled) color else color.copy(alpha = color.alpha * 0.45f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(ngActionMenuPainter(iconRes), contentDescription = null, modifier = Modifier.size(20.dp), tint = tint)
        Text(text, style = textStyle, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 自有弹层的单层图文操作菜单。默认固定部分为两侧各 12dp、图标 20dp 和间隔 10dp。 */
@Composable
internal fun rememberNgIconMenuWidth(
    labels: List<String>,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    fixedWidth: Dp = 54.dp,
    minWidth: Dp = 96.dp,
    maxWidth: Dp = 240.dp,
    expanded: Boolean = true,
): Dp = rememberOpenMenuWidth(expanded, minWidth) {
    val density = LocalDensity.current
    val measurer = ngActionMenuTextMeasurer()
    val layoutDirection = LocalLayoutDirection.current
    val resolver = LocalFontFamilyResolver.current
    val pane = LocalNgPaneBounds.current
    val available = pane?.let { with(density) { it.width.toDp() } }
        ?: LocalConfiguration.current.screenWidthDp.dp
    val limit = (available - 16.dp).coerceAtLeast(1.dp).coerceAtMost(maxWidth)
    remember(labels, textStyle, density, layoutDirection, resolver, measurer, fixedWidth, minWidth, limit) {
        val longest = labels.maxOfOrNull { label ->
            measurer.measure(
                label, textStyle, maxLines = 1, density = density,
                layoutDirection = layoutDirection, fontFamilyResolver = resolver,
            ).size.width
        } ?: 0
        fitNgMenuWidth(with(density) { longest.toDp() } + fixedWidth, minWidth, limit)
    }
}
