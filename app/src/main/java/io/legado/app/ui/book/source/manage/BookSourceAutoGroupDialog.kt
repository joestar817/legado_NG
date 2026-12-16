package io.legado.app.ui.book.source.manage

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgMultiChoiceDialog
import io.legado.app.ui.design.components.compose.NgMultiChoiceOption

private data class AutoGroupRuleItem(
    val type: BookSourceAutoGroupRuleType,
    @param:StringRes val titleRes: Int,
    @param:StringRes val summaryRes: Int,
)

@Composable
internal fun BookSourceAutoGroupDialog(
    onDismiss: () -> Unit,
    onConfirm: (Set<BookSourceAutoGroupRuleType>) -> Unit,
) {
    val ruleItems = remember {
        listOf(
            AutoGroupRuleItem(
                type = BookSourceAutoGroupRuleType.SOURCE_CATEGORY,
                titleRes = R.string.auto_group_source_category,
                summaryRes = R.string.auto_group_source_category_summary,
            ),
            AutoGroupRuleItem(
                type = BookSourceAutoGroupRuleType.DEBUG_FEATURES,
                titleRes = R.string.auto_group_debug_features,
                summaryRes = R.string.auto_group_debug_features_summary,
            ),
            AutoGroupRuleItem(
                type = BookSourceAutoGroupRuleType.URL_CATEGORY,
                titleRes = R.string.auto_group_url_category,
                summaryRes = R.string.auto_group_url_category_summary,
            ),
        )
    }
    var selectedRuleTypes by remember {
        mutableStateOf<Set<BookSourceAutoGroupRuleType>>(
            setOf(BookSourceAutoGroupRuleType.SOURCE_CATEGORY)
        )
    }

    fun toggle(type: BookSourceAutoGroupRuleType) {
        selectedRuleTypes = selectedRuleTypes.toMutableSet().apply {
            if (!add(type)) remove(type)
        }
    }

    NgMultiChoiceDialog(
        title = stringResource(R.string.auto_group),
        options = ruleItems.map { item ->
            NgMultiChoiceOption(
                value = item.type,
                label = stringResource(item.titleRes),
                checked = item.type in selectedRuleTypes,
                summary = stringResource(item.summaryRes),
            )
        },
        onDismiss = onDismiss,
        onCheckedChange = { type, _ -> toggle(type) },
        onConfirm = { onConfirm(selectedRuleTypes) },
        confirmEnabled = selectedRuleTypes.isNotEmpty(),
    )
}
