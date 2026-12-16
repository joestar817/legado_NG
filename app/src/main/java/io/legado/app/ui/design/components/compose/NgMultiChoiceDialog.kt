package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R

internal data class NgMultiChoiceOption<T : Any>(
    val value: T,
    val label: String,
    val checked: Boolean,
    val summary: String? = null,
)

/** 普通多选设置。页面持有选中值，无确认操作时由页面在关闭时处理已选内容。 */
@Composable
internal fun <T : Any> NgMultiChoiceDialog(
    title: String,
    options: List<NgMultiChoiceOption<T>>,
    onDismiss: () -> Unit,
    onCheckedChange: (T, Boolean) -> Unit,
    onConfirm: (() -> Unit)? = null,
    confirmEnabled: Boolean = true,
) {
    NgActionDialogWindow(onDismiss = onDismiss) {
        val style = ngActionDialogStyle()
        val rows: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(choiceRowGap)) {
                options.forEach { option ->
                    key(option.value) {
                        NgChoiceDialogRow(
                            label = option.label,
                            summary = option.summary,
                            selected = option.checked,
                            style = style,
                            multiSelect = true,
                            onClick = { onCheckedChange(option.value, !option.checked) },
                        )
                    }
                }
            }
        }
        if (onConfirm != null) {
            NgActionDialogContent(
                title = title,
                cancelText = stringResource(R.string.cancel),
                confirmText = stringResource(R.string.ok),
                onCancel = onDismiss,
                onConfirm = onConfirm,
                cancelEnabled = true,
                confirmEnabled = confirmEnabled,
                style = style,
            ) {
                rows(Modifier)
            }
        } else {
            NgActionDialogSurface(style = style) {
                NgActionDialogTitle(title)
                rows(
                    Modifier.fillMaxWidth().padding(top = 16.dp)
                        .heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                )
            }
        }
    }
}
