package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal enum class NgCheckboxVariant(val diameter: Dp) {
    STANDARD(20.dp),
    COMPACT(17.dp),
    // 与书源列表使用同尺寸标记，保留规则列表原有的 48dp 点击与滑选区域。
    RULE_LIST(17.dp),
}

/** 整行已处理切换时传入 null，只绘制标记，不添加第二个点击或读屏焦点。 */
@Composable
internal fun NgCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    variant: NgCheckboxVariant = NgCheckboxVariant.STANDARD,
) {
    val target = when {
        variant == NgCheckboxVariant.COMPACT -> modifier.size(32.dp)
        onCheckedChange != null -> modifier.minimumInteractiveComponentSize()
        else -> modifier
    }
    val interactive = if (onCheckedChange == null) target else target.toggleable(
        value = checked,
        enabled = enabled,
        role = Role.Checkbox,
        interactionSource = null,
        indication = ripple(bounded = false, radius = 24.dp),
        onValueChange = onCheckedChange,
    )
    NgCircularSelectionIndicator(
        state = ToggleableState(checked),
        modifier = interactive.size(24.dp),
        enabled = enabled,
        diameter = variant.diameter,
    )
}
