package io.legado.app.ui.main.bookshelf.style1.books

import androidx.compose.foundation.ExperimentalFoundationApi
import io.legado.app.ui.main.bookshelf.motion.ShelfCoverAnchor
import io.legado.app.ui.main.bookshelf.motion.rememberShelfCoverAnchor
import io.legado.app.ui.main.bookshelf.motion.shelfCoverAnchor
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.ConfigurationCompat
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isUpError
import io.legado.app.help.config.BookshelfCoverOptions
import io.legado.app.help.config.BookshelfLayoutMode
import io.legado.app.help.config.BookshelfCardStyle
import io.legado.app.help.config.BookshelfCardAppearanceStore
import io.legado.app.ui.design.components.compose.NgBookshelfCardSurface
import io.legado.app.ui.design.components.compose.NgBookCover
import io.legado.app.ui.design.components.compose.NgBookshelfUnreadBadge
import io.legado.app.ui.design.components.compose.NgRefreshRing
import io.legado.app.ui.design.components.compose.NgPullRefreshBox
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.main.bookshelf.BookshelfGridBackground
import io.legado.app.ui.main.bookshelf.bookshelfAuthorText
import io.legado.app.ui.main.bookshelf.bookshelfReadingProgress
import io.legado.app.ui.main.bookshelf.bookshelfReadingProgressPercent
import io.legado.app.utils.toTimeAgo
import java.text.NumberFormat
import java.util.Locale

private val BookshelfGridOuterEdge = 16.dp
private val BookshelfGridItemInternalInset = 8.dp
private val BookshelfListDetailsGap = 16.dp
private val BookshelfSummaryIconPadding = 2.dp
private val BookshelfSummaryTextSize = 13.sp

