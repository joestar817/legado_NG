package io.legado.app.ui.design.components.compose

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.design.theme.NgTheme

/** 编辑表单用固定的标题和操作区。已有顶栏保存的源变量不另加底部按钮。 */
@Composable
internal fun NgCompactEditorDialog(
    title: String,
    actions: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    style: NgGlassStyle? = null,
    leadingTool: (@Composable () -> Unit)? = null,
    trailingTools: (@Composable RowScope.() -> Unit)? = null,
    loading: Boolean = false,
    onOutsideTap: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val panel: @Composable () -> Unit = {
        BoxWithConstraints {
            // 横屏键盘弹出后可能仅剩 188dp。连续压缩留白，给标签和首行输入保留约 60dp。
            val compact = if (actions == null) 0f else ((220.dp - maxHeight) / 32.dp).coerceIn(0f, 1f)
            val bottom = if (actions == null) 20.dp else lerp(16.dp, 12.dp, compact)
            NgActionDialogSurface(
                modifier = modifier.padding(vertical = lerp(12.dp, 4.dp, compact)),
                style = style,
                contentPadding = PaddingValues(bottom = bottom),
            ) {
                EditorHeader(title, leadingTool, trailingTools)
                val body = Modifier.fillMaxWidth().weight(1f, fill = false)
                if (loading) {
                    Box(body.height(220.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                    }
                } else {
                    EditorFields(body, content)
                }
                if (actions != null) {
                    val gap = lerp(18.dp, 6.dp, compact)
                    Box(Modifier.fillMaxWidth().padding(start = 20.dp, top = gap, end = 20.dp)) {
                        actions()
                    }
                }
            }
        }
    }
    if (AppConfig.isEInkMode) {
        panel()
    } else {
        NgStablePanelHost(Alignment.Center, onOutsideTap, panel)
    }
}

/** 按第一次排版的完整字段收口。编辑中行数变化不重算分页，也不回收滚出屏幕的原生输入框。 */
@Composable
private fun EditorFields(modifier: Modifier, content: @Composable () -> Unit) {
    val scroll = rememberScrollState()
    BoxWithConstraints(modifier.heightIn(max = 520.dp)) {
        val limit = constraints.maxHeight
        val viewport = rememberNgStableDialogViewport(maxWidth)
        Layout(
            modifier = Modifier
                .fillMaxWidth()
                .editorScrollbar(scroll, Color(NgTheme.colors.onSurface).copy(alpha = 0.32f))
                .ngStableDialogViewport(viewport, maxHeight)
                .verticalScroll(scroll)
                .padding(horizontal = 20.dp),
            content = content,
        ) { fields, bounds ->
            val gap = 8.dp.roundToPx()
            val rows = fields.map { it.measure(bounds.copy(minWidth = 0)) }
            val height = rows.sumOf { it.height } + gap * (rows.size - 1).coerceAtLeast(0)
            val initial = if (viewport.isInitialized) maxHeight else completeFieldHeight(rows, limit, gap).toDp()
            val page = viewport.resolve(initial, maxHeight).roundToPx()
            if (rows.isNotEmpty()) viewport.capture(page.toDp())
            // 滚到末尾时对齐首个完整字段，避免在标题下露出半截圆框。
            val tail = if (height > page) page - completeFieldHeight(rows.asReversed(), page, gap) else 0
            layout(bounds.maxWidth, height + tail) {
                var y = 0
                for (row in rows) {
                    row.placeRelative(0, y)
                    y += row.height + gap
                }
            }
        }
    }
}

private fun completeFieldHeight(rows: List<Placeable>, limit: Int, gap: Int): Int {
    var used = 0
    for (row in rows) {
        val end = used + (if (used > 0) gap else 0) + row.height
        // 大段文本即使超过一屏也留足编辑空间。
        if (end > limit) return if (used > limit / 2) used else limit
        used = end
    }
    return limit
}

/** 标题以窗口为中心。长标题、窄屏或大字无法共处一行时，工具整体下移。 */
@Composable
private fun EditorHeader(
    title: String,
    leading: (@Composable () -> Unit)?,
    trailing: (@Composable RowScope.() -> Unit)?,
) {
    Layout(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
        content = {
            Box { NgActionDialogTitle(title) }
            Box { leading?.invoke() }
            Row { trailing?.invoke(this) }
        },
    ) { (titleBox, startBox, endBox), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val start = startBox.measure(loose)
        val end = endBox.measure(loose)
        val width = constraints.maxWidth
        val side = maxOf(start.width, end.width)
        val toolsHeight = maxOf(start.height, end.height)
        val stacked = side > 0 &&
            titleBox.maxIntrinsicWidth(Constraints.Infinity) + (side + 4.dp.roundToPx()) * 2 > width
        val inset = if (stacked || side == 0) 10.dp.roundToPx() else side + 4.dp.roundToPx()
        val heading = titleBox.measure(loose.copy(maxWidth = (width - 2 * inset).coerceAtLeast(0)))
        val top = if (stacked) 11.dp.roundToPx() else 13.dp.roundToPx()
        val rowHeight = if (stacked) heading.height + 3.dp.roundToPx() + toolsHeight
            else maxOf(36.dp.roundToPx(), heading.height, toolsHeight)
        val height = constraints.constrainHeight(top + rowHeight + 11.dp.roundToPx())
        layout(width, height) {
            val titleY = if (stacked) top else top + (rowHeight - heading.height) / 2
            val toolsY = if (stacked) top + rowHeight - toolsHeight else top + (rowHeight - toolsHeight) / 2
            heading.placeRelative((width - heading.width) / 2, titleY)
            start.placeRelative(0, toolsY)
            end.placeRelative(width - end.width, toolsY)
        }
    }
}

@Composable
internal fun NgEditorTool(
    @DrawableRes icon: Int,
    @StringRes description: Int,
    size: Dp = 20.dp,
    enabled: Boolean = true,
    tint: Color = Color(NgTheme.colors.onSurface),
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier.size(36.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = stringResource(description),
            modifier = Modifier.size(size),
            tint = if (enabled) tint else tint.copy(alpha = 0.38f),
        )
    }
}

