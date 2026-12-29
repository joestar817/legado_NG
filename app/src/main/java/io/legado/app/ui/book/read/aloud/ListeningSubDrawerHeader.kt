package io.legado.app.ui.book.read.aloud

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.config.NgThemeSheetActionButton
import io.legado.app.ui.design.components.compose.NgLongDrawerHeader
import io.legado.app.ui.design.components.compose.ngDrawerPrimaryTextColor
import io.legado.app.ui.design.theme.NgTheme

private val BackSurfaceSize = 30.dp

// 标题栏高度不同，扣掉圆底下方已有的留白，让圆底到首项的距离保持 14dp。
internal fun listeningSubDrawerBottomPadding(headerHeight: Dp): Dp =
    (14.dp - (headerHeight - BackSurfaceSize) / 2).coerceAtLeast(0.dp)

@Composable
internal fun ListeningSubDrawerHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    centeredTrailingContent: (@Composable () -> Unit)? = null,
) {
    NgLongDrawerHeader(
        title = title,
        centerTitle = true,
        modifier = modifier.padding(bottom = listeningSubDrawerBottomPadding(42.dp)),
        navigationContent = { ListeningSubDrawerBackButton(onBack) },
        centeredTrailingContent = centeredTrailingContent,
    )
}

@Composable
internal fun ListeningSubDrawerBackButton(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = stringResource(R.string.back),
    enabled: Boolean = true,
) {
    NgThemeSheetActionButton(
        onClick = onBack,
        contentDescription = contentDescription,
        modifier = modifier.semantics { role = Role.Button },
        enabled = enabled,
        touchSize = 40.dp,
        surfaceSize = BackSurfaceSize,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_chevron_left_search),
            contentDescription = null,
            modifier = Modifier.size(20.dp).alpha(if (enabled) 1f else .38f),
            tint = ngDrawerPrimaryTextColor(Color(NgTheme.colors.onSurfaceVariant)),
        )
    }
}
