package io.legado.app.ui.main.bookshelf

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.data.entities.BookGroup
import io.legado.app.ui.config.rememberHasAssistantModelSelection
import io.legado.app.ui.design.components.compose.NgExpandableActionMenu
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuItem
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuVariant
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuWidthVariant
import io.legado.app.ui.design.components.compose.NgGlassDefaults
import io.legado.app.ui.design.components.compose.NgMaterialRole
import io.legado.app.ui.design.components.compose.NgPopupToggleState
import io.legado.app.ui.design.components.compose.NgVisualSurface
import io.legado.app.ui.design.theme.NgTheme

internal val BookshelfToolbarMenuOffset = DpOffset(0.dp, 8.dp)
private val BookshelfContentToolbarPillInset = 8.dp

// The popup anchor includes the space outside the visible pill.
internal val BookshelfContentToolbarMenuOffset = DpOffset(
    x = BookshelfToolbarMenuOffset.x,
    y = BookshelfToolbarMenuOffset.y - BookshelfContentToolbarPillInset,
)

@DrawableRes
internal fun bookshelfMenuGroupIcon(groupId: Long): Int = when (groupId) {
    BookGroup.IdAll -> R.drawable.ic_menu_tabler_select_all
    BookGroup.IdNoGroup -> R.drawable.ic_menu_tabler_folder_off
    BookGroup.IdLocal -> R.drawable.ic_menu_tabler_folder_open
    BookGroup.IdAudio -> R.drawable.ic_menu_tabler_headphones
    BookGroup.IdNovel -> R.drawable.ic_menu_tabler_book_2
    BookGroup.IdManga -> R.drawable.ic_menu_tabler_layout_grid
    BookGroup.IdVideo -> R.drawable.ic_menu_tabler_video
    else -> R.drawable.ic_menu_tabler_folder
}

internal fun bookshelfMenuItems(
    includeBrowseHistory: Boolean,
    includeAiManagement: Boolean,
): List<NgExpandableActionMenuItem> = buildList {
    if (includeBrowseHistory) {
        add(
            NgExpandableActionMenuItem(
                itemId = R.id.menu_read_record,
                titleRes = R.string.read_record,
                iconRes = R.drawable.ic_menu_tabler_history
            )
        )
    }
    if (includeAiManagement) {
        add(
            NgExpandableActionMenuItem(
                itemId = R.id.menu_ai_assistant,
                titleRes = R.string.ai_bookshelf_assistant,
                iconRes = R.drawable.ic_menu_tabler_robot
            )
        )
    }
    add(
        NgExpandableActionMenuItem(
            itemId = R.id.menu_add_books,
            titleRes = R.string.add_books,
            iconRes = R.drawable.ic_menu_tabler_book_2,
            dividerBefore = includeBrowseHistory || includeAiManagement,
            children = listOf(
                NgExpandableActionMenuItem(
                    R.id.menu_add_local,
                    R.string.book_local,
                    R.drawable.ic_menu_tabler_folder_open
                ),
                NgExpandableActionMenuItem(
                    R.id.menu_remote,
                    R.string.add_remote_book,
                    R.drawable.ic_menu_tabler_cloud
                ),
                NgExpandableActionMenuItem(
                    R.id.menu_add_url,
                    R.string.add_url,
                    R.drawable.ic_menu_tabler_link_plus
                )
            )
        )
    )
    add(
        NgExpandableActionMenuItem(
            R.id.menu_group_manage,
            R.string.group_manage,
            R.drawable.ic_menu_tabler_settings,
            dividerBefore = true
        )
    )
    add(
        NgExpandableActionMenuItem(
            R.id.menu_bookshelf_settings,
            R.string.bookshelf_settings,
            R.drawable.ic_menu_tabler_adjustments
        )
    )
    add(
        NgExpandableActionMenuItem(
            itemId = R.id.menu_bookshelf_backup,
            titleRes = R.string.bookshelf_backup,
            iconRes = R.drawable.ic_menu_tabler_database_export,
            dividerBefore = true,
            children = listOf(
                NgExpandableActionMenuItem(
                    R.id.menu_export_bookshelf,
                    R.string.export_bookshelf,
                    R.drawable.ic_menu_tabler_file_export
                ),
                NgExpandableActionMenuItem(
                    R.id.menu_import_bookshelf,
                    R.string.import_bookshelf,
                    R.drawable.ic_menu_tabler_file_import
                )
            )
        )
    )
    add(
        NgExpandableActionMenuItem(
            itemId = R.id.menu_diagnostics,
            titleRes = R.string.diagnostics,
            iconRes = R.drawable.ic_menu_tabler_stethoscope,
            dividerBefore = true,
            children = listOf(
                NgExpandableActionMenuItem(
                    R.id.menu_log,
                    R.string.log,
                    R.drawable.ic_menu_tabler_file_text
                ),
                NgExpandableActionMenuItem(
                    R.id.menu_network_log,
                    R.string.network_request_log,
                    R.drawable.ic_menu_tabler_activity
                )
            )
        )
    )
}

