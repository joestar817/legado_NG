package io.legado.app.ui.config

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.help.ai.PortraitStyle
import io.legado.app.ui.design.components.compose.NgCheckbox
import io.legado.app.ui.design.components.compose.NgExpandableActionMenu
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuItem
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuWidthVariant
import io.legado.app.ui.design.components.compose.NgFlatActionRail
import io.legado.app.ui.design.components.compose.NgFlatActionRailItem
import io.legado.app.ui.design.components.compose.NgFlatActionRailVariant
import io.legado.app.ui.design.components.compose.NgFloatingToolbarBackButton
import io.legado.app.ui.design.components.compose.NgGlassDefaults
import io.legado.app.ui.design.components.compose.NgGlassSurface
import io.legado.app.ui.design.components.compose.NgMaterialRole
import io.legado.app.ui.design.components.compose.NgPopupToggleState
import io.legado.app.ui.design.components.compose.NgSearchBar
import io.legado.app.ui.design.components.compose.NgSearchBarVariant
import io.legado.app.ui.design.components.compose.NgSwitchControl
import io.legado.app.ui.design.components.compose.NgSwitchControlVariant
import io.legado.app.ui.design.components.compose.ngDraggedItem
import io.legado.app.ui.design.components.compose.ngReorderAfterLongPress
import io.legado.app.ui.design.components.compose.ngSlideSelect
import io.legado.app.ui.design.components.compose.rememberNgLazyReorderState
import io.legado.app.ui.design.components.compose.rememberNgLazySlideSelectState
import io.legado.app.ui.design.components.compose.rememberNgMenuOpened
import io.legado.app.ui.design.theme.NgTheme

private val styleItemActions = listOf(
    NgExpandableActionMenuItem(R.string.edit, R.string.edit, R.drawable.ic_menu_tabler_edit),
    NgExpandableActionMenuItem(
        itemId = R.string.delete,
        titleRes = R.string.delete,
        iconRes = R.drawable.ic_book_info_delete,
        dividerBefore = true,
        danger = true,
    ),
)

private val templateActions = listOf(
    NgExpandableActionMenuItem(R.string.ai_scene_style_copy, R.string.ai_scene_style_copy, R.drawable.ic_menu_tabler_copy),
)

private val styleSelectionActions = listOf(
    NgExpandableActionMenuItem(
        itemId = R.string.enable_selection,
        titleRes = R.string.enable_selection,
        iconRes = R.drawable.ic_menu_tabler_circle_check,
    ),
    NgExpandableActionMenuItem(
        itemId = R.string.disable_selection,
        titleRes = R.string.disable_selection,
        iconRes = R.drawable.ic_menu_tabler_ban,
    ),
    NgExpandableActionMenuItem(
        itemId = R.string.delete,
        titleRes = R.string.delete,
        iconRes = R.drawable.ic_book_info_delete,
        dividerBefore = true,
        danger = true,
    ),
)

