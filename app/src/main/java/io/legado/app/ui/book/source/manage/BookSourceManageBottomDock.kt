package io.legado.app.ui.book.source.manage

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgExpandableActionMenu
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuItem
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuWidthVariant
import io.legado.app.ui.design.components.compose.NgGlassDefaults
import io.legado.app.ui.design.components.compose.NgGlassSurface
import io.legado.app.ui.design.components.compose.NgManagementSelectionRow
import io.legado.app.ui.design.components.compose.NgMaterialRole
import io.legado.app.ui.design.components.compose.NgPopupToggleState
import io.legado.app.ui.design.theme.NgTheme

private const val ORDER_ACTION_PARENT_ID = 0x56100002
private const val CAPABILITY_ACTION_ID = 0x56100003

@Composable
internal fun BookSourceManageBottomDock(
    selectedCount: Int,
    totalCount: Int,
    modifier: Modifier = Modifier,
    onAction: (BookSourceManageAction) -> Unit,
) {
    val menuState = remember { NgPopupToggleState() }
    NgGlassSurface(
        modifier = modifier.fillMaxWidth(),
        role = NgMaterialRole.CONTROL,
        shape = RoundedCornerShape(NgTheme.shapes.mediumDp.dp),
        style = NgGlassDefaults.bookDetailStyle(
            containerColor = colorResource(R.color.ng_bookshelf_manage_control_surface)
        ),
    ) {
        NgManagementSelectionRow(
            status = stringResource(R.string.book_source_selected_count, selectedCount),
            selectionEnabled = totalCount > 0,
            moreEnabled = selectedCount > 0,
            menuState = menuState,
            onSelectAll = { onAction(BookSourceManageAction.SelectAll) },
            onInvertSelection = { onAction(BookSourceManageAction.InvertSelection) },
        ) { anchor ->
            NgExpandableActionMenu(
                expanded = menuState.expanded,
                onDismissRequest = menuState::onDismissRequest,
                items = remember { bookSourceDockMoreItems() },
                onItemClick = { item ->
                    menuState.close()
                    onAction(item.toBookSourceManageAction())
                },
                widthVariant = NgExpandableActionMenuWidthVariant.VISIBLE_CONTENT,
                minContentWidth = 144.dp,
                rowMinHeight = 36.dp,
                bottomPointerHeight = 8.dp,
                bottomPointerWidth = 18.dp,
                bottomPointerEndOffset = 65.dp,
                bottomPointerAnchorX = anchor.icon,
                menuContainerColor = colorResource(R.color.ng_surface_card),
                offset = DpOffset(x = 0.dp, y = (-12).dp),
            )
        }
    }
}

private fun bookSourceDockMoreItems(): List<NgExpandableActionMenuItem> = listOf(
    NgExpandableActionMenuItem(
        CAPABILITY_ACTION_ID,
        R.string.book_source_capability_manage,
        R.drawable.ic_menu_tabler_adjustments_horizontal,
    ),
    NgExpandableActionMenuItem(
        R.id.menu_add_group,
        R.string.add_group,
        R.drawable.ic_menu_tabler_folder_plus,
    ),
    NgExpandableActionMenuItem(
        R.id.menu_auto_group,
        R.string.auto_group,
        R.drawable.ic_menu_tabler_folder_sparkle,
    ),
    NgExpandableActionMenuItem(
        R.id.menu_clear_group,
        R.string.clear_group,
        R.drawable.ic_menu_tabler_folder_x,
        dividerBefore = true,
        danger = true,
    ),
    NgExpandableActionMenuItem(R.id.menu_check_source, R.string.check_select_source, R.drawable.ic_menu_tabler_file_check),
    NgExpandableActionMenuItem(R.id.menu_check_selected_interval, R.string.check_selected_interval, R.drawable.ic_select_interval),
    NgExpandableActionMenuItem(
        ORDER_ACTION_PARENT_ID,
        R.string.sort,
        R.drawable.ic_menu_tabler_sort_descending,
        children = listOf(
            NgExpandableActionMenuItem(R.id.menu_top_sel, R.string.selection_to_top, R.drawable.ic_menu_tabler_arrow_bar_to_up),
            NgExpandableActionMenuItem(R.id.menu_bottom_sel, R.string.selection_to_bottom, R.drawable.ic_menu_tabler_arrow_bar_to_down),
        ),
    ),
    NgExpandableActionMenuItem(
        R.id.menu_export_selection,
        R.string.book_source_export_share,
        R.drawable.ic_menu_tabler_share_2,
    ),
    NgExpandableActionMenuItem(
        R.id.menu_del_selection,
        R.string.delete,
        R.drawable.ic_book_info_delete,
        dividerBefore = true,
        danger = true,
    ),
)

private fun NgExpandableActionMenuItem.toBookSourceManageAction(): BookSourceManageAction =
    when (itemId) {
        CAPABILITY_ACTION_ID -> BookSourceManageAction.ConfigureSelectionCapabilities
        R.id.menu_add_group -> BookSourceManageAction.AddSelectionToGroup
        R.id.menu_clear_group -> BookSourceManageAction.ClearSelectionGroups
        R.id.menu_auto_group -> BookSourceManageAction.AutoGroupSelection
        R.id.menu_check_source -> BookSourceManageAction.CheckSelection
        R.id.menu_check_selected_interval -> BookSourceManageAction.CompleteSelectionInterval
        R.id.menu_top_sel -> BookSourceManageAction.TopSelection
        R.id.menu_bottom_sel -> BookSourceManageAction.BottomSelection
        R.id.menu_export_selection -> BookSourceManageAction.ExportOrShareSelection
        R.id.menu_del_selection -> BookSourceManageAction.DeleteSelection
        else -> error("Unknown book source dock action: $itemId")
    }
