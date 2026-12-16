package io.legado.app.ui.book.import.local

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.ui.design.components.NgStatusTagStyle
import io.legado.app.ui.design.components.NgStatusTagVariant
import io.legado.app.ui.design.components.compose.NgActionDialogButtons
import io.legado.app.ui.design.components.compose.NgActionDialogSurface
import io.legado.app.ui.design.components.compose.NgActionDialogTitle
import io.legado.app.ui.design.components.compose.NgActionDialogWindow
import io.legado.app.ui.design.components.compose.NgCheckbox
import io.legado.app.ui.design.components.compose.NgChoiceDialogItem
import io.legado.app.ui.design.components.compose.NgChoiceDialogList
import io.legado.app.ui.design.components.compose.NgDialogSelectAllRow
import io.legado.app.ui.design.components.compose.NgExpandableActionMenu
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuItem
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuVariant
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuWidthVariant
import io.legado.app.ui.design.components.compose.NgFileEntryIcon
import io.legado.app.ui.design.components.compose.NgFileEntryIconKind
import io.legado.app.ui.design.components.compose.NgFloatingSearchToolbar
import io.legado.app.ui.design.components.compose.NgFloatingTitleToolbar
import io.legado.app.ui.design.components.compose.NgFloatingToolbarActionButton
import io.legado.app.ui.design.components.compose.NgStatusTag
import io.legado.app.ui.design.components.compose.ngActionDialogStyle
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.book.import.ImportBrowserPathRow
import io.legado.app.ui.book.import.ImportSelectionDock
import io.legado.app.utils.ConvertUtils
import io.legado.app.utils.FileDoc
import java.util.Locale

internal data class ArchiveBookEntry(
    val entryName: String,
    val displayName: String,
    val isOnBookShelf: Boolean,
)

internal sealed interface ArchivePickerState {
    data object Hidden : ArchivePickerState

    data class Loading(val archive: FileDoc) : ArchivePickerState

    data class Ready(
        val archive: FileDoc,
        val entries: List<ArchiveBookEntry>,
        val selectedEntryNames: Set<String> = emptySet(),
        val importing: Boolean = false,
    ) : ArchivePickerState {
        val selectableEntryNames get() = entries.asSequence()
            .filterNot { it.isOnBookShelf }.map { it.entryName }.toSet()
        val allSelected get() = selectableEntryNames.let { it.isNotEmpty() && selectedEntryNames.containsAll(it) }
    }
}

@Composable
internal fun ImportBookScreen(
    items: List<ImportBook>,
    selectedItems: Set<ImportBook>,
    query: String,
    searchExpanded: Boolean,
    pathSegments: List<String>,
    isAtRoot: Boolean,
    isLoading: Boolean,
    sort: Int,
    importProgressText: String? = null,
    archivePickerState: ArchivePickerState,
    onBack: () -> Unit,
    onSearchExpandedChange: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onSelectFolder: () -> Unit,
    onGoUp: () -> Unit,
    onScanFolder: () -> Unit,
    onSortChange: (Int) -> Unit,
    onItemClick: (ImportBook) -> Unit,
    onToggleItem: (ImportBook) -> Unit,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    onDeleteSelected: () -> Unit,
    onAddSelected: () -> Unit,
    onDismissArchive: () -> Unit,
    onArchiveEntryClick: (ArchiveBookEntry) -> Unit,
    onToggleAllArchiveEntries: () -> Unit,
    onImportArchiveEntries: () -> Unit,
) {
    val selectedCount = selectedItems.size
    Column(modifier = Modifier.fillMaxSize()) {
        ImportBookTopBar(
            query = query,
            searchExpanded = searchExpanded,
            selectedCount = selectedCount,
            onBack = onBack,
            onSearchExpandedChange = onSearchExpandedChange,
            onQueryChange = onQueryChange,
            onSelectFolder = onSelectFolder,
            onDeleteSelected = onDeleteSelected,
        )
        ImportBookDirectoryPanel(
            items = items,
            selectedItems = selectedItems,
            pathSegments = pathSegments,
            showGoUp = !isAtRoot,
            isLoading = isLoading,
            sort = sort,
            onGoUp = onGoUp,
            onScanFolder = onScanFolder,
            onSortChange = onSortChange,
            onItemClick = onItemClick,
            onToggleItem = onToggleItem,
            selectedCount = selectedCount,
            selectableItemCount = items.count(ImportBook::isSelectableForImport),
            importProgressText = importProgressText,
            onSelectAll = onSelectAll,
            onInvertSelection = onInvertSelection,
            onAddSelected = onAddSelected,
            modifier = Modifier
                .weight(1f)
                .navigationBarsPadding()
                .padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 10.dp),
        )
    }

    if (archivePickerState !is ArchivePickerState.Hidden) {
        ArchiveEntryPickerDialog(
            state = archivePickerState,
            onDismiss = onDismissArchive,
            onEntryClick = onArchiveEntryClick,
            onToggleAll = onToggleAllArchiveEntries,
            onImport = onImportArchiveEntries,
        )
    }
}

