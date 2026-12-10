package io.legado.app.ui.book.character

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Female
import androidx.compose.material.icons.outlined.Male
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import io.legado.app.R
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.NgDialogVariant
import io.legado.app.ui.design.components.NgStatusTagStyle
import io.legado.app.ui.design.components.NgStatusTagVariant
import io.legado.app.ui.design.components.compose.NgButton
import io.legado.app.ui.design.components.compose.NgCircularSelectionIndicator
import io.legado.app.ui.design.components.compose.NgClassicConfirmationDialog
import io.legado.app.ui.design.components.compose.NgDialog
import io.legado.app.ui.design.components.compose.NgExpandableActionMenu
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuItem
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuVariant
import io.legado.app.ui.design.components.compose.NgFlatActionRail
import io.legado.app.ui.design.components.compose.NgFlatActionRailItem
import io.legado.app.ui.design.components.compose.NgFlatActionRailVariant
import io.legado.app.ui.design.components.compose.NgFormGroupDivider
import io.legado.app.ui.design.components.compose.NgFormNavigationRow
import io.legado.app.ui.design.components.compose.NgFormPanel
import io.legado.app.ui.design.components.compose.NgFormPanelSectionTitle
import io.legado.app.ui.design.components.compose.NgFormPanelVariant
import io.legado.app.ui.design.components.compose.NgGlassDefaults
import io.legado.app.ui.design.components.compose.NgGlassSurface
import io.legado.app.ui.design.components.compose.NgIconButton
import io.legado.app.ui.design.components.compose.NgMaterialRole
import io.legado.app.ui.design.components.compose.NgPopupToggleState
import io.legado.app.ui.design.components.compose.NgStatusTag
import io.legado.app.ui.design.components.compose.NgSwipeToDelete
import io.legado.app.ui.design.components.compose.ngDraggedItem
import io.legado.app.ui.design.components.compose.ngReorderHandle
import io.legado.app.ui.design.components.compose.rememberNgExpandableActionMenuContentWidth
import io.legado.app.ui.design.components.compose.rememberNgLazyReorderState
import io.legado.app.ui.design.theme.NgTheme

internal enum class BookCharacterTtsRowKind {
    CARD,
    VOICE,
    DEFAULT,
}

internal enum class BookCharacterTtsGender {
    MALE,
    FEMALE,
    UNKNOWN,
}

internal enum class BookCharacterDeleteMode {
    DELETE,
    BLACKLIST,
}

internal data class BookCharacterTtsUiRow(
    val key: String,
    val title: String,
    val avatar: String,
    val gender: BookCharacterTtsGender,
    val roleLabel: String?,
    val summary: String?,
    val kind: BookCharacterTtsRowKind,
    val hasCharacterCard: Boolean = false,
    val avatarUri: String? = null,
)

internal data class DisabledRoleUiItem(
    val key: String,
    val name: String,
    val summary: String,
)

