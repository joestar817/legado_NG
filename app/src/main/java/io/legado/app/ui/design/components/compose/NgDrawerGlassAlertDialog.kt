package io.legado.app.ui.design.components.compose

import android.os.Build
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import io.legado.app.help.config.NgThemeDrawerProfile
import io.legado.app.help.config.NgVisualSystem
import io.legado.app.ui.design.theme.NgTheme

/** 上下文统计沿用抽屉的背景取样，排版和底部操作与普通确认窗一致。 */
@Composable
internal fun NgDrawerGlassAlertDialog(
    onDismissRequest: () -> Unit,
    title: String,
    actions: List<NgPanelAction>,
    content: @Composable ColumnScope.() -> Unit,
) {
    val profile = rememberNgDrawerThemeProfile()
    val backdrop = if (
        profile?.source == NgThemeDrawerProfile.LIQUID_GLASS &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        !NgTheme.snapshot.isEInk
    ) {
        LocalView.current.rootView.findNgDrawerBackdropSource()
    } else null
    NgActionDialogWindow(onDismiss = onDismissRequest) {
        if (backdrop == null) {
            NgDialogPanel(title = title, actions = actions, content = content)
        } else {
            NgVisualSurface(
                modifier = Modifier.fillMaxWidth(),
                role = NgMaterialRole.OVERLAY,
                cornerRadius = 24.dp,
                shape = RoundedCornerShape(24.dp),
                style = NgDrawerDefaults.style(NgDrawerDefaults.rememberAppearance()),
                contentPadding = PaddingValues(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 16.dp),
                liquidBackdrop = null,
                viewBackdropSource = backdrop,
                visualSystemOverride = NgVisualSystem.LIQUID_GLASS,
            ) {
                NgPanelContent(title, actions, content = content)
            }
        }
    }
}
