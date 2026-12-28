package io.legado.app.ui.book.read.config

import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.legado.app.R
import io.legado.app.ui.book.read.ReadDrawerStyle
import io.legado.app.ui.book.read.readFloatingGlassStyle
import io.legado.app.ui.design.components.compose.NgConfirmationContent
import io.legado.app.ui.design.components.compose.NgMessageContent
import io.legado.app.ui.design.components.compose.NgStablePanelHost
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.design.theme.NgThemeSnapshot
import io.legado.app.ui.widget.dialog.applyNgWindow

internal fun showReadComposeDialog(
    context: Context,
    marginDp: Int = 20,
    dimAmount: Float = 0.14f,
    cancelOnTouchOutside: Boolean = true,
    onDismiss: () -> Unit = {},
    themeSnapshot: NgThemeSnapshot = ReadDrawerStyle.themeSnapshot(context),
    bottomAligned: Boolean = false,
    fullScreen: Boolean = false,
    stableCenter: Boolean = false,
    content: @Composable (dismiss: () -> Unit) -> Unit,
): ComponentDialog {
    val panelAlignment = when {
        fullScreen -> null
        bottomAligned -> Alignment.BottomCenter
        stableCenter -> Alignment.Center
        else -> null
    }
    val dialog = ComponentDialog(context)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.setCanceledOnTouchOutside(cancelOnTouchOutside)
    dialog.setOnDismissListener { onDismiss() }
    dialog.setContentView(
        ComposeView(context).apply {
            setBackgroundColor(AndroidColor.TRANSPARENT)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                NgAppTheme(
                    snapshot = themeSnapshot,
                    updateSystemBars = false,
                ) {
                    if (panelAlignment != null) {
                        NgStablePanelHost(
                            alignment = panelAlignment,
                            onOutsideTap = if (cancelOnTouchOutside) dialog::cancel else null,
                        ) {
                            content(dialog::dismiss)
                        }
                    } else {
                        content(dialog::dismiss)
                    }
                }
            }
        }
    )
    dialog.show()
    if (fullScreen) {
        dialog.window?.apply {
            WindowCompat.setDecorFitsSystemWindows(this, false)
            addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            setBackgroundDrawable(ColorDrawable(AndroidColor.BLACK))
            decorView.setPadding(0, 0, 0, 0)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                attributes = attributes.apply {
                    layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        setFitInsetsTypes(0)
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                statusBarColor = AndroidColor.TRANSPARENT
                navigationBarColor = AndroidColor.TRANSPARENT
            }
            WindowInsetsControllerCompat(this, decorView).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
        return dialog
    }
    dialog.applyNgWindow(
        marginDp = marginDp,
        dimAmount = dimAmount,
        height = if (panelAlignment != null) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT,
    )
    if (bottomAligned) {
        dialog.window?.apply {
            setGravity(Gravity.BOTTOM)
            decorView.setPadding(0, 0, 0, 0)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
    }
    return dialog
}

/** 复用阅读窗口的配色、遮罩和关闭顺序，普通删除和放弃编辑共用 NG 确认内容。 */
internal fun showReadActionConfirmation(
    context: Context,
    title: String,
    message: String,
    confirmLabel: String = context.getString(R.string.delete),
    cancelLabel: String = context.getString(R.string.cancel),
    themeSnapshot: NgThemeSnapshot = ReadDrawerStyle.themeSnapshot(context),
    onConfirm: () -> Unit,
) {
    showReadComposeDialog(context = context, themeSnapshot = themeSnapshot) { dismiss ->
        NgConfirmationContent(
            title = title,
            message = message,
            confirmText = confirmLabel,
            cancelText = cancelLabel,
            style = readFloatingGlassStyle(),
            onCancel = dismiss,
            onConfirm = {
                dismiss()
                onConfirm()
            },
        )
    }
}

internal fun showReadConfirmDialog(
    context: Context,
    title: String,
    message: String? = null,
    confirmLabel: String,
    cancelLabel: String? = null,
    onConfirm: () -> Unit,
    onCancel: (() -> Unit)? = null,
    onOutsideDismiss: (() -> Unit)? = null,
    themeSnapshot: NgThemeSnapshot? = null,
): ComponentDialog {
    var actionTaken = false
    return showReadComposeDialog(
        context = context,
        onDismiss = {
            if (!actionTaken) onOutsideDismiss?.invoke()
        },
        themeSnapshot = themeSnapshot ?: ReadDrawerStyle.themeSnapshot(context),
    ) { dismiss ->
        ReadConfirmDialogContent(
            title = title,
            message = message,
            confirmLabel = confirmLabel,
            cancelLabel = cancelLabel,
            onConfirm = {
                actionTaken = true
                dismiss()
                onConfirm()
            },
            onCancel = cancelLabel?.let {
                {
                    actionTaken = true
                    dismiss()
                    onCancel?.invoke()
                }
            },
        )
    }
}

@Composable
internal fun ReadConfirmDialogContent(
    title: String,
    message: String? = null,
    confirmLabel: String,
    cancelLabel: String? = null,
    onConfirm: () -> Unit,
    onCancel: (() -> Unit)? = null,
) {
    NgMessageContent(
        title = title,
        message = message,
        confirmText = confirmLabel,
        onConfirm = onConfirm,
        cancelText = cancelLabel,
        onCancel = { onCancel?.invoke() },
        centered = cancelLabel != null,
        style = readFloatingGlassStyle(),
    )
}

@Composable
internal fun ReadDialogTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    hint: String = "",
    keyboardType: KeyboardType = KeyboardType.Text,
    readOnly: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = NgTheme.colors
    val shape = RoundedCornerShape(10.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val outlineColor = if (focused) {
        Color(colors.primary)
    } else {
        Color(colors.outline).copy(alpha = 0.68f)
    }
    Column(modifier = modifier) {
        label?.let {
            Text(
                text = it,
                modifier = Modifier.padding(start = 8.dp, bottom = 5.dp),
                color = Color(colors.onSurfaceVariant),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp),
            readOnly = readOnly,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            interactionSource = interactionSource,
            textStyle = TextStyle(
                fontFamily = NgTheme.fontFamily,
                color = Color(colors.onSurface),
                fontSize = 14.sp,
                lineHeight = 18.sp,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
            cursorBrush = SolidColor(Color(colors.primary)),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .clip(shape)
                        .background(Color(colors.inputContainer).copy(alpha = 0.76f))
                        .border(if (focused) 1.dp else 0.75.dp, outlineColor, shape)
                        .then(
                            if (onClick != null) {
                                Modifier.clickable(role = Role.Button, onClick = onClick)
                            } else {
                                Modifier
                            }
                        )
                        .padding(horizontal = 11.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty() && hint.isNotEmpty()) {
                        Text(
                            text = hint,
                            color = Color(colors.onSurfaceVariant).copy(alpha = 0.72f),
                            fontSize = 14.sp,
                        )
                    }
                    innerTextField()
                }
            },
        )
    }
}

@Composable
internal fun ReadDialogSectionTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        modifier = modifier.fillMaxWidth(),
        color = Color(NgTheme.colors.onSurfaceVariant),
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
