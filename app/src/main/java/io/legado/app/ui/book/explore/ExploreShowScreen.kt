package io.legado.app.ui.book.explore

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.ui.book.search.SearchBookCover
import io.legado.app.ui.book.search.SearchCoverBitmapCache
import io.legado.app.ui.book.search.SearchResultCard
import io.legado.app.ui.design.components.compose.NgContentTypography
import io.legado.app.ui.design.components.compose.NgFloatingToolbarBackButton
import io.legado.app.ui.design.components.compose.NgGlassDefaults
import io.legado.app.ui.design.components.compose.NgGlassSurface
import io.legado.app.ui.design.components.compose.NgMaterialRole
import io.legado.app.ui.design.components.compose.NgPullRefreshBox
import io.legado.app.ui.design.theme.NgTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** 同一份书单重建时优先恢复实际滚动位置。切源、跳页或仅重载一页时，按新书单内的书籍定位。 */
@Composable
internal fun rememberExploreGridState(state: ExploreShowUiState, layoutMode: ExploreShowLayoutMode): LazyGridState {
    val anchor = state.restoreAnchor
    return key(state.source?.bookSourceUrl, state.selectionRevision, anchor) {
        val index = remember {
            anchor?.bookUrl?.let { url -> state.books.indexOfFirst { it.bookUrl == url } } ?: -1
        }
        val offset = if (index >= 0 && anchor?.layout == layoutMode) anchor.offset else 0
        rememberLazyGridState(index.coerceAtLeast(0), offset)
    }
}

