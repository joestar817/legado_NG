package io.legado.app.ui.book.changesource

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.design.components.compose.NgActionDialogTitle
import io.legado.app.ui.design.components.compose.NgExpandableActionMenu
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuItem
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuVariant
import io.legado.app.ui.design.components.compose.NgFormGroup
import io.legado.app.ui.design.components.compose.NgFormGroupDivider
import io.legado.app.ui.design.components.compose.NgFormSelectMenuVariant
import io.legado.app.ui.design.components.compose.NgFormSelectOption
import io.legado.app.ui.design.components.compose.NgFormSelectRow
import io.legado.app.ui.design.components.compose.NgFormSwitchSettingRow
import io.legado.app.ui.design.components.compose.NgFormSwitchSettingRowVariant
import io.legado.app.ui.design.components.compose.NgDrawerContentCardStyle
import io.legado.app.ui.design.components.compose.NgDrawerThemeProvider
import io.legado.app.ui.design.theme.NgTheme

@Composable
internal fun ChangeSourceSettingsContent(
    settings: ChangeChapterSourceSettingsUi,
    blockSourceDialogs: Boolean,
    onBack: () -> Unit,
    onToggleSameTypeOnly: () -> Unit,
    onToggleBlockSourceDialogs: () -> Unit,
    onToggleCheckAuthor: () -> Unit,
    onToggleLoadWordCount: () -> Unit,
    onToggleLoadInfo: () -> Unit,
    onToggleLoadToc: () -> Unit,
    showAdditionalSettings: Boolean = true,
    dialogHeader: Boolean = false,
) {
    NgDrawerThemeProvider(
        snapshot = NgTheme.snapshot,
        contentCardStyle = NgDrawerContentCardStyle.ADAPTIVE,
        hasThemeProfile = false,
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (dialogHeader) 64.dp else 72.dp)
                    .padding(horizontal = 8.dp),
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.CenterStart).size(48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron_left_search),
                        contentDescription = stringResource(R.string.back),
                        modifier = Modifier.size(24.dp),
                        tint = Color(NgTheme.colors.onSurface),
                    )
                }
                if (dialogHeader) {
                    NgActionDialogTitle(
                        title = stringResource(R.string.change_source_settings),
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 48.dp),
                        maxLines = 1,
                    )
                } else Text(
                    text = stringResource(R.string.change_source_settings),
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 48.dp),
                    color = Color(NgTheme.colors.onSurface),
                    fontSize = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                item(key = "search_behavior") {
                    NgFormGroup(title = stringResource(R.string.change_source_search_behavior)) {
                        if (showAdditionalSettings) {
                            ChangeSourceDefaultGroupRow()
                            NgFormGroupDivider()
                        }
                        ChangeSourceSwitchRow(
                            titleRes = R.string.change_source_same_type_only,
                            summaryRes = R.string.change_source_same_type_only_summary,
                            checked = settings.sameTypeOnly,
                            onToggle = onToggleSameTypeOnly,
                        )
                        NgFormGroupDivider()
                        ChangeSourceSwitchRow(
                            titleRes = R.string.block_source_dialogs,
                            summaryRes = R.string.change_source_block_dialogs_summary,
                            checked = blockSourceDialogs,
                            onToggle = onToggleBlockSourceDialogs,
                        )
                        if (showAdditionalSettings) {
                            NgFormGroupDivider()
                            ChangeSourceSwitchRow(
                                titleRes = R.string.checkAuthor,
                                summaryRes = R.string.change_source_check_author_summary,
                                checked = settings.checkAuthor,
                                onToggle = onToggleCheckAuthor,
                            )
                        }
                    }
                }
                if (showAdditionalSettings) {
                    item(key = "result_info") {
                        NgFormGroup(title = stringResource(R.string.change_source_result_info)) {
                            ChangeSourceSwitchRow(
                                titleRes = R.string.load_word_count,
                                summaryRes = R.string.change_source_word_count_summary,
                                checked = settings.loadWordCount,
                                onToggle = onToggleLoadWordCount,
                            )
                            NgFormGroupDivider()
                            ChangeSourceSwitchRow(
                                titleRes = R.string.load_info,
                                summaryRes = R.string.change_source_info_summary,
                                checked = settings.loadInfo,
                                onToggle = onToggleLoadInfo,
                            )
                            NgFormGroupDivider()
                            ChangeSourceSwitchRow(
                                titleRes = R.string.load_toc,
                                summaryRes = R.string.change_source_toc_summary,
                                checked = settings.loadToc,
                                onToggle = onToggleLoadToc,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChangeSourceDefaultGroupRow() {
    // 只修改下次打开时的默认策略，不覆盖本次窗口已选的分组。
    var followCurrent by remember { mutableStateOf(AppConfig.changeSourceFollowCurrentGroup) }
    NgFormSelectRow(
        title = stringResource(R.string.change_source_default_group),
        selectedValue = if (followCurrent) "follow" else "remember",
        options = listOf(
            NgFormSelectOption(stringResource(R.string.change_source_group_remember), "remember"),
            NgFormSelectOption(stringResource(R.string.change_source_group_follow), "follow"),
        ),
        onValueChange = {
            followCurrent = it == "follow"
            AppConfig.changeSourceFollowCurrentGroup = followCurrent
        },
        arrowIcon = painterResource(R.drawable.ic_expand_more),
        menuVariant = NgFormSelectMenuVariant.END_ANCHORED_CONTENT,
    )
}

@Composable
private fun ChangeSourceSwitchRow(
    titleRes: Int,
    summaryRes: Int,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    NgFormSwitchSettingRow(
        title = stringResource(titleRes),
        summary = stringResource(summaryRes),
        checked = checked,
        onCheckedChange = { onToggle() },
        variant = NgFormSwitchSettingRowVariant.CHANGE_SOURCE,
    )
}

@Composable
internal fun ChangeSourceMoreMenu(
    settings: ChangeChapterSourceSettingsUi,
    onOpenSourceManage: () -> Unit,
    onOpenSettings: () -> Unit,
    onGroupSelected: (String) -> Unit,
    onClose: () -> Unit,
    onRefreshList: (() -> Unit)? = null,
    dialogHeader: Boolean = false,
) {
    ChangeSourceMoreMenu(
        dialogHeader = dialogHeader,
        selectedGroup = settings.selectedGroup,
        groups = settings.groups,
        onOpenSettings = onOpenSettings,
        onGroupSelected = onGroupSelected,
        onOpenSourceManage = onOpenSourceManage,
        onRefreshList = onRefreshList,
        onClose = onClose,
    )
}

/** 仅传入需要的菜单动作，封面换源复用相同的设置和分组入口。 */
@Composable
internal fun ChangeSourceMoreMenu(
    selectedGroup: String,
    groups: List<String>,
    onOpenSettings: () -> Unit,
    onGroupSelected: (String) -> Unit,
    onOpenSourceManage: (() -> Unit)? = null,
    onRefreshList: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    dialogHeader: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    val groupTitle = if (selectedGroup.isBlank()) {
        stringResource(R.string.group)
    } else {
        "${stringResource(R.string.group)}($selectedGroup)"
    }
    val allGroupsTitle = stringResource(R.string.change_source_all_groups)
    val menuItems = buildList {
        if (onOpenSourceManage != null) {
            add(
                NgExpandableActionMenuItem(
                    itemId = MENU_SOURCE_MANAGE,
                    titleRes = R.string.book_source_manage,
                    iconRes = R.drawable.ic_menu_tabler_books,
                )
            )
        }
        if (onRefreshList != null) {
            add(
                NgExpandableActionMenuItem(
                    itemId = MENU_REFRESH_LIST,
                    titleRes = R.string.refresh_list,
                    iconRes = R.drawable.ic_menu_tabler_refresh,
                )
            )
        }
        add(
            NgExpandableActionMenuItem(
                itemId = MENU_SETTINGS,
                titleRes = R.string.change_source_settings,
                iconRes = R.drawable.ic_menu_tabler_settings_2,
                navigation = true,
            )
        )
        add(
            NgExpandableActionMenuItem(
                itemId = MENU_GROUP,
                titleRes = 0,
                title = groupTitle,
                iconRes = R.drawable.ic_menu_tabler_folders,
                children = buildList {
                    add(
                        NgExpandableActionMenuItem(
                            itemId = MENU_GROUP_ALL,
                            titleRes = 0,
                            title = allGroupsTitle,
                            iconRes = 0,
                            reserveIndicatorSpace = true,
                            checked = selectedGroup.isBlank(),
                        )
                    )
                    groups.forEachIndexed { index, group ->
                        add(
                            NgExpandableActionMenuItem(
                                itemId = MENU_GROUP_BASE + index,
                                titleRes = 0,
                                title = group,
                                iconRes = 0,
                                reserveIndicatorSpace = true,
                                checked = selectedGroup == group,
                            )
                        )
                    }
                },
            )
        )
        if (onClose != null) {
            add(
                NgExpandableActionMenuItem(
                    itemId = MENU_CLOSE,
                    titleRes = R.string.close,
                    iconRes = R.drawable.ic_menu_tabler_x,
                )
            )
        }
    }

    Box {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.size(48.dp),
        ) {
            if (dialogHeader) {
                Icon(
                    painter = painterResource(R.drawable.ic_grid_menu),
                    contentDescription = stringResource(R.string.menu),
                    tint = Color(NgTheme.colors.onSurface),
                    modifier = Modifier.size(20.dp),
                )
            } else Icon(
                painter = painterResource(R.drawable.ic_more_vert),
                contentDescription = stringResource(R.string.menu),
                tint = Color(NgTheme.colors.onSurface),
                modifier = Modifier.size(20.dp),
            )
        }
        NgExpandableActionMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            items = menuItems,
            onItemClick = { item ->
                expanded = false
                when (item.itemId) {
                    MENU_SOURCE_MANAGE -> onOpenSourceManage?.invoke()
                    MENU_REFRESH_LIST -> onRefreshList?.invoke()
                    MENU_SETTINGS -> onOpenSettings()
                    MENU_GROUP_ALL -> onGroupSelected("")
                    MENU_CLOSE -> onClose?.invoke()
                    else -> {
                        val index = item.itemId - MENU_GROUP_BASE
                        groups.getOrNull(index)?.let(onGroupSelected)
                    }
                }
            },
            minContentWidth = 136.dp,
            rowMinHeight = 44.dp,
            menuContainerColor = Color(NgTheme.colors.cardContainer).copy(alpha = 1f),
            variant = NgExpandableActionMenuVariant.DRILL_IN,
            properties = PopupProperties(focusable = true, clippingEnabled = false),
        )
    }
}

private const val MENU_SOURCE_MANAGE = 0x62000001
private const val MENU_REFRESH_LIST = 0x62000002
private const val MENU_SETTINGS = 0x62000003
private const val MENU_GROUP = 0x62000007
private const val MENU_GROUP_ALL = 0x62000008
private const val MENU_CLOSE = 0x62000009
private const val MENU_GROUP_BASE = 0x62000100
