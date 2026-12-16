package io.legado.app.ui.design.components.compose

import android.content.Context
import android.view.Window
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.widget.dialog.applyNgWindow

/** 删除目标仍由业务层持有。仅整理展示名称，避免空引号和名称自带的换行。 */
internal fun Context.ngDeleteMessage(name: String?): String {
    val label = name?.trim().orEmpty()
    if (label.isEmpty()) return getString(R.string.ng_delete_this_item)
    return getString(R.string.ng_delete_named, label.lineSequence().joinToString(" ") { it.trim() })
}

/** 只承载一次二选一确认。选择目标、提交和关闭时机由原调用方管理。 */
@Composable
internal fun NgConfirmationDialog(
    title: String,
    message: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    cancelText: String = stringResource(R.string.cancel),
    enabled: Boolean = true,
    dismissible: Boolean = true,
    style: NgGlassStyle? = null,
) {
    NgActionDialogWindow(onDismiss, dismissible) {
        NgConfirmationContent(
            title = title,
            message = message,
            confirmText = confirmText,
            cancelText = cancelText,
            onCancel = onDismiss,
            onConfirm = onConfirm,
            enabled = enabled,
            style = style,
        )
    }
}

@Composable
internal fun NgDiscardChangesDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    NgConfirmationDialog(
        title = stringResource(R.string.ng_exit_editing),
        message = stringResource(R.string.ng_unsaved_changes),
        cancelText = stringResource(R.string.continue_editing),
        confirmText = stringResource(R.string.ng_discard_and_exit),
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}

/** 已有独立窗口的页面直接复用内容，保留原窗口生命周期、主题和遮罩。 */
@Composable
internal fun NgConfirmationContent(
    title: String,
    message: String,
    confirmText: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    cancelText: String = stringResource(R.string.cancel),
    enabled: Boolean = true,
    style: NgGlassStyle? = null,
    option: (@Composable () -> Unit)? = null,
) {
    NgActionDialogContent(
        title = title,
        cancelText = cancelText,
        confirmText = confirmText,
        onCancel = onCancel,
        onConfirm = onConfirm,
        cancelEnabled = enabled,
        confirmEnabled = enabled,
        modifier = modifier,
        style = style,
    ) {
        if (message.isNotBlank()) {
            Text(
                text = message,
                modifier = Modifier.fillMaxWidth(),
                color = Color(NgTheme.colors.onSurfaceVariant),
                style = TextStyle(
                    fontFamily = NgTheme.fontFamily,
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    lineBreak = LineBreak.Heading,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                ),
            )
        }
        option?.invoke()
    }
}

/** Activity / Fragment 的命令式入口。只有点左键才触发原取消回调。 */
internal fun Context.showNgConfirmationDialog(
    title: String,
    message: String,
    confirmText: String,
    cancelText: String = getString(R.string.cancel),
    onCancel: () -> Unit = {},
    dismissBeforeConfirm: Boolean = false,
    onConfirm: () -> Unit,
) {
    showNgActionDialog { dismiss ->
        NgConfirmationContent(
            title = title,
            message = message,
            confirmText = confirmText,
            cancelText = cancelText,
            onCancel = {
                onCancel()
                dismiss()
            },
            onConfirm = {
                if (dismissBeforeConfirm) dismiss()
                onConfirm()
                if (!dismissBeforeConfirm) dismiss()
            },
        )
    }
}

/** 命令式入口共享窗口宿主，内容自行决定何时关闭。 */
internal fun Context.showNgActionDialog(content: @Composable (dismiss: () -> Unit) -> Unit) {
    openNgActionDialog(content)
}

private fun Context.openNgActionDialog(
    content: @Composable (dismiss: () -> Unit) -> Unit,
): ComponentDialog {
    val dialog = ComponentDialog(this)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.setCanceledOnTouchOutside(true)
    dialog.setContentView(ComposeView(this).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        setContent {
            NgAppTheme(updateSystemBars = false) {
                content(dialog::dismiss)
            }
        }
    })
    dialog.show()
    dialog.applyNgWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP)
    return dialog
}

/** 原生页面的提示窗。按钮先执行原操作再关窗，系统取消与任意关闭仍是两个不同的事件。 */
internal fun Context.showNgMessageDialog(
    title: String?,
    message: String?,
    confirmText: String? = getString(android.R.string.ok),
    onConfirm: () -> Unit = {},
    cancelText: String? = null,
    onCancel: () -> Unit = {},
    onOutside: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    centered: Boolean = true,
): ComponentDialog {
    val window = openNgActionDialog { close ->
        NgDialogPanel(
            title = title,
            actions = listOfNotNull(
                cancelText?.let { NgPanelAction(it, { onCancel(); close() }) },
                confirmText?.let {
                    NgPanelAction(it, { onConfirm(); close() }, variant = NgButtonVariant.PRIMARY)
                },
            ),
        ) {
            if (!message.isNullOrBlank()) NgDialogBody(message, centered = centered)
        }
    }
    if (onOutside != null) window.setOnCancelListener { onOutside() }
    if (onDismiss != null) window.setOnDismissListener { onDismiss() }
    return window
}
