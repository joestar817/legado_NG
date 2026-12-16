package io.legado.app.ui.main.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import io.legado.app.help.home.HomeWidgetSkinImport
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NgActionDialogWindow
import io.legado.app.ui.design.components.compose.NgDialogBody
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgPanelAction

@Composable
internal fun HomeWidgetSkinImportDialog(draft: HomeWidgetSkinImport, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val replacing = draft.previous != null
    NgActionDialogWindow(onDismiss = onDismiss) {
        NgDialogPanel(
            title = if (replacing) "替换皮肤" else "导入皮肤",
            actions = listOf(
                NgPanelAction("取消", onDismiss),
                NgPanelAction(if (replacing) "替换" else "导入", onConfirm, variant = NgButtonVariant.PRIMARY),
            ),
        ) {
            NgDialogBody(draft.prepared.record.name)
            draft.preview?.let { bitmap ->
                Image(
                    remember(bitmap) { bitmap.asImageBitmap() }, contentDescription = null,
                    modifier = Modifier.padding(top = 12.dp).fillMaxWidth().height(172.dp),
                    contentScale = ContentScale.Fit,
                )
            }
        }
    }
}
