package io.legado.app.ui.association

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgConfirmationDialog
import io.legado.app.ui.design.components.compose.ngDeleteMessage

@Composable
fun RuleDeleteConfirmDialog(
    itemName: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    count: Int = 1,
    groupName: String? = null,
) {
    NgConfirmationDialog(
        title = stringResource(R.string.ng_delete_rule),
        message = when {
            !groupName.isNullOrBlank() -> stringResource(R.string.ng_delete_rule_group, groupName, count)
            !itemName.isNullOrBlank() -> LocalContext.current.ngDeleteMessage(itemName)
            else -> stringResource(R.string.ng_delete_rules, count)
        },
        confirmText = stringResource(R.string.delete),
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}
