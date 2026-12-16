package io.legado.app.ui.widget.dialog

import android.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import io.legado.app.ui.design.theme.NgAppTheme

/** 让居中弹窗的圆角和透明部分由面板绘制，生命周期跟随 Fragment 的视图。 */
internal fun ComposeView.setNgPanelContent(content: @Composable () -> Unit) {
    setBackgroundColor(Color.TRANSPARENT)
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    setContent {
        NgAppTheme(updateSystemBars = false) { content() }
    }
}
