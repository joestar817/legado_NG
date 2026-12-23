package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.theme.NgTheme

/** 按按钮只调用传入的操作。是否关窗、何时保存及外部关闭的行为仍由入口决定。 */
internal data class NgPanelAction(
    val text: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val variant: NgButtonVariant = NgButtonVariant.OUTLINE,
)

/** 短内容随标题滚动。含懒列表、代码编辑器或独立滚动区的窗口用 scrollBody = false。 */
@Composable
internal fun NgDialogPanel(
    title: String?,
    modifier: Modifier = Modifier,
    actions: List<NgPanelAction> = emptyList(),
    scrollBody: Boolean = true,
    style: NgGlassStyle? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    NgActionDialogSurface(modifier = modifier, style = style) {
        NgPanelContent(title, actions, scrollBody, content)
    }
}

@Composable
internal fun ColumnScope.NgPanelContent(
    title: String?,
    actions: List<NgPanelAction>,
    scrollBody: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = if (scrollBody) Modifier.verticalScroll(rememberScrollState()) else Modifier
    Column(Modifier.fillMaxWidth().weight(1f, fill = false).then(scroll)) {
        if (!title.isNullOrBlank()) {
            NgActionDialogTitle(title)
            Spacer(Modifier.height(16.dp))
        }
        val scope = this
        ProvideTextStyle(ngDialogBodyStyle()) { scope.content() }
    }
    if (actions.isNotEmpty()) {
        NgPanelButtons(actions, Modifier.padding(top = 18.dp))
    }
}

@Composable
private fun ngDialogBodyStyle() = TextStyle(
    fontFamily = NgTheme.fontFamily,
    fontSize = 15.sp,
    lineHeight = 21.sp,
    fontWeight = FontWeight.Normal,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
)

@Composable
internal fun NgDialogBody(
    text: String,
    modifier: Modifier = Modifier,
    centered: Boolean = true,
) {
    Text(
        text = text,
        modifier = modifier.fillMaxWidth(),
        color = Color(NgTheme.colors.onSurfaceVariant),
        textAlign = if (centered) TextAlign.Center else TextAlign.Start,
        style = ngDialogBodyStyle().copy(lineBreak = if (centered) LineBreak.Heading else LineBreak.Paragraph),
    )
}

/** 长文可保留稳定正文底色；已有独立卡片的日志列表可关闭底色，几何和滚动不变。 */
@Composable
internal fun NgDialogDocument(
    padding: PaddingValues = PaddingValues(10.dp),
    showBackground: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize()
            .clip(RoundedCornerShape(12.dp))
            .then(if (showBackground) Modifier.background(Color(NgTheme.colors.surfaceContainerLow)) else Modifier)
            .padding(padding),
        content = content,
    )
}

/** 优先等分一行，长操作或大字号放不下时按行平铺，避免把「保留两份」等操作截成相同前缀。 */
@Composable
internal fun NgPanelButtons(
    actions: List<NgPanelAction>,
    modifier: Modifier = Modifier,
) {
    if (actions.isEmpty()) return
    val measure = rememberTextMeasurer()
    val label = MaterialTheme.typography.labelLarge.copy(
        fontFamily = NgTheme.fontFamily,
        fontSize = 14.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Normal,
    )
    val height = with(LocalDensity.current) { maxOf(36.dp, 17.sp.toDp() + 12.dp) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gap = 8.dp
        val width = actions.maxOf { action ->
            measure.measure(action.text, style = label, softWrap = false).size.width
        }
        val minimum = with(LocalDensity.current) { width.toDp() } + 8.dp
        val columns = ((maxWidth + gap) / (minimum + gap)).toInt().coerceIn(1, actions.size)
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            actions.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { action ->
                        if (action.variant == NgButtonVariant.OUTLINE) {
                            NgDialogSecondaryButton(
                                text = action.text,
                                onClick = action.onClick,
                                enabled = action.enabled,
                                modifier = Modifier.weight(1f),
                                buttonHeight = height,
                                compact = true,
                            )
                        } else {
                            NgFormActionButton(
                                text = action.text,
                                onClick = action.onClick,
                                enabled = action.enabled,
                                modifier = Modifier.weight(1f),
                                variant = action.variant,
                                buttonHeight = height,
                                minimumWidth = 0.dp,
                                contentPadding = PaddingValues(horizontal = 3.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 一键提示与二选一确认共用正文。长文由调用方选择左对齐。 */
@Composable
internal fun NgMessageContent(
    title: String?,
    message: String?,
    confirmText: String,
    onConfirm: () -> Unit,
    cancelText: String? = null,
    onCancel: () -> Unit = {},
    centered: Boolean = true,
    style: NgGlassStyle? = null,
    confirmEnabled: Boolean = true,
    cancelEnabled: Boolean = true,
    danger: Boolean = false,
) {
    NgDialogPanel(
        title = title,
        actions = listOfNotNull(
            cancelText?.let { NgPanelAction(it, onCancel, cancelEnabled) },
            NgPanelAction(
                confirmText, onConfirm, confirmEnabled,
                if (danger) NgButtonVariant.DANGER else NgButtonVariant.PRIMARY,
            ),
        ),
        style = style,
    ) {
        if (!message.isNullOrBlank()) NgDialogBody(message, centered = centered)
    }
}