@Composable
internal fun RowScope.NgEditorClipboardTools(
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    enabled: Boolean = true,
) {
    NgEditorTool(R.drawable.ic_copy, R.string.copy_rule, enabled = enabled, onClick = onCopy)
    NgEditorTool(R.drawable.ic_paste, R.string.paste_rule, 16.dp, enabled, onClick = onPaste)
}

@Composable
internal fun NgEditorSaveActions(
    onCancel: () -> Unit,
    onSave: () -> Unit,
    saveEnabled: Boolean = true,
    onTest: (() -> Unit)? = null,
    testEnabled: Boolean = true,
) {
    val height = with(LocalDensity.current) { maxOf(36.dp, 17.sp.toDp() + 19.dp) }
    NgActionDialogButtons(
        onCancel = onCancel,
        onConfirm = onSave,
        confirmText = stringResource(R.string.save),
        confirmEnabled = saveEnabled,
        buttonHeight = height,
        leadingAction = if (onTest == null) null else {
            {
                NgDialogSecondaryButton(
                    text = stringResource(R.string.test),
                    onClick = onTest,
                    enabled = testEnabled,
                    modifier = Modifier.weight(1f),
                    buttonHeight = height,
                )
            }
        },
    )
}

private fun Modifier.editorScrollbar(state: ScrollState, color: Color) = drawWithContent {
    drawContent()
    if (state.maxValue <= 0 || state.maxValue == Int.MAX_VALUE || size.height == 0f) return@drawWithContent
    val thumb = (size.height * size.height / (state.maxValue + size.height))
        .coerceAtLeast(18.dp.toPx()).coerceAtMost(size.height)
    drawRoundRect(
        color = color,
        topLeft = Offset(size.width - 9.dp.toPx(), (size.height - thumb) * state.value / state.maxValue),
        size = Size(2.dp.toPx(), thumb),
        cornerRadius = CornerRadius(1.dp.toPx()),
    )
}