@Composable
internal fun ExploreShowScreen(
    state: ExploreShowUiState,
    layoutMode: ExploreShowLayoutMode,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRefreshKinds: () -> Unit,
    onSelectKind: (ExploreKind) -> Unit,
    sourceOptions: Flow<ExploreSourceOptions>,
    onSwitchSource: (BookSourcePart, ExploreBookAnchor?) -> Unit,
    onLayoutModeChange: (ExploreShowLayoutMode) -> Unit,
    onSelectPage: (Int) -> Unit,
    onJumpToPage: (Int) -> Unit,
    onLoadNext: () -> Unit,
    onRetryContent: () -> Unit,
    onOpenBook: (SearchBook) -> Unit,
    onShowError: (String) -> Unit,
    gridState: LazyGridState = rememberExploreGridState(state, layoutMode),
) {
    val sourceUrl = state.source?.bookSourceUrl
    val sections = remember(state.kinds) { buildExploreKindSections(state.kinds) }
    val labels = sections.channelLabels()
    val activeIndex = remember(sections, state.selectedKind, state.selectionRevision) {
        sections.sectionIndexFor(state.selectedKind)
    }
    val categories = sections.sections.getOrNull(activeIndex)?.items.orEmpty()
    val canExpand = sections.useTopLevelGroups || categories.size > 1 ||
        sections.controls.isNotEmpty() || state.kindsError != null
    val showQuick = categories.isNotEmpty()
    val selectedIndex = remember(categories, state.selectedKind, state.selectionRevision) {
        categories.indexOfExploreKind(state.selectedKind)
    }
    // 横栏高亮跟随滑动中的当前页，书单仍只在停稳后提交新分类。
    val categoryPager = if (categories.size > 1 && selectedIndex >= 0) {
        key(sourceUrl, activeIndex, categories) {
            rememberPagerState(initialPage = selectedIndex) { categories.size }
        }
    } else null
    val threshold = with(LocalDensity.current) { 8.dp.toPx() }
    val scroll = remember(sourceUrl, state.selectedKind, threshold) { ExploreCategoryScroll(threshold) }
    // 频道和分类分行展示。即使频道只有一个分类，也保留独立的标签。
    val header = when {
        sections.useTopLevelGroups -> labels[activeIndex]
        state.selectedKind != null && (!scroll.expanded || !showQuick) ->
            exploreCategoryLabel(state.selectedKind, state)
        showQuick || canExpand -> stringResource(R.string.explore_all_categories)
        state.isKindsLoading -> stringResource(R.string.is_loading)
        else -> stringResource(R.string.explore_category_empty)
    }
    val atStart by remember(gridState) { derivedStateOf { !gridState.canScrollBackward } }
    LaunchedEffect(atStart, scroll) { if (atStart) scroll.show() }
    val coverBitmapCache = remember { SearchCoverBitmapCache() }
    val scope = rememberCoroutineScope()
    val currentPage by remember(gridState, state.bookPages, state.firstLoadedPage) {
        derivedStateOf {
            val visibleBooks = gridState.layoutInfo.visibleItemsInfo.mapNotNull { item ->
                // Items visible only in the leading content padding can belong to the
                // previous page even after scrollToItem has reached the next page.
                if (item.index < gridState.firstVisibleItemIndex) return@mapNotNull null
                val key = item.key as? String
                val page = key?.removePrefix("list_")?.removePrefix("grid_")
                    ?.let(state.bookPages::get)
                page?.let { item.offset.y to it }
            }
            // A grid row may straddle two source pages. Use its later page so
            // navigating to a cached boundary cannot get stuck on the same row.
            val firstRow = visibleBooks.firstOrNull()?.first
            visibleBooks.takeWhile { it.first == firstRow }.maxOfOrNull { it.second }
                ?: state.firstLoadedPage
        }
    }
    val lastBookPage = remember(state.bookPages) { state.bookPages.values.maxOrNull() ?: 0 }
    val navigationAvailable = state.selectedKind != null && !state.isContentLoading &&
            !state.isKindsLoading && !state.isRefreshing
    val navigate: (Int) -> Unit = { page ->
        if (navigationAvailable && !gridState.isScrollInProgress && page > 0) {
            val bookIndex = state.books.indexOfFirst { state.bookPages[it.bookUrl] == page }
            if (bookIndex >= 0) {
                scope.launch {
                    gridState.scrollToItem(bookIndex)
                }
            } else {
                onJumpToPage(page)
            }
        }
    }
    val columns = if (layoutMode == ExploreShowLayoutMode.LIST) 1 else 3
    val sourceSelection = remember { ExploreSourcePanelState() }
    var panel by rememberSaveable { mutableStateOf(ExplorePanel.CATEGORIES) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var sourceAnchor by remember { mutableStateOf<Float?>(null) }
    var channelAnchor by remember { mutableStateOf<Float?>(null) }
    val visibility = remember { MutableTransitionState(false) }
    visibility.targetState = expanded
    val panelVisible = visibility.currentState || visibility.targetState || !visibility.isIdle
    val focus = LocalFocusManager.current
    val dismiss = {
        focus.clearFocus()
        expanded = false
    }
    BackHandler(enabled = expanded, onBack = dismiss)
    val selectKind: (ExploreKind) -> Unit = { kind ->
        if (!state.isKindsLoading) {
            dismiss()
            if (kind !== categories.getOrNull(selectedIndex)) onSelectKind(kind)
        }
    }
    val shouldLoadNext by remember(
        gridState, state.books, state.hasMore, state.isContentLoading, state.isKindsLoading, state.contentError,
    ) {
        derivedStateOf {
            val layout = gridState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            // 首次布局和刚换书单时，空视口或上一帧的加载行不能触发下一页。
            state.books.isNotEmpty() && layout.totalItemsCount == state.books.size &&
                    state.hasMore &&
                    !state.isContentLoading && !state.isKindsLoading && state.contentError == null &&
                    lastVisible >= state.books.size - 4
        }
    }

    LaunchedEffect(state.kindsError, sourceUrl) {
        if (state.kindsError != null || (categories.isEmpty() && sections.controls.isNotEmpty())) {
            panel = ExplorePanel.CATEGORIES
            expanded = true
        }
    }
    LaunchedEffect(shouldLoadNext, panelVisible) {
        if (!panelVisible && shouldLoadNext) onLoadNext()
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ExploreShowTopBar(
            sourceName = state.sourceName,
            isLoading = state.isKindsLoading && !state.isRefreshing,
            onBack = if (expanded) dismiss else onBack,
            onRefresh = {
                dismiss()
                onRefresh()
            },
            sourcesExpanded = expanded && panel == ExplorePanel.SOURCES,
            onToggleSources = {
                if (expanded && panel == ExplorePanel.SOURCES) {
                    dismiss()
                } else {
                    focus.clearFocus()
                    panel = ExplorePanel.SOURCES
                    expanded = true
                }
            },
            onSourceAnchorPosition = { sourceAnchor = it },
        )
        Box(modifier = Modifier.weight(1f)) {
            NgPullRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
                enabled = !state.isKindsLoading && !panelVisible,
                showIndicator = false,
            ) {
                NgGlassSurface(
                    modifier = Modifier.fillMaxSize()
                        .navigationBarsPadding()
                        .padding(start = 14.dp, top = 4.dp, end = 14.dp, bottom = 8.dp),
                    role = NgMaterialRole.CONTENT,
                    liquidCornerRadius = NgTheme.shapes.mediumDp.dp,
                    shape = RoundedCornerShape(NgTheme.shapes.mediumDp.dp),
                    style = NgGlassDefaults.contentCardStyle()
                ) {
                    if (panelVisible && panel == ExplorePanel.SOURCES) {
                        Spacer(Modifier.fillMaxWidth().height(ExploreToolbarHeight))
                    } else {
                        ExploreContentToolbar(
                            label = header,
                            canExpand = canExpand,
                            expanded = expanded && panel == ExplorePanel.CATEGORIES,
                            onToggle = {
                                panel = ExplorePanel.CATEGORIES
                                expanded = !expanded
                            },
                            onAnchorPosition = { channelAnchor = it },
                            page = currentPage,
                            layoutMode = layoutMode,
                            onSelectPage = { onSelectPage(currentPage) },
                            navigationAvailable = navigationAvailable,
                            gridState = gridState,
                            canGoPrevious = currentPage > 1,
                            canGoNext = currentPage < Int.MAX_VALUE &&
                                (state.hasMore || currentPage < lastBookPage),
                            onPrevious = { navigate(currentPage - 1) },
                            onNext = { navigate(currentPage + 1) },
                            onLayoutModeChange = onLayoutModeChange,
                        )
                    }
                    // 保持横栏占位，避免展开、关闭面板时书单发生位移。
                    if (showQuick) {
                        AnimatedVisibility(
                            visible = scroll.expanded,
                            enter = expandVertically(tween(160), expandFrom = Alignment.Top) + fadeIn(tween(130)),
                            exit = shrinkVertically(tween(160), shrinkTowards = Alignment.Top) + fadeOut(tween(100)),
                            modifier = if (panelVisible) Modifier.alpha(0f).clearAndSetSemantics { } else Modifier,
                        ) {
                            ExploreQuickCategories(
                                items = categories,
                                state = state,
                                selected = categoryPager?.currentPage ?: selectedIndex,
                                onSelect = selectKind,
                            )
                        }
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        thickness = 0.5.dp,
                        color = colorResource(R.color.secondaryText).copy(alpha = 0.12f)
                    )

                    ExploreCategoryPager(
                        items = categories,
                        state = state,
                        pager = categoryPager,
                        selected = selectedIndex,
                        enabled = !panelVisible && !state.isKindsLoading && !state.isRefreshing,
                        onSelect = selectKind,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    ) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            state = gridState,
                            modifier = Modifier.fillMaxSize().nestedScroll(scroll).testTag("explore_books"),
                            contentPadding = PaddingValues(
                                start = 8.dp,
                                top = 8.dp,
                                end = 8.dp,
                                bottom = 24.dp
                            ),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(
                                if (layoutMode == ExploreShowLayoutMode.LIST) 0.dp else 16.dp
                            )
                        ) {
                            if (layoutMode == ExploreShowLayoutMode.LIST) {
                                items(
                                    items = state.books,
                                    key = { "list_${it.bookUrl}" },
                                    span = { GridItemSpan(maxLineSpan) }
                                ) { book ->
                                    Column {
                                        SearchResultCard(
                                            book = book,
                                            inBookshelf = state.isBookInShelf(book),
                                            originCount = 0,
                                            onClick = { onOpenBook(book) },
                                            onLongClick = { onOpenBook(book) },
                                            outerHorizontalPadding = 0.dp,
                                            outerVerticalPadding = 0.dp,
                                            cardCornerRadius = 0.dp,
                                            cardContentPadding = 8.dp,
                                            cardBackgroundColorRes = android.R.color.transparent,
                                            cardBorderWidth = 0.dp,
                                            coverBitmapCache = coverBitmapCache,
                                        )
                                        if (book.bookUrl != state.books.lastOrNull()?.bookUrl) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(horizontal = 8.dp),
                                                thickness = 0.5.dp,
                                                color = colorResource(R.color.secondaryText).copy(alpha = 0.12f)
                                            )
                                        }
                                    }
                                }
                            } else {
                                items(
                                    items = state.books,
                                    key = { "grid_${it.bookUrl}" }
                                ) { book ->
                                    ExploreBookGridCard(
                                        book = book,
                                        inBookshelf = state.isBookInShelf(book),
                                        coverBitmapCache = coverBitmapCache,
                                        onClick = { onOpenBook(book) }
                                    )
                                }
                            }

                            when {
                                state.isContentLoading && !state.isLoadingPrevious -> {
                                    item(span = { GridItemSpan(maxLineSpan) }) {
                                        ExploreStatusRow(text = stringResource(R.string.is_loading), loading = true)
                                    }
                                }

                                state.contentError != null -> {
                                    item(span = { GridItemSpan(maxLineSpan) }) {
                                        ExploreContentErrorRow(
                                            error = state.contentError,
                                            onRetry = onRetryContent,
                                            onShowError = onShowError
                                        )
                                    }
                                }

                                state.selectedKind == null && !state.isKindsLoading -> {
                                    item(span = { GridItemSpan(maxLineSpan) }) {
                                        ExploreStatusRow(stringResource(R.string.explore_category_empty))
                                    }
                                }

                                state.books.isEmpty() && state.selectedKind != null -> {
                                    item(span = { GridItemSpan(maxLineSpan) }) {
                                        ExploreStatusRow(stringResource(R.string.empty))
                                    }
                                }

                                !state.hasMore -> {
                                    item(span = { GridItemSpan(maxLineSpan) }) {
                                        ExploreStatusRow(stringResource(R.string.explore_no_more))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                visibleState = visibility,
                enter = fadeIn(tween(140)),
                exit = fadeOut(tween(100)),
            ) {
                ExploreNavigationPanel(
                    panel = panel,
                    anchorX = if (panel == ExplorePanel.SOURCES) sourceAnchor else channelAnchor,
                    onDismiss = dismiss,
                ) {
                    when (panel) {
                        ExplorePanel.SOURCES -> ExploreSourcePanel(
                            options = sourceOptions,
                            selection = sourceSelection,
                            currentUrl = sourceUrl,
                            onSource = { target ->
                                dismiss()
                                if (sourceUrl != target.bookSourceUrl) {
                                    val anchor = state.bookAnchor(
                                        gridState.firstVisibleItemIndex,
                                        gridState.firstVisibleItemScrollOffset,
                                        layoutMode,
                                    )
                                    onSwitchSource(target, anchor)
                                }
                            },
                            onShowError = onShowError,
                        )
                        ExplorePanel.CATEGORIES -> ExploreCategoryPanel(
                            state = state,
                            sections = sections,
                            labels = labels,
                            activeIndex = activeIndex,
                            selectedIndex = selectedIndex,
                            onSelect = selectKind,
                            onRefreshKinds = onRefreshKinds,
                            onShowError = onShowError,
                        )
                    }
                }
            }
        }
    }
}

private fun ExploreShowUiState.isBookInShelf(book: SearchBook): Boolean {
    return "${book.name}-${book.author}" in bookshelfKeys ||
            book.name in bookshelfKeys ||
            book.bookUrl in bookshelfKeys
}

@Composable
private fun ExploreShowTopBar(
    sourceName: String,
    isLoading: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    sourcesExpanded: Boolean,
    onToggleSources: () -> Unit,
    onSourceAnchorPosition: (Float) -> Unit
) {
    val contentColor = colorResource(R.color.ng_search_icon)
    val refreshInset = 10.dp
    NgGlassSurface(
        modifier = Modifier.fillMaxWidth()
            .padding(start = 14.dp, top = 8.dp, end = 14.dp, bottom = 4.dp),
        role = NgMaterialRole.CONTROL,
        shape = RoundedCornerShape(NgTheme.shapes.mediumDp.dp),
        style = NgGlassDefaults.bookDetailStyle(
            containerColor = colorResource(R.color.ng_bookshelf_manage_header_surface)
        )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(52.dp)
                .padding(end = refreshInset, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            NgFloatingToolbarBackButton(onClick = onBack, width = 32.dp)
            ExploreDropdownLabel(
                title = sourceName.ifBlank { stringResource(R.string.book_source) },
                expandable = true,
                expanded = sourcesExpanded,
                description = stringResource(R.string.explore_switch_source),
                color = if (sourcesExpanded) Color(NgTheme.colors.primary) else colorResource(R.color.ng_search_content),
                panel = ExplorePanel.SOURCES,
                onToggle = onToggleSources,
                onAnchorPosition = onSourceAnchorPosition,
                // 左侧补齐刷新按钮的外边距，让书源名和箭头整体居中。
                modifier = Modifier.weight(1f).fillMaxHeight().padding(start = refreshInset + 4.dp, end = 4.dp),
            )
            if (isLoading) {
                Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp,
                        color = contentColor)
                }
            } else {
                ExploreToolbarButton(
                    iconRes = R.drawable.ic_refresh_black_24dp,
                    description = stringResource(R.string.refresh_sort),
                    tint = contentColor,
                    onClick = onRefresh
                )
            }
        }
    }
}

