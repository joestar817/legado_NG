package io.legado.app.ui.book.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgCheckbox
import io.legado.app.ui.design.components.compose.NgConfirmationContent
import io.legado.app.ui.design.theme.NgTheme

/** 书架、详情和批量管理共用。是否记住勾选、移除哪些书由调用方决定。 */
@Composable
internal fun BookRemovalConfirmation(
    message: String,
    deleteOriginal: Boolean,
    onDeleteOriginalChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    NgConfirmationContent(
        title = stringResource(R.string.ng_remove_from_shelf),
        message = message,
        confirmText = stringResource(if (deleteOriginal) R.string.delete else R.string.ng_remove),
        onCancel = onDismiss,
        onConfirm = onConfirm,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .heightIn(min = 44.dp)
                .toggleable(
                    value = deleteOriginal,
                    role = Role.Checkbox,
                    onValueChange = onDeleteOriginalChange,
                ),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NgCheckbox(checked = deleteOriginal, onCheckedChange = null)
            Text(
                text = stringResource(R.string.delete_book_file),
                color = Color(NgTheme.colors.onSurface),
                fontSize = 15.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.Normal,
            )
        }
    }
}