@Composable
internal fun BookshelfBooksScreen(
    books: List<Book>,
    layoutMode: BookshelfLayoutMode,
    columns: Int,
    spacing: Int,
    showBookName: Int,
    coverRadius: Int,
    showUnread: Boolean,
    highlightUnread: Boolean,
    showLastUpdateTime: Boolean,
    showReadingProgress: Boolean,
    showGridBackground: Boolean,
    bottomInset: Dp,
    scrollToTopToken: Long,
    coverRevision: Int,
    lastUpdateTick: Long,
    isEInk: Boolean,
    updatingBookUrls: Set<String>,
    refreshEnabled: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenBook: (Book, ShelfCoverAnchor) -> Unit,
    onOpenBookInfo: (Book) -> Unit,
    onOpenBookActions: (Book) -> Unit,
    coverOptions: BookshelfCoverOptions = BookshelfCoverOptions(),
    groupPage: BookshelfGroupPage? = null,
) {
    val gridBackgroundEnabled = layoutMode == BookshelfLayoutMode.GRID && showGridBackground
    BookshelfGridBackground(
        modifier = groupPage?.page ?: Modifier,
        enabled = gridBackgroundEnabled,
        initialBottomInset = bottomInset,
    ) {
        NgPullRefreshBox(
            isRefreshing = isRefreshing && refreshEnabled,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize().then(groupPage?.foreground ?: Modifier),
            enabled = refreshEnabled,
            showIndicator = refreshEnabled,
        ) {
            if (books.isEmpty()) {
                Text(
                    text = stringResource(R.string.bookshelf_empty),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(16.dp),
                    color = Color(NgTheme.colors.onSurface),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
            } else {
                when (layoutMode) {
                    BookshelfLayoutMode.LIST,
                    BookshelfLayoutMode.COMPACT -> BookshelfBookList(
                        books = books,
                        compact = layoutMode == BookshelfLayoutMode.COMPACT,
                        highlightUnread = showUnread && highlightUnread,
                        spacing = spacing,
                        bottomInset = bottomInset,
                        showLastUpdateTime = showLastUpdateTime,
                        showReadingProgress = showReadingProgress,
                        scrollToTopToken = scrollToTopToken,
                        coverRevision = coverRevision,
                        lastUpdateTick = lastUpdateTick,
                        isEInk = isEInk,
                        updatingBookUrls = updatingBookUrls,
                        onOpenBook = onOpenBook,
                        onOpenBookInfo = onOpenBookInfo,
                        onOpenBookActions = onOpenBookActions,
                    )

                    BookshelfLayoutMode.GRID -> BookshelfBookGrid(
                        books = books,
                        columns = columns,
                        spacing = spacing,
                        showBookName = showBookName,
                        coverRadius = coverRadius,
                        coverOptions = coverOptions,
                        showUnread = showUnread,
                        bottomInset = if (gridBackgroundEnabled) 0.dp else bottomInset,
                        scrollToTopToken = scrollToTopToken,
                        coverRevision = coverRevision,
                        isEInk = isEInk,
                        updatingBookUrls = updatingBookUrls,
                        onOpenBook = onOpenBook,
                        onOpenBookInfo = onOpenBookInfo,
                    )

                    BookshelfLayoutMode.GROUP_GRID -> Unit
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookshelfBookList(
    books: List<Book>,
    compact: Boolean,
    highlightUnread: Boolean,
    spacing: Int,
    bottomInset: Dp,
    showLastUpdateTime: Boolean,
    showReadingProgress: Boolean,
    scrollToTopToken: Long,
    coverRevision: Int,
    lastUpdateTick: Long,
    isEInk: Boolean,
    updatingBookUrls: Set<String>,
    onOpenBook: (Book, ShelfCoverAnchor) -> Unit,
    onOpenBookInfo: (Book) -> Unit,
    onOpenBookActions: (Book) -> Unit,
) {
    val state = rememberLazyListState()
    val isDark = NgTheme.snapshot.isDark
    val appearance = remember(isDark) { BookshelfCardAppearanceStore.read().forNight(isDark) }
    val density = LocalDensity.current
    val itemSpacing = with(density) { spacing.toDp() }
    val firstItemExtra = with(density) { 4.toDp() }
    val lastItemExtra = with(density) { 12.toDp() }
    val progressLabels = if (showReadingProgress) {
        val locale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.getDefault()
        val formatter = remember(locale) { NumberFormat.getPercentInstance(locale) }
        val style = LocalTextStyle.current.copy(
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            fontFeatureSettings = "tnum",
            letterSpacing = 0.sp,
            lineHeight = 12.sp,
        )
        val textMeasurer = rememberTextMeasurer()
        val labelSize = textMeasurer.measure(formatter.format(1.0), style = style, maxLines = 1).size
        with(density) {
            BookshelfProgressLabels(formatter, style, labelSize.width.toDp(), labelSize.height.toDp())
        }
    } else {
        null
    }
    LaunchedEffect(scrollToTopToken) {
        if (scrollToTopToken > 0L) {
            if (isEInk) state.scrollToItem(0) else state.animateScrollToItem(0)
        }
    }
    LazyColumn(
        state = state,
        contentPadding = PaddingValues(
            bottom = bottomInset,
        ),
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(books, key = { _, book -> book.bookUrl }) { index, book ->
            Box(
                modifier = Modifier
                    .animateItem()
                    .padding(
                        top = itemSpacing + 2.dp + if (index == 0) firstItemExtra else 0.dp,
                        bottom = itemSpacing + 2.dp +
                                if (index == books.lastIndex) lastItemExtra else 0.dp,
                    )
            ) {
                BookshelfListBookItem(
                    book = book,
                    appearance = appearance,
                    compact = compact,
                    highlightUnread = highlightUnread,
                    updating = !book.isLocal && book.bookUrl in updatingBookUrls,
                    showLastUpdateTime = showLastUpdateTime && !compact,
                    progressLabels = progressLabels,
                    coverRevision = coverRevision,
                    lastUpdateTick = lastUpdateTick,
                    onClick = { onOpenBook(book, it) },
                    onLongClick = { onOpenBookInfo(book) },
                    onMoreClick = { onOpenBookActions(book) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookshelfListBookItem(
    book: Book,
    appearance: BookshelfCardStyle,
    compact: Boolean,
    highlightUnread: Boolean,
    updating: Boolean,
    showLastUpdateTime: Boolean,
    progressLabels: BookshelfProgressLabels?,
    coverRevision: Int,
    lastUpdateTick: Long,
    onClick: (ShelfCoverAnchor) -> Unit,
    onLongClick: () -> Unit,
    onMoreClick: () -> Unit,
) {
    val context = LocalContext.current
    val minCardHeight = if (compact) 76.dp else 100.dp
    val contentInset = 7.dp
    val progressBottomInset = 1.dp
    val progressLabelHeight = progressLabels?.height ?: 0.dp
    // Keep the original details placement when the footer fits its normal line height.
    val extraDetailsInset = (progressLabelHeight - 12.dp).coerceAtLeast(0.dp)
    val lastLineInset = maxOf(34.dp, (progressLabels?.width ?: 0.dp) + 6.dp)
    val coverWidth = if (compact) 46.dp else 62.dp
    val coverHeight = if (compact) 60.dp else 84.dp
    val progressColor = Color(NgTheme.colors.primary)
    val anchor = rememberShelfCoverAnchor(book.bookUrl)
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val radius = dimensionResource(R.dimen.ng_radius_s)
    val shape = RoundedCornerShape(radius)
    val titleColor = colorResource(R.color.primaryText)
    val summaryColor = colorResource(R.color.tv_text_summary)
    val authorSummary = book.bookshelfAuthorText(context)
    val authorText = buildAnnotatedString {
        append(authorSummary)
        val unread = book.getUnreadChapterNum()
        if (highlightUnread && unread > 0) {
            val unreadText = context.getString(R.string.bookshelf_unread_chapters, unread)
            val start = authorSummary.lastIndexOf(unreadText)
            if (start >= 0) {
                addStyle(SpanStyle(color = progressColor), start, start + unreadText.length)
            }
        }
    }
    val lastUpdateText = if (showLastUpdateTime && !book.isLocal) {
        remember(book.latestChapterTime, lastUpdateTick) {
            book.latestChapterTime.toTimeAgo()
        }
    } else {
        null
    }

    NgBookshelfCardSurface(
        appearance = appearance,
        pressed = isPressed,
        cornerRadius = radius,
        contentPadding = PaddingValues(start = 10.dp, end = 14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(shape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = { onClick(anchor) },
                onLongClick = onLongClick,
            ),
    ) {
        // 默认上下留 7dp，文字较高时先各借用 2dp 留白，再增高整张卡片。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minCardHeight)
                .padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BookshelfCover(
                book = book,
                coverRevision = coverRevision,
                contentDescription = stringResource(R.string.img_cover),
                modifier = Modifier
                    .width(coverWidth)
                    .height(coverHeight)
                    .shelfCoverAnchor(anchor),
            )
            // 用真实行高排版。紧凑卡片有余量时均匀分配，不再把三行叠放在固定高度内。
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = minCardHeight - contentInset * 2)
                    .padding(start = BookshelfListDetailsGap, bottom = extraDetailsInset),
                verticalArrangement = if (compact) Arrangement.SpaceBetween else Arrangement.Center,
            ) {
                Text(
                    text = book.name,
                    color = titleColor,
                    fontSize = 16.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight(NgTheme.typography.contentNameWeight),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 60.dp, bottom = if (compact) 0.dp else 4.dp),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(end = 34.dp),
                ) {
                    BookshelfSummaryIcon(
                        icon = R.drawable.ic_author,
                        contentDescription = stringResource(R.string.author),
                    )
                    Text(
                        text = authorText,
                        color = summaryColor,
                        fontSize = BookshelfSummaryTextSize,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = when {
                            !compact -> Modifier.weight(1f)
                            book.durChapterTitle.isNullOrBlank() -> Modifier
                            else -> Modifier.reserveChapterWidth()
                        },
                    )
                    if (compact) {
                        Text(
                            text = "•",
                            color = summaryColor,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                        Text(
                            text = book.durChapterTitle.orEmpty(),
                            color = summaryColor,
                            fontSize = BookshelfSummaryTextSize,
                            lineHeight = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    } else if (lastUpdateText != null) {
                        Text(
                            text = lastUpdateText,
                            color = summaryColor,
                            fontSize = BookshelfSummaryTextSize,
                            lineHeight = 16.sp,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 6.dp),
                        )
                    }
                }
                if (!compact) {
                    BookshelfSummaryLine(
                        icon = R.drawable.ic_history,
                        contentDescription = stringResource(R.string.read_dur_progress),
                        text = book.durChapterTitle.orEmpty(),
                        modifier = Modifier.padding(end = 34.dp),
                    )
                }
                BookshelfSummaryLine(
                    icon = R.drawable.ic_book_last,
                    contentDescription = stringResource(R.string.lasted_show),
                    text = book.latestChapterTitle.orEmpty(),
                    modifier = Modifier.padding(end = lastLineInset, bottom = 4.dp),
                )
            }
        }

        if (progressLabels != null) {
            val iconSize = dimensionResource(R.dimen.desc_icon_size)
            val iconViewportWidth = iconSize - BookshelfSummaryIconPadding * 2
            // The circular outline starts at x=3 in the 24-unit icon viewport.
            val iconLeftInset = BookshelfSummaryIconPadding + iconViewportWidth * (3f / 24f)
            BookshelfListProgress(
                progress = bookshelfReadingProgress(
                    book.durChapterIndex, book.durChapterPos, book.totalChapterNum,
                ),
                labels = progressLabels,
                labelColor = summaryColor,
                progressColor = progressColor,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(
                        start = coverWidth + BookshelfListDetailsGap + iconLeftInset,
                        bottom = progressBottomInset,
                    ),
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = contentInset)
                .height(32.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.size(26.dp)) {
                if (updating) {
                    BookshelfLoading(modifier = Modifier.fillMaxSize())
                }
            }
            Spacer(Modifier.width(2.dp))
            Icon(
                painter = painterResource(R.drawable.ic_more_horiz),
                contentDescription = stringResource(R.string.more),
                tint = summaryColor,
                modifier = Modifier
                    .size(32.dp)
                    .combinedClickable(onClick = onMoreClick, onLongClick = {})
                    .padding(6.dp),
            )
        }
        if (book.isUpError) {
            Icon(
                painter = painterResource(R.drawable.ic_book_update_error),
                contentDescription = stringResource(R.string.update_book_fail),
                tint = Color.Unspecified,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = 5.dp,
                        bottom = maxOf(contentInset + 5.dp, progressLabelHeight + progressBottomInset),
                    )
                    .size(16.dp),
            )
        }
    }
}

// 作者按内容取宽，最多给分隔点和当前章预留三个字宽及点号两侧的间距。
private fun Modifier.reserveChapterWidth() = layout { measurable, constraints ->
    val available = if (constraints.hasBoundedWidth) {
        val reserved = minOf(constraints.maxWidth / 2, BookshelfSummaryTextSize.roundToPx() * 3 + 8.dp.roundToPx())
        constraints.copy(maxWidth = (constraints.maxWidth - reserved).coerceAtLeast(constraints.minWidth))
    } else {
        constraints
    }
    val author = measurable.measure(available)
    layout(author.width, author.height) { author.placeRelative(0, 0) }
}

private data class BookshelfProgressLabels(
    val formatter: NumberFormat,
    val style: TextStyle,
    val width: Dp,
    val height: Dp,
)

@Composable
private fun BookshelfListProgress(
    progress: Float,
    labels: BookshelfProgressLabels,
    labelColor: Color,
    progressColor: Color,
    modifier: Modifier = Modifier,
) {
    val percent = bookshelfReadingProgressPercent(progress)
    val label = labels.formatter.format(percent / 100.0)
    val description = stringResource(R.string.bookshelf_reading_progress_value, label)
    val trackColor = progressColor.copy(alpha = if (NgTheme.snapshot.isEInk) 0.3f else 0.14f)
    Row(
        modifier = modifier.clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(2.dp)
                .clip(CircleShape)
                .background(trackColor),
        ) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .fillMaxHeight()
                    .background(progressColor, CircleShape),
            )
        }
        Text(
            text = label,
            color = labelColor,
            style = labels.style,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun BookshelfSummaryLine(
    icon: Int,
    contentDescription: String,
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier,
    ) {
        BookshelfSummaryIcon(icon, contentDescription)
        Text(
            text = text,
            color = colorResource(R.color.tv_text_summary),
            fontSize = BookshelfSummaryTextSize,
            lineHeight = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun BookshelfSummaryIcon(
    icon: Int,
    contentDescription: String,
) {
    Icon(
        painter = painterResource(icon),
        contentDescription = contentDescription,
        tint = colorResource(R.color.tv_text_summary),
        modifier = Modifier
            .size(dimensionResource(R.dimen.desc_icon_size))
            .padding(horizontal = BookshelfSummaryIconPadding),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookshelfBookGrid(
    books: List<Book>,
    columns: Int,
    spacing: Int,
    showBookName: Int,
    coverRadius: Int,
    coverOptions: BookshelfCoverOptions,
    showUnread: Boolean,
    bottomInset: Dp,
    scrollToTopToken: Long,
    coverRevision: Int,
    isEInk: Boolean,
    updatingBookUrls: Set<String>,
    onOpenBook: (Book, ShelfCoverAnchor) -> Unit,
    onOpenBookInfo: (Book) -> Unit,
) {
    val state = rememberLazyGridState()
    val motion = rememberGridCoverMotion(coverOptions, state, columns, isEInk)
    val density = LocalDensity.current
    val itemSpacing = with(density) { spacing.toDp() }
    val edgeExtra = with(density) { 24.toDp() }
    val horizontalContentPadding = (
        BookshelfGridOuterEdge - itemSpacing - BookshelfGridItemInternalInset
    ).coerceAtLeast(0.dp)
    val spanCount = columns.coerceIn(2, 6)
    val lastRowIndex = books.lastIndex / spanCount
    LaunchedEffect(scrollToTopToken) {
        if (scrollToTopToken > 0L) {
            if (isEInk) state.scrollToItem(0) else state.animateScrollToItem(0)
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(spanCount),
        state = state,
        flingBehavior = rememberGridFlingBehavior(isEInk),
        contentPadding = PaddingValues(
            start = horizontalContentPadding,
            end = horizontalContentPadding,
            bottom = bottomInset,
        ),
        modifier = Modifier.fillMaxSize(),
    ) {
        gridItemsIndexed(books, key = { _, book -> book.bookUrl }) { index, book ->
            val rowIndex = index / spanCount
            BookshelfGridBookItem(
                book = book,
                motion = motion,
                index = index,
                columns = spanCount,
                modifier = Modifier.animateItem(),
                itemPadding = PaddingValues(
                    start = itemSpacing,
                    top = itemSpacing + if (rowIndex == 0) edgeExtra else 0.dp,
                    end = itemSpacing,
                    bottom = itemSpacing + if (rowIndex == lastRowIndex) edgeExtra else 0.dp,
                ),
                showBookName = showBookName,
                coverRadius = coverRadius,
                showUnread = showUnread,
                updating = !book.isLocal && book.bookUrl in updatingBookUrls,
                coverRevision = coverRevision,
                onClick = { onOpenBook(book, it) },
                onLongClick = { onOpenBookInfo(book) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookshelfGridBookItem(
    book: Book,
    motion: GridCoverMotion?,
    index: Int,
    columns: Int,
    modifier: Modifier = Modifier,
    itemPadding: PaddingValues,
    showBookName: Int,
    coverRadius: Int,
    showUnread: Boolean,
    updating: Boolean,
    coverRevision: Int,
    onClick: (ShelfCoverAnchor) -> Unit,
    onLongClick: () -> Unit,
) {
    val anchor = rememberShelfCoverAnchor(book.bookUrl)
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val layers = gridCoverLayers(
        motion, index, columns, coverRadius, interactionSource, book.name, itemPadding.calculateTopPadding(),
    )
    // 厚书的两个面在同一个外轮廓内裁剪，接缝不能再套原图的四角圆角。
    val imageRadius = if (layers == null) coverRadius else 0
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(itemPadding)
            .background(
                if (isFocused) colorResource(R.color.btn_bg_press) else Color.Transparent
            )
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onClick = { onClick(anchor) },
                onLongClick = onLongClick,
            )
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp)
                    .aspectRatio(3f / 4f)
                    .shelfCoverAnchor(anchor)
                    .then(layers?.book ?: Modifier)
                    .then(if (layers == null) Modifier.clip(RoundedCornerShape(imageRadius.coerceAtLeast(0).dp)) else Modifier),
            ) {
                NgBookCover(
                    book = book,
                    coverRadius = imageRadius,
                    revision = coverRevision,
                    onArtworkChanged = layers?.onArtworkChanged,
                    artworkOverlay = motion?.materials?.foil,
                    modifier = Modifier.fillMaxSize().then(layers?.artwork ?: Modifier),
                )
                layers?.reflection?.let { Spacer(Modifier.matchParentSize().then(it)) }
                if (showBookName == 2) {
                    val verticalBookName = remember(book.name) {
                        book.name.codePoints().toArray()
                            .joinToString("\n") { String(Character.toChars(it)) }
                    }
                    Text(
                        text = verticalBookName,
                        color = Color.White,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight(NgTheme.typography.contentNameWeight),
                        textAlign = TextAlign.Center,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .fillMaxHeight()
                            .padding(start = 4.dp, top = 8.dp, end = 4.dp, bottom = 4.dp),
                    )
                }
                if (book.isUpError) {
                    Icon(
                        painter = painterResource(R.drawable.ic_book_update_error),
                        contentDescription = stringResource(R.string.update_book_fail),
                        tint = Color.Unspecified,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 6.dp, bottom = 6.dp)
                            .size(16.dp),
                    )
                }
            }
            when {
                updating -> BookshelfLoading(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(22.dp),
                )

                showUnread -> BookshelfUnreadBadge(
                    count = book.getUnreadChapterNum(),
                    highlight = book.lastCheckCount > 0,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .wrapContentSize(),
                )
            }
        }
        if (showBookName == 0) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = book.name,
                color = colorResource(R.color.primaryText),
                fontSize = 12.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight(NgTheme.typography.contentNameWeight),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 30.dp),
            )
        }
    }
}

@Composable
private fun BookshelfCover(
    book: Book,
    modifier: Modifier = Modifier,
    coverRadius: Int? = null,
    contentDescription: String? = null,
    coverRevision: Int,
) {
    NgBookCover(
        book = book,
        modifier = modifier,
        coverRadius = coverRadius,
        contentDescription = contentDescription,
        revision = coverRevision,
    )
}

@Composable
private fun BookshelfLoading(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        NgRefreshRing(modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun BookshelfUnreadBadge(
    count: Int,
    highlight: Boolean,
    modifier: Modifier = Modifier,
) {
    NgBookshelfUnreadBadge(
        count = count,
        highlight = highlight,
        modifier = modifier,
    )
}