@Composable
private fun ExploreToolbarButton(
    iconRes: Int,
    description: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = description,
            modifier = Modifier.size(18.dp),
            tint = tint
        )
    }
}

@Composable
private fun ExploreDropdownLabel(
    title: String,
    expandable: Boolean,
    expanded: Boolean,
    description: String,
    color: Color,
    panel: ExplorePanel,
    onToggle: () -> Unit,
    onAnchorPosition: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isSource = panel == ExplorePanel.SOURCES
    Box(
        modifier = modifier.then(
            if (expandable) Modifier.clickable(role = Role.Button, onClick = onToggle)
            else Modifier
        ),
        contentAlignment = if (isSource) Alignment.Center else Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier.onGloballyPositioned { onAnchorPosition(it.boundsInRoot().center.x) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                modifier = Modifier.weight(1f, fill = false),
                color = color,
                fontSize = if (isSource) 17.sp else 15.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Start,
            )
            if (expandable) {
                Spacer(Modifier.width(1.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_down),
                    contentDescription = description,
                    tint = color.copy(alpha = color.alpha * (if (isSource) 0.65f else 0.82f)),
                    modifier = Modifier.size(16.dp).offset(y = 1.dp).rotate(if (expanded) 180f else 0f),
                )
            }
        }
    }
}

