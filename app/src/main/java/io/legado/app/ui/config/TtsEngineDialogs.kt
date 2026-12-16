package io.legado.app.ui.config

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NgActionListContent
import io.legado.app.ui.design.components.compose.NgActionListRow
import io.legado.app.ui.design.components.compose.NgDialogBody
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgInputDialogContent
import io.legado.app.ui.design.components.compose.NgMessageContent
import io.legado.app.ui.design.components.compose.NgPanelAction

@Composable
internal fun TtsImportUrlDialogContent(
    initialValue: String,
    onCancel: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initialValue) }
    NgInputDialogContent(
        title = stringResource(R.string.import_on_line),
        value = value,
        onValueChange = { value = it },
        placeholder = stringResource(R.string.tts_engine_url_hint),
        cancelText = stringResource(android.R.string.cancel),
        confirmText = stringResource(android.R.string.ok),
        onCancel = onCancel,
        onConfirm = { onConfirm(value) },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Done,
        ),
    )
}

@Composable
internal fun TtsImportConflictDialogContent(
    message: String,
    canOverwrite: Boolean,
    onKeepBoth: () -> Unit,
    onOverwrite: () -> Unit,
) {
    NgDialogPanel(
        title = stringResource(R.string.tts_engine_import_conflict_title),
        actions = buildList {
            add(NgPanelAction(stringResource(R.string.tts_engine_import_keep_both), onKeepBoth))
            if (canOverwrite) {
                add(NgPanelAction(stringResource(R.string.tts_engine_import_overwrite), onOverwrite, variant = NgButtonVariant.PRIMARY))
            }
        },
    ) {
        NgDialogBody(message)
    }
}

@Composable
internal fun TtsInformationDialogContent(
    title: String,
    message: String,
    onDismiss: () -> Unit,
) {
    NgMessageContent(
        title = title,
        message = message,
        confirmText = stringResource(android.R.string.ok),
        onConfirm = onDismiss,
        centered = false,
    )
}

@Composable
internal fun TtsOfflineImportDialogContent(
    message: String,
    notice: String?,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    NgDialogPanel(
        title = "导入离线语音",
        actions = listOf(
            NgPanelAction(stringResource(android.R.string.cancel), onCancel),
            NgPanelAction("导入", onConfirm, variant = NgButtonVariant.PRIMARY),
        ),
    ) {
        NgDialogBody(message, centered = false)
        if (notice != null) {
            NgDialogBody(notice, Modifier.padding(top = 12.dp), centered = false)
        }
    }
}

@Composable
internal fun TtsPreviewStyleDialogContent(
    items: List<String>,
    onSelect: (Int) -> Unit,
) {
    NgActionListContent(title = "试听风格") {
        itemsIndexed(items, key = { index, item -> "$index:$item" }) { index, item ->
            NgActionListRow(item) { onSelect(index) }
        }
    }
}
