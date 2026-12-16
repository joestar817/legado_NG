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
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgInputDialogContent

@Composable
internal fun AiSkillLinkImportDialogContent(
    onCancel: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var url by remember { mutableStateOf("") }
    val normalizedUrl = url.trim()
    val confirm = {
        if (normalizedUrl.isNotBlank()) {
            onConfirm(normalizedUrl)
        }
    }

    NgInputDialogContent(
        title = stringResource(R.string.import_on_line),
        value = url,
        onValueChange = { url = it },
        onCancel = onCancel,
        onConfirm = confirm,
        placeholder = "url",
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { confirm() }),
        autoFocus = true,
    )
}
