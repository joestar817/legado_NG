package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.design.theme.NgColorMath
import io.legado.app.ui.design.theme.NgTheme

internal val choiceRowHeight = 48.dp
internal val choiceRowGap = 4.dp

/** 单选在行尾标记当前项，多选在行首保留复选框。两种选项使用同一套文字和选中配色。 */
@Composable
internal fun NgChoiceDialogRow(
    label: String,
    summary: String?,
    selected: Boolean,
    multiSelect: Boolean,
    style: NgGlassStyle,
    onClick: () -> Unit,
) {
    NgChoiceDialogItem(
        selected = selected,
        style = style,
        onClick = onClick,
        multiSelect = multiSelect,
        hasSummary = !summary.isNullOrEmpty(),
    ) { labelColor ->
        NgDialogRowText(label, summary, labelColor, style.contentColor.copy(alpha = 0.76f))
    }
}

/** 动作和选择共用文字排版，点击语义和选中标记由各自的行提供。 */
@Composable
internal fun RowScope.NgDialogRowText(
    label: String,
    summary: String?,
    labelColor: Color,
    summaryColor: Color,
) {
    Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = label,
            color = labelColor,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.Normal,
        )
        if (!summary.isNullOrEmpty()) {
            Text(
                text = summary,
                color = summaryColor,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Normal,
                style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading),
            )
        }
    }
}

/** 文件名、源注释和编辑按钮可自行排布，复用同一选择区域、标记和选中色。 */
@Composable
internal fun NgChoiceDialogItem(
    selected: Boolean,
    style: NgGlassStyle,
    onClick: () -> Unit,
    multiSelect: Boolean = true,
    enabled: Boolean = true,
    hasSummary: Boolean = false,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable RowScope.(Color) -> Unit,
) {
    val selectedBackground = ngChoiceSelectedBackground()
    val labelColor = if (selected) ngChoiceSelectedColor(style, selectedBackground) else style.contentColor
    Row(
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = if (hasSummary) 64.dp else choiceRowHeight)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) selectedBackground else Color.Transparent)
            .then(
                if (multiSelect) {
                    Modifier.toggleable(value = selected, enabled = enabled, role = Role.Checkbox) { onClick() }
                } else {
                    Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
                }
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = verticalAlignment,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (multiSelect) {
            // 整行处理切换，复选框只绘制状态，避免重复点击和两个无障碍焦点。
            NgCheckbox(
                checked = selected,
                enabled = enabled,
                onCheckedChange = null,
                modifier = Modifier.size(24.dp),
                variant = NgCheckboxVariant.COMPACT,
            )
        }
        content(labelColor)
        if (!multiSelect) {
            if (selected) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = labelColor,
                )
            } else {
                Spacer(Modifier.size(24.dp))
            }
        }
    }
}

@Composable
internal fun ngChoiceSelectedBackground(): Color = Color(NgTheme.colors.primary)
    .copy(alpha = if (NgTheme.snapshot.isDark) 0.18f else 0.13f)

// 主题辅助色可能与浅色选中底同色。保留主色色相，并以实际玻璃底色检查可读性。
@Composable
internal fun ngChoiceSelectedColor(style: NgGlassStyle, background: Color): Color {
    val colors = NgTheme.colors
    return Color(
        NgColorMath.readableContentColor(
            background = background.compositeOver(style.containerBottom).toArgb(),
            preferred = NgColorMath.blend(colors.primary, style.contentColor.toArgb(), 0.45f),
        )
    )
}
