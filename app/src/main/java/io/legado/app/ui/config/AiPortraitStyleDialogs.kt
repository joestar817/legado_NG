package io.legado.app.ui.config

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.legado.app.R
import io.legado.app.help.ai.PortraitStyle
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgCompactEditorDialog
import io.legado.app.ui.design.components.compose.NgCompactEditorTextField
import io.legado.app.ui.design.components.compose.NgConfirmationDialog
import io.legado.app.ui.design.components.compose.NgEditorSaveActions

@Composable
internal fun AiPortraitStyleEditDialog(
    style: PortraitStyle?,
    onCancel: () -> Unit,
    onSave: (String, String) -> Unit,
    sceneStyle: Boolean = false,
    copyTemplate: Boolean = false,
) {
    val originalName = style?.name.orEmpty()
    val initialName = if (copyTemplate) stringResource(R.string.ai_scene_style_copy_name, originalName) else originalName
    var name by rememberSaveable(style?.id) { mutableStateOf(initialName) }
    var prompt by rememberSaveable(style?.id) { mutableStateOf(style?.prompt.orEmpty()) }
    val nameLabel = stringResource(if (sceneStyle) R.string.ai_scene_style_label else R.string.name)
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = !AppConfig.isEInkMode,
            decorFitsSystemWindows = AppConfig.isEInkMode,
        ),
    ) {
        NgCompactEditorDialog(
            title = stringResource(
                when {
                    copyTemplate -> R.string.ai_scene_style_copy
                    style == null -> R.string.ai_portrait_style_add
                    else -> R.string.ai_portrait_style_edit
                },
            ),
            modifier = Modifier.padding(horizontal = NG_ACTION_DIALOG_MARGIN_DP.dp).widthIn(max = 520.dp),
            actions = {
                NgEditorSaveActions(
                    onCancel = onCancel,
                    onSave = { onSave(name, prompt) },
                    saveEnabled = name.isNotBlank() && prompt.isNotBlank(),
                )
            },
        ) {
            NgCompactEditorTextField(
                label = nameLabel,
                value = name,
                onValueChange = { name = it },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
            NgCompactEditorTextField(
                label = stringResource(if (sceneStyle) R.string.ai_scene_style_description else R.string.ai_portrait_style_prompt),
                value = prompt,
                onValueChange = { prompt = it },
                minLines = 4,
                maxLines = 8,
            )
        }
    }
}

@Composable
internal fun AiPortraitStyleDeleteDialog(
    styleName: String?,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    NgConfirmationDialog(
        title = stringResource(R.string.ng_delete_style),
        message = if (styleName != null) {
            stringResource(R.string.ai_portrait_style_delete_message, styleName)
        } else {
            stringResource(R.string.ai_portrait_style_delete_selection_message)
        },
        confirmText = stringResource(R.string.delete),
        onDismiss = onCancel,
        onConfirm = onConfirm,
    )
}
