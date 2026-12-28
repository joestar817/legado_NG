package io.legado.app.ui.book.explore

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.ui.design.components.compose.NgFilterChip
import io.legado.app.ui.design.components.compose.NgFilterChipItem
import io.legado.app.ui.design.components.compose.NgFilterChipVariant
import io.legado.app.ui.design.components.compose.ngChipTrailingFade
import io.legado.app.ui.main.explore.ExploreKindItem
import io.legado.app.ui.main.explore.rememberExploreKindLabel
import io.legado.app.ui.main.explore.rememberExploreSourceJsExtensions
import kotlinx.coroutines.flow.collect

/** 只观察书单已消费的纵向位移，不抢手势，也不把跳页或面板滚动当作阅读方向。 */
internal class ExploreCategoryScroll(private val threshold: Float) : NestedScrollConnection {
    var expanded by mutableStateOf(true)
        private set
    private var distance = 0f

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || consumed.y == 0f) return Offset.Zero
        if (distance * consumed.y < 0f) distance = 0f
        distance += consumed.y
        if (distance <= -threshold) expanded = false
        if (distance >= threshold) expanded = true
        return Offset.Zero
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        // 快速轻扫时，手指可能还没走完阈值就已松手。
        if (distance < 0f && available.y < -threshold * 16) expanded = false
        if (distance > 0f && available.y > threshold * 16) expanded = true
        distance = 0f
        return Velocity.Zero
    }

    fun show() {
        expanded = true
        distance = 0f
    }
}

@Composable
internal fun ExploreKindSections.channelLabels(): List<String> {
    val fallback = stringResource(R.string.explore_category_default)
    val ungrouped = stringResource(R.string.no_group)
    return remember(this, fallback, ungrouped) {
        if (!useTopLevelGroups) emptyList() else sections.map { section ->
            section.header?.let { sanitizeExploreDetailLabel(it.displaySectionLabel()).ifBlank { fallback } }
                ?: ungrouped
        }
    }
}

@Composable
internal fun exploreCategoryLabel(kind: ExploreKind, state: ExploreShowUiState): String {
    val name = if (state.infoMap != null) {
        rememberExploreKindLabel(kind, state.source, state.infoMap).value
    } else {
        kind.displaySectionLabel()
    }
    val fallback = stringResource(R.string.explore_category_default)
    return remember(name, fallback) { sanitizeExploreDetailLabel(name).ifBlank { fallback } }
}

/** 同一个 URL 可以在菜单中出现多次。只给同址条目加序号，其他分类插入时保留原位置。 */
private fun categoryKeys(items: List<ExploreKind>): List<String> {
    val occurrences = mutableMapOf<String, Int>()
    return items.map { item ->
        val url = item.url.orEmpty()
        val count = occurrences[url] ?: 0
        occurrences[url] = count + 1
        "$count:$url"
    }
}

@Composable
internal fun ExploreQuickCategories(
    items: List<ExploreKind>,
    state: ExploreShowUiState,
    selected: Int,
    onSelect: (ExploreKind) -> Unit,
) {
    val keys = remember(items) { categoryKeys(items) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (selected - 2).coerceAtLeast(0))
    LaunchedEffect(keys, selected) {
        if (selected < 0) return@LaunchedEffect
        // 等标签行完成布局后再判断选中项是否被边缘遮挡。
        withFrameNanos { }
        val layout = list.layoutInfo
        val visible = layout.visibleItemsInfo.firstOrNull { it.index == selected }
        if (visible == null) {
            list.scrollToItem(selected)
        } else {
            // 只移动让选中项露出的距离，避免每次滑到边缘都把新分类跳到最左侧。
            val fade = if (list.canScrollForward) (layout.viewportSize.width * 0.06f).toInt() else 0
            val end = layout.viewportEndOffset - layout.afterContentPadding - fade
            val excess = visible.offset + visible.size - end
            when {
                visible.offset < 0 || visible.size > end -> list.animateScrollBy(visible.offset.toFloat())
                excess > 0 -> list.animateScrollBy(excess.toFloat())
            }
        }
    }
    LazyRow(
        state = list,
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().testTag("explore_categories")
            .selectableGroup().ngChipTrailingFade(list.canScrollForward),
    ) {
        items(items.size, key = { keys[it] }) { index ->
            val kind = items[index]
            NgFilterChip(
                item = NgFilterChipItem(keys[index], exploreCategoryLabel(kind, state)),
                selected = index == selected,
                onClick = { onSelect(kind) },
                variant = NgFilterChipVariant.SINGLE_CHOICE,
            )
        }
    }
}

