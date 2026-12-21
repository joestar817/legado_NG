package io.legado.app.ui.config

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.help.config.LocalConfig
import io.legado.app.ui.design.components.NgStatusTagSpec
import io.legado.app.ui.design.components.NgStatusTagVariant
import io.legado.app.ui.design.components.compose.NgFloatingToolbarActionButton
import io.legado.app.ui.design.components.compose.NgGlassDefaults
import io.legado.app.ui.design.components.compose.NgLazyListFastScrollerVariant
import io.legado.app.ui.design.components.compose.NgMaterialRole
import io.legado.app.ui.design.components.compose.NgScrollFastScroller
import io.legado.app.ui.design.components.compose.NgStatusDot
import io.legado.app.ui.design.components.compose.NgVisualSurface
import io.legado.app.ui.design.components.compose.ngContentCardColor
import io.legado.app.ui.design.components.compose.ngDrawerSelectedTextColor
import io.legado.app.ui.design.components.compose.ngListCardBackground
import io.legado.app.ui.design.theme.NgTheme
import kotlin.math.roundToInt

private val VoiceGroupHeaderHeight = 52.dp
private val VoiceGroupHalfGap = 2.dp

internal class TtsVoiceViewMode(val grouped: Boolean, val toggle: () -> Unit)

/** 搜索时先列出所有命中项。搜索期间切换视图不会改变清空搜索后的偏好。 */
@Composable
internal fun rememberTtsVoiceViewMode(drawer: Boolean, searching: Boolean): TtsVoiceViewMode {
    var grouped by remember(drawer) {
        mutableStateOf(if (drawer) LocalConfig.ttsVoiceDrawerGrouped else LocalConfig.ttsVoiceManagerGrouped)
    }
    var groupResults by remember(searching) { mutableStateOf(false) }
    return TtsVoiceViewMode(if (searching) groupResults else grouped) {
        if (searching) {
            groupResults = !groupResults
        } else {
            grouped = !grouped
            if (drawer) LocalConfig.ttsVoiceDrawerGrouped = grouped else LocalConfig.ttsVoiceManagerGrouped = grouped
        }
    }
}

@Composable
internal fun TtsVoiceViewButton(mode: TtsVoiceViewMode, tint: Color) {
    NgFloatingToolbarActionButton(
        iconRes = if (mode.grouped) R.drawable.ic_groups else R.drawable.ic_chapter_list,
        contentDescription = stringResource(
            if (mode.grouped) R.string.book_source_view_list_title else R.string.book_source_view_group_title,
        ),
        iconSize = if (mode.grouped) 17.dp else 20.dp,
        onClick = mode.toggle,
        tint = tint,
    )
}

/** 每次至多展开一组，因此展开后该组标题的索引就是它在分组中的序号。 */
internal class TtsVoiceGroupState(sections: List<TtsVoiceSection<*>>) {
    private val initialCategory = (sections.singleOrNull()
        ?: sections.singleOrNull { it.currentNames.isNotEmpty() })?.category
    var expanded by mutableStateOf(initialCategory)
        private set
    val scroll = LazyListState(
        firstVisibleItemIndex = sections.indexOfFirst { it.category == initialCategory }.coerceAtLeast(0),
    )

    fun open(category: TtsVoiceCategory, index: Int) {
        expanded = category
        scroll.requestScrollToItem(index)
    }

    fun toggle(category: TtsVoiceCategory, index: Int) {
        if (category == expanded) {
            expanded = null
            scroll.requestScrollToItem(index)
        } else {
            open(category, index)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun <T : TtsVoiceListEntry> TtsVoiceGroupedList(
    sections: List<TtsVoiceSection<T>>,
    state: TtsVoiceGroupState,
    drawer: Boolean,
    modifier: Modifier = Modifier,
    row: @Composable (T, Boolean) -> Unit,
) {
    val expanded = state.expanded
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = state.scroll,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = if (drawer) 0.dp else 16.dp),
        ) {
            sections.forEachIndexed { index, section ->
                val open = section.category == expanded
                stickyHeader(key = "group:${section.category.name}") {
                    TtsVoiceGroupHeader(section, open, drawer) {
                        state.toggle(section.category, index)
                    }
                }
                if (open) {
                    itemsIndexed(
                        items = section.voices,
                        key = { _, item -> "voice:${item.key}" },
                        contentType = { _, _ -> "compactVoice" },
                    ) { position, item ->
                        // 展开组之前只有组头，行索引与标题只相差组内位置。
                        Box(Modifier.clipUnderVoiceHeader(state.scroll, index, index + 1 + position)) {
                            row(item, position == section.voices.lastIndex)
                        }
                    }
                }
            }
        }
        if (drawer) {
            VoiceGroupFastScroller(
                scroll = state.scroll,
                modifier = Modifier.align(Alignment.CenterEnd)
                    .padding(top = VoiceGroupHeaderHeight + VoiceGroupHalfGap),
            )
        }
    }
}

