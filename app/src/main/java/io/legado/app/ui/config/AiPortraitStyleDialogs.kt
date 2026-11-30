package io.legado.app.ui.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.legado.app.R
import io.legado.app.help.ai.PortraitStyle
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.NgDialogVariant
import io.legado.app.ui.design.components.compose.NgCompactEditorDialog
import io.legado.app.ui.design.components.compose.NgDialog
import io.legado.app.ui.design.components.compose.NgDialogTextActionButton
import io.legado.app.ui.design.components.compose.NgFormActionButton
import io.legado.app.ui.design.components.compose.NgFormActionButtonAppearance
import io.legado.app.ui.design.components.compose.NgFormField
import io.legado.app.ui.design.components.compose.NgFormFieldVariant
import io.legado.app.ui.design.components.compose.NgFormMultilineField
import io.legado.app.ui.design.components.compose.NgFormMultilineFieldVariant
import io.legado.app.ui.design.theme.NgTheme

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
            usePlatformDefaultWidth = false,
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
            modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 520.dp),
            titleFontSize = 20.sp,
            titleLineHeight = 24.sp,
            titleAction = {},
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 350.dp)
                    .padding(start = 4.dp, top = 12.dp, end = 4.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column {
                    Text(
                        text = nameLabel,
                        color = Color(NgTheme.colors.primary),
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                    )
                    NgFormField(
                        label = nameLabel,
                        value = name,
                        onValueChange = { name = it },
                        variant = NgFormFieldVariant.DIALOG_UNDERLINE,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    )
                }
                NgFormMultilineField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = stringResource(if (sceneStyle) R.string.ai_scene_style_description else R.string.ai_portrait_style_prompt),
                    variant = NgFormMultilineFieldVariant.DIALOG_UNDERLINE,
                    minHeight = 100.dp,
                    maxHeight = 220.dp,
                    minLines = 4,
                    maxLines = 8,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NgFormActionButton(
                    text = stringResource(R.string.cancel),
                    onClick = onCancel,
                    appearance = NgFormActionButtonAppearance.DIALOG,
                )
                NgFormActionButton(
                    text = stringResource(R.string.save),
                    onClick = { onSave(name, prompt) },
                    enabled = name.isNotBlank() && prompt.isNotBlank(),
                    variant = NgButtonVariant.PRIMARY,
                    appearance = NgFormActionButtonAppearance.DIALOG,
                )
            }
        }
    }
}

@Composable
internal fun AiPortraitStyleDeleteDialog(
    styleName: String?,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        NgDialog(
            title = stringResource(R.string.delete),
            modifier = Modifier.padding(horizontal = 18.dp).widthIn(max = 520.dp),
            variant = NgDialogVariant.CLASSIC_CONFIRMATION,
            actions = {
                NgDialogTextActionButton(
                    text = stringResource(R.string.cancel),
                    onClick = onCancel,
                    secondary = true,
                )
                NgDialogTextActionButton(
                    text = stringResource(R.string.delete),
                    onClick = onConfirm,
                    danger = true,
                )
            },
        ) {
            Text(
                text = if (styleName != null) {
                    stringResource(R.string.ai_portrait_style_delete_message, styleName)
                } else {
                    stringResource(R.string.ai_portrait_style_delete_selection_message)
                },
                color = Color(NgTheme.colors.onSurface),
                fontSize = 15.sp,
            )
        }
    }
}
