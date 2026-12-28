package io.legado.app.ui.design.components.compose

import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

/**
 * A stable window owns the available space. The actual panel is measured and aligned in
 * the same layout pass; it may resize without asynchronously moving the window.
 * This host does not add a drag gesture or change dismissal policies.
 */
@Composable
internal fun NgStablePanelHost(
    alignment: Alignment,
    onOutsideTap: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val outsideTap by rememberUpdatedState(onOutsideTap)
    // 全高居中窗口在系统栏和键盘之间布局。分屏与贴底抽屉各自由原宿主处理避让。
    val bounds = if (alignment == Alignment.Center && LocalNgPaneBounds.current == null) {
        // Compose Dialog 采用平台测量约束，避免从状态栏下方再铺满一整屏。
        // ComponentDialog 的尺寸由原来的窗口工具设置。
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        if (window != null) {
            SideEffect {
                if (window.attributes.width != MATCH_PARENT || window.attributes.height != MATCH_PARENT) {
                    window.setLayout(MATCH_PARENT, MATCH_PARENT)
                }
            }
        }
        Modifier.fillMaxSize().safeDrawingPadding()
    } else Modifier.fillMaxSize()
    Box(bounds, contentAlignment = alignment) {
        if (onOutsideTap != null) {
            Spacer(Modifier.matchParentSize().pointerInput(Unit) {
                detectTapGestures { outsideTap?.invoke() }
            })
        }
        Box(
            modifier = if (onOutsideTap != null) {
                // Own the actual panel hit area without consuming its child's gestures.
                Modifier.pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent() }
                }
            } else Modifier,
        ) { content() }
    }
}
