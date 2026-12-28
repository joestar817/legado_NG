package io.legado.app.ui.design.components.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp

/**
 * A scroll viewport may receive different measure constraints from a wrap-content parent.
 * Keep the first valid page boundary independent of those constraints. A real window/font
 * configuration change creates a new instance; temporary limits (e.g. IME) only clamp it.
 */
@Stable
internal class NgStableDialogViewport {
    private var preferredHeight by mutableStateOf<Dp?>(null)
    val isInitialized: Boolean get() = preferredHeight != null

    fun resolve(initial: Dp, available: Dp): Dp =
        minOf(preferredHeight ?: initial, available).coerceAtLeast(0.dp)

    fun capture(height: Dp) {
        if (preferredHeight == null && height.value.isFinite() && height > 0.dp) {
            preferredHeight = height
        }
    }
}

@Composable
internal fun rememberNgStableDialogViewport(width: Dp, contentKey: Any? = null): NgStableDialogViewport {
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    return remember(
        config.screenWidthDp, config.screenHeightDp, width,
        density.density, density.fontScale, contentKey,
    ) { NgStableDialogViewport() }
}

/**
 * 子项实际测量后才能确定完整行边界。父窗口在同一帧重复测量时也要读取最新边界，
 * 不能沿用上次组合传给 heightIn 的估算值。短内容保持自然高度。
 */
internal fun Modifier.ngStableDialogViewport(
    viewport: NgStableDialogViewport,
    available: Dp,
    firstPage: (Density.(height: Int, limit: Int) -> Int?)? = null,
): Modifier = clipToBounds().layout { measurable, bounds ->
    fun pageLimit() = bounds.constrainHeight(viewport.resolve(available, available).roundToPx())
    val limit = pageLimit()
    val child = measurable.measure(bounds.copy(maxHeight = limit))
    // 编辑器在字段测量时记录边界，懒列表需要在 measure 返回后读取真实条目。
    if (!viewport.isInitialized && firstPage != null) {
        firstPage(child.height, limit)?.let { viewport.capture(it.toDp()) }
    }
    layout(child.width, minOf(child.height, pageLimit())) {
        child.placeRelative(0, 0)
    }
}
