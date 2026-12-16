package io.legado.app.ui.association

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgInputDialogContent
import io.legado.app.ui.design.theme.NgTheme

/** 三种规则共用带历史的输入窗。记录的增删、持久化和提交顺序仍归各自的宿主。 */
@Composable
internal fun RuleOnlineImportDialogContent(
    history: List<String>,
    onDeleteHistory: (String) -> Unit,
    onCancel: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by rememberSaveable { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val filteredHistory = history.filter {
        value.isBlank() || it.contains(value, ignoreCase = true)
    }
    NgInputDialogContent(
        title = stringResource(R.string.import_on_line),
        value = value,
        onValueChange = {
            value = it
            expanded = true
        },
        placeholder = "url",
        fieldModifier = Modifier.onFocusChanged {
            focused = it.isFocused
            if (it.isFocused) expanded = true
        },
        autoFocus = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onConfirm(value) }),
        onCancel = onCancel,
        onConfirm = { onConfirm(value) },
    ) {
        DropdownMenu(
            expanded = expanded && focused && filteredHistory.isNotEmpty(),
            onDismissRequest = { expanded = false },
            modifier = Modifier.fillMaxWidth(),
            properties = PopupProperties(focusable = false),
        ) {
            filteredHistory.forEach { url ->
                DropdownMenuItem(
                    text = {
                        Text(text = url, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    onClick = {
                        value = url
                        expanded = false
                    },
                    trailingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_book_info_delete),
                            contentDescription = stringResource(R.string.delete),
                            tint = Color(NgTheme.colors.onSurfaceVariant),
                            modifier = Modifier
                                .size(36.dp)
                                .clickable { onDeleteHistory(url) }
                                .padding(8.dp),
                        )
                    },
                )
            }
        }
    }
}
