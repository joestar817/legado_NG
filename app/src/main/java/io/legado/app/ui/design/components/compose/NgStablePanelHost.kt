package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput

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
    Box(Modifier.fillMaxSize(), contentAlignment = alignment) {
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
