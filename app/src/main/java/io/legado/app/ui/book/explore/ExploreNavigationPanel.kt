package io.legado.app.ui.book.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.ui.design.components.compose.NgGlassDefaults
import io.legado.app.ui.design.components.compose.NgGlassSurface
import io.legado.app.ui.design.components.compose.NgMaterialRole
import io.legado.app.ui.design.components.compose.NgSearchBar
import io.legado.app.ui.design.components.compose.NgSearchBarColorMode
import io.legado.app.ui.design.components.compose.NgSearchBarVariant
import io.legado.app.ui.design.components.compose.ngDrawerContentCardColor
import io.legado.app.ui.design.theme.NgTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

internal enum class ExplorePanel { SOURCES, CATEGORIES }

internal val ExploreToolbarHeight = 44.dp

/** 宿主已扣除各自的工具栏、系统栏和键盘，面板下方留出点外关闭的空间。 */
internal fun explorePanelHeightLimit(availableHeight: Dp): Dp = minOf(availableHeight * 0.75f, 480.dp)

/** 和书单同窗，两个面板分别锚定书源、频道。键盘只压缩面板可用空间。 */
@Composable
internal fun ExploreNavigationPanel(
    panel: ExplorePanel,
    anchorX: Float?,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val top = if (panel == ExplorePanel.CATEGORIES) ExploreToolbarHeight else 0.dp
    val corner = NgTheme.shapes.mediumDp.dp
    var panelLeft by remember { mutableStateOf(0f) }
    val shape = remember(corner, anchorX, panelLeft) {
        ExploreCategoryBubbleShape(corner, anchorX?.minus(panelLeft))
    }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { onDismiss() } })
        Box(
            Modifier.matchParentSize().navigationBarsPadding()
                .padding(start = 14.dp, end = 14.dp, top = top + 4.dp, bottom = 8.dp)
                .clip(RoundedCornerShape(corner))
                .background(Color.Black.copy(alpha = 0.10f))
        )
        NgGlassSurface(
            modifier = Modifier.fillMaxWidth()
                .navigationBarsPadding().imePadding()
                .padding(start = 14.dp, end = 14.dp, top = top, bottom = 8.dp)
                .onGloballyPositioned { panelLeft = it.boundsInRoot().left }
                .pointerInput(Unit) { detectTapGestures { } },
            role = NgMaterialRole.CONTROL,
            liquidCornerRadius = corner,
            shape = shape,
            contentPadding = PaddingValues(top = 4.dp),
            style = NgGlassDefaults.contentCardStyle(),
        ) {
            content()
        }
    }
}

