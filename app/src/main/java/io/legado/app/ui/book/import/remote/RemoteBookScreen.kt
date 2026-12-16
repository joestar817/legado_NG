package io.legado.app.ui.book.import.remote

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.model.remote.RemoteBook
import io.legado.app.model.remote.WebDavBookChoice
import io.legado.app.model.remote.WebDavBookConflict
import io.legado.app.model.remote.WebDavBookChange
import io.legado.app.ui.book.import.ImportBrowserPathRow
import io.legado.app.ui.book.import.ImportSelectionDock
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.NgStatusTagStyle
import io.legado.app.ui.design.components.NgStatusTagVariant
import io.legado.app.ui.design.components.compose.NgActionDialogWindow
import io.legado.app.ui.design.components.compose.NgCheckbox
import io.legado.app.ui.design.components.compose.NgDialogBody
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgExpandableActionMenu
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuItem
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuVariant
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuWidthVariant
import io.legado.app.ui.design.components.compose.NgFileEntryIcon
import io.legado.app.ui.design.components.compose.NgFileEntryIconKind
import io.legado.app.ui.design.components.compose.NgFloatingSearchToolbar
import io.legado.app.ui.design.components.compose.NgFloatingTitleToolbar
import io.legado.app.ui.design.components.compose.NgFloatingToolbarActionButton
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.components.compose.NgStatusTag
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.utils.ArchiveUtils
import io.legado.app.utils.ConvertUtils
import java.util.Locale

