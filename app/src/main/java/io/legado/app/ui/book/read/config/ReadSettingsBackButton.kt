package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.book.character.readerCharacterHeaderAccentColor
import io.legado.app.ui.config.NgThemeSheetActionButton
import io.legado.app.ui.design.theme.NgTheme

@Composable
internal fun ReadSettingsBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    touchSize: Dp = 44.dp,
) {
    NgThemeSheetActionButton(
        onClick = onClick,
        contentDescription = stringResource(R.string.back),
        modifier = modifier.semantics { role = Role.Button },
        enabled = enabled,
        touchSize = touchSize,
        containerColor = if (NgTheme.snapshot.isDark) Color(NgTheme.colors.surfaceContainerHigh) else null,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_chevron_left_20),
            contentDescription = null,
            modifier = Modifier.size(20.dp).scale(
                scaleX = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f,
                scaleY = 1f,
            ),
            tint = if (enabled) readerCharacterHeaderAccentColor() else Color(NgTheme.colors.onSurface),
        )
    }
}