/** 两栏按内容测量，行高取较高一栏。分组底色跟随整行，不反过来撑满最大高度。 */
@Composable
internal fun ExploreNavigationColumns(
    groupWidth: Dp,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Box(modifier.fillMaxWidth()) {
        if (groupWidth > 0.dp) {
            Spacer(
                Modifier.matchParentSize().wrapContentWidth(Alignment.Start).width(groupWidth)
                    .background(Color(NgTheme.colors.primary).copy(alpha = 0.045f))
            )
        }
        Row(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
internal fun ExploreGroupColumn(
    labels: List<String>,
    selectedIndex: Int,
    listState: LazyListState,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    rowHeight: Dp = 35.dp,
) {
    val primary = Color(NgTheme.colors.primary)
    val surface = Color(NgTheme.colors.selectedContainer)
    LazyColumn(
        state = listState,
        modifier = modifier.selectableGroup().exploreScrollThumb(listState),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
    ) {
        itemsIndexed(labels, key = { index, label -> "$index:$label" }) { index, label ->
            val selected = selectedIndex == index
            Box(
                Modifier.fillMaxWidth().heightIn(min = rowHeight)
                    .padding(vertical = 1.5.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) surface else Color.Transparent)
                    .selectable(selected, role = Role.RadioButton) { onSelected(index) },
                contentAlignment = Alignment.CenterStart,
            ) {
                if (selected) {
                    Box(Modifier.size(3.dp, 18.dp).background(primary, RoundedCornerShape(2.dp)))
                }
                Text(
                    text = label,
                    modifier = Modifier.padding(start = 10.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
                    color = if (selected) primary else colorResource(R.color.primaryText),
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun Modifier.exploreScrollThumb(state: LazyListState): Modifier {
    val color = colorResource(R.color.secondaryText).copy(alpha = 0.30f)
    return drawWithContent {
        drawContent()
        val info = state.layoutInfo
        if (!state.canScrollBackward && !state.canScrollForward) return@drawWithContent
        val first = info.visibleItemsInfo.firstOrNull() ?: return@drawWithContent
        val count = info.totalItemsCount.coerceAtLeast(1)
        val height = 46.dp.toPx().coerceAtMost(size.height)
        val width = 2.dp.toPx()
        val rows = (size.height / first.size.coerceAtLeast(1)).coerceAtMost(count.toFloat())
        val position = first.index - first.offset.toFloat() / first.size.coerceAtLeast(1)
        val progress = if (!state.canScrollForward) 1f else (position / (count - rows).coerceAtLeast(1f))
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width - width, (size.height - height) * progress.coerceIn(0f, 1f)),
            size = Size(width, height),
            cornerRadius = CornerRadius(width / 2),
        )
    }
}

/** 在同一详情内重新打开时保留分组与左右栏位置，搜索结果有独立的滚动位置。 */
internal class ExploreSourcePanelState {
    var groupKey by mutableStateOf<String?>(null)
    val groups = LazyListState()
    val sources = LazyListState()
}

@Composable
internal fun ExploreSourcePanel(
    options: Flow<ExploreSourceOptions>,
    selection: ExploreSourcePanelState,
    currentUrl: String?,
    onSource: (BookSourcePart) -> Unit,
    onShowError: (String) -> Unit,
) {
    val catalog by options.collectAsState(initial = null)
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // 书源面板用满限高，加载、切组与搜索时不随列表长度跳动。
        val panelModifier = Modifier.fillMaxWidth().height(explorePanelHeightLimit(maxHeight))
            .testTag("explore_source_panel")
        val snapshot = catalog
        val error = snapshot?.error
        if (snapshot == null || error != null) {
            Box(panelModifier) {
                if (error != null) ExploreErrorRow(error, onShowError)
                else ExploreStatusRow(stringResource(R.string.is_loading), loading = true)
            }
            return@BoxWithConstraints
        }
        val groups = snapshot.groups
        val group = remember(snapshot, selection.groupKey, currentUrl) {
            snapshot.groupFor(selection.groupKey, currentUrl)
        } ?: return@BoxWithConstraints
        LaunchedEffect(snapshot) {
            if (selection.groupKey != group.key) {
                selection.groupKey = group.key
                selection.groups.scrollToItem((groups.indexOf(group) - 3).coerceAtLeast(0))
                val current = group.sources.indexOfFirst { it.bookSourceUrl == currentUrl }
                selection.sources.scrollToItem((current - 2).coerceAtLeast(0))
            }
        }
        val search = query.trim()
        val searching = search.isNotEmpty()
        val displayed = remember(snapshot, group, search) {
            if (!searching) group.sources else groups.first { it.key == ALL_EXPLORE_SOURCES }
                .sources.filter { it.bookSourceName.contains(search, ignoreCase = true) }
        }
        val searchState = key(search) { rememberLazyListState() }
        val list = if (searching) searchState else selection.sources
        val groupWidth = maxWidth / 3
        ExploreNavigationColumns(groupWidth, panelModifier) {
            ExploreGroupColumn(
                labels = remember(groups) { groups.map { it.label } },
                selectedIndex = if (searching) groups.indexOfFirst { it.key == ALL_EXPLORE_SOURCES }
                    else groups.indexOf(group),
                listState = selection.groups,
                onSelected = { index ->
                    focus.clearFocus()
                    query = ""
                    val next = groups[index].key
                    if (selection.groupKey != next) {
                        selection.groupKey = next
                        scope.launch { selection.sources.scrollToItem(0) }
                    }
                },
                modifier = Modifier.width(groupWidth).fillMaxHeight(),
                rowHeight = 41.dp,
            )
            Column(Modifier.weight(1f).padding(start = 10.dp, end = 8.dp, top = 9.dp, bottom = 6.dp)) {
                NgSearchBar(
                    query = query,
                    onQueryChange = { query = it },
                    hint = stringResource(R.string.search_book_source),
                    variant = NgSearchBarVariant.TOOLBAR,
                    colorMode = NgSearchBarColorMode.PANEL,
                    containerColor = ngDrawerContentCardColor(),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    onSearch = { focus.clearFocus() },
                )
                LazyColumn(
                    state = list,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                        .padding(top = 3.dp).selectableGroup().exploreScrollThumb(list).testTag("explore_sources"),
                ) {
                    if (displayed.isEmpty()) {
                        item { ExploreStatusRow(stringResource(if (searching) R.string.empty else R.string.explore_empty)) }
                    }
                    itemsIndexed(displayed, key = { _, item -> item.bookSourceUrl }) { index, source ->
                        val selected = source.bookSourceUrl == currentUrl
                        if (index > 0 && !selected && displayed[index - 1].bookSourceUrl != currentUrl) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                thickness = 0.5.dp,
                                color = colorResource(R.color.secondaryText).copy(alpha = 0.12f),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 41.dp)
                                .padding(vertical = 2.dp).clip(RoundedCornerShape(10.dp))
                                .background(if (selected) Color(NgTheme.colors.selectedContainer) else Color.Transparent)
                                .selectable(selected, role = Role.RadioButton) {
                                    focus.clearFocus()
                                    onSource(source)
                                }
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val color = if (selected) Color(NgTheme.colors.primary) else colorResource(R.color.primaryText)
                            Text(
                                text = source.bookSourceName,
                                modifier = Modifier.weight(1f),
                                color = color,
                                fontSize = 14.sp,
                                lineHeight = 19.sp,
                                fontWeight = FontWeight.Normal,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (selected) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp), color)
                        }
                    }
                }
            }
        }
    }
}
