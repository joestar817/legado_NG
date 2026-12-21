package io.legado.app.ui.widget.dialog

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import io.legado.app.R
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.design.components.compose.NgDismissibleDrawer

/** 自适应贴底抽屉。窗口不随内容变高，面板的测量和贴底定位在同一次布局中完成。 */
abstract class NgBottomDrawerDialogFragment : BaseComposeDialogFragment() {
    final override val drawsOwnEInkBorder: Boolean get() = true

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setBackgroundDrawableResource(R.color.transparent)
            decorView.setPadding(0, 0, 0, 0)
            WindowCompat.setDecorFitsSystemWindows(this, false)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setLayout(MATCH_PARENT, MATCH_PARENT)
        }
    }

    final override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        val content = createDrawerContent()
        (view as ComposeView).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NgBottomDrawerHost(
                    onOutsideTap = { if (isCancelable) dialog?.cancel() },
                    onDismiss = { dismissAllowingStateLoss() },
                    isEInk = AppConfig.isEInkMode,
                    content = content,
                )
            }
        }
    }

    protected abstract fun createDrawerContent(): @Composable () -> Unit
}

@Composable
internal fun NgBottomDrawerHost(
    onOutsideTap: () -> Unit,
    onDismiss: () -> Unit,
    isEInk: Boolean = false,
    content: @Composable () -> Unit,
) {
    val outsideTap by rememberUpdatedState(onOutsideTap)
    Box(Modifier.fillMaxSize()) {
        // 点击层放在面板后面。拖动范围、关闭阈值和墨水屏边框都只取实际面板大小。
        Spacer(Modifier.matchParentSize().pointerInput(Unit) {
            detectTapGestures { outsideTap() }
        })
        Box(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.BottomCenter,
        ) {
            NgDismissibleDrawer(onDismiss = onDismiss) {
                if (isEInk) {
                    val context = LocalContext.current
                    val border = remember(context) {
                        ContextCompat.getDrawable(context, R.drawable.bg_eink_border_top)
                    }
                    Box(Modifier.drawBehind {
                        border?.setBounds(0, 0, size.width.toInt(), size.height.toInt())
                        border?.draw(drawContext.canvas.nativeCanvas)
                    }) { content() }
                } else {
                    content()
                }
            }
        }
    }
}
