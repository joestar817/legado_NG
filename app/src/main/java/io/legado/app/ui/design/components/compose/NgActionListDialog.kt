package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.design.theme.NgTheme

/** 动作没有当前值。点行后的关闭和执行顺序由入口决定。 */
@Composable
internal fun NgActionListDialog(
    onDismiss: () -> Unit,
    title: String? = null,
    showCancel: Boolean = false,
    content: LazyListScope.() -> Unit,
) {
    NgActionDialogWindow(onDismiss = onDismiss) {
        NgActionListContent(
            title = title,
            onCancel = if (showCancel) onDismiss else null,
            content = content,
        )
    }
}

/** 已有 ComponentDialog 的入口只使用内容。列表单独滚动，标题与取消按钮保持可见。 */
@Composable
internal fun NgActionListContent(
    title: String? = null,
    onCancel: (() -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    NgActionDialogSurface(
        contentPadding = PaddingValues(
            start = 20.dp, end = 20.dp, top = if (title == null) 16.dp else 20.dp, bottom = 16.dp,
        ),
    ) {
        if (title != null) {
            NgActionDialogTitle(title)
            Spacer(Modifier.height(16.dp))
        }
        NgChoiceDialogList(
            maxRows = 8,
            modifier = Modifier.weight(1f, fill = false),
            content = content,
        )
        if (onCancel != null) {
            Spacer(Modifier.height(18.dp))
            NgDialogSecondaryButton(
                text = stringResource(R.string.cancel),
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun NgActionListRow(
    label: String,
    summary: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val color = Color(if (danger) NgTheme.colors.error else NgTheme.colors.onSurface)
    val divider = Color(NgTheme.colors.onSurface).copy(alpha = 0.12f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (summary.isNullOrEmpty()) choiceRowHeight else 64.dp)
            .drawBehind {
                // 分隔线位于两行间的留白中。首行上方由列表自身裁切。
                val inset = 12.dp.toPx()
                val y = -choiceRowGap.toPx() / 2
                drawLine(divider, Offset(inset, y), Offset(size.width - inset, y), 0.6.dp.toPx())
            }
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.5f)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp), tint = color)
        }
        NgDialogRowText(label, summary, color, color.copy(alpha = 0.76f))
    }
}
