package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.design.theme.NgTheme

/** 编辑、删除是独立行尾操作。名称区可以是纯文本，也可以选择当前项。 */
@Composable
internal fun <T> NgManagedListDialogContent(
    title: String,
    entries: List<T>,
    key: (T) -> Any,
    emptyText: String,
    addDescription: String,
    onAdd: () -> Unit,
    onEdit: (T) -> Unit,
    onDelete: (T) -> Unit,
    actions: List<NgPanelAction>,
    label: @Composable (T) -> Unit,
) {
    NgActionDialogSurface(
        contentPadding = PaddingValues(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 16.dp),
    ) {
        NgChoiceDialogHeader(title) {
            NgIconButton(onClick = onAdd, modifier = Modifier.size(44.dp)) {
                Icon(painterResource(R.drawable.ic_add), addDescription, tint = Color(NgTheme.colors.onSurface))
            }
        }
        if (entries.isEmpty()) {
            NgDialogBody(emptyText, Modifier.padding(vertical = 20.dp))
        } else {
            NgChoiceDialogList(maxRows = 7, modifier = Modifier.weight(1f, fill = false)) {
                items(entries, key = key) { entry ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { label(entry) }
                        NgIconButton(onClick = { onEdit(entry) }, modifier = Modifier.size(44.dp)) {
                            Icon(
                                painter = painterResource(R.drawable.ic_edit),
                                contentDescription = stringResource(R.string.edit),
                                modifier = Modifier.size(20.dp),
                                tint = Color(NgTheme.colors.onSurface),
                            )
                        }
                        NgIconButton(onClick = { onDelete(entry) }, modifier = Modifier.size(44.dp)) {
                            Icon(
                                painter = painterResource(R.drawable.ic_outline_delete),
                                contentDescription = stringResource(R.string.delete),
                                modifier = Modifier.size(20.dp),
                                tint = Color(NgTheme.colors.error),
                            )
                        }
                    }
                }
            }
        }
        NgPanelButtons(actions, Modifier.padding(start = 4.dp, end = 4.dp, top = 18.dp))
    }
}