private data class VoiceScrollPosition(val before: Float = 0f, val after: Float = 0f) {
    val range: Float get() = before + after
    val fraction: Float get() = if (range > 0f) before / range else 0f
}

/** 可见项的第一项可能是固定组头。用实际滚动的首行计算进度，拖柄才会跟随组内滚动。 */
@Composable
private fun VoiceGroupFastScroller(scroll: LazyListState, modifier: Modifier) {
    val progress by remember(scroll) {
        derivedStateOf {
            val layout = scroll.layoutInfo
            val firstIndex = scroll.firstVisibleItemIndex
            val items = layout.visibleItemsInfo
            val first = items.firstOrNull { it.index == firstIndex }
            val last = items.lastOrNull()
            if (first == null || last == null || first.size == 0 || last.size == 0) {
                return@derivedStateOf VoiceScrollPosition()
            }
            val before = firstIndex + scroll.firstVisibleItemScrollOffset.toFloat() / first.size
            val after = layout.totalItemsCount - last.index - 1 +
                (last.offset + last.size - layout.viewportEndOffset).coerceAtLeast(0).toFloat() / last.size
            VoiceScrollPosition(before, after)
        }
    }
    NgScrollFastScroller(
        scrollFraction = progress.fraction,
        canScroll = scroll.canScrollForward || scroll.canScrollBackward,
        isScrollInProgress = scroll.isScrollInProgress,
        onScrollFractionChange = { fraction ->
            val last = scroll.layoutInfo.totalItemsCount - 1
            if (last >= 0) {
                val target = if (fraction >= 1f) last else (fraction * progress.range).roundToInt()
                scroll.requestScrollToItem(target.coerceIn(0, last))
            }
        },
        modifier = modifier,
        variant = NgLazyListFastScrollerVariant.FLOATING_HANDLE,
    )
}

/** 吸顶时遮住滚到组头下方的部分，避免白底或文字从半透明组头及上圆角露出。 */
private fun Modifier.clipUnderVoiceHeader(scroll: LazyListState, header: Int, row: Int) = drawWithContent {
    // 一行至少 52 dp，54 dp 的组头最多与最前面的三行相交。滚动偏移只在绘制阶段读取。
    if (row > scroll.firstVisibleItemIndex + 2) return@drawWithContent drawContent()
    val visible = scroll.layoutInfo.visibleItemsInfo
    val title = visible.firstOrNull { it.index == header } ?: return@drawWithContent drawContent()
    val item = visible.firstOrNull { it.index == row } ?: return@drawWithContent drawContent()
    val overlap = title.offset + title.size - item.offset
    when {
        overlap <= 0 -> drawContent()
        overlap < size.height -> clipRect(top = overlap.toFloat()) { this@drawWithContent.drawContent() }
    }
}

@Composable
private fun TtsVoiceGroupHeader(
    section: TtsVoiceSection<*>,
    expanded: Boolean,
    drawer: Boolean,
    onToggle: () -> Unit,
) {
    val category = section.category
    val title = stringResource(category.title)
    val status = stringResource(if (expanded) R.string.tts_group_expanded else R.string.tts_group_collapsed)
    val shape = if (expanded) RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp) else RoundedCornerShape(10.dp)
    val surface = if (drawer) ngContentCardColor().copy(alpha = 0.70f) else colorResource(R.color.ng_content_card_surface)
    NgVisualSurface(
        modifier = Modifier.fillMaxWidth().padding(
            top = VoiceGroupHalfGap, bottom = if (expanded) 0.dp else VoiceGroupHalfGap,
        ),
        role = NgMaterialRole.CONTROL,
        cornerRadius = 10.dp,
        shape = shape,
        style = NgGlassDefaults.bookDetailStyle(containerColor = surface),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(VoiceGroupHeaderHeight)
                .semantics { stateDescription = status }
                .clickable(role = Role.Button, onClick = onToggle)
                .padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val icon = when (category.gender) {
                "男" -> R.drawable.ic_tts_gender_male
                "女" -> R.drawable.ic_tts_gender_female
                else -> if (category == TtsVoiceCategory.SYSTEM) R.drawable.ic_settings else R.drawable.ic_menu_tabler_microphone
            }
            val tint = when (category.gender) {
                "男" -> colorResource(R.color.ng_tts_gender_male)
                "女" -> colorResource(R.color.ng_tts_gender_female)
                else -> Color(NgTheme.colors.onSurfaceVariant)
            }
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), null, Modifier.size(18.dp), tint = tint)
            }
            Text(
                title, modifier = Modifier.padding(start = 9.dp).weight(1f),
                color = Color(NgTheme.colors.onSurface).copy(alpha = 0.9f),
                fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (drawer && !expanded && section.currentNames.isNotEmpty()) {
                Text(
                    text = section.currentNames,
                    modifier = Modifier.widthIn(max = 112.dp).padding(end = 12.dp),
                    color = ngDrawerSelectedTextColor(surface),
                    fontSize = 12.sp, fontWeight = FontWeight(NgTheme.typography.contentNameWeight),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                Modifier.widthIn(min = 28.dp).heightIn(min = 20.dp).clip(RoundedCornerShape(10.dp))
                    .background(Color(NgTheme.colors.surfaceContainerLow)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    section.voices.size.toString(), Modifier.padding(horizontal = 7.dp),
                    color = Color(NgTheme.colors.onSurfaceVariant).copy(alpha = 0.82f),
                    fontSize = 11.sp, maxLines = 1,
                )
            }
            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(R.drawable.ic_chevron_right_20), null,
                    Modifier.size(18.dp).rotate(if (expanded) 90f else 0f),
                    tint = Color(NgTheme.colors.onSurfaceVariant).copy(alpha = 0.82f),
                )
            }
        }
    }
}

