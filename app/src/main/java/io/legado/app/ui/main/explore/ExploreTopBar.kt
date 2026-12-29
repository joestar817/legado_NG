package io.legado.app.ui.main.explore

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import io.legado.app.R
import io.legado.app.ui.book.source.BookSourceGroupIcon
import io.legado.app.ui.design.components.compose.NgExpandableActionMenu
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuItem
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuVariant
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuWidthVariant
import io.legado.app.ui.design.components.compose.NgPopupToggleState
import io.legado.app.ui.design.components.compose.NgSearchBar
import io.legado.app.ui.design.components.compose.NgSearchBarActionButton
import io.legado.app.ui.design.components.compose.NgSearchBarVariant
import io.legado.app.ui.main.mainPageParallax

private const val EXPLORE_GROUP_ITEM_ID_BASE = 0x51000000
private const val EXPLORE_LAYOUT_LIST_ITEM_ID = 0x52000001
private const val EXPLORE_LAYOUT_GRID_ITEM_ID = 0x52000002
private const val EXPLORE_LAYOUT_GROUP_GRID_ITEM_ID = 0x52000003

@Composable
internal fun ExploreTopBar(
    query: String,
    groups: List<String>,
    selectedGroup: String?,
    layoutMode: ExploreLayoutMode,
    onQueryChange: (String) -> Unit,
    onGroupSelected: (String?) -> Unit,
    onLayoutModeChange: (ExploreLayoutMode) -> Unit,
    onManageSources: () -> Unit,
) {
    val menuState = remember { NgPopupToggleState() }
    val menuItems = remember(groups, selectedGroup, layoutMode) {
        buildList {
            add(
                NgExpandableActionMenuItem(
                    itemId = EXPLORE_LAYOUT_LIST_ITEM_ID,
                    titleRes = R.string.replace_view_list,
                    iconRes = R.drawable.ic_menu_tabler_list,
                    reserveIndicatorSpace = true,
                    checked = layoutMode == ExploreLayoutMode.LIST
                )
            )
            add(
                NgExpandableActionMenuItem(
                    itemId = EXPLORE_LAYOUT_GRID_ITEM_ID,
                    titleRes = R.string.explore_view_grid,
                    iconRes = R.drawable.ic_menu_tabler_layout_grid,
                    reserveIndicatorSpace = true,
                    checked = layoutMode == ExploreLayoutMode.GRID
                )
            )
            add(
                NgExpandableActionMenuItem(
                    itemId = EXPLORE_LAYOUT_GROUP_GRID_ITEM_ID,
                    titleRes = R.string.explore_view_group_grid,
                    iconRes = R.drawable.ic_menu_tabler_folders,
                    reserveIndicatorSpace = true,
                    checked = layoutMode == ExploreLayoutMode.GROUP_GRID
                )
            )
            add(
                NgExpandableActionMenuItem(
                    itemId = R.id.menu_1,
                    titleRes = R.string.all_source,
                    iconRes = R.drawable.ic_menu_tabler_select_all,
                    dividerBefore = true,
                    reserveIndicatorSpace = true,
                    checked = selectedGroup == null
                )
            )
            if (layoutMode != ExploreLayoutMode.GROUP_GRID) {
                groups.forEachIndexed { index, group ->
                    add(
                        NgExpandableActionMenuItem(
                            itemId = EXPLORE_GROUP_ITEM_ID_BASE + index,
                            titleRes = 0,
                            iconRes = BookSourceGroupIcon.resolve(group),
                            title = group,
                            reserveIndicatorSpace = true,
                            checked = group == selectedGroup
                        )
                    )
                }
            }
            add(
                NgExpandableActionMenuItem(
                    itemId = R.id.menu_source_manage,
                    titleRes = R.string.book_source_manage,
                    iconRes = R.drawable.ic_menu_tabler_books,
                    dividerBefore = true,
                )
            )
        }
    }

    Row(
        modifier = Modifier
            .mainPageParallax()
            .fillMaxWidth()
            .height(54.dp)
            .padding(start = 10.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        NgSearchBar(
            query = query,
            onQueryChange = onQueryChange,
            hint = stringResource(R.string.screen_find),
            modifier = Modifier.weight(1f),
            variant = NgSearchBarVariant.TOOLBAR,
            hideHintOnFocus = true
        )
        Spacer(Modifier.width(12.dp))
        Box {
            NgSearchBarActionButton(
                onClick = menuState::onAnchorClick,
                contentDescription = stringResource(R.string.menu),
            )
            NgExpandableActionMenu(
                expanded = menuState.expanded,
                onDismissRequest = menuState::onDismissRequest,
                items = menuItems,
                modifier = exploreDropdownMenuBounds(),
                variant = NgExpandableActionMenuVariant.SIDE_SLIDE,
                sideSlideEndMargin = 10.dp,
                sideSlideAnchorGap = 8.dp,
                properties = PopupProperties(focusable = true, clippingEnabled = false),
                minContentWidth = 136.dp,
                widthVariant = NgExpandableActionMenuWidthVariant.VISIBLE_CONTENT,
                onItemClick = { item ->
                    if (!menuState.expanded) return@NgExpandableActionMenu
                    menuState.close()
                    when (item.itemId) {
                        EXPLORE_LAYOUT_LIST_ITEM_ID -> {
                            onLayoutModeChange(ExploreLayoutMode.LIST)
                        }

                        EXPLORE_LAYOUT_GRID_ITEM_ID -> {
                            onLayoutModeChange(ExploreLayoutMode.GRID)
                        }

                        EXPLORE_LAYOUT_GROUP_GRID_ITEM_ID -> {
                            onLayoutModeChange(ExploreLayoutMode.GROUP_GRID)
                        }

                        R.id.menu_1 -> onGroupSelected(null)
                        R.id.menu_source_manage -> onManageSources()
                        else -> {
                            val index = item.itemId - EXPLORE_GROUP_ITEM_ID_BASE
                            onGroupSelected(groups.getOrNull(index))
                        }
                    }
                }
            )
        }
    }
}
