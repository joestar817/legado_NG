package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import io.legado.app.R
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.theme.NgTheme

internal const val NG_ACTION_DIALOG_MARGIN_DP = 20

/** 在已有的 DialogFragment 或 ComponentDialog 内直接使用内容，不重复创建窗口。 */
@Composable
internal fun NgActionDialogWindow(
    onDismiss: () -> Unit,
    dismissible: Boolean = true,
    stableCenter: Boolean = false,
    content: @Composable () -> Unit,
) {
    val inPane = LocalNgPaneBounds.current != null
    val panel: @Composable () -> Unit = if (stableCenter) {
        { NgStablePanelHost(Alignment.Center, onDismiss.takeIf { dismissible }, content) }
    } else content
    NgPaneDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = stableCenter,
            decorFitsSystemWindows = !stableCenter,
            dismissOnBackPress = dismissible,
            dismissOnClickOutside = dismissible,
        ),
    ) {
        if (inPane) {
            // 分屏由 NgPaneDialogContent 处理面板边距和遮罩。
            panel()
        } else {
            NgDialogFrame(onDismiss, dismissible, content = panel)
        }
    }
}

@Composable
internal fun NgDialogFrame(
    onDismiss: () -> Unit,
    dismissible: Boolean,
    maxPanelWidth: Dp = 520.dp,
    content: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val panelWidth = (maxWidth - NG_ACTION_DIALOG_MARGIN_DP.dp * 2).coerceIn(1.dp, maxPanelWidth)
        if (dismissible) {
            // 全宽窗口的左右边距也在系统 Dialog 内，只有边距本身响应外部点击。
            val edge = Modifier.fillMaxHeight().pointerInput(onDismiss) {
                detectTapGestures { onDismiss() }
            }
            Row(Modifier.matchParentSize()) {
                Spacer(edge.weight(1f))
                Spacer(Modifier.width(panelWidth))
                Spacer(edge.weight(1f))
            }
        }
        Box(Modifier.width(panelWidth)) { content() }
    }
}

/** 确认、输入与单选共用标题。需要单行标题的编辑窗保留省略号。 */
@Composable
internal fun NgActionDialogTitle(
    title: String,
    maxLines: Int = Int.MAX_VALUE,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title,
        modifier = modifier.fillMaxWidth(),
        color = Color(NgTheme.colors.onSurface),
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Normal,
        textAlign = TextAlign.Center,
        maxLines = maxLines,
        overflow = if (maxLines == 1) TextOverflow.Ellipsis else TextOverflow.Clip,
    )
}

@Composable
internal fun ngActionDialogStyle(): NgGlassStyle =
    NgGlassDefaults.floatingStyle(transparencyPercent = 10)

/** 已有窗口和 Compose 弹窗共用外框，滚动和操作区由各类内容决定。 */
@Composable
internal fun NgActionDialogSurface(
    modifier: Modifier = Modifier,
    style: NgGlassStyle? = null,
    contentPadding: PaddingValues = PaddingValues(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    NgGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        liquidCornerRadius = 24.dp,
        style = style ?: ngActionDialogStyle(),
        contentPadding = contentPadding,
        content = content,
    )
}

/** 确认与输入使用同一外框。输入无效时只禁用提交，取消仍由调用方控制。 */
@Composable
internal fun NgActionDialogContent(
    title: String,
    cancelText: String,
    confirmText: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    cancelEnabled: Boolean,
    confirmEnabled: Boolean,
    modifier: Modifier = Modifier,
    style: NgGlassStyle? = null,
    content: @Composable () -> Unit,
) {
    NgActionDialogSurface(modifier = modifier, style = style) {
        // 键盘或大字号挤压可用空间时只滚动标题和正文，操作区保持可见。
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            NgActionDialogTitle(title)
            content()
        }
        NgActionDialogButtons(
            onCancel = onCancel,
            onConfirm = onConfirm,
            modifier = Modifier.padding(top = 18.dp),
            cancelText = cancelText,
            confirmText = confirmText,
            cancelEnabled = cancelEnabled,
            confirmEnabled = confirmEnabled,
        )
    }
}

/** 日间描边按钮固定白底。阅读器可以独立切换夜间模式，深色时保留宿主表面。 */
@Composable
internal fun NgDialogSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    buttonHeight: Dp = 36.dp,
    compact: Boolean = false,
) {
    NgFormActionButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        buttonHeight = buttonHeight,
        minimumWidth = if (compact) 0.dp else 76.dp,
        contentPadding = PaddingValues(horizontal = if (compact) 3.dp else 12.dp),
        appearance = if (NgTheme.snapshot.isDark) NgFormActionButtonAppearance.DEFAULT
            else NgFormActionButtonAppearance.OUTLINE_WHITE_CONTAINER,
    )
}

/** 列表自行滚动时，复用确认窗口的等宽操作区。 */
@Composable
internal fun NgActionDialogButtons(
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    cancelText: String = stringResource(R.string.cancel),
    confirmText: String = stringResource(R.string.ok),
    cancelEnabled: Boolean = true,
    confirmEnabled: Boolean = true,
    buttonHeight: Dp = 36.dp,
    leadingAction: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leadingAction?.invoke(this)
        NgDialogSecondaryButton(
            text = cancelText,
            onClick = onCancel,
            modifier = Modifier.weight(1f),
            enabled = cancelEnabled,
            buttonHeight = buttonHeight,
        )
        NgFormActionButton(
            text = confirmText,
            onClick = onConfirm,
            modifier = Modifier.weight(1f),
            variant = NgButtonVariant.PRIMARY,
            enabled = confirmEnabled,
            buttonHeight = buttonHeight,
        )
    }
}
