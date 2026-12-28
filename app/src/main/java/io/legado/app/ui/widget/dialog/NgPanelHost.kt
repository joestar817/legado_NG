package io.legado.app.ui.widget.dialog

import android.graphics.Color
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.DialogFragment
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.design.components.compose.NgStablePanelHost
import io.legado.app.ui.design.theme.NgAppTheme

/** 让居中弹窗的圆角和透明部分由面板绘制，生命周期跟随 Fragment 的视图。 */
internal fun ComposeView.setNgPanelContent(content: @Composable () -> Unit) {
    setBackgroundColor(Color.TRANSPARENT)
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    setContent {
        NgAppTheme(updateSystemBars = false) { content() }
    }
}

/** 和 applyNgStablePanelWindow 配对，避免短暂的空列表或加载页带动窗口移动。 */
internal fun DialogFragment.setNgStablePanelContent(view: View, content: @Composable () -> Unit) {
    (view as ComposeView).setNgPanelContent {
        if (AppConfig.isEInkMode) {
            content()
        } else {
            NgStablePanelHost(Alignment.Center, { cancelNgPanelOnOutsideTap() }, content)
        }
    }
}
