package io.legado.app.ui.book.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.help.book.summarizeBookGroups
import io.legado.app.help.config.BookshelfCardAppearanceStore
import io.legado.app.model.localBook.canExtractOriginalCover
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NgActionDialogWindow
import io.legado.app.ui.widget.dialog.NgDialogProgress
import io.legado.app.ui.design.components.compose.NgDialogBody
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.components.compose.ngSlideSelect
import io.legado.app.ui.design.components.compose.rememberNgLazySlideSelectState
import io.legado.app.ui.design.theme.NgTheme
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
internal fun BookshelfManageScreen(
    query: String,
    groups: List<BookGroup>,
    selectedGroupId: Long,
    books: List<Book>,
    selectedBookUrls: Set<String>,
    cachedChapterCounts: Map<String, Int>,
    cacheChapterTotals: Map<String, Int>,
    clearableBookUrls: Set<String>,
    cachedBytes: Map<String, Long>,
    sortOrder: BookshelfManageSort,
    coverUpdateSelection: List<Book>?,
    deleteDialogVisible: Boolean,
    deleteOriginal: Boolean,
    batchChangeSourceRunning: Boolean,
    batchChangeSourceProgress: String,
    exportedSourceUri: String?,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onGroupSelected: (Long) -> Unit,
    onGroupManage: () -> Unit,
    onSortChange: (BookshelfManageSort) -> Unit,
    onSelectionChange: (Book, Boolean) -> Unit,
    onOpenDetails: (Book) -> Unit,
    onReorderStarted: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onReorderFinished: () -> Unit,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    onDockAction: (BookshelfManageDockAction) -> Unit,
    onDismissCoverUpdate: () -> Unit,
    onConfirmCoverUpdate: () -> Unit,
    onDeleteOriginalChange: (Boolean) -> Unit,
    onDismissDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onCancelBatchChangeSource: () -> Unit,
    onDismissExportSuccess: () -> Unit,
    onCopyExportPath: () -> Unit,
) {
    val isDark = NgTheme.snapshot.isDark
    val cardAppearance = remember(isDark) {
        BookshelfCardAppearanceStore.read().forNight(isDark)
    }
    val visibleUrls = remember(books) {
        books.mapTo(hashSetOf()) { it.bookUrl }
    }
    val selectedCount = selectedBookUrls.count(visibleUrls::contains)
    val eligibleCounts = remember(books, selectedBookUrls, clearableBookUrls) {
        val selected = books.filter { it.bookUrl in selectedBookUrls }
        BookshelfManageDockAction.entries.associateWith { action ->
            selected.count { action.isApplicable(it, it.bookUrl in clearableBookUrls) }
        }
    }
    val listState = rememberLazyListState()
    val sortScope = rememberCoroutineScope()
    var isReordering by remember { mutableStateOf(false) }
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        onMove(from.index, to.index)
    }
    val slideSelectState = rememberNgLazySlideSelectState(
        listState = listState,
        isSelected = { index ->
            books.getOrNull(index)?.bookUrl?.let(selectedBookUrls::contains) == true
        },
        onSelectionChange = { index, selected ->
            books.getOrNull(index)?.let { book ->
                onSelectionChange(book, selected)
            }
        },
    )

    Column(modifier = Modifier.fillMaxSize()) {
        BookshelfManageTopBar(
            query = query,
            groups = groups,
            selectedGroupId = selectedGroupId,
            sortOrder = sortOrder,
            onQueryChange = onQueryChange,
            onBack = onBack,
            onGroupSelected = onGroupSelected,
            onGroupManage = onGroupManage,
            onSortChange = { sort ->
                onSortChange(sort)
                sortScope.launch { listState.scrollToItem(0) }
            },
        )
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .ngSlideSelect(
                    state = slideSelectState,
                    enabled = books.isNotEmpty() && !isReordering,
                ),
            state = listState,
            contentPadding = PaddingValues(
                start = 14.dp,
                top = 4.dp,
                end = 14.dp,
                bottom = 4.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(
                items = books,
                key = { it.bookUrl },
            ) { book ->
                ReorderableItem(
                    state = reorderState,
                    key = book.bookUrl,
                ) { _ ->
                    val selected = book.bookUrl in selectedBookUrls
                    BookshelfManageBookCard(
                        book = book,
                        appearance = cardAppearance,
                        selected = selected,
                        groupNames = bookGroupNames(groups, book.group),
                        cachedChapterCount = cachedChapterCounts[book.bookUrl],
                        cacheChapterTotal = cacheChapterTotals[book.bookUrl],
                        cacheBytes = cachedBytes[book.bookUrl],
                        dragHandleEnabled = sortOrder.allowsDragging,
                        dragHandleModifier = if (books.size > 1 && sortOrder.allowsDragging) {
                            Modifier.draggableHandle(
                                onDragStarted = {
                                    isReordering = true
                                    onReorderStarted()
                                },
                                onDragStopped = {
                                    isReordering = false
                                    onReorderFinished()
                                },
                            )
                        } else {
                            Modifier
                        },
                        onToggleSelected = {
                            onSelectionChange(book, !selected)
                        },
                        onOpenDetails = { onOpenDetails(book) },
                    )
                }
            }
        }
        BookshelfManageBottomDock(
            selectedCount = selectedCount,
            totalCount = books.size,
            eligibleCounts = eligibleCounts,
            modifier = Modifier.padding(
                start = 14.dp,
                top = 8.dp,
                end = 14.dp,
                bottom = 8.dp,
            ),
            onSelectAll = onSelectAll,
            onInvertSelection = onInvertSelection,
            onAction = onDockAction,
        )
    }

    coverUpdateSelection?.let { selection ->
        val extractableCount = remember(selection) { selection.count(::canExtractOriginalCover) }
        BookshelfCoverExtractionDialog(
            extractableCount = extractableCount,
            skippedCount = selection.size - extractableCount,
            onDismiss = onDismissCoverUpdate,
            onConfirm = onConfirmCoverUpdate,
        )
    }
    if (deleteDialogVisible) {
        NgActionDialogWindow(onDismiss = onDismissDelete) {
            BookRemovalConfirmation(
                message = stringResource(R.string.ng_remove_selected_books, selectedCount),
                deleteOriginal = deleteOriginal,
                onDeleteOriginalChange = onDeleteOriginalChange,
                onDismiss = onDismissDelete,
                onConfirm = onConfirmDelete,
            )
        }
    }
    if (batchChangeSourceRunning) {
        BookshelfBatchProgressDialog(
            progress = batchChangeSourceProgress,
            onCancel = onCancelBatchChangeSource,
        )
    }
    exportedSourceUri?.let { uri ->
        BookshelfExportSuccessDialog(
            uri = uri,
            onDismiss = onDismissExportSuccess,
            onCopy = onCopyExportPath,
        )
    }
}