@Composable
internal fun RemoteBookScreen(
    items: List<RemoteBook>,
    selectedItems: Set<RemoteBook>,
    query: String,
    searchExpanded: Boolean,
    pathText: String,
    isAtRoot: Boolean,
    isLoading: Boolean,
    sortKey: RemoteBookSort,
    onBack: () -> Unit,
    onSearchExpandedChange: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onGoUp: () -> Unit,
    onSortChange: (RemoteBookSort) -> Unit,
    onMenuAction: (Int) -> Unit,
    onItemClick: (RemoteBook) -> Unit,
    onItemLongClick: (RemoteBook) -> Unit,
    onToggleItem: (RemoteBook) -> Unit,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    onAddSelected: () -> Unit,
    statuses: Map<String, String>,
    focusedPath: String?,
    transfer: RemoteBookViewModel.TransferProgress?,
    conflict: WebDavBookConflict?,
    actionItem: RemoteBook?,
    batchResult: RemoteBookViewModel.BatchResult?,
    onResolveConflict: (WebDavBookChoice) -> Unit,
    onCancelTransfer: () -> Unit,
    onDismissAction: () -> Unit,
    onDownloadItem: (RemoteBook, Boolean) -> Unit,
    onDownloadSelected: () -> Unit,
    onDismissResult: () -> Unit,
) {
    val selectedCount = selectedItems.size
    val selectableItemCount = items.count { !it.isDir }
    Column(modifier = Modifier.fillMaxSize()) {
        RemoteBookTopBar(
            query = query,
            searchExpanded = searchExpanded,
            onBack = onBack,
            onSearchExpandedChange = onSearchExpandedChange,
            onQueryChange = onQueryChange,
            onMenuAction = onMenuAction,
        )
        RemoteBookDirectoryPanel(
            items = items,
            selectedItems = selectedItems,
            pathText = pathText,
            showGoUp = !isAtRoot,
            isLoading = isLoading,
            sortKey = sortKey,
            onGoUp = onGoUp,
            onRefresh = onRefresh,
            onSortChange = onSortChange,
            onItemClick = onItemClick,
            onItemLongClick = onItemLongClick,
            onToggleItem = onToggleItem,
            selectedCount = selectedCount,
            selectableItemCount = selectableItemCount,
            onSelectAll = onSelectAll,
            onInvertSelection = onInvertSelection,
            onAddSelected = onAddSelected,
            statuses = statuses,
            focusedPath = focusedPath,
            transfer = transfer,
            onCancelTransfer = onCancelTransfer,
            onDownloadSelected = onDownloadSelected,
            modifier = Modifier
                .weight(1f)
                .navigationBarsPadding()
                .padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 10.dp),
        )
    }
    conflict?.let { value ->
        NgActionDialogWindow(onDismiss = { onResolveConflict(WebDavBookChoice.KEEP_LOCAL) }) {
            NgDialogPanel(
                title = stringResource(R.string.webdav_update_title),
                actions = buildList {
                    add(NgPanelAction(stringResource(R.string.webdav_keep_local), { onResolveConflict(WebDavBookChoice.KEEP_LOCAL) }))
                    if (value.allowCopy) {
                        add(NgPanelAction(stringResource(R.string.webdav_save_copy_action), { onResolveConflict(WebDavBookChoice.SAVE_COPY) }))
                    }
                    add(NgPanelAction(
                        stringResource(R.string.webdav_use_cloud),
                        { onResolveConflict(WebDavBookChoice.USE_CLOUD) },
                        variant = NgButtonVariant.PRIMARY,
                    ))
                },
            ) {
                NgDialogBody(value.fileName)
                Spacer(Modifier.height(12.dp))
                NgDialogBody(stringResource(when {
                    value.sameWork -> R.string.webdav_same_work
                    value.change == WebDavBookChange.CONFLICT -> R.string.webdav_both_changed
                    value.change == WebDavBookChange.LOCAL_CHANGED -> R.string.webdav_local_changed_confirm
                    value.change == WebDavBookChange.REMOTE_CHANGED -> R.string.webdav_remote_changed_confirm
                    else -> R.string.webdav_untracked_confirm
                }))
                NgDialogBody(stringResource(R.string.webdav_keep_original), Modifier.padding(top = 8.dp))
                if (value.allowCopy) {
                    NgDialogBody(stringResource(R.string.webdav_save_copy), Modifier.padding(top = 6.dp))
                }
            }
        }
    }
    actionItem?.let { item ->
        NgActionDialogWindow(onDismiss = onDismissAction) {
            NgDialogPanel(
                title = stringResource(R.string.remote_book),
                actions = listOf(
                    NgPanelAction(stringResource(R.string.cancel), onDismissAction),
                    NgPanelAction(stringResource(R.string.webdav_download_only), { onDownloadItem(item, false) }),
                    NgPanelAction(
                        stringResource(R.string.webdav_add_update),
                        { onDownloadItem(item, true) },
                        variant = NgButtonVariant.PRIMARY,
                    ),
                ),
            ) {
                NgDialogBody(item.filename)
            }
        }
    }
    batchResult?.let { result ->
        NgActionDialogWindow(onDismiss = onDismissResult) {
            NgDialogPanel(
                title = stringResource(if (result.cancelled) R.string.webdav_cancelled else R.string.webdav_transfer_result),
                actions = listOf(
                    NgPanelAction(stringResource(R.string.ok), onDismissResult, variant = NgButtonVariant.PRIMARY),
                ),
                scrollBody = false,
            ) {
                NgDialogBody(stringResource(R.string.webdav_result_counts, result.completed, result.skipped, result.failures.size))
                if (result.failures.isNotEmpty()) LazyColumn(Modifier.height(180.dp)) {
                    itemsIndexed(result.failures) { _, failure ->
                        Text(failure, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteBookTopBar(
    query: String,
    searchExpanded: Boolean,
    onBack: () -> Unit,
    onSearchExpandedChange: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onMenuAction: (Int) -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val cardColor = colorResource(R.color.ng_surface_card)
    val barModifier = Modifier.padding(horizontal = 16.dp)
    if (searchExpanded) {
        NgFloatingSearchToolbar(
            query = query,
            onQueryChange = onQueryChange,
            hint = stringResource(R.string.screen) + " · " + stringResource(R.string.remote_book),
            onBack = onBack,
            modifier = barModifier,
            hideHintOnFocus = false,
        ) {
            NgFloatingToolbarActionButton(
                iconRes = R.drawable.ic_baseline_close,
                contentDescription = stringResource(R.string.close),
                onClick = { onSearchExpandedChange(false) },
            )
        }
    } else {
        NgFloatingTitleToolbar(
            title = stringResource(R.string.add_remote_book),
            onBack = onBack,
            modifier = barModifier,
        ) {
            NgFloatingToolbarActionButton(
                iconRes = R.drawable.ic_search,
                contentDescription = stringResource(R.string.search),
                onClick = { onSearchExpandedChange(true) },
            )
            Box {
                NgFloatingToolbarActionButton(
                    iconRes = R.drawable.ic_grid_menu,
                    contentDescription = stringResource(R.string.menu),
                    onClick = { menuExpanded = true },
                )
                NgExpandableActionMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    items = listOf(
                        NgExpandableActionMenuItem(
                            itemId = R.id.menu_server_config,
                            titleRes = R.string.server_config,
                            iconRes = R.drawable.ic_menu_tabler_settings_2,
                        ),
                        NgExpandableActionMenuItem(
                            itemId = R.id.menu_help,
                            titleRes = R.string.help,
                            iconRes = R.drawable.ic_menu_tabler_help,
                        ),
                        NgExpandableActionMenuItem(
                            itemId = R.id.menu_log,
                            titleRes = R.string.log,
                            iconRes = R.drawable.ic_menu_tabler_file_text,
                            dividerBefore = true,
                        ),
                        NgExpandableActionMenuItem(
                            itemId = R.id.menu_network_log,
                            titleRes = R.string.network_request_log,
                            iconRes = R.drawable.ic_menu_tabler_activity,
                        ),
                    ),
                    onItemClick = { item ->
                        menuExpanded = false
                        onMenuAction(item.itemId)
                    },
                    widthVariant = NgExpandableActionMenuWidthVariant.VISIBLE_CONTENT,
                    rowMinHeight = 40.dp,
                    menuContainerColor = cardColor,
                    offset = DpOffset(x = 8.dp, y = 0.dp),
                    variant = NgExpandableActionMenuVariant.END_ANCHORED_DROPDOWN,
                )
            }
        }
    }
}

@Composable
private fun RemoteBookDirectoryPanel(
    items: List<RemoteBook>,
    selectedItems: Set<RemoteBook>,
    pathText: String,
    showGoUp: Boolean,
    isLoading: Boolean,
    sortKey: RemoteBookSort,
    onGoUp: () -> Unit,
    onRefresh: () -> Unit,
    onSortChange: (RemoteBookSort) -> Unit,
    onItemClick: (RemoteBook) -> Unit,
    onItemLongClick: (RemoteBook) -> Unit,
    onToggleItem: (RemoteBook) -> Unit,
    selectedCount: Int,
    selectableItemCount: Int,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    onAddSelected: () -> Unit,
    statuses: Map<String, String>,
    focusedPath: String?,
    transfer: RemoteBookViewModel.TransferProgress?,
    onCancelTransfer: () -> Unit,
    onDownloadSelected: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardColor = colorResource(R.color.ng_surface_card)
    val listState = rememberLazyListState()
    var focusApplied by remember(focusedPath) { mutableStateOf(false) }
    LaunchedEffect(items, focusedPath) {
        val index = items.indexOfFirst { it.path == focusedPath }
        if (!focusApplied && index >= 0) {
            listState.scrollToItem(index)
            focusApplied = true
        }
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = cardColor,
        shape = RoundedCornerShape(NgTheme.shapes.mediumDp.dp),
        shadowElevation = NgTheme.effects.cardElevationDp.dp,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            ImportBrowserPathRow(
                pathText = pathText,
                showGoUp = showGoUp,
                onGoUp = onGoUp,
            )
            HorizontalDivider(
                color = Color(NgTheme.colors.outlineVariant).copy(alpha = 0.24f),
            )
            RemoteDirectoryUtilityRow(
                itemCount = items.size,
                sortKey = sortKey,
                onRefresh = onRefresh,
                onSortChange = onSortChange,
            )
            if (transfer != null) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val amount = if (transfer.size > 0) "${transfer.bytes * 100 / transfer.size}%"
                    else ConvertUtils.formatFileSize(transfer.bytes)
                Text("${transfer.index}/${transfer.total} · $amount · ${transfer.name}", Modifier.weight(1f),
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = onCancelTransfer) { Text(stringResource(R.string.cancel)) }
            }
            if (isLoading || transfer != null) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = Color(NgTheme.colors.primary),
                    trackColor = Color(NgTheme.colors.surfaceContainerLow),
                )
            } else {
                HorizontalDivider(
                    color = Color(NgTheme.colors.outlineVariant).copy(alpha = 0.24f),
                )
            }
            if (items.isEmpty() && !isLoading) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.empty),
                        modifier = Modifier.padding(24.dp),
                        color = Color(NgTheme.colors.onSurfaceVariant),
                        fontSize = 14.sp,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 4.dp),
                ) {
                    itemsIndexed(
                        items = items,
                        key = { _, item -> item.path },
                    ) { index, item ->
                        RemoteBookDirectoryRow(
                            item = item,
                            selected = item in selectedItems,
                            focused = item.path == focusedPath,
                            status = statuses[item.path],
                            onClick = { onItemClick(item) },
                            onLongClick = { onItemLongClick(item) },
                            onToggle = { onToggleItem(item) },
                        )
                        if (index < items.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 62.dp, end = 12.dp),
                                thickness = 0.6.dp,
                                color = Color(NgTheme.colors.outlineVariant).copy(alpha = 0.18f),
                            )
                        }
                    }
                }
            }
            HorizontalDivider(
                color = Color(NgTheme.colors.outlineVariant).copy(alpha = 0.24f),
            )
            if (selectedCount > 0 && transfer == null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDownloadSelected, modifier = Modifier.padding(end = 12.dp)) {
                    Text(stringResource(R.string.webdav_download_only))
                }
            }
            ImportSelectionDock(
                selectedCount = selectedCount,
                itemCount = selectableItemCount,
                onSelectAll = onSelectAll,
                onInvertSelection = onInvertSelection,
                onAddSelected = onAddSelected,
                actionLabelRes = R.string.webdav_add_update,
                enabled = transfer == null,
            )
        }
    }
}