@Composable
internal fun BookCharacterTtsScreen(
    isCharacterPool: Boolean,
    rows: List<BookCharacterTtsUiRow>,
    reassigning: Boolean,
    disabledRoles: List<DisabledRoleUiItem>,
    disabledRoleDialogVisible: Boolean,
    poolPickerVisible: Boolean,
    poolChoices: List<BookCharacterTtsUiRow>,
    routeWarningVisible: Boolean,
    scrollTargetKey: String?,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onDismissPoolPicker: () -> Unit,
    onPickFromPool: (String) -> Unit,
    onReassign: () -> Unit,
    onShowDisabledRoles: () -> Unit,
    onChooseSilhouetteStyle: () -> Unit,
    onDismissDisabledRoles: () -> Unit,
    onReenableDisabledRoles: (Set<String>) -> Unit,
    onDeleteDisabledRecords: (Set<String>) -> Unit,
    onRowClick: (String) -> Unit,
    onCharacterCard: (String) -> Unit,
    onDeleteRequested: (Set<String>, BookCharacterDeleteMode) -> Unit,
    onMove: (Int, Int) -> Unit,
    onMoveFinished: () -> Unit,
    onScrollTargetConsumed: (String) -> Unit,
) {
    var selectionMode by remember { mutableStateOf(false) }
    var selectedKeys by remember { mutableStateOf(setOf<String>()) }
    var pendingChange by remember { mutableStateOf<Pair<Set<String>, BookCharacterDeleteMode>?>(null) }
    val (defaultRows, roleRows) = remember(rows) { rows.partition { it.kind == BookCharacterTtsRowKind.DEFAULT } }
    val selectableKeys = remember(roleRows) { roleRows.mapTo(linkedSetOf()) { it.key } }

    BackHandler(enabled = selectionMode) {
        selectionMode = false
        selectedKeys = emptySet()
    }
    LaunchedEffect(selectableKeys) {
        selectedKeys = selectedKeys.intersect(selectableKeys)
        if (selectionMode && selectableKeys.isEmpty()) selectionMode = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
    ) {
        CharacterTopBar(
            isCharacterPool = isCharacterPool,
            reassigning = reassigning,
            hasRoles = roleRows.isNotEmpty(),
            disabledRoleCount = disabledRoles.size,
            selectionMode = selectionMode,
            onBack = {
                if (selectionMode) {
                    selectionMode = false
                    selectedKeys = emptySet()
                } else {
                    onBack()
                }
            },
            onAdd = onAdd,
            onEnterSelection = {
                selectionMode = true
                selectedKeys = emptySet()
            },
            onReassign = onReassign,
            onShowDisabledRoles = onShowDisabledRoles,
            onChooseSilhouetteStyle = onChooseSilhouetteStyle,
        )
        if (routeWarningVisible) {
            RouteWarning()
        }
        CharacterList(
            isCharacterPool = isCharacterPool,
            rows = roleRows,
            defaults = defaultRows,
            scrollTargetKey = scrollTargetKey,
            selectionMode = selectionMode,
            selectedKeys = selectedKeys,
            onToggleSelection = { key ->
                selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
            },
            onEnterSelection = { key ->
                selectionMode = true
                selectedKeys = selectedKeys + key
            },
            onRowClick = onRowClick,
            onCharacterCard = onCharacterCard,
            onDeleteRequested = { key -> pendingChange = setOf(key) to BookCharacterDeleteMode.DELETE },
            onMove = onMove,
            onMoveFinished = onMoveFinished,
            onScrollTargetConsumed = onScrollTargetConsumed,
            modifier = Modifier.weight(1f),
        )
        if (selectionMode) {
            CharacterSelectionDock(
                selectedCount = selectedKeys.size,
                totalCount = selectableKeys.size,
                onSelectAll = { selectedKeys = selectableKeys },
                onInvertSelection = { selectedKeys = selectableKeys - selectedKeys },
                onDelete = {
                    if (selectedKeys.isNotEmpty()) pendingChange = selectedKeys to BookCharacterDeleteMode.DELETE
                },
                isCharacterPool = isCharacterPool,
                onBlacklist = {
                    if (selectedKeys.isNotEmpty()) pendingChange = selectedKeys to BookCharacterDeleteMode.BLACKLIST
                },
            )
        }
    }

    pendingChange?.let { (keys, mode) ->
        CharacterChangeDialog(
            count = keys.size,
            isCharacterPool = isCharacterPool,
            mode = mode,
            onDismiss = { pendingChange = null },
            onConfirm = {
                pendingChange = null
                selectionMode = false
                selectedKeys = emptySet()
                onDeleteRequested(keys, mode)
            },
        )
    }

    if (!isCharacterPool && disabledRoleDialogVisible) {
        DisabledRoleDialog(
            roles = disabledRoles,
            onDismiss = onDismissDisabledRoles,
            onReenable = onReenableDisabledRoles,
            onDeleteRecords = onDeleteDisabledRecords,
        )
    }
    if (!isCharacterPool && poolPickerVisible) {
        CharacterPoolPickerDialog(
            choices = poolChoices,
            onDismiss = onDismissPoolPicker,
            onPick = onPickFromPool,
        )
    }
}

