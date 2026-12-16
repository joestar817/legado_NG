package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.legado.app.R
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.NgDialogVariant
import io.legado.app.ui.design.theme.NgButtonTextPalette
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.resolveNgDialogTheme
import io.legado.app.utils.isNightMode

enum class NgDialogColorMode {
    STANDARD,
    INHERIT_HOST,
}

/** Host-owned colors are opt-in and remain scoped to the dialog tree, including child dialogs. */
val LocalNgDialogColorMode = staticCompositionLocalOf { NgDialogColorMode.STANDARD }
internal val LocalNgDialogContainerColor = staticCompositionLocalOf<Color?> { null }

@Composable
internal fun ngDialogSurfaceColor(): Color = if (LocalNgDialogColorMode.current == NgDialogColorMode.INHERIT_HOST) {
    (LocalNgDialogContainerColor.current ?: Color(NgTheme.colors.dialogContainer)).copy(alpha = 1f)
} else {
    colorResource(R.color.ng_surface_card)
}

@Composable
internal fun ngDialogContentCardColor(): Color = if (LocalNgDialogColorMode.current == NgDialogColorMode.INHERIT_HOST) {
    (LocalNgDialogContainerColor.current ?: Color(NgTheme.colors.cardContainer)).copy(alpha = 1f)
} else {
    colorResource(R.color.ng_surface_card)
}

@Composable
private fun NgDialogTheme(content: @Composable () -> Unit) {
    if (LocalNgDialogColorMode.current == NgDialogColorMode.INHERIT_HOST) {
        content()
        return
    }
    val source = NgTheme.snapshot
    val isDark = LocalConfiguration.current.isNightMode
    val surface = colorResource(R.color.ng_surface_card).toArgb()
    val snapshot = remember(source, isDark, surface) {
        resolveNgDialogTheme(source, isDark, surface)
    }
    if (snapshot === source) {
        content()
    } else {
        NgAppTheme(snapshot = snapshot, updateSystemBars = false, content = content)
    }
}

/** 常规弹窗的实色外壳，供自行组织标题栏和底栏的管理弹窗复用。 */
@Composable
fun NgDialogSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) = NgDialogTheme {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = ngDialogSurfaceColor(),
        shape = RoundedCornerShape(NgTheme.shapes.extraLargeDp.dp),
        shadowElevation = NgTheme.effects.overlayElevationDp.dp,
        content = content,
    )
}