@Composable
private fun BookshelfCoverExtractionDialog(
    extractableCount: Int,
    skippedCount: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    NgActionDialogWindow(onDismiss = onDismiss) {
        NgDialogPanel(
            title = stringResource(R.string.update_book_cover),
            actions = listOf(
                NgPanelAction(stringResource(R.string.cancel), onDismiss),
                NgPanelAction(
                    stringResource(R.string.extract_book_cover_confirm),
                    onConfirm,
                    enabled = extractableCount > 0,
                    variant = NgButtonVariant.PRIMARY,
                ),
            ),
        ) {
            NgDialogBody(stringResource(R.string.extract_book_cover_description))
            NgDialogBody(
                stringResource(R.string.extract_book_cover_selection, extractableCount, skippedCount),
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

@Composable
private fun bookGroupNames(groups: List<BookGroup>, groupId: Long): String {
    val summary = remember(groups, groupId) { summarizeBookGroups(groups, groupId) }
    return if (summary.count > 1) {
        stringResource(R.string.bookshelf_group_count, summary.count)
    } else {
        summary.singleName.orEmpty()
    }
}

@Composable
private fun BookshelfBatchProgressDialog(
    progress: String,
    onCancel: () -> Unit,
) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(dismissOnClickOutside = false),
    ) {
        NgDialogProgress(progress.ifBlank { stringResource(R.string.change_source_batch) })
    }
}

@Composable
private fun BookshelfExportSuccessDialog(
    uri: String,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
) {
    NgActionDialogWindow(onDismiss = onDismiss) {
        NgDialogPanel(
            title = stringResource(R.string.export_success),
            actions = listOf(
                NgPanelAction(stringResource(R.string.ok), onCopy, variant = NgButtonVariant.PRIMARY),
            ),
        ) {
            SelectionContainer {
                Text(
                    text = uri,
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(NgTheme.colors.onSurfaceVariant),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }
        }
    }
}