@Composable
internal fun TtsCompactVoiceRow(
    item: TtsVoiceListEntry,
    last: Boolean,
    drawer: Boolean,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    marked: Boolean = false,
    trailing: @Composable RowScope.() -> Unit,
) {
    val shape = if (last) RoundedCornerShape(bottomStart = 10.dp, bottomEnd = 10.dp) else RectangleShape
    val surface = if (drawer) ngContentCardColor() else colorResource(R.color.ng_translucent_management_card_surface)
    val accent = Color(NgTheme.colors.primary)
    Box(
        Modifier.fillMaxWidth().padding(bottom = if (last) VoiceGroupHalfGap else 0.dp)
            .clip(shape).ngListCardBackground(surface).then(modifier),
    ) {
        if (item.selected) {
            Box(Modifier.align(Alignment.CenterStart).width(5.dp).height(36.dp)
                .clip(RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)).background(accent))
        } else if (marked) {
            NgStatusDot(
                spec = NgStatusTagSpec(
                    text = stringResource(R.string.tts_voice_independent_tag),
                    variant = NgStatusTagVariant.SUCCESS,
                ),
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 5.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).alpha(if (dimmed) 0.48f else 1f)
                // 抽屉右侧的 24 dp 浮动手柄不能盖住 40 dp 试听按钮里的耳机。
                .padding(start = 18.dp, end = if (drawer) 18.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TtsCompactVoiceLabel(item, drawer, surface, Modifier.weight(1f))
            trailing()
        }
        if (!last) {
            HorizontalDivider(
                Modifier.align(Alignment.BottomCenter).padding(start = 18.dp, end = 12.dp),
                thickness = 0.6.dp, color = Color(NgTheme.colors.outlineVariant).copy(alpha = 0.24f),
            )
        }
    }
}

@Composable
private fun TtsCompactVoiceLabel(item: TtsVoiceListEntry, drawer: Boolean, surface: Color, modifier: Modifier) {
    val languages = item.languageLabels
    val info = item.style?.substringBefore("、")?.takeIf { it.isNotBlank() && it != item.name }?.take(6)
    BoxWithConstraints(modifier) {
        val current = item.selected && (maxWidth >= 191.dp || languages.size <= 1)
        val showStyle = !item.selected && info != null && languages.size <= 1 &&
            maxWidth >= (item.name.length * 17 + info.length * 12 + 92).dp
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                item.name, modifier = Modifier.weight(1f, fill = false),
                fontSize = 16.sp, fontWeight = FontWeight(NgTheme.typography.contentNameWeight),
                color = if (item.selected) ngDrawerSelectedTextColor(surface) else Color(NgTheme.colors.onSurface),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            when (item.genderLabel) {
                "男" -> TtsVoiceGenderIcon(R.drawable.ic_tts_gender_male, R.color.ng_tts_gender_male)
                "女" -> TtsVoiceGenderIcon(R.drawable.ic_tts_gender_female, R.color.ng_tts_gender_female)
            }
            val labels = if (languages.size > 2) listOf(languages.first(), "+${languages.size - 1}") else languages
            labels.forEach { label ->
                if (drawer) {
                    TtsVoiceTagChip(label, R.color.ng_tts_language, R.color.ng_tts_language_container, Modifier.padding(start = 6.dp))
                } else {
                    TtsEngineVoiceLanguageTag(label)
                }
            }
            if (current || showStyle) {
                val tagSurface = colorResource(
                    if (current) R.color.ng_tts_language_container else R.color.ng_tts_tag_blue_container
                )
                Text(
                    text = if (current) stringResource(R.string.tts_group_current) else info.orEmpty(),
                    modifier = Modifier.padding(start = 7.dp)
                        .background(tagSurface, RoundedCornerShape(7.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    color = if (current) ngDrawerSelectedTextColor(tagSurface) else colorResource(R.color.ng_tts_tag_blue),
                    fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
