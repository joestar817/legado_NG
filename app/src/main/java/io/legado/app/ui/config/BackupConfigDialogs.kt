package io.legado.app.ui.config

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgInputDialogContent
import io.legado.app.ui.design.components.compose.NgMultiChoiceDialog
import io.legado.app.ui.design.components.compose.NgMultiChoiceOption

internal sealed interface BackupConfigBusinessDialog {
    data class Ignore(val selected: List<Boolean>) : BackupConfigBusinessDialog
    data class RestoreFiles(val names: List<String>) : BackupConfigBusinessDialog
    data class RestoreError(val message: String) : BackupConfigBusinessDialog
}

@Composable
internal fun BackupConfigBusinessDialogHost(
    dialog: BackupConfigBusinessDialog?,
    ignoreTitles: List<String>,
    cancelText: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onIgnoreChanged: (Int, Boolean) -> Unit,
    onRestoreFileSelected: (String) -> Unit,
    onRestoreFromLocal: () -> Unit,
) {
    when (dialog) {
        is BackupConfigBusinessDialog.Ignore -> BackupIgnoreDialog(
            titles = ignoreTitles,
            selected = dialog.selected,
            onDismiss = onDismiss,
            onChanged = onIgnoreChanged,
        )

        is BackupConfigBusinessDialog.RestoreFiles -> ConfigChoiceDialog(
            title = stringResource(R.string.select_restore_file),
            options = dialog.names.map { ConfigChoiceOption(it, it) },
            onDismissRequest = onDismiss,
            onSelected = onRestoreFileSelected,
        )

        is BackupConfigBusinessDialog.RestoreError -> ConfigConfirmationDialog(
            title = stringResource(R.string.restore),
            message = dialog.message,
            cancelText = cancelText,
            confirmText = confirmText,
            onDismissRequest = onDismiss,
            onConfirm = onRestoreFromLocal,
        )

        null -> Unit
    }
}

@Composable
private fun BackupIgnoreDialog(
    titles: List<String>,
    selected: List<Boolean>,
    onDismiss: () -> Unit,
    onChanged: (Int, Boolean) -> Unit,
) {
    NgMultiChoiceDialog(
        title = stringResource(R.string.restore_ignore),
        options = titles.mapIndexed { index, title ->
            NgMultiChoiceOption(
                value = index,
                label = title,
                checked = selected.getOrElse(index) { false },
            )
        },
        onDismiss = onDismiss,
        onCheckedChange = onChanged,
    )
}

@Composable
internal fun BackupTextInputDialogContent(
    title: String,
    initialValue: String,
    placeholder: String,
    cancelText: String,
    confirmText: String,
    password: Boolean,
    message: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    onCancel: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    val confirm = { onConfirm(value) }
    NgInputDialogContent(
        title = title,
        value = value,
        onValueChange = { value = it },
        placeholder = placeholder,
        message = message,
        cancelText = cancelText,
        confirmText = confirmText,
        onCancel = onCancel,
        onConfirm = confirm,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { confirm() }),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        autoFocus = true,
    )
}