@Composable
private fun ImportBookTopBar(
    query: String,
    searchExpanded: Boolean,
    selectedCount: Int,
    onBack: () -> Unit,
    onSearchExpandedChange: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onSelectFolder: () -> Unit,
    onDeleteSelected: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val cardColor = colorResource(R.color.ng_surface_card)
    val barModifier = Modifier.padding(horizontal = 16.dp)
    if (searchExpanded) {
        NgFloatingSearchToolbar(
            query = query,
            onQueryChange = onQueryChange,
            hint = stringResource(R.string.screen) + " · " + stringResource(R.string.local_book),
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
            title = stringResource(R.string.add_local_book),
            onBack = onBack,
            modifier = barModifier,
        ) {
            NgFloatingToolbarActionButton(
                iconRes = R.drawable.ic_search,
                contentDescription = stringResource(R.string.search),
                onClick = { onSearchExpandedChange(true) },
            )
            NgFloatingToolbarActionButton(
                iconRes = R.drawable.ic_folder_open,
                contentDescription = stringResource(R.string.select_folder),
                onClick = onSelectFolder,
            )
            if (selectedCount > 0) {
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
                                itemId = R.id.menu_del_selection,
                                titleRes = R.string.delete,
                                iconRes = R.drawable.ic_book_info_delete,
                                danger = true,
                            ),
                        ),
                        onItemClick = {
                            menuExpanded = false
                            onDeleteSelected()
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
}

@Composable
private fun ImportBookDirectoryPanel(
    items: List<ImportBook>,
    selectedItems: Set<ImportBook>,
    pathSegments: List<String>,
    showGoUp: Boolean,
    isLoading: Boolean,
    sort: Int,
    onGoUp: () -> Unit,
    onScanFolder: () -> Unit,
    onSortChange: (Int) -> Unit,
    onItemClick: (ImportBook) -> Unit,
    onToggleItem: (ImportBook) -> Unit,
    selectedCount: Int,
    selectableItemCount: Int,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    onAddSelected: () -> Unit,
    modifier: Modifier = Modifier,
    importProgressText: String? = null,
) {
    val cardColor = colorResource(R.color.ng_surface_card)
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = cardColor,
        shape = RoundedCornerShape(NgTheme.shapes.mediumDp.dp),
        shadowElevation = NgTheme.effects.cardElevationDp.dp,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            ImportBrowserPathRow(
                pathText = pathSegments.joinToString("  ›  ").ifBlank {
                    stringResource(R.string.local_import_no_folder)
                },
                showGoUp = showGoUp,
                onGoUp = onGoUp,
            )
            HorizontalDivider(
                color = Color(NgTheme.colors.outlineVariant).copy(alpha = 0.24f),
            )
            DirectoryUtilityRow(
                itemCount = items.size,
                sort = sort,
                onScanFolder = onScanFolder,
                onSortChange = onSortChange,
            )
            if (isLoading) {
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
                        text = stringResource(R.string.empty_msg_import_book),
                        modifier = Modifier.padding(24.dp),
                        color = Color(NgTheme.colors.onSurfaceVariant),
                        fontSize = 14.sp,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 4.dp),
                ) {
                    itemsIndexed(
                        items = items,
                        key = { _, item -> item.file.uri.toString() },
                    ) { index, item ->
                        ImportBookDirectoryRow(
                            item = item,
                            selected = item in selectedItems,
                            onClick = { onItemClick(item) },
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
            ImportSelectionDock(
                selectedCount = selectedCount,
                itemCount = selectableItemCount,
                selectionTextOverride = importProgressText,
                onSelectAll = onSelectAll,
                onInvertSelection = onInvertSelection,
                onAddSelected = onAddSelected,
            )
        }
    }
}

@Composable
private fun DirectoryUtilityRow(
    itemCount: Int,
    sort: Int,
    onScanFolder: () -> Unit,
    onSortChange: (Int) -> Unit,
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
            onClick = onScanFolder,
            modifier = Modifier.height(36.dp),
            contentPadding = PaddingValues(horizontal = 8.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = contentColor),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_scan),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.local_import_scan_children), fontSize = 12.sp)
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
                        checked = sort == 0,
                    ),
                    NgExpandableActionMenuItem(
                        itemId = R.id.menu_sort_size,
                        titleRes = R.string.sort_by_size,
                        iconRes = R.drawable.ic_menu_tabler_database,
                        reserveIndicatorSpace = true,
                        checked = sort == 1,
                    ),
                    NgExpandableActionMenuItem(
                        itemId = R.id.menu_sort_time,
                        titleRes = R.string.sort_by_time,
                        iconRes = R.drawable.ic_menu_tabler_clock,
                        reserveIndicatorSpace = true,
                        checked = sort == 2,
                    ),
                ),
                onItemClick = { item ->
                    sortExpanded = false
                    onSortChange(
                        when (item.itemId) {
                            R.id.menu_sort_size -> 1
                            R.id.menu_sort_time -> 2
                            else -> 0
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

@Composable
private fun ImportBookDirectoryRow(
    item: ImportBook,
    selected: Boolean,
    onClick: () -> Unit,
    onToggle: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val selectedColor = Color(NgTheme.colors.primary).copy(alpha = 0.08f)
    val rowBackground = if (selected) selectedColor else Color.Transparent
    val primary = Color(NgTheme.colors.onSurface)
    val secondary = Color(NgTheme.colors.onSurfaceVariant)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(rowBackground)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(start = 8.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (item.isSelectableForImport) {
            NgCheckbox(
                checked = selected,
                onCheckedChange = { onToggle() },
                modifier = Modifier.size(48.dp),
            )
        } else {
            Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                NgFileEntryIcon(
                    kind = when {
                        item.isDir -> NgFileEntryIconKind.DIRECTORY
                        item.isArchive -> NgFileEntryIconKind.ARCHIVE
                        else -> NgFileEntryIconKind.ON_BOOKSHELF
                    },
                    contentDescription = null,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(
                text = item.name,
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
                        append(item.name.substringAfterLast('.', "").uppercase(Locale.getDefault()))
                        append(" · ")
                        append(ConvertUtils.formatFileSize(item.size))
                        append(" · ")
                        append(AppConst.dateFormat.format(item.lastModified))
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

            item.isArchive -> {
                NgStatusTag(
                    text = stringResource(R.string.local_import_archive),
                    variant = NgStatusTagVariant.WARNING,
                    style = NgStatusTagStyle.INLINE,
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right_20),
                    contentDescription = null,
                    tint = secondary.copy(alpha = 0.72f),
                    modifier = Modifier.size(18.dp),
                )
            }

            item.isOnBookShelf -> NgStatusTag(
                text = stringResource(R.string.local_import_on_bookshelf),
                variant = NgStatusTagVariant.SUCCESS,
                style = NgStatusTagStyle.INLINE,
            )

            else -> NgStatusTag(
                text = item.name.substringAfterLast('.', "").uppercase(Locale.getDefault()),
                variant = NgStatusTagVariant.INFO,
                style = NgStatusTagStyle.INLINE,
            )
        }
    }
}

@Composable
private fun ArchiveEntryPickerDialog(
    state: ArchivePickerState,
    onDismiss: () -> Unit,
    onEntryClick: (ArchiveBookEntry) -> Unit,
    onToggleAll: () -> Unit,
    onImport: () -> Unit,
) {
    val archive = when (state) {
        ArchivePickerState.Hidden -> return
        is ArchivePickerState.Loading -> state.archive
        is ArchivePickerState.Ready -> state.archive
    }
    val ready = state as? ArchivePickerState.Ready
    NgActionDialogWindow(onDismiss = onDismiss) {
        val style = ngActionDialogStyle()
        NgActionDialogSurface(style = style) {
            NgActionDialogTitle(stringResource(R.string.local_import_archive_contents))
            ArchiveFileName(
                name = archive.name,
                color = style.contentColor.copy(alpha = 0.76f),
                modifier = Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 14.dp),
                subtitle = true,
            )
            if (ready == null) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(112.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = Color(NgTheme.colors.primary),
                        strokeWidth = 2.5.dp,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.loading), fontSize = 14.sp)
                }
            } else {
                NgChoiceDialogList(maxRows = 6, modifier = Modifier.weight(1f, fill = false)) {
                    items(ready.entries, key = { it.entryName }) { entry ->
                        val onClick = { onEntryClick(entry) }
                        if (entry.isOnBookShelf) {
                            ArchiveShelfEntry(entry.displayName, !ready.importing, onClick)
                        } else {
                            NgChoiceDialogItem(
                                selected = entry.entryName in ready.selectedEntryNames,
                                style = style,
                                enabled = !ready.importing,
                                onClick = onClick,
                            ) { labelColor ->
                                ArchiveFileName(entry.displayName, labelColor, Modifier.weight(1f))
                            }
                        }
                    }
                }
                NgDialogSelectAllRow(
                    style = style,
                    selectedCount = ready.selectedEntryNames.size,
                    allSelected = ready.allSelected,
                    countText = stringResource(R.string.local_import_archive_selected_count, ready.selectedEntryNames.size),
                    enabled = !ready.importing && ready.entries.any { !it.isOnBookShelf },
                    onToggleAll = onToggleAll,
                )
            }
            NgActionDialogButtons(
                modifier = Modifier.padding(top = 14.dp),
                onCancel = onDismiss,
                cancelEnabled = ready?.importing != true,
                onConfirm = onImport,
                confirmText = stringResource(
                    if (ready?.importing == true) R.string.importing else R.string.nb_file_add_shelf
                ),
                confirmEnabled = ready?.selectedEntryNames?.isNotEmpty() == true && !ready.importing,
            )
        }
    }
}