@Composable
private fun CharacterTopBar(
    isCharacterPool: Boolean,
    reassigning: Boolean,
    hasRoles: Boolean,
    disabledRoleCount: Int,
    selectionMode: Boolean,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEnterSelection: () -> Unit,
    onReassign: () -> Unit,
    onShowDisabledRoles: () -> Unit,
    onChooseSilhouetteStyle: () -> Unit,
) {
    val menuState = remember { NgPopupToggleState() }
    val disabledRolesTitle = stringResource(
        R.string.character_disabled_count,
        disabledRoleCount,
    )
    val menuItems = buildList {
        add(
            NgExpandableActionMenuItem(
                itemId = R.id.menu_add,
                titleRes = if (isCharacterPool) R.string.add_character else R.string.character_tts_pick_from_pool,
                iconRes = R.drawable.ic_add,
            ),
        )
        if (isCharacterPool) {
            add(
                NgExpandableActionMenuItem(
                    itemId = R.id.menu_character_silhouette_style,
                    titleRes = R.string.character_silhouette_style,
                    iconRes = R.drawable.ic_image,
                    leadingIconSize = 16.dp,
                ),
            )
        }
        if (hasRoles) {
            add(
                NgExpandableActionMenuItem(
                    itemId = R.id.menu_batch_manage,
                    titleRes = R.string.character_batch_manage,
                    iconRes = R.drawable.ic_select_all,
                ),
            )
        }
        if (!isCharacterPool && hasRoles) {
            add(
                NgExpandableActionMenuItem(
                    itemId = R.id.menu_refresh,
                    titleRes = R.string.character_reassign,
                    iconRes = R.drawable.ic_swap_horiz,
                ),
            )
        }
        if (!isCharacterPool) {
            add(
                NgExpandableActionMenuItem(
                    itemId = R.id.menu_restore_temporary,
                    titleRes = R.string.character_disabled_manage,
                    iconRes = R.drawable.ic_block_outline,
                    title = disabledRolesTitle,
                ),
            )
        }
    }
    LaunchedEffect(selectionMode) {
        menuState.close()
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        NgGlassSurface(
            modifier = Modifier.fillMaxWidth(),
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
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(34.dp)
                        .height(36.dp)
                        .clickable(role = Role.Button, onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron_left_search),
                        contentDescription = stringResource(R.string.back),
                        tint = Color(NgTheme.colors.onTopBar),
                        modifier = Modifier.size(24.dp),
                    )
                }
                Text(
                    text = stringResource(
                        when {
                            selectionMode -> R.string.character_selection_title
                            isCharacterPool -> R.string.book_characters
                            else -> R.string.character_tts_bindings
                        },
                    ),
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .weight(1f),
                    color = Color(NgTheme.colors.onTopBar),
                    fontSize = 17.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (selectionMode) {
                    Box(
                        modifier = Modifier
                            .width(56.dp)
                            .height(36.dp)
                            .clickable(role = Role.Button, onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.character_selection_done),
                            color = Color(NgTheme.colors.primary),
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                } else if (menuItems.isNotEmpty()) {
                    Box {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button) { menuState.onAnchorClick() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_grid_menu),
                                contentDescription = stringResource(R.string.menu),
                                tint = Color(NgTheme.colors.onTopBar),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        NgExpandableActionMenu(
                            expanded = menuState.expanded,
                            onDismissRequest = menuState::onDismissRequest,
                            items = menuItems,
                            rowMinHeight = 44.dp,
                            variant = NgExpandableActionMenuVariant.SIDE_SLIDE,
                            menuContainerColor = colorResource(R.color.ng_surface_card),
                            properties = PopupProperties(
                                focusable = true,
                                clippingEnabled = false,
                            ),
                            onItemClick = { item ->
                                menuState.close()
                                when (item.itemId) {
                                    R.id.menu_add -> onAdd()
                                    R.id.menu_character_silhouette_style -> onChooseSilhouetteStyle()
                                    R.id.menu_batch_manage -> onEnterSelection()
                                    R.id.menu_refresh -> if (!reassigning) onReassign()
                                    R.id.menu_restore_temporary -> onShowDisabledRoles()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteWarning() {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        color = colorResource(R.color.ng_warning_container),
        shape = RoundedCornerShape(NgTheme.shapes.smallDp.dp),
    ) {
        Text(
            text = stringResource(R.string.character_tts_route_fallback),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            color = colorResource(R.color.ng_warning),
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun CharacterList(
    isCharacterPool: Boolean,
    rows: List<BookCharacterTtsUiRow>,
    defaults: List<BookCharacterTtsUiRow>,
    scrollTargetKey: String?,
    selectionMode: Boolean,
    selectedKeys: Set<String>,
    onToggleSelection: (String) -> Unit,
    onEnterSelection: (String) -> Unit,
    onRowClick: (String) -> Unit,
    onCharacterCard: (String) -> Unit,
    onDeleteRequested: (String) -> Unit,
    onMove: (Int, Int) -> Unit,
    onMoveFinished: () -> Unit,
    onScrollTargetConsumed: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val reorderState = rememberNgLazyReorderState(
        listState = listState,
        onMove = onMove,
        onFinished = onMoveFinished,
    )

    LaunchedEffect(scrollTargetKey, rows, defaults.isNotEmpty()) {
        val target = scrollTargetKey ?: return@LaunchedEffect
        val index = rows.indexOfFirst { it.key == target }
        if (index >= 0) {
            listState.animateScrollToItem(index + if (defaults.isNotEmpty()) 1 else 0)
            onScrollTargetConsumed(target)
        }
    }

    Box(modifier = modifier.fillMaxWidth()) {
        if (rows.isEmpty() && isCharacterPool) {
            Text(
                text = stringResource(R.string.book_character_empty),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                color = Color(NgTheme.colors.onSurfaceVariant),
                fontSize = 15.sp,
                lineHeight = 21.sp,
                textAlign = TextAlign.Center,
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 14.dp,
                    top = 4.dp,
                    end = 14.dp,
                    bottom = 12.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (defaults.isNotEmpty()) {
                    item(key = "default_voices") {
                        DefaultVoiceGroup(defaults, !selectionMode, onRowClick)
                    }
                }
                if (rows.isEmpty() && defaults.isNotEmpty()) {
                    item(key = "empty_roster") {
                        Text(
                            text = stringResource(R.string.character_tts_roster_empty),
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            color = Color(NgTheme.colors.onSurfaceVariant),
                            fontSize = 15.sp,
                            lineHeight = 21.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                items(rows, key = { it.key }) { row ->
                    NgSwipeToDelete(
                        deletable = !selectionMode,
                        reordering = reorderState.isDragging,
                        onDeleteRequested = { onDeleteRequested(row.key) },
                        modifier = Modifier
                            .ngDraggedItem(reorderState, row.key)
                            .ngReorderHandle(
                                state = reorderState,
                                key = row.key,
                                enabled = isCharacterPool && !selectionMode,
                                contentDescription = if (isCharacterPool) row.title else null,
                            ),
                    ) {
                        CharacterCard(
                            row = row,
                            selectionMode = selectionMode,
                            selected = row.key in selectedKeys,
                            onClick = {
                                if (selectionMode) onToggleSelection(row.key) else onRowClick(row.key)
                            },
                            onLongClick = { onEnterSelection(row.key) },
                            onCharacterCard = { onCharacterCard(row.key) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DefaultVoiceGroup(
    rows: List<BookCharacterTtsUiRow>,
    enabled: Boolean,
    onVoiceClick: (String) -> Unit,
) {
    NgFormPanel(variant = NgFormPanelVariant.LIQUID_GLASS) {
        NgFormPanelSectionTitle(title = stringResource(R.string.character_tts_defaults))
        val arrow = painterResource(R.drawable.ic_chevron_right_20)
        rows.forEachIndexed { index, row ->
            if (index > 0) NgFormGroupDivider()
            NgFormNavigationRow(
                title = row.title,
                value = row.summary.orEmpty(),
                onClick = { onVoiceClick(row.key) },
                arrowIcon = arrow,
                enabled = enabled,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CharacterCard(
    row: BookCharacterTtsUiRow,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCharacterCard: () -> Unit,
) {
    val radius = NgTheme.shapes.mediumDp.dp
    val shape = RoundedCornerShape(radius)
    NgGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .height(70.dp)
            .testTag("character_role_card_${row.key}")
            .then(
                if (selected) {
                    Modifier.border(1.5.dp, Color(NgTheme.colors.primary), shape)
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .semantics { this.selected = selected }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = shape,
        style = NgGlassDefaults.bookDetailStyle(),
        role = NgMaterialRole.CONTENT,
        liquidCornerRadius = radius,
    ) {
        Row(
            modifier = Modifier.fillMaxHeight().padding(start = 14.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CharacterAvatar(row)
            Column(
                modifier = Modifier
                    .padding(start = 12.dp)
                    .weight(1f),
                verticalArrangement = Arrangement.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = row.title,
                        color = Color(NgTheme.colors.onSurface).copy(alpha = 0.88f),
                        fontSize = 16.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    GenderIcon(row.gender)
                    row.roleLabel?.takeIf { it.isNotBlank() }?.let { label ->
                        NgStatusTag(
                            text = label,
                            variant = NgStatusTagVariant.INFO,
                            style = NgStatusTagStyle.TTS_ROLE,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                row.summary?.takeIf { it.isNotBlank() }?.let { summary ->
                    Text(
                        text = summary,
                        modifier = Modifier.padding(top = 2.dp),
                        color = colorResource(R.color.tv_text_summary),
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (selectionMode) {
                NgCircularSelectionIndicator(
                    state = if (selected) ToggleableState.On else ToggleableState.Off,
                    modifier = Modifier.size(48.dp),
                )
            } else if (row.kind == BookCharacterTtsRowKind.VOICE) {
                val cardIcon = if (row.hasCharacterCard) R.drawable.ic_bookshelf_action_user
                    else R.drawable.ic_character_promote
                val cardAction = if (row.hasCharacterCard) R.string.character_open_linked_card
                    else R.string.character_promote_accessibility
                NgIconButton(
                    onClick = onCharacterCard,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        painter = painterResource(cardIcon),
                        contentDescription = stringResource(cardAction),
                        tint = Color(NgTheme.colors.primary),
                        modifier = Modifier.size(22.dp),
                    )
                }
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right_20),
                    contentDescription = null,
                    tint = Color(NgTheme.colors.onSurfaceVariant),
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .size(20.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
        }
    }
}

@Composable
private fun CharacterAvatar(row: BookCharacterTtsUiRow) {
    val containerColor = colorResource(
        when (row.gender) {
            BookCharacterTtsGender.MALE -> R.color.character_avatar_male
            BookCharacterTtsGender.FEMALE -> R.color.character_avatar_female
            BookCharacterTtsGender.UNKNOWN -> R.color.character_avatar_unknown
        },
    )
    Surface(
        modifier = Modifier.size(40.dp),
        color = containerColor,
        shape = CircleShape,
    ) {
        BookCharacterAvatarImage(row.avatarUri, Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = row.avatar,
                    color = Color.White,
                    fontSize = 20.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun GenderIcon(gender: BookCharacterTtsGender) {
    val icon: ImageVector
    val tint: Color
    when (gender) {
        BookCharacterTtsGender.MALE -> {
            icon = Icons.Outlined.Male
            tint = colorResource(R.color.ng_tts_gender_male)
        }

        BookCharacterTtsGender.FEMALE -> {
            icon = Icons.Outlined.Female
            tint = colorResource(R.color.ng_tts_gender_female)
        }

        BookCharacterTtsGender.UNKNOWN -> return
    }
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = tint,
        modifier = Modifier
            .padding(start = 4.dp)
            .size(17.dp),
    )
}

@Composable
private fun CharacterSelectionDock(
    selectedCount: Int,
    totalCount: Int,
    isCharacterPool: Boolean,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    onDelete: () -> Unit,
    onBlacklist: () -> Unit,
) {
    val menuState = remember { NgPopupToggleState() }
    val menuItems = buildList {
        add(
            NgExpandableActionMenuItem(
                itemId = R.id.menu_del_selection,
                titleRes = if (isCharacterPool) R.string.delete else R.string.character_tts_remove,
                iconRes = R.drawable.ic_book_info_delete,
                danger = true,
            ),
        )
        if (!isCharacterPool) {
            add(
                NgExpandableActionMenuItem(
                    itemId = R.id.menu_restore_temporary,
                    titleRes = R.string.character_tts_blacklist_add,
                    iconRes = R.drawable.ic_block_outline,
                ),
            )
        }
    }
    val menuWidth = rememberNgExpandableActionMenuContentWidth(menuItems)
    val railWidth = 220.dp
    val moreSegmentWidth = railWidth / 3f
    val contentPadding = 12.dp
    NgGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, top = 8.dp, end = 14.dp, bottom = 8.dp),
        role = NgMaterialRole.CONTROL,
        shape = RoundedCornerShape(NgTheme.shapes.mediumDp.dp),
        style = NgGlassDefaults.bookDetailStyle(
            containerColor = colorResource(R.color.ng_bookshelf_manage_control_surface),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = contentPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.character_selected_count, selectedCount),
                modifier = Modifier.weight(1f),
                color = Color(NgTheme.colors.onSurface),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(modifier = Modifier.width(railWidth)) {
                NgFlatActionRail(
                    items = listOf(
                        NgFlatActionRailItem(
                            iconRes = R.drawable.ic_select_all,
                            label = stringResource(R.string.select_all),
                            enabled = totalCount > 0,
                        ),
                        NgFlatActionRailItem(
                            iconRes = R.drawable.ic_refresh_black_24dp,
                            label = stringResource(R.string.revert_selection),
                            enabled = totalCount > 0,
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
                            items = menuItems,
                            onItemClick = { item ->
                                menuState.close()
                                if (item.itemId == R.id.menu_restore_temporary) onBlacklist() else onDelete()
                            },
                            width = menuWidth,
                            rowMinHeight = 36.dp,
                            bottomPointerHeight = 8.dp,
                            bottomPointerWidth = 18.dp,
                            bottomPointerEndOffset = contentPadding + moreSegmentWidth / 2f,
                            menuContainerColor = colorResource(R.color.ng_surface_card),
                            offset = DpOffset(
                                x = contentPadding + moreSegmentWidth - menuWidth,
                                y = (-12).dp,
                            ),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun CharacterChangeDialog(
    count: Int,
    isCharacterPool: Boolean,
    mode: BookCharacterDeleteMode,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    if (isCharacterPool) {
        NgClassicConfirmationDialog(
            message = stringResource(R.string.character_pool_delete_message),
            onDismiss = onDismiss,
            onConfirm = onConfirm,
            minMessageLines = 2,
        )
        return
    }
    val blacklisting = mode == BookCharacterDeleteMode.BLACKLIST
    val titleRes = if (blacklisting) R.string.character_tts_blacklist_title else R.string.character_tts_remove_title
    val messageRes = if (blacklisting) R.string.character_tts_blacklist_message else R.string.character_tts_remove_message
    val actionRes = if (blacklisting) R.string.character_tts_blacklist_add else R.string.character_tts_remove
    Dialog(onDismissRequest = onDismiss) {
        NgDialog(
            title = stringResource(titleRes, count),
            variant = NgDialogVariant.CONFIRMATION,
            actions = {
                NgButton(
                    onClick = onDismiss,
                    modifier = Modifier.height(40.dp),
                    variant = NgButtonVariant.OUTLINE,
                ) {
                    Text(stringResource(R.string.cancel), fontSize = 14.sp)
                }
                NgButton(
                    onClick = onConfirm,
                    modifier = Modifier.height(40.dp),
                    variant = if (blacklisting) NgButtonVariant.PRIMARY else NgButtonVariant.DANGER,
                ) {
                    Text(stringResource(actionRes), fontSize = 14.sp)
                }
            },
        ) {
            Text(
                text = stringResource(messageRes),
                color = Color(NgTheme.colors.onSurfaceVariant),
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
    }
}

@Composable
private fun CharacterPoolPickerDialog(
    choices: List<BookCharacterTtsUiRow>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val configuration = LocalConfiguration.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        NgDialog(
            title = stringResource(R.string.character_tts_pick_from_pool),
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .heightIn(max = (configuration.screenHeightDp * 0.86f).dp),
            variant = NgDialogVariant.LONG_CONTENT,
            actions = {
                NgButton(
                    onClick = onDismiss,
                    modifier = Modifier.height(40.dp),
                    variant = NgButtonVariant.OUTLINE,
                ) {
                    Text(stringResource(R.string.cancel), fontSize = 14.sp)
                }
            },
        ) {
            if (choices.isEmpty()) {
                Text(
                    text = stringResource(R.string.character_tts_pool_empty),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    color = Color(NgTheme.colors.onSurfaceVariant),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center,
                )
            } else {
                val arrow = painterResource(R.drawable.ic_chevron_right_20)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = (configuration.screenHeightDp * 0.60f).dp),
                ) {
                    items(choices, key = { it.key }) { row ->
                        NgFormNavigationRow(
                            title = row.title,
                            value = row.roleLabel.orEmpty(),
                            onClick = { onPick(row.key) },
                            arrowIcon = arrow,
                        )
                        NgFormGroupDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun DisabledRoleDialog(
    roles: List<DisabledRoleUiItem>,
    onDismiss: () -> Unit,
    onReenable: (Set<String>) -> Unit,
    onDeleteRecords: (Set<String>) -> Unit,
) {
    var selectedKeys by remember(roles.map { it.key }) { mutableStateOf(setOf<String>()) }
    val allSelected = roles.isNotEmpty() && selectedKeys.size == roles.size
    val configuration = LocalConfiguration.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        NgDialog(
            title = stringResource(R.string.character_disabled_manage),
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .heightIn(max = (configuration.screenHeightDp * 0.86f).dp),
            variant = NgDialogVariant.LONG_CONTENT,
            actions = {
                if (roles.isNotEmpty()) {
                    TextButton(
                        onClick = { onDeleteRecords(selectedKeys) },
                        enabled = selectedKeys.isNotEmpty(),
                    ) {
                        Text(
                            text = stringResource(R.string.character_disabled_delete_action),
                            color = if (selectedKeys.isNotEmpty()) {
                                colorResource(R.color.ng_error)
                            } else {
                                Color(NgTheme.colors.onSurfaceVariant).copy(alpha = 0.45f)
                            },
                            fontSize = 14.sp,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
                NgButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .width(76.dp)
                        .height(40.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = 8.dp,
                    ),
                    variant = NgButtonVariant.OUTLINE,
                ) {
                    Text(stringResource(R.string.cancel), fontSize = 14.sp)
                }
                if (roles.isNotEmpty()) {
                    NgButton(
                        onClick = { onReenable(selectedKeys) },
                        modifier = Modifier
                            .width(92.dp)
                            .height(40.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 8.dp,
                        ),
                        enabled = selectedKeys.isNotEmpty(),
                        variant = NgButtonVariant.PRIMARY,
                    ) {
                        Text(
                            text = stringResource(R.string.character_reenable_action),
                            color = if (NgTheme.snapshot.isDark && !NgTheme.snapshot.isEInk) {
                                LocalContentColor.current
                            } else Color.White,
                            fontSize = 14.sp,
                        )
                    }
                }
            },
        ) {
            if (roles.isEmpty()) {
                Text(
                    text = stringResource(R.string.character_disabled_empty),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    color = Color(NgTheme.colors.onSurfaceVariant),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            R.string.character_disabled_selection_summary,
                            selectedKeys.size,
                            roles.size,
                        ),
                        modifier = Modifier.weight(1f),
                        color = Color(NgTheme.colors.onSurfaceVariant),
                        fontSize = 14.sp,
                    )
                    TextButton(
                        onClick = {
                            selectedKeys = if (allSelected) {
                                emptySet()
                            } else {
                                roles.mapTo(mutableSetOf()) { it.key }
                            }
                        },
                    ) {
                        Text(
                            text = stringResource(
                                if (allSelected) R.string.unselect_all else R.string.select_all,
                            ),
                            fontSize = 14.sp,
                        )
                    }
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = (configuration.screenHeightDp * 0.55f).dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(roles, key = { it.key }) { role ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(64.dp),
                            onClick = {
                                selectedKeys = if (role.key in selectedKeys) {
                                    selectedKeys - role.key
                                } else {
                                    selectedKeys + role.key
                                }
                            },
                            color = colorResource(R.color.ng_surface_card),
                            shape = RoundedCornerShape(NgTheme.shapes.mediumDp.dp),
                            border = BorderStroke(0.6.dp, colorResource(R.color.ng_card_stroke)),
                        ) {
                            Row(
                                modifier = Modifier.padding(end = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = role.key in selectedKeys,
                                    onCheckedChange = null,
                                    modifier = Modifier.size(48.dp),
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = Color(NgTheme.colors.primary),
                                        checkmarkColor = Color.White,
                                    ),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = role.name,
                                        color = Color(NgTheme.colors.onSurface),
                                        fontSize = 16.sp,
                                        lineHeight = 20.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = role.summary,
                                        modifier = Modifier.padding(top = 3.dp),
                                        color = Color(NgTheme.colors.onSurfaceVariant),
                                        fontSize = 13.sp,
                                        lineHeight = 17.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
