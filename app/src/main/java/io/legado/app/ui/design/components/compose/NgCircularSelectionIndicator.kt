package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.ui.design.theme.NgSolidButtonPalette
import io.legado.app.ui.design.theme.NgTheme

/** 圆形选择标记。交互与无障碍语义由调用方提供。 */
@Composable
internal fun NgCircularSelectionIndicator(
    state: ToggleableState,
    modifier: Modifier,
    enabled: Boolean = true,
    diameter: Dp = 20.dp,
    checkedColor: Color = Color.Unspecified,
) {
    val theme = NgTheme.snapshot
    val primary = theme.colors.primary
    val fill = if (checkedColor != Color.Unspecified) checkedColor else remember(primary, theme.isDark) {
        Color(NgSolidButtonPalette.resolveContainer(primary, Color.White.toArgb(), theme.isDark))
    }
    val indicator = if (state == ToggleableState.Off) {
        val outline = Color(theme.colors.onSurfaceVariant).copy(alpha = if (enabled) 0.62f else 0.28f)
        Modifier.border(1.dp, outline, CircleShape)
    } else {
        Modifier.background(if (enabled) fill else fill.copy(alpha = 0.38f), CircleShape)
    }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier.size(diameter).then(indicator),
            contentAlignment = Alignment.Center,
        ) {
            when (state) {
                ToggleableState.On -> Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    modifier = Modifier.size(diameter * 0.75f),
                    tint = Color.White,
                )
                ToggleableState.Indeterminate -> Box(
                    Modifier
                        .size(width = diameter * 0.45f, height = diameter * 0.075f)
                        .background(Color.White, CircleShape)
                )
                ToggleableState.Off -> Unit
            }
        }
    }
}