/** 点已入架条目打开原书，保留独立的操作语义。 */
@Composable
private fun ArchiveShelfEntry(name: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(enabled = enabled, onClickLabel = stringResource(R.string.open), onClick = onClick)
            .padding(start = 7.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NgFileEntryIcon(kind = NgFileEntryIconKind.ON_BOOKSHELF, modifier = Modifier.size(34.dp))
        ArchiveFileName(
            name = name,
            color = Color(NgTheme.colors.onSurface),
            modifier = Modifier.weight(1f).padding(start = 3.dp, end = 8.dp),
        )
        NgStatusTag(
            text = stringResource(R.string.local_import_on_bookshelf),
            variant = NgStatusTagVariant.SUCCESS,
            style = NgStatusTagStyle.INLINE,
            highContrastText = true,
        )
    }
}

/** 只裁剪显示文本。完整路径始终留给选择与导入。 */
@Composable
private fun ArchiveFileName(name: String, color: Color, modifier: Modifier, subtitle: Boolean = false) {
    val lines = if (subtitle) 1 else 2
    val style = LocalTextStyle.current.copy(
        fontSize = if (subtitle) 13.sp else 16.sp,
        lineHeight = if (subtitle) 18.sp else 22.sp,
        fontWeight = FontWeight.Normal,
    )
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        val displayed = remember(name, width, style, measurer, lines) {
            archiveDisplayName(name) { candidate ->
                !measurer.measure(
                    text = candidate,
                    style = style,
                    constraints = Constraints(maxWidth = width),
                    maxLines = lines,
                ).hasVisualOverflow
            }
        }
        Text(
            text = displayed,
            style = style,
            color = color,
            modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = name },
            textAlign = if (subtitle) TextAlign.Center else TextAlign.Start,
            maxLines = lines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun archiveDisplayName(name: String, fits: (String) -> Boolean): String {
    val dot = name.lastIndexOf('.')
    if (dot <= 0 || fits(name)) return name
    val suffix = "…" + name.substring(dot)
    if (!fits(suffix)) return name
    var low = 0
    var high = name.codePointCount(0, dot)
    while (low < high) {
        val mid = (low + high + 1) / 2
        val prefix = name.substring(0, name.offsetByCodePoints(0, mid))
        if (fits(prefix + suffix)) low = mid else high = mid - 1
    }
    return name.substring(0, name.offsetByCodePoints(0, low)).trimEnd() + suffix
}
