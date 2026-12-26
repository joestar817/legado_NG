package io.legado.app.ui.book.group

import android.content.Context
import androidx.activity.ComponentDialog
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.help.book.summarizeBookGroups
import io.legado.app.ui.book.read.ReadDrawerStyle
import io.legado.app.ui.book.read.config.showReadComposeDialog
import io.legado.app.ui.book.read.readFloatingGlassStyle
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NgChoiceDialogList
import io.legado.app.ui.design.components.compose.NgChoiceDialogRow
import io.legado.app.ui.design.components.compose.NgDialogBody
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgFormNavigationRow
import io.legado.app.ui.design.components.compose.NgGlassStyle
import io.legado.app.ui.design.components.compose.NgMessageContent
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.components.compose.ngActionDialogStyle
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.design.theme.NgThemeSnapshot

internal fun showReadTrialShelfDialog(
    context: Context,
    prompt: TrialShelfPrompt,
    onAdded: (Book) -> Unit,
    onDiscard: () -> Unit,
    onDismiss: () -> Unit = {},
    confirmLabel: String = context.getString(R.string.ok),
    themeSnapshot: NgThemeSnapshot = ReadDrawerStyle.themeSnapshot(context),
): ComponentDialog = showReadComposeDialog(
    context = context,
    themeSnapshot = themeSnapshot,
    onDismiss = onDismiss,
) { dismiss ->
    TrialShelfContent(
        prompt = prompt,
        style = readFloatingGlassStyle(),
        confirmLabel = confirmLabel,
        onAdd = { selection ->
            dismiss()
            prompt.add(selection)?.let(onAdded)
        },
        onDiscard = {
            dismiss()
            if (prompt.currentBook() != null) onDiscard()
        },
    )
}

@Composable
internal fun TrialShelfContent(
    prompt: TrialShelfPrompt,
    onAdd: (Long) -> Unit,
    onDiscard: () -> Unit,
    confirmLabel: String = stringResource(R.string.ok),
    style: NgGlassStyle = ngActionDialogStyle(),
) {
    val groups = key(prompt) { prompt.groups.collectAsState(initial = null) }.value ?: return
    val title = stringResource(R.string.add_to_bookshelf)
    val message = stringResource(R.string.check_add_bookshelf, prompt.bookName)
    val no = stringResource(R.string.no)
    if (groups.options.isEmpty()) {
        NgMessageContent(
            title = title,
            message = message,
            confirmText = confirmLabel,
            onConfirm = { onAdd(0L) },
            cancelText = no,
            onCancel = onDiscard,
            style = style,
        )
        return
    }

    var draft by remember(prompt) { mutableLongStateOf(0L) }
    val selected = draft and groups.mask
    NgDialogPanel(
        title = title,
        style = style,
        scrollBody = false,
        actions = listOf(
            NgPanelAction(no, onDiscard),
            NgPanelAction(confirmLabel, { onAdd(selected) }, variant = NgButtonVariant.PRIMARY),
        ),
    ) {
        BoxWithConstraints {
            // 短屏时给折叠行和至少一个选项留位，过长的书名可单独滚动。
            val messageLimit = (maxHeight - 106.dp).coerceIn(24.dp, 84.dp)
            Column {
                NgDialogBody(
                    message,
                    Modifier.heightIn(max = messageLimit).verticalScroll(rememberScrollState()),
                )
                Spacer(Modifier.height(10.dp))
                TrialShelfGroupPicker(groups, selected, style) { id ->
                    draft = (draft and groups.mask) xor id
                }
            }
        }
    }
}

@Composable
private fun TrialShelfGroupPicker(
    groups: TrialShelfGroups,
    selected: Long,
    style: NgGlassStyle,
    onToggle: (Long) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val summary = remember(groups, selected) { summarizeBookGroups(groups.options, selected) }
    val warnHidden = !expanded && selected == 0L && groups.ungroupedHidden
    val name = summary.singleName
    val value = when {
        !expanded && !name.isNullOrBlank() && name.length <= 8 -> name
        summary.count > 0 -> stringResource(R.string.shelf_groups_selected, summary.count)
        expanded -> stringResource(R.string.shelf_select_multiple)
        warnHidden -> stringResource(R.string.shelf_ungrouped_hidden)
        else -> stringResource(R.string.no_group)
    }
    val state = stringResource(if (expanded) R.string.ng_form_row_expanded else R.string.ng_form_row_collapsed)
    NgFormNavigationRow(
        title = stringResource(R.string.shelf_select_groups),
        value = value,
        valueColorOverride = when {
            warnHidden -> colorResource(R.color.ng_warning)
            selected != 0L -> Color(NgTheme.colors.primary)
            else -> null
        },
        onClick = { expanded = !expanded },
        arrowIcon = rememberVectorPainter(
            if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
        ),
        modifier = Modifier.clip(RoundedCornerShape(12.dp))
            .background(style.contentColor.copy(alpha = 0.06f))
            .semantics { stateDescription = "$value, $state" },
    )
    AnimatedVisibility(
        visible = expanded,
        enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
        exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
    ) {
        NgChoiceDialogList(maxRows = 5, state = listState, modifier = Modifier.padding(top = 6.dp)) {
            items(groups.options, key = { it.groupId }) { group ->
                NgChoiceDialogRow(
                    label = if (group.show) {
                        group.groupName
                    } else {
                        stringResource(R.string.shelf_hidden_group, group.groupName)
                    },
                    summary = null,
                    selected = selected and group.groupId != 0L,
                    multiSelect = true,
                    style = style,
                    onClick = { onToggle(group.groupId) },
                )
            }
        }
    }
}