@Composable
internal fun AiImageStyleManagementScreen(
    styles: List<PortraitStyle>,
    onBack: () -> Unit,
    onSave: (String?, String, String) -> Boolean,
    onEnabledChange: (Set<String>, Boolean) -> Unit,
    onDelete: (Set<String>) -> Unit,
    onReorder: (List<String>) -> Unit,
    templateIds: Set<String> = emptySet(),
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    var isEditing by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingIds by remember { mutableStateOf(emptySet<String>()) }
    val normalizedQuery = query.trim()
    val visibleStyles = remember(styles, normalizedQuery) {
        if (normalizedQuery.isEmpty()) {
            styles
        } else {
            styles.filter { style ->
                style.name.contains(normalizedQuery, ignoreCase = true) ||
                    style.prompt.contains(normalizedQuery, ignoreCase = true)
            }
        }
    }
    val visibleIds = remember(visibleStyles) { visibleStyles.mapTo(linkedSetOf(), PortraitStyle::id) }
    val visibleSelection = selectedIds.intersect(visibleIds)
    val deletableSelection = visibleSelection - templateIds
    LaunchedEffect(visibleIds) {
        selectedIds = selectedIds.intersect(visibleIds)
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        PortraitStyleToolbar(
            query = query,
            onQueryChange = { query = it },
            onBack = onBack,
            onAdd = {
                editingId = null
                isEditing = true
            },
        )
        PortraitStyleList(
            styles = visibleStyles,
            templateIds = templateIds,
            selectedIds = visibleSelection,
            searching = normalizedQuery.isNotEmpty(),
            onSelectionChange = { id, checked ->
                selectedIds = if (checked) selectedIds + id else selectedIds - id
            },
            onEdit = { id ->
                editingId = id
                isEditing = true
            },
            onEnabledChange = { id, enabled -> onEnabledChange(setOf(id), enabled) },
            onDelete = { id -> deletingIds = setOf(id) },
            onReorder = onReorder,
            modifier = Modifier.weight(1f),
        )
        PortraitStyleSelectionBar(
            selectedCount = visibleSelection.size,
            hasStyles = visibleIds.isNotEmpty(),
            onSelectAll = { selectedIds = visibleIds },
            onInvertSelection = { selectedIds = visibleIds - visibleSelection },
            onEnabledChange = { enabled -> onEnabledChange(visibleSelection, enabled) },
            onDelete = if (deletableSelection.isNotEmpty()) ({ deletingIds = deletableSelection }) else null,
        )
    }

    val editingStyle = editingId?.let { id -> styles.firstOrNull { it.id == id } }
    val copyTemplate = editingStyle?.id?.let(templateIds::contains) == true
    if (isEditing && (editingId == null || editingStyle != null)) {
        AiPortraitStyleEditDialog(
            style = editingStyle,
            sceneStyle = templateIds.isNotEmpty(),
            copyTemplate = copyTemplate,
            onCancel = { isEditing = false },
            onSave = { name, prompt ->
                if (onSave(editingId.takeUnless { copyTemplate }, name, prompt)) isEditing = false
            },
        )
    }
    if (deletingIds.isNotEmpty()) {
        AiPortraitStyleDeleteDialog(
            styleName = deletingIds.singleOrNull()?.let { id ->
                styles.firstOrNull { it.id == id }?.name
            },
            onCancel = { deletingIds = emptySet() },
            onConfirm = {
                onDelete(deletingIds)
                deletingIds = emptySet()
            },
        )
    }
}