@Composable
internal fun BookshelfSortMenuHost(
    onOpen: () -> List<NgExpandableActionMenuItem>,
    onItemClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    menuOffset: DpOffset = BookshelfToolbarMenuOffset,
    anchor: @Composable BoxScope.((() -> Unit)) -> Unit,
) {
    val menuState = remember { NgPopupToggleState() }
    var items by remember { mutableStateOf(emptyList<NgExpandableActionMenuItem>()) }
    Box(modifier = modifier) {
        anchor {
            items = onOpen()
            menuState.onAnchorClick()
        }
        NgExpandableActionMenu(
            expanded = menuState.expanded,
            onDismissRequest = menuState::onDismissRequest,
            items = items,
            offset = menuOffset,
            variant = NgExpandableActionMenuVariant.END_ANCHORED_DROPDOWN,
            widthVariant = NgExpandableActionMenuWidthVariant.VISIBLE_CONTENT,
            onItemClick = { item ->
                menuState.close()
                onItemClick(item.itemId)
            },
        )
    }
}

@Composable
internal fun BookshelfMenuHost(
    includeBrowseHistory: Boolean,
    onMenuItemClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    menuOffset: DpOffset = BookshelfToolbarMenuOffset,
    anchor: @Composable BoxScope.((() -> Unit)) -> Unit
) {
    val menuState = remember { NgPopupToggleState() }
    val includeAiManagement = rememberHasAssistantModelSelection()
    val items = remember(includeBrowseHistory, includeAiManagement) {
        bookshelfMenuItems(includeBrowseHistory, includeAiManagement)
    }
    Box(modifier = modifier) {
        anchor { menuState.onAnchorClick() }
        NgExpandableActionMenu(
            expanded = menuState.expanded,
            onDismissRequest = menuState::onDismissRequest,
            items = items,
            offset = menuOffset,
            variant = NgExpandableActionMenuVariant.END_ANCHORED_DROPDOWN,
            minContentWidth = 136.dp,
            widthVariant = NgExpandableActionMenuWidthVariant.VISIBLE_CONTENT,
            onItemClick = { item ->
                menuState.close()
                onMenuItemClick(item.itemId)
            }
        )
    }
}

/** The traditional layout moves sorting and reading history into the existing NG menu. */
@Composable
internal fun BookshelfTraditionalMenuHost(
    onOpenSortMenu: () -> List<NgExpandableActionMenuItem>,
    onSortMenuItemClick: (Int) -> Unit,
    onMenuItemClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    anchor: @Composable BoxScope.((() -> Unit)) -> Unit,
) {
    val menuState = remember { NgPopupToggleState() }
    val includeAiManagement = rememberHasAssistantModelSelection()
    var sortItems by remember { mutableStateOf(emptyList<NgExpandableActionMenuItem>()) }
    val items = remember(includeAiManagement, sortItems) {
        buildList {
            add(NgExpandableActionMenuItem(R.id.menu_sort, R.string.sort, R.drawable.ic_swap_vert, children = sortItems))
            addAll(bookshelfMenuItems(true, includeAiManagement).mapIndexed { index, item ->
                if (index == 0) item.copy(dividerBefore = true) else item
            })
        }
    }
    Box(modifier = modifier) {
        anchor {
            sortItems = onOpenSortMenu()
            menuState.onAnchorClick()
        }
        NgExpandableActionMenu(
            expanded = menuState.expanded,
            onDismissRequest = menuState::onDismissRequest,
            items = items,
            offset = BookshelfToolbarMenuOffset,
            variant = NgExpandableActionMenuVariant.END_ANCHORED_DROPDOWN,
            minContentWidth = 136.dp,
            widthVariant = NgExpandableActionMenuWidthVariant.VISIBLE_CONTENT,
            onItemClick = { item ->
                menuState.close()
                when {
                    sortItems.any { it.itemId == item.itemId } -> onSortMenuItemClick(item.itemId)
                    else -> onMenuItemClick(item.itemId)
                }
            },
        )
    }
}

