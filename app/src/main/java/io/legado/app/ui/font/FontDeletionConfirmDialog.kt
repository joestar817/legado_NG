package io.legado.app.ui.font

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.help.font.FontFileEntry
import io.legado.app.help.font.FontUsageReference
import io.legado.app.ui.book.read.readFloatingGlassStyle
import io.legado.app.ui.design.components.compose.NgConfirmationDialog
import io.legado.app.ui.design.components.compose.ngDeleteMessage

internal data class FontDeletionRequest(val file: FontFileEntry, val usages: List<FontUsageReference>)

internal enum class FontDeletionConfirmStyle { INTERFACE, READER }

@Composable
internal fun FontDeletionConfirmDialog(
    fileName: String,
    usages: List<FontUsageReference>,
    busy: Boolean,
    style: FontDeletionConfirmStyle = FontDeletionConfirmStyle.INTERFACE,
    onDismissRequest: () -> Unit,
    onConfirm: () -> Unit,
) {
    val inUse = usages.isNotEmpty()
    val message = if (inUse) {
        val separator = stringResource(R.string.font_delete_usage_separator)
        val locations = remember(usages, separator) {
            usages.joinToString(separator) { it.displayLocation }
        }
        stringResource(R.string.font_delete_switch_summary, locations)
    } else {
        LocalContext.current.ngDeleteMessage(fileName)
    }
    NgConfirmationDialog(
        title = stringResource(R.string.ng_delete_font),
        message = message,
        confirmText = stringResource(if (inUse) R.string.font_delete_and_switch else R.string.delete),
        enabled = !busy,
        dismissible = !busy,
        onDismiss = { if (!busy) onDismissRequest() },
        onConfirm = onConfirm,
        style = if (style == FontDeletionConfirmStyle.READER) readFloatingGlassStyle() else null,
    )
}