@Composable
private fun ExploreContentToolbar(
    label: String,
    canExpand: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    onAnchorPosition: (Float) -> Unit,
    page: Int,
    layoutMode: ExploreShowLayoutMode,
    onSelectPage: () -> Unit,
    navigationAvailable: Boolean,
    gridState: LazyGridState,
    canGoPrevious: Boolean,
    canGoNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onLayoutModeChange: (ExploreShowLayoutMode) -> Unit
) {
    val navigationEnabled = navigationAvailable && !gridState.isScrollInProgress
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ExploreToolbarHeight)
            .padding(start = 8.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ExploreDropdownLabel(
            title = label,
            expandable = canExpand,
            expanded = expanded,
            description = stringResource(
                if (expanded) R.string.explore_hide_categories else R.string.explore_show_categories
            ),
            color = if (canExpand) Color(NgTheme.colors.primary) else colorResource(R.color.primaryText),
            panel = ExplorePanel.CATEGORIES,
            onToggle = onToggle,
            onAnchorPosition = onAnchorPosition,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        ExplorePageButton(
            iconRes = R.drawable.ic_chevron_left_20,
            description = stringResource(R.string.prev_page),
            enabled = navigationEnabled && canGoPrevious,
            onClick = onPrevious
        )
        Text(
            text = stringResource(R.string.menu_page, page),
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = navigationEnabled, onClick = onSelectPage)
                .padding(horizontal = 4.dp, vertical = 8.dp),
            color = colorResource(R.color.secondaryText),
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        ExplorePageButton(
            iconRes = R.drawable.ic_chevron_right_20,
            description = stringResource(R.string.next_page),
            enabled = navigationEnabled && canGoNext,
            onClick = onNext
        )
        ExploreLayoutButton(
            selected = layoutMode == ExploreShowLayoutMode.LIST,
            iconRes = R.drawable.ic_chapter_list,
            description = stringResource(R.string.replace_view_list),
            onClick = { onLayoutModeChange(ExploreShowLayoutMode.LIST) }
        )
        Spacer(Modifier.width(2.dp))
        ExploreLayoutButton(
            selected = layoutMode == ExploreShowLayoutMode.GRID,
            iconRes = R.drawable.ic_view_quilt,
            description = stringResource(R.string.explore_view_grid),
            onClick = { onLayoutModeChange(ExploreShowLayoutMode.GRID) }
        )
    }
}

