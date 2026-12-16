package io.legado.app.ui.book.read.config

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.ui.book.read.readFloatingGlassStyle
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgInputDialogContent
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.theme.NgTheme

@Composable
internal fun ReadOfflineCacheDialogContent(
    title: String,
    startLabel: String,
    endLabel: String,
    start: String,
    end: String,
    cancelLabel: String,
    confirmLabel: String,
    onStartChanged: (String) -> Unit,
    onEndChanged: (String) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    NgDialogPanel(
        title = title,
        style = readFloatingGlassStyle(),
        actions = listOf(
            NgPanelAction(cancelLabel, onCancel),
            NgPanelAction(confirmLabel, onConfirm, variant = NgButtonVariant.PRIMARY),
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ReadDialogTextField(
                value = start,
                onValueChange = { value -> onStartChanged(value.filter(Char::isDigit).take(5)) },
                modifier = Modifier.weight(1f),
                label = startLabel,
                keyboardType = KeyboardType.Number,
            )
            ReadDialogTextField(
                value = end,
                onValueChange = { value -> onEndChanged(value.filter(Char::isDigit).take(5)) },
                modifier = Modifier.weight(1f),
                label = endLabel,
                keyboardType = KeyboardType.Number,
            )
        }
    }
}

@Composable
internal fun ReadCharsetDialogContent(
    title: String,
    value: String,
    hint: String,
    options: List<String>,
    cancelLabel: String,
    confirmLabel: String,
    onValueChanged: (String) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    NgInputDialogContent(
        title = title,
        value = value,
        onValueChange = onValueChanged,
        placeholder = hint,
        cancelText = cancelLabel,
        confirmText = confirmLabel,
        onCancel = onCancel,
        onConfirm = onConfirm,
        style = readFloatingGlassStyle(),
    ) {
        val filteredOptions = options.filter {
            value.isBlank() || it.contains(value, ignoreCase = true)
        }.take(6)
        if (filteredOptions.isNotEmpty() && filteredOptions.none { it.equals(value, true) }) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 168.dp)
                    .padding(top = 5.dp),
            ) {
                items(filteredOptions) { option ->
                    Text(
                        text = option,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { onValueChanged(option) }
                            .padding(horizontal = 11.dp, vertical = 8.dp),
                        color = Color(NgTheme.colors.onSurface),
                        fontSize = 14.sp,
                    )
                }
            }
        }
    }
}