/** 只给书单区域翻页。相邻页先展示分类名，停稳后再沿用点标签的选择与加载逻辑。 */
@Composable
internal fun ExploreCategoryPager(
    items: List<ExploreKind>,
    state: ExploreShowUiState,
    pager: PagerState?,
    selected: Int,
    enabled: Boolean,
    onSelect: (ExploreKind) -> Unit,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    if (pager == null) {
        Box(modifier) { content() }
        return
    }
    val keys = remember(items) { categoryKeys(items) }
    val onPageSelected by rememberUpdatedState { index: Int ->
        items.getOrNull(index)?.let(onSelect)
    }
    key(pager) {
        LaunchedEffect(pager, selected, enabled) {
            // 下拉选择、点标签或切源时由当前分类定位，不能由旧的翻页位置反向覆盖。
            if (pager.settledPage != selected || pager.isScrollInProgress) pager.scrollToPage(selected)
            if (!enabled) return@LaunchedEffect
            snapshotFlow { pager.settledPage }.collect { index ->
                if (index != selected) onPageSelected(index)
            }
        }
        BoxWithConstraints(modifier) {
            HorizontalPager(
                state = pager,
                key = { keys[it] },
                userScrollEnabled = enabled,
                flingBehavior = PagerDefaults.flingBehavior(
                    state = pager, snapPositionalThreshold = (64.dp / maxWidth).coerceIn(0f, 0.5f),
                ),
                modifier = Modifier.fillMaxSize(),
            ) { index ->
                if (index == selected) {
                    content()
                } else {
                    Box(Modifier.fillMaxSize().clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
                        ExploreStatusRow(exploreCategoryLabel(items[index], state))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExploreCategoryPanel(
    state: ExploreShowUiState,
    sections: ExploreKindSections,
    labels: List<String>,
    activeIndex: Int,
    selectedIndex: Int,
    onSelect: (ExploreKind) -> Unit,
    onRefreshKinds: () -> Unit,
    onShowError: (String) -> Unit,
) {
    // 左栏是本次展开的预览，关闭即丢弃。只有右栏的分类能提交书单选择。
    var preview by remember(sections, activeIndex) { mutableStateOf(activeIndex) }
    val grouped = sections.useTopLevelGroups
    val controls = remember(sections) { calculateExploreDetailKindRows(sections.controls) }
    val categories = sections.sections.getOrNull(preview)?.items.orEmpty()
    val columns = if (grouped) 2 else 3
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val panelLimit = explorePanelHeightLimit(maxHeight)
        val groupWidth = if (grouped) maxWidth / 3 else 0.dp
        val controlsLimit = if (categories.isEmpty()) panelLimit else panelLimit / 2
        Column(Modifier.fillMaxWidth().heightIn(max = panelLimit).testTag("explore_category_panel")) {
            if (state.kindsError != null) {
                ExploreErrorRow(state.kindsError, onShowError)
            }
            if (state.isKindsLoading && state.kinds.isEmpty()) {
                ExploreStatusRow(stringResource(R.string.is_loading), loading = true)
            }
            if (controls.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = controlsLimit)
                        .verticalScroll(rememberScrollState()).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ExploreControlRows(state, controls, onSelect, onRefreshKinds, onShowError)
                }
            }
            if (categories.isNotEmpty()) {
                ExploreNavigationColumns(groupWidth) {
                    if (grouped) {
                        ExploreGroupColumn(
                            labels = labels,
                            selectedIndex = preview,
                            listState = rememberLazyListState((activeIndex - 3).coerceAtLeast(0)),
                            onSelected = { preview = it },
                            modifier = Modifier.width(groupWidth),
                        )
                    }
                    key(preview) {
                        val keys = remember(categories) { categoryKeys(categories) }
                        val selected = if (preview == activeIndex) selectedIndex else -1
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            state = rememberLazyGridState(
                                initialFirstVisibleItemIndex = (selected - 2 * columns).coerceAtLeast(0)
                            ),
                            modifier = Modifier.weight(1f).selectableGroup().testTag("explore_category_grid"),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(13.dp),
                            contentPadding = PaddingValues(12.dp),
                        ) {
                            items(categories.size, key = { keys[it] }) { index ->
                                val kind = categories[index]
                                NgFilterChip(
                                    item = NgFilterChipItem(keys[index], exploreCategoryLabel(kind, state)),
                                    selected = selected == index,
                                    onClick = { onSelect(kind) },
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalPadding = 6.dp,
                                    variant = NgFilterChipVariant.SINGLE_CHOICE_GRID,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExploreControlRows(
    state: ExploreShowUiState,
    rows: List<List<Pair<ExploreKind, Int>>>,
    onSelect: (ExploreKind) -> Unit,
    onRefreshKinds: () -> Unit,
    onShowError: (String) -> Unit,
) {
    val infoMap = state.infoMap ?: return
    val js = rememberExploreSourceJsExtensions(state.source, infoMap, onRefreshKinds)
    val fallback = stringResource(R.string.explore_category_default)
    rows.forEach { row ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            row.forEach { (kind, span) ->
                ExploreKindItem(
                    kind = kind,
                    source = state.source,
                    infoMap = infoMap,
                    sourceJsExtensions = js,
                    onOpenKind = onSelect,
                    onShowError = onShowError,
                    displayLabelTransform = { sanitizeExploreDetailLabel(it).ifBlank { fallback } },
                    modifier = Modifier.weight(span.toFloat()),
                )
            }
            val remaining = EXPLORE_DETAIL_MAX_SPAN - row.sumOf { it.second }
            if (remaining > 0) Spacer(Modifier.weight(remaining.toFloat()))
        }
    }
}
