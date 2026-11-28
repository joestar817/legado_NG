package io.legado.app.ui.association

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgClassicConfirmationDialog

/** 规则管理共用的书源管理同款紧凑删除确认。 */
@Composable
fun RuleDeleteConfirmDialog(
    itemName: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val message = stringResource(R.string.sure_del)
    NgClassicConfirmationDialog(
        message = if (itemName == null) message else "$message\n$itemName",
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}
