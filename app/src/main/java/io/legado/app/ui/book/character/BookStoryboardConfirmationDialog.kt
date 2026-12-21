package io.legado.app.ui.book.character

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgActionDialogWindow
import io.legado.app.ui.design.components.compose.NgConfirmationDialog
import io.legado.app.ui.design.components.compose.NgMessageContent

@Composable
internal fun BookStoryboardConfirmationDialog(
    title: String,
    message: String,
    destructive: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    if (destructive) {
        NgConfirmationDialog(
            title = title,
            message = message,
            confirmText = stringResource(R.string.delete),
            onDismiss = onDismiss,
            onConfirm = onConfirm,
        )
        return
    }
    NgActionDialogWindow(onDismiss = onDismiss) {
        NgMessageContent(
            title = title,
            message = message,
            confirmText = stringResource(R.string.yes),
            onConfirm = onConfirm,
            cancelText = stringResource(R.string.no),
            onCancel = onDismiss,
        )
    }
}