@Composable
private fun RemoteDirectoryUtilityRow(
    itemCount: Int,
    sortKey: RemoteBookSort,
    onRefresh: () -> Unit,
    onSortChange: (RemoteBookSort) -> Unit,
) {
    var sortExpanded by remember { mutableStateOf(false) }
    val contentColor = Color(NgTheme.colors.onSurfaceVariant)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.local_import_current_count, itemCount),
            modifier = Modifier.weight(1f),
            color = contentColor,
            fontSize = 12.sp,
            maxLines = 1,
        )
        TextButton(
            onClick = onRefresh,
            modifier = Modifier.height(36.dp),
            contentPadding = PaddingValues(horizontal = 8.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = contentColor),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_refresh_black_24dp),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.refresh), fontSize = 12.sp)
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(18.dp)
                .background(Color(NgTheme.colors.outlineVariant).copy(alpha = 0.28f)),
        )
        Box {
            TextButton(
                onClick = { sortExpanded = true },
                modifier = Modifier.height(36.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = contentColor),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_baseline_sort_24),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.sort), fontSize = 12.sp)
            }
            NgExpandableActionMenu(
                expanded = sortExpanded,
                onDismissRequest = { sortExpanded = false },
                items = listOf(
                    NgExpandableActionMenuItem(
                        itemId = R.id.menu_sort_name,
                        titleRes = R.string.sort_by_name,
                        iconRes = R.drawable.ic_menu_tabler_sort_ascending_letters,
                        reserveIndicatorSpace = true,
                        checked = sortKey == RemoteBookSort.Name,
                    ),
                    NgExpandableActionMenuItem(
                        itemId = R.id.menu_sort_time,
                        titleRes = R.string.sort_by_lastUpdateTime,
                        iconRes = R.drawable.ic_menu_tabler_clock,
                        reserveIndicatorSpace = true,
                        checked = sortKey == RemoteBookSort.Default,
                    ),
                ),
                onItemClick = { item ->
                    sortExpanded = false
                    onSortChange(
                        if (item.itemId == R.id.menu_sort_name) {
                            RemoteBookSort.Name
                        } else {
                            RemoteBookSort.Default
                        },
                    )
                },
                widthVariant = NgExpandableActionMenuWidthVariant.VISIBLE_CONTENT,
                rowMinHeight = 40.dp,
                menuContainerColor = colorResource(R.color.ng_surface_card),
                variant = NgExpandableActionMenuVariant.END_ANCHORED_DROPDOWN,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemoteBookDirectoryRow(
    item: RemoteBook,
    selected: Boolean,
    focused: Boolean,
    status: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggle: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val selectedColor = Color(NgTheme.colors.primary).copy(alpha = 0.08f)
    val rowBackground = if (selected || focused) selectedColor else Color.Transparent
    val primary = Color(NgTheme.colors.onSurface)
    val secondary = Color(NgTheme.colors.onSurfaceVariant)
    val isArchive = ArchiveUtils.isArchive(item.filename)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(rowBackground)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(start = 8.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!item.isDir) {
            NgCheckbox(
                checked = selected,
                onCheckedChange = { onToggle() },
                modifier = Modifier.size(48.dp),
            )
        } else {
            Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                NgFileEntryIcon(
                    kind = if (item.isDir) {
                        NgFileEntryIconKind.DIRECTORY
                    } else {
                        NgFileEntryIconKind.ON_BOOKSHELF
                    },
                    contentDescription = null,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(
                text = item.filename,
                color = primary,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!item.isDir) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = buildString {
                        append(item.contentType.uppercase(Locale.getDefault()))
                        append(" · ")
                        append(ConvertUtils.formatFileSize(item.size))
                        append(" · ")
                        append(AppConst.dateFormat.format(item.lastModify))
                    },
                    color = secondary,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        when {
            item.isDir -> Icon(
                painter = painterResource(R.drawable.ic_chevron_right_20),
                contentDescription = null,
                tint = secondary.copy(alpha = 0.72f),
                modifier = Modifier.size(20.dp),
            )

            status != null -> NgStatusTag(
                text = status,
                variant = NgStatusTagVariant.SUCCESS,
                style = NgStatusTagStyle.INLINE,
            )

            isArchive -> NgStatusTag(
                text = stringResource(R.string.local_import_archive),
                variant = NgStatusTagVariant.WARNING,
                style = NgStatusTagStyle.INLINE,
            )

            else -> NgStatusTag(
                text = item.contentType.uppercase(Locale.getDefault()),
                variant = NgStatusTagVariant.INFO,
                style = NgStatusTagStyle.INLINE,
            )
        }
    }
}