@Composable
private fun PortraitStyleToolbar(
    query: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onAdd: () -> Unit,
) {
    NgGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 14.dp, top = 8.dp, end = 14.dp, bottom = 4.dp),
        role = NgMaterialRole.CONTROL,
        shape = RoundedCornerShape(NgTheme.shapes.mediumDp.dp),
        style = NgGlassDefaults.bookDetailStyle(
            containerColor = colorResource(R.color.ng_bookshelf_manage_header_surface),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(end = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NgFloatingToolbarBackButton(onClick = onBack)
            NgSearchBar(
                query = query,
                onQueryChange = onQueryChange,
                hint = stringResource(R.string.ai_portrait_style_search),
                modifier = Modifier.weight(1f),
                variant = NgSearchBarVariant.TOOLBAR,
                containerColor = Color.Transparent,
                hideHintOnFocus = true,
            )
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onAdd),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_add),
                    contentDescription = stringResource(R.string.ai_portrait_style_add),
                    tint = colorResource(R.color.ng_search_icon),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun PortraitStyleList(
    styles: List<PortraitStyle>,
    templateIds: Set<String>,
    selectedIds: Set<String>,
    searching: Boolean,
    onSelectionChange: (String, Boolean) -> Unit,
    onEdit: (String) -> Unit,
    onEnabledChange: (String, Boolean) -> Unit,
    onDelete: (String) -> Unit,
    onReorder: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var orderedStyles by remember(styles) { mutableStateOf(styles) }
    val reorderEnabled = !searching && orderedStyles.size > 1
    val reorderState = rememberNgLazyReorderState(
        onMove = { from, to ->
            if (reorderEnabled && from in orderedStyles.indices && to in orderedStyles.indices) {
                orderedStyles = orderedStyles.toMutableList().apply { add(to, removeAt(from)) }
            }
        },
        onFinished = {
            if (reorderEnabled && orderedStyles != styles) {
                val orderedIds = orderedStyles.map(PortraitStyle::id)
                orderedStyles = styles
                onReorder(orderedIds)
            }
        },
    )
    val slideSelectState = rememberNgLazySlideSelectState(
        listState = reorderState.listState,
        isSelected = { index ->
            orderedStyles.getOrNull(index)?.id?.let(selectedIds::contains) == true
        },
        onSelectionChange = { index, checked ->
            orderedStyles.getOrNull(index)?.let { onSelectionChange(it.id, checked) }
        },
    )
    NgGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 14.dp, top = 4.dp, end = 14.dp, bottom = 8.dp),
        role = NgMaterialRole.CONTENT,
        shape = RoundedCornerShape(NgTheme.shapes.mediumDp.dp),
        style = NgGlassDefaults.bookDetailStyle(containerColor = colorResource(R.color.ng_surface_card)),
        liquidCornerRadius = NgTheme.shapes.mediumDp.dp,
    ) {
        if (orderedStyles.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(
                        if (searching) R.string.ai_portrait_style_no_results
                        else R.string.ai_portrait_style_empty,
                    ),
                    modifier = Modifier.padding(24.dp),
                    color = Color(NgTheme.colors.onSurfaceVariant),
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .ngSlideSelect(
                        state = slideSelectState,
                        enabled = !reorderState.isDragging,
                        slideAreaStart = 0.dp,
                        slideAreaEnd = 48.dp,
                    ),
                state = reorderState.listState,
            ) {
                itemsIndexed(orderedStyles, key = { _, style -> style.id }) { index, style ->
                    PortraitStyleRow(
                        style = style,
                        isTemplate = style.id in templateIds,
                        selected = style.id in selectedIds,
                        showDivider = index < orderedStyles.lastIndex,
                        onSelectionChange = { onSelectionChange(style.id, it) },
                        onEdit = { onEdit(style.id) },
                        onEnabledChange = { onEnabledChange(style.id, it) },
                        onDelete = { onDelete(style.id) },
                        modifier = Modifier.ngDraggedItem(reorderState, style.id),
                        bodyDragModifier = if (reorderEnabled) {
                            Modifier.ngReorderAfterLongPress(
                                state = reorderState,
                                key = style.id,
                                enabled = true,
                                contentDescription = stringResource(R.string.sort),
                            )
                        } else {
                            Modifier
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PortraitStyleRow(
    style: PortraitStyle,
    isTemplate: Boolean,
    selected: Boolean,
    showDivider: Boolean,
    onSelectionChange: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier,
    bodyDragModifier: Modifier,
) {
    val menuState = remember { NgPopupToggleState() }
    val promptPreview = remember(style.prompt) { style.prompt.replace('\n', ' ') }
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(70.dp)
                .background(
                    if (selected) Color(NgTheme.colors.selectedContainer).copy(alpha = 0.22f)
                    else Color.Transparent,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NgCheckbox(checked = selected, onCheckedChange = onSelectionChange)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .then(bodyDragModifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onEdit)
                        .padding(vertical = 9.dp),
                ) {
                    Text(
                        text = style.name,
                        color = Color(NgTheme.colors.onSurface),
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = promptPreview,
                        modifier = Modifier.padding(top = 2.dp),
                        color = Color(NgTheme.colors.onSurfaceVariant),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            NgSwitchControl(
                checked = style.enabled,
                onCheckedChange = onEnabledChange,
                modifier = Modifier.padding(horizontal = 2.dp),
                variant = NgSwitchControlVariant.COMPACT,
            )
            Box {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { menuState.onAnchorClick() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_more_vert),
                        contentDescription = stringResource(R.string.menu),
                        tint = Color(
                            if (menuState.expanded) NgTheme.colors.primary else NgTheme.colors.onSurface,
                        ),
                        modifier = Modifier.size(20.dp),
                    )
                }
                if (!rememberNgMenuOpened(menuState.expanded)) return@Box
                NgExpandableActionMenu(
                    expanded = menuState.expanded,
                    onDismissRequest = menuState::onDismissRequest,
                    items = if (isTemplate) templateActions else styleItemActions,
                    widthVariant = NgExpandableActionMenuWidthVariant.VISIBLE_CONTENT,
                    onItemClick = { item ->
                        menuState.close()
                        when (item.itemId) {
                            R.string.edit, R.string.ai_scene_style_copy -> onEdit()
                            R.string.delete -> onDelete()
                        }
                    },
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 60.dp, end = 12.dp),
                thickness = 0.6.dp,
                color = Color(NgTheme.colors.outlineVariant).copy(alpha = 0.24f),
            )
        }
    }
}

@Composable
private fun PortraitStyleSelectionBar(
    selectedCount: Int,
    hasStyles: Boolean,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val menuState = remember { NgPopupToggleState() }
    val actions = if (onDelete == null) styleSelectionActions.dropLast(1) else styleSelectionActions
    val railWidth = 220.dp
    val moreSegmentWidth = railWidth / 3f
    LaunchedEffect(selectedCount) {
        if (selectedCount == 0) menuState.close()
    }
    NgGlassSurface(
        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 8.dp),
        role = NgMaterialRole.CONTROL,
        shape = RoundedCornerShape(NgTheme.shapes.mediumDp.dp),
        style = NgGlassDefaults.bookDetailStyle(
            containerColor = colorResource(R.color.ng_bookshelf_manage_control_surface),
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.txt_toc_rule_selected_count, selectedCount),
                modifier = Modifier.weight(1f),
                color = Color(NgTheme.colors.onSurface),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(Modifier.width(railWidth)) {
                NgFlatActionRail(
                    items = listOf(
                        NgFlatActionRailItem(
                            iconRes = R.drawable.ic_select_all,
                            label = stringResource(R.string.select_all),
                            enabled = hasStyles,
                        ),
                        NgFlatActionRailItem(
                            iconRes = R.drawable.ic_refresh_black_24dp,
                            label = stringResource(R.string.revert_selection),
                            enabled = hasStyles,
                        ),
                        NgFlatActionRailItem(
                            iconRes = R.drawable.ic_more_horiz,
                            label = stringResource(R.string.more),
                            enabled = selectedCount > 0,
                            emphasized = menuState.expanded,
                        ),
                    ),
                    onItemClick = { index ->
                        when (index) {
                            0 -> onSelectAll()
                            1 -> onInvertSelection()
                            else -> menuState.onAnchorClick()
                        }
                    },
                    variant = NgFlatActionRailVariant.INLINE_DIVIDED,
                    trailingOverlay = {
                        NgExpandableActionMenu(
                            expanded = menuState.expanded,
                            onDismissRequest = menuState::onDismissRequest,
                            items = actions,
                            onItemClick = { item ->
                                menuState.close()
                                when (item.itemId) {
                                    R.string.enable_selection -> onEnabledChange(true)
                                    R.string.disable_selection -> onEnabledChange(false)
                                    R.string.delete -> onDelete?.invoke()
                                }
                            },
                            widthVariant = NgExpandableActionMenuWidthVariant.VISIBLE_CONTENT,
                            rowMinHeight = 36.dp,
                            bottomPointerHeight = 8.dp,
                            bottomPointerWidth = 18.dp,
                            bottomPointerEndOffset = 12.dp + moreSegmentWidth / 2f,
                            menuContainerColor = colorResource(R.color.ng_surface_card),
                            bottomPointerAnchorX = moreSegmentWidth / 2f,
                            offset = DpOffset(x = 0.dp, y = (-8).dp),
                        )
                    },
                )
            }
        }
    }
}