/** Compose NG 居中弹窗内容外壳；窗口尺寸与遮罩仍由 applyNgDialogWindow 统一处理。 */
@Composable
fun NgDialog(
    title: String?,
    modifier: Modifier = Modifier,
    variant: NgDialogVariant = NgDialogVariant.STANDARD,
    titleFontSize: TextUnit? = null,
    titleFontWeight: FontWeight = FontWeight.Bold,
    titleLineHeight: TextUnit? = null,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = NgDialogTheme {
    val metrics = dialogMetrics(variant)
    val cornerRadius = when (variant) {
        NgDialogVariant.COMPACT_CONFIRMATION,
        NgDialogVariant.SIMPLE_CONFIRMATION -> NgTheme.shapes.largeDp
        NgDialogVariant.CLASSIC_CONFIRMATION -> NgTheme.shapes.mediumDp
        NgDialogVariant.FORM_EDITOR -> NgTheme.shapes.dialogDp
        else -> NgTheme.shapes.extraLargeDp
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = ngDialogSurfaceColor(),
        shape = RoundedCornerShape(cornerRadius.dp),
        shadowElevation = NgTheme.effects.overlayElevationDp.dp,
    ) {
        Column(
            modifier = Modifier.padding(
                start = metrics.horizontalPadding,
                top = metrics.topPadding,
                end = metrics.horizontalPadding,
                bottom = metrics.bottomPadding,
            ),
        ) {
            if (title != null) {
                Text(
                    text = title,
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(NgTheme.colors.onSurface),
                    fontSize = titleFontSize ?: metrics.titleSize,
                    lineHeight = titleLineHeight ?: metrics.titleLineHeight,
                    fontWeight = titleFontWeight,
                    textAlign = metrics.titleAlignment,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(metrics.titleSpacing))
            }
            content()
            Spacer(Modifier.height(metrics.actionSpacing))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(
                    if (variant == NgDialogVariant.SIMPLE_CONFIRMATION) 0.dp else 10.dp,
                    Alignment.End,
                ),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
}

@Composable
internal fun NgClassicConfirmationDialog(
    message: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    minMessageLines: Int = 1,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        NgDialog(
            title = stringResource(R.string.draw),
            modifier = Modifier
                .padding(horizontal = 10.dp)
                .widthIn(max = 520.dp)
                .heightIn(min = 156.dp),
            variant = NgDialogVariant.CLASSIC_CONFIRMATION,
            titleFontWeight = FontWeight.Normal,
            actions = {
                NgDialogTextActionButton(text = stringResource(R.string.no), onClick = onDismiss)
                NgDialogTextActionButton(text = stringResource(R.string.yes), onClick = onConfirm)
            },
        ) {
            Text(
                text = message,
                color = Color(NgTheme.colors.onSurface),
                fontSize = 18.sp,
                lineHeight = 24.sp,
                minLines = minMessageLines,
            )
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** 多行编辑、带选项或文件入口的表单。沿用各自的窗口、圆角、内边距和正文。 */
@Composable
internal fun NgEditorDialog(
    title: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    variant: NgDialogVariant = NgDialogVariant.STANDARD,
    cancelText: String = stringResource(R.string.cancel),
    confirmText: String = stringResource(R.string.ok),
    confirmEnabled: Boolean = true,
    leadingAction: Pair<String, () -> Unit>? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    NgDialog(
        title = null,
        modifier = modifier,
        variant = variant,
        actions = {
            val equalWidth = Modifier.weight(1f)
            // 三等分时给「选择文件」留出整行文字宽度，按钮外形和触控区不变。
            val padding = PaddingValues(horizontal = if (leadingAction == null) 12.dp else 1.dp)
            leadingAction?.let { (text, action) ->
                NgFormActionButton(
                    text = text,
                    onClick = action,
                    modifier = equalWidth,
                    contentPadding = padding,
                    appearance = NgFormActionButtonAppearance.DIALOG,
                )
            }
            NgFormActionButton(
                text = cancelText,
                onClick = onCancel,
                modifier = equalWidth,
                contentPadding = padding,
                appearance = NgFormActionButtonAppearance.DIALOG,
            )
            NgFormActionButton(
                text = confirmText,
                onClick = onConfirm,
                modifier = equalWidth,
                contentPadding = padding,
                enabled = confirmEnabled,
                variant = NgButtonVariant.PRIMARY,
            )
        },
    ) {
        NgActionDialogTitle(title, maxLines = 1)
        Spacer(Modifier.height(dialogMetrics(variant).titleSpacing))
        content()
    }
}

/** 提示／确认弹窗使用的纯文字操作，保留触控面积但不绘制大按钮容器。 */
@Composable
fun NgDialogTextActionButton(
    text: String,
    onClick: () -> Unit,
    danger: Boolean = false,
    enabled: Boolean = true,
    secondary: Boolean = false,
    modifier: Modifier = Modifier,
    contentColorOverride: Color? = null,
) {
    val snapshot = NgTheme.snapshot
    val preferred = Color(
        when {
            danger -> snapshot.colors.error
            secondary -> snapshot.colors.onSurfaceVariant
            else -> snapshot.colors.primary
        }
    )
    val resolved = if (contentColorOverride != null) {
        contentColorOverride
    } else if (danger && snapshot.isDark && !snapshot.isEInk) {
        val surface = ngDialogSurfaceColor()
        remember(preferred, surface) {
            Color(NgButtonTextPalette.resolveDanger(preferred.toArgb(), surface.toArgb(), isDark = true))
        }
    } else preferred
    val contentColor = resolved.let { if (enabled) it else it.copy(alpha = 0.45f) }
    TextButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 16.dp),
    ) {
        Text(
            text = text,
            color = contentColor,
            fontSize = 16.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/** 弹窗分区内的紧凑标题／当前值操作行。 */
@Composable
fun NgDialogValueRow(
    title: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    density: NgFormDensity = NgFormDensity.REGULAR,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val compact = density == NgFormDensity.COMPACT
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(if (compact) 48.dp else 56.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.TextButton(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(0.dp),
        ) {
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                color = Color(NgTheme.colors.onSurface),
                fontSize = if (compact) 14.sp else 17.sp,
                fontWeight = if (compact) FontWeight.Normal else null,
                lineHeight = if (compact) 18.sp else 21.sp,
                textAlign = TextAlign.Start,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (value.isNotEmpty()) {
                Text(
                    text = value,
                    modifier = Modifier.padding(start = 12.dp),
                    color = Color(NgTheme.colors.onSurfaceVariant),
                    fontSize = if (compact) 14.sp else 15.sp,
                    fontWeight = if (compact) FontWeight.Normal else null,
                    lineHeight = if (compact) 18.sp else 19.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            trailingContent?.let {
                Spacer(Modifier.width(10.dp))
                it()
            }
        }
    }
}

@Composable
fun NgDialogDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier.padding(horizontal = 2.dp),
        thickness = 0.6.dp,
        color = Color(NgTheme.colors.outlineVariant).copy(alpha = 0.26f),
    )
}

private data class NgDialogMetrics(
    val horizontalPadding: androidx.compose.ui.unit.Dp,
    val topPadding: androidx.compose.ui.unit.Dp,
    val bottomPadding: androidx.compose.ui.unit.Dp,
    val titleSize: androidx.compose.ui.unit.TextUnit,
    val titleLineHeight: androidx.compose.ui.unit.TextUnit,
    val titleSpacing: androidx.compose.ui.unit.Dp,
    val actionSpacing: androidx.compose.ui.unit.Dp,
    val titleAlignment: TextAlign,
)

private fun dialogMetrics(variant: NgDialogVariant): NgDialogMetrics = when (variant) {
    NgDialogVariant.STANDARD -> NgDialogMetrics(
        horizontalPadding = 18.dp,
        topPadding = 16.dp,
        bottomPadding = 14.dp,
        titleSize = 20.sp,
        titleLineHeight = 24.sp,
        titleSpacing = 14.dp,
        actionSpacing = 14.dp,
        titleAlignment = TextAlign.Start,
    )

    NgDialogVariant.CONFIRMATION -> NgDialogMetrics(
        horizontalPadding = 18.dp,
        topPadding = 18.dp,
        bottomPadding = 16.dp,
        titleSize = 20.sp,
        titleLineHeight = 24.sp,
        titleSpacing = 14.dp,
        actionSpacing = 16.dp,
        titleAlignment = TextAlign.Center,
    )

    NgDialogVariant.SIMPLE_CONFIRMATION -> NgDialogMetrics(
        horizontalPadding = 12.dp,
        topPadding = 20.dp,
        bottomPadding = 6.dp,
        titleSize = 18.sp,
        titleLineHeight = 22.sp,
        titleSpacing = 0.dp,
        actionSpacing = 12.dp,
        titleAlignment = TextAlign.Center,
    )

    NgDialogVariant.COMPACT_CONFIRMATION -> NgDialogMetrics(
        horizontalPadding = 18.dp,
        topPadding = 16.dp,
        bottomPadding = 14.dp,
        titleSize = 18.sp,
        titleLineHeight = 22.sp,
        titleSpacing = 12.dp,
        actionSpacing = 14.dp,
        titleAlignment = TextAlign.Center,
    )

    NgDialogVariant.CLASSIC_CONFIRMATION -> NgDialogMetrics(
        horizontalPadding = 24.dp,
        topPadding = 18.dp,
        bottomPadding = 10.dp,
        titleSize = 20.sp,
        titleLineHeight = 26.sp,
        titleSpacing = 12.dp,
        actionSpacing = 6.dp,
        titleAlignment = TextAlign.Start,
    )

    NgDialogVariant.EDITOR -> NgDialogMetrics(
        horizontalPadding = 16.dp,
        topPadding = 18.dp,
        bottomPadding = 14.dp,
        titleSize = 20.sp,
        titleLineHeight = 26.sp,
        titleSpacing = 24.dp,
        actionSpacing = 18.dp,
        titleAlignment = TextAlign.Start,
    )

    NgDialogVariant.FORM_EDITOR -> NgDialogMetrics(
        horizontalPadding = 16.dp,
        topPadding = 16.dp,
        bottomPadding = 16.dp,
        titleSize = 24.sp,
        titleLineHeight = 30.sp,
        titleSpacing = 16.dp,
        actionSpacing = 16.dp,
        titleAlignment = TextAlign.Start,
    )

    NgDialogVariant.LONG_CONTENT -> NgDialogMetrics(
        horizontalPadding = 20.dp,
        topPadding = 18.dp,
        bottomPadding = 16.dp,
        titleSize = 20.sp,
        titleLineHeight = 24.sp,
        titleSpacing = 14.dp,
        actionSpacing = 16.dp,
        titleAlignment = TextAlign.Start,
    )
}