@Composable
internal fun BookshelfToolbarMenuButton(
    onMenuItemClick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val menuDescription = stringResource(R.string.menu)
    val contentColor = colorResource(R.color.ng_search_icon)
    BookshelfMenuHost(
        includeBrowseHistory = false,
        onMenuItemClick = onMenuItemClick,
        modifier = modifier
    ) { openMenu ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = openMenu),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_grid_menu),
                contentDescription = menuDescription,
                tint = contentColor,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
internal fun BookshelfContentToolbarMenuButton(
    onMenuItemClick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    BookshelfMenuHost(
        includeBrowseHistory = true,
        onMenuItemClick = onMenuItemClick,
        modifier = modifier,
        menuOffset = BookshelfContentToolbarMenuOffset,
    ) { openMenu ->
        BookshelfContentToolbarActionContent(
            iconRes = R.drawable.ic_bookshelf_dock_more,
            labelRes = R.string.more,
            onClick = openMenu,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
internal fun BookshelfContentToolbarActionButton(
    @DrawableRes iconRes: Int,
    @StringRes labelRes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    BookshelfContentToolbarActionContent(
        iconRes = iconRes,
        labelRes = labelRes,
        onClick = onClick,
        modifier = modifier.fillMaxHeight(),
        horizontalPadding = 6.dp
    )
}

@Composable
private fun BookshelfContentToolbarActionContent(
    @DrawableRes iconRes: Int,
    @StringRes labelRes: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 0.dp
) {
    val contentColor = bookshelfContentToolbarActionColor()
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressProgress by animateFloatAsState(
        targetValue = if (isPressed) 1f else 0f,
        animationSpec = tween(durationMillis = if (isPressed) 90 else 140),
        label = "bookshelfToolbarPress"
    )
    val backgroundColor = colorResource(
        if (isPressed) R.color.ng_bookshelf_action_pressed
        else R.color.ng_bookshelf_action_surface
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                val scale = 1f - (0.03f * pressProgress)
                scaleX = scale
                scaleY = scale
                alpha = 1f - (0.08f * pressProgress)
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        NgVisualSurface(
            modifier = Modifier
                .matchParentSize()
                .padding(vertical = BookshelfContentToolbarPillInset),
            role = NgMaterialRole.CONTROL,
            cornerRadius = 12.dp,
            style = NgGlassDefaults.style().copy(
                containerTop = backgroundColor,
                containerBottom = backgroundColor,
                accentGlow = Color.Transparent,
                borderColor = Color.Transparent,
                surfaceGloss = Color.Transparent,
                depthEdge = Color.Transparent,
                blurRadius = 0.dp,
                shadowElevation = 0.dp,
                borderWidth = 0.dp,
                highlightWidth = 0.dp,
            ),
        ) {}
        Row(
            modifier = Modifier.padding(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.size(2.dp))
            Text(
                text = stringResource(labelRes),
                color = contentColor,
                fontSize = 11.sp,
                lineHeight = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun bookshelfContentToolbarActionColor(): Color {
    val snapshot = NgTheme.snapshot
    return if (snapshot.isDark) {
        Color(snapshot.colors.onSurface)
    } else {
        Color(snapshot.colors.onSurfaceVariant).copy(alpha = 184f / 255f)
    }
}