@Composable
private fun ExplorePageButton(
    iconRes: Int,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier.size(width = 36.dp, height = 36.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = description,
            modifier = Modifier.size(18.dp),
            tint = colorResource(R.color.primaryText).copy(alpha = if (enabled) 1f else 0.3f)
        )
    }
}

@Composable
private fun ExploreLayoutButton(
    selected: Boolean,
    iconRes: Int,
    description: String,
    onClick: () -> Unit
) {
    val primary = Color(NgTheme.colors.primary)
    Box(
        modifier = Modifier
            .size(32.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(if (selected) primary.copy(alpha = 0.13f) else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = description,
                modifier = Modifier.size(16.dp),
                tint = if (selected) primary else colorResource(R.color.secondaryText)
            )
        }
    }
}

@Composable
private fun ExploreBookGridCard(
    book: SearchBook,
    inBookshelf: Boolean,
    coverBitmapCache: SearchCoverBitmapCache,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
    ) {
        Box {
            SearchBookCover(
                book = book,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.74f),
                coverWidth = 108.dp,
                coverHeight = 146.dp,
                bitmapCache = coverBitmapCache,
            )
            if (inBookshelf) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(9.dp)
                        .background(colorResource(R.color.md_green_600), CircleShape)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = book.name,
            color = colorResource(R.color.primaryText),
            style = NgContentTypography.captionName,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = book.author,
            color = colorResource(R.color.secondaryText),
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun ExploreStatusRow(text: String, loading: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 18.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
        }
        Text(text = text, color = colorResource(R.color.secondaryText), fontSize = 14.sp)
    }
}

@Composable
internal fun ExploreErrorRow(error: String, onShowError: (String) -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colorResource(R.color.ng_content_card_surface).copy(alpha = 0.76f))
            .clickable { onShowError(error) }
            .padding(14.dp)
    ) {
        Text(
            text = stringResource(R.string.load_error_retry),
            color = colorResource(R.color.primaryText),
            fontSize = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ExploreContentErrorRow(
    error: String,
    onRetry: () -> Unit,
    onShowError: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colorResource(R.color.ng_content_card_surface).copy(alpha = 0.76f))
            .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.load_error_retry),
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onRetry)
                .padding(10.dp),
            color = colorResource(R.color.primaryText),
            fontSize = 14.sp
        )
        Text(
            text = stringResource(R.string.explore_error_details),
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable { onShowError(error) }
                .padding(horizontal = 10.dp, vertical = 9.dp),
            color = Color(NgTheme.colors.primary),
            fontSize = 13.sp
        )
    }
}
