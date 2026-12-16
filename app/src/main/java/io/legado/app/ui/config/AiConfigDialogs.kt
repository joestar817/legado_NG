package io.legado.app.ui.config

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NgDialogBody
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgMessageContent
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.theme.NgTheme

@Composable
internal fun AiClassicDialogContent(
    title: String,
    message: String,
    cancelText: String?,
    confirmText: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    NgMessageContent(
        title = title,
        message = message,
        confirmText = confirmText,
        onConfirm = onConfirm,
        cancelText = cancelText,
        onCancel = onCancel,
        centered = cancelText != null,
    )
}

@Composable
internal fun AiMemoryDialogContent(
    title: String,
    summary: String,
    countLabel: String,
    countValue: String,
    sizeLabel: String,
    sizeValue: String,
    clearEnabled: Boolean,
    cancelText: String,
    clearText: String,
    onCancel: () -> Unit,
    onClear: () -> Unit,
) {
    NgDialogPanel(
        title = title,
        actions = listOf(
            NgPanelAction(cancelText, onCancel),
            NgPanelAction(clearText, onClear, clearEnabled, NgButtonVariant.PRIMARY),
        ),
    ) {
        NgDialogBody(summary, centered = false, modifier = Modifier.padding(bottom = 8.dp))
        AiMemoryStatRow(countLabel, countValue)
        AiMemoryStatRow(sizeLabel, sizeValue)
    }
}

@Composable
private fun AiMemoryStatRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            color = androidx.compose.ui.graphics.Color(NgTheme.colors.onSurfaceVariant),
            fontSize = 15.sp,
            lineHeight = 19.sp,
            letterSpacing = 0.sp,
        )
        Text(
            text = value,
            color = androidx.compose.ui.graphics.Color(NgTheme.colors.onSurface),
            fontSize = 15.sp,
            lineHeight = 19.sp,
            letterSpacing = 0.sp,
            fontWeight = FontWeight.Normal,
        )
    }
}
