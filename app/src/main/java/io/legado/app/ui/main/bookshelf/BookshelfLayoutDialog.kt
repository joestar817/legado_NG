package io.legado.app.ui.main.bookshelf

import android.app.Dialog
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import io.legado.app.ui.design.theme.NgTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentManager
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.BookshelfCoverOptions
import io.legado.app.help.config.BookshelfOpenAnimation
import io.legado.app.help.config.BookshelfOpenAnimationStore
import io.legado.app.help.config.BookshelfScrollEffect
import io.legado.app.help.config.BookshelfLayoutMode
import io.legado.app.help.config.BookshelfLayoutProfile
import io.legado.app.help.config.BookshelfCardAppearance
import io.legado.app.help.config.BookshelfCardAppearanceStore
import io.legado.app.ui.design.components.compose.NgFormNavigationRow
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NgBottomDrawerSurface
import io.legado.app.ui.design.components.compose.NgDrawerContentCardStyle
import io.legado.app.ui.design.components.compose.NgFlatActionRail
import io.legado.app.ui.design.components.compose.NgFlatActionRailItem
import io.legado.app.ui.design.components.compose.NgFlatActionRailVariant
import io.legado.app.ui.design.components.compose.NgFormActionButton
import io.legado.app.ui.design.components.compose.NgFormGroup
import io.legado.app.ui.design.components.compose.NgFormGroupDivider
import io.legado.app.ui.design.components.compose.NgFormSelectOption
import io.legado.app.ui.design.components.compose.NgFormSelectMenuVariant
import io.legado.app.ui.design.components.compose.NgFormSelectRow
import io.legado.app.ui.design.components.compose.NgFormSliderRow
import io.legado.app.ui.design.components.compose.NgFormStepperRow
import io.legado.app.ui.design.components.compose.NgFormSwitchSettingRow
import io.legado.app.ui.design.components.compose.NgLongDrawerHeader
import io.legado.app.ui.design.theme.NgAppTheme

/** 书架布局 NG 抽屉。仅展示当前视图真正生效的配置。 */
class BookshelfLayoutDialog : BottomSheetDialogFragment() {

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        BottomSheetDialog(requireContext(), theme)

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = ComposeView(requireContext()).apply {
        setBackgroundColor(AndroidColor.TRANSPARENT)
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (view as ComposeView).setContent {
            NgAppTheme(updateSystemBars = false) {
                BookshelfLayoutSheet(
                    onConfirm = ::confirm,
                    settingsMode = arguments?.getBoolean("settingsMode") == true,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setBackgroundDrawableResource(R.color.transparent)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes.apply { dimAmount = 0.22f }
            decorView.setPadding(0, 0, 0, 0)
        }
        val sheet = dialog?.findViewById<View>(
            com.google.android.material.R.id.design_bottom_sheet
        ) ?: return
        sheet.setBackgroundColor(AndroidColor.TRANSPARENT)
        sheet.layoutParams = sheet.layoutParams.apply {
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        BottomSheetBehavior.from(sheet).apply {
            skipCollapsed = true
            isFitToContents = true
            isDraggable = true
            isDraggableOnNestedScroll = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    override fun show(manager: FragmentManager, tag: String?) {
        runCatching { super.show(manager, tag) }
            .onFailure { AppLog.put("显示书架布局抽屉失败 tag:$tag", it) }
    }

    private fun confirm(draft: BookshelfLayoutDraft) {
        val barsChanged = draft.settings?.save() == true
        val cardChanged = draft.cardAppearance != BookshelfCardAppearanceStore.read()
        val oldMode = AppConfig.activeBookshelfLayoutMode
        val oldProfile = AppConfig.getBookshelfLayoutProfile(oldMode)
        val oldShowWaitUpCount = AppConfig.showWaitUpCount
        val newProfile = draft.profiles[draft.selectedMode]
        val result = BookshelfLayoutResult(
            recreate = barsChanged || cardChanged || oldMode != draft.selectedMode ||
                oldProfile.columns != newProfile.columns ||
                oldProfile.innerColumns != newProfile.innerColumns ||
                oldProfile.showBookName != newProfile.showBookName ||
                oldProfile.coverRadius != newProfile.coverRadius ||
                oldProfile.spacing != newProfile.spacing,
            refresh = oldProfile.showUnread != newProfile.showUnread ||
                oldProfile.cover != newProfile.cover ||
                AppConfig.bookshelfHighlightUnread != draft.highlightUnread ||
                oldProfile.showLastUpdateTime != newProfile.showLastUpdateTime ||
                AppConfig.bookshelfShowReadingProgress != draft.showReadingProgress ||
                AppConfig.bookshelfGridBackground != draft.showGridBackground,
            waitCountChanged = oldShowWaitUpCount != draft.showWaitUpCount,
            sortChanged = oldProfile.sort != newProfile.sort,
        )
        draft.profiles.forEach(AppConfig::setBookshelfLayoutProfile)
        BookshelfCardAppearanceStore.save(draft.cardAppearance)
        if (draft.openAnimation != BookshelfOpenAnimationStore.read()) {
            BookshelfOpenAnimationStore.save(draft.openAnimation)
        }
        AppConfig.showWaitUpCount = draft.showWaitUpCount
        AppConfig.bookshelfHighlightUnread = draft.highlightUnread
        AppConfig.bookshelfShowReadingProgress = draft.showReadingProgress
        AppConfig.bookshelfGridBackground = draft.showGridBackground
        AppConfig.selectBookshelfLayoutMode(draft.selectedMode)
        callback?.onBookshelfLayoutConfirmed(result)
        dismissAllowingStateLoss()
    }

    private val callback: Callback?
        get() = (parentFragment as? Callback) ?: activity as? Callback

    interface Callback {
        fun onBookshelfLayoutConfirmed(result: BookshelfLayoutResult)
    }

    companion object {
        fun showSettings(manager: FragmentManager) {
            val tag = "BookshelfSettings"
            if (manager.findFragmentByTag(tag) != null) return
            BookshelfLayoutDialog().apply {
                arguments = Bundle().apply { putBoolean("settingsMode", true) }
            }.show(manager, tag)
        }

        fun show(manager: FragmentManager) {
            BookshelfLayoutDialog().show(
                manager,
                BookshelfLayoutDialog::class.java.simpleName,
            )
        }
    }
}

data class BookshelfLayoutResult(
    val recreate: Boolean,
    val refresh: Boolean,
    val waitCountChanged: Boolean,
    val sortChanged: Boolean,
)

private data class BookshelfLayoutDraft(
    val selectedMode: BookshelfLayoutMode,
    val profiles: BookshelfLayoutProfiles,
    val showWaitUpCount: Boolean,
    val highlightUnread: Boolean,
    val showReadingProgress: Boolean,
    val showGridBackground: Boolean,
    val settings: BookshelfSettingsDraft? = null,
    val openAnimation: BookshelfOpenAnimation,
    val cardAppearance: BookshelfCardAppearance,
)

private data class BookshelfLayoutProfiles(
    val list: BookshelfLayoutProfile,
    val compact: BookshelfLayoutProfile,
    val grid: BookshelfLayoutProfile,
    val groupGrid: BookshelfLayoutProfile,
) {

    operator fun get(mode: BookshelfLayoutMode): BookshelfLayoutProfile {
        return when (mode) {
            BookshelfLayoutMode.LIST -> list
            BookshelfLayoutMode.COMPACT -> compact
            BookshelfLayoutMode.GRID -> grid
            BookshelfLayoutMode.GROUP_GRID -> groupGrid
        }
    }

    fun updated(
        mode: BookshelfLayoutMode,
        profile: BookshelfLayoutProfile,
    ): BookshelfLayoutProfiles {
        return when (mode) {
            BookshelfLayoutMode.LIST -> copy(list = profile)
            BookshelfLayoutMode.COMPACT -> copy(compact = profile)
            BookshelfLayoutMode.GRID -> copy(grid = profile)
            BookshelfLayoutMode.GROUP_GRID -> copy(groupGrid = profile)
        }
    }

    fun forEach(block: (BookshelfLayoutMode, BookshelfLayoutProfile) -> Unit) {
        BookshelfLayoutMode.entries.forEach { mode -> block(mode, this[mode]) }
    }

    companion object {
        fun fromConfig(): BookshelfLayoutProfiles {
            return BookshelfLayoutProfiles(
                list = AppConfig.getBookshelfLayoutProfile(BookshelfLayoutMode.LIST),
                compact = AppConfig.getBookshelfLayoutProfile(BookshelfLayoutMode.COMPACT),
                grid = AppConfig.getBookshelfLayoutProfile(BookshelfLayoutMode.GRID),
                groupGrid = AppConfig.getBookshelfLayoutProfile(BookshelfLayoutMode.GROUP_GRID),
            )
        }
    }
}

@Composable
private fun BookshelfLayoutSheet(
    onConfirm: (BookshelfLayoutDraft) -> Unit,
    settingsMode: Boolean = false,
) {
    var selectedMode by rememberSaveable { mutableStateOf(AppConfig.activeBookshelfLayoutMode) }
    var cardAppearance by rememberSaveable(stateSaver = bookshelfCardAppearanceSaver) {
        mutableStateOf(BookshelfCardAppearanceStore.read())
    }
    var showCardAppearance by rememberSaveable { mutableStateOf(false) }
    var openAnimation by rememberSaveable(stateSaver = bookshelfOpenAnimationSaver) {
        mutableStateOf(BookshelfOpenAnimationStore.read())
    }
    var profiles by rememberSaveable(stateSaver = layoutProfilesSaver) { mutableStateOf(BookshelfLayoutProfiles.fromConfig()) }
    var showWaitUpCount by rememberSaveable { mutableStateOf(AppConfig.showWaitUpCount) }
    var highlightUnread by rememberSaveable { mutableStateOf(AppConfig.bookshelfHighlightUnread) }
    var showReadingProgress by rememberSaveable {
        mutableStateOf(AppConfig.bookshelfShowReadingProgress)
    }
    var tab by rememberSaveable { mutableStateOf(0) }
    val tabScrollStates = List(4) { rememberLazyListState() }
    var settings by rememberSaveable(stateSaver = bookshelfSettingsSaver) { mutableStateOf(BookshelfSettingsDraft()) }
    val profile = profiles[selectedMode]
    var showGridBackground by rememberSaveable { mutableStateOf(AppConfig.bookshelfGridBackground) }
    val maxDrawerHeight = (LocalConfiguration.current.screenHeightDp * 0.85f).dp
    val mainSelection = selectedMode.value
    val isGridBooks = selectedMode == BookshelfLayoutMode.GRID ||
        selectedMode == BookshelfLayoutMode.GROUP_GRID
    val arrow = painterResource(R.drawable.ic_ng_spinner_arrow_down)

    fun updateProfile(transform: (BookshelfLayoutProfile) -> BookshelfLayoutProfile) {
        profiles = profiles.updated(selectedMode, transform(profiles[selectedMode]))
    }

    NgBottomDrawerSurface(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (settingsMode) Modifier.height(maxDrawerHeight) else Modifier.heightIn(max = maxDrawerHeight)),
        contentCardStyle = NgDrawerContentCardStyle.ADAPTIVE,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (settingsMode) Modifier.fillMaxHeight() else Modifier)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            NgLongDrawerHeader(
                title = stringResource(if (settingsMode) R.string.bookshelf_settings else R.string.bookshelf_layout),
                centerTitle = true,
            )
            if (settingsMode) {
                TabRow(selectedTabIndex = tab, containerColor = Color.Transparent, contentColor = Color(NgTheme.colors.primary)) {
                    listOf(R.string.bookshelf_tab_layout, R.string.bookshelf_tab_top, R.string.bookshelf_tab_bottom, R.string.bookshelf_tab_gestures).forEachIndexed { index, title ->
                        Tab(selected = tab == index, onClick = { tab = index }, text = {
                            Text(stringResource(title), fontSize = 14.sp,
                                color = Color(if (tab == index) NgTheme.colors.primary else NgTheme.colors.onSurface))
                        })
                    }
                }
            }
            LazyColumn(
                state = tabScrollStates[if (settingsMode) tab else 0],
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = settingsMode)
                    .padding(top = if (settingsMode) 12.dp else 0.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!settingsMode || tab == 0) {
                    item {
                        NgFlatActionRail(
                            items = listOf(
                                NgFlatActionRailItem(
                                    R.drawable.ic_chapter_list,
                                    stringResource(R.string.bookshelf_view_list),
                                    emphasized = mainSelection == 0,
                                ),
                                NgFlatActionRailItem(
                                    R.drawable.ic_format_line_spacing,
                                    stringResource(R.string.bookshelf_view_compact),
                                    emphasized = mainSelection == 1,
                                ),
                                NgFlatActionRailItem(
                                    R.drawable.ic_grid_menu,
                                    stringResource(R.string.bookshelf_view_grid),
                                    emphasized = mainSelection == 2,
                                ),
                                NgFlatActionRailItem(
                                    R.drawable.ic_folder_outline,
                                    stringResource(R.string.bookshelf_view_group_grid),
                                    emphasized = mainSelection == 3,
                                ),
                            ),
                            onItemClick = { index ->
                                selectedMode = BookshelfLayoutMode.entries[index]
                            },
                            variant = NgFlatActionRailVariant.MODE_PICKER,
                        )
                    }
                    item {
                        NgFormGroup(title = stringResource(R.string.bookshelf_layout_details)) {
                            if (isGridBooks) {
                                NgFormStepperRow(
                                    title = stringResource(R.string.bookshelf_grid_columns),
                                    value = profile.columns,
                                    valueRange = if (
                                        selectedMode == BookshelfLayoutMode.GROUP_GRID
                                    ) {
                                        2..4
                                    } else {
                                        2..6
                                    },
                                    onValueChange = { value ->
                                        updateProfile { it.copy(columns = value) }
                                    },
                                )
                                NgFormGroupDivider()
                                if (selectedMode == BookshelfLayoutMode.GROUP_GRID) {
                                    NgFormStepperRow(
                                        title = stringResource(R.string.bookshelf_group_inner_columns),
                                        value = profile.innerColumns,
                                        valueRange = 2..6,
                                        onValueChange = { value ->
                                            updateProfile { it.copy(innerColumns = value) }
                                        },
                                    )
                                    NgFormGroupDivider()
                                }
                                NgFormSelectRow(
                                    title = stringResource(R.string.bookshelf_book_name_position),
                                    selectedValue = profile.showBookName.toString(),
                                    options = listOf(
                                        NgFormSelectOption(
                                            stringResource(R.string.bookshelf_book_name_below),
                                            "0",
                                        ),
                                        NgFormSelectOption(
                                            stringResource(R.string.bookshelf_book_name_hidden),
                                            "1",
                                        ),
                                        NgFormSelectOption(
                                            stringResource(R.string.bookshelf_book_name_overlay),
                                            "2",
                                        ),
                                    ),
                                    onValueChange = { value ->
                                        updateProfile {
                                            it.copy(showBookName = value.toIntOrNull() ?: 0)
                                        }
                                    },
                                    arrowIcon = arrow,
                                    menuVariant = NgFormSelectMenuVariant.END_ANCHORED_COMPACT,
                                )
                                NgFormGroupDivider()
                                NgFormStepperRow(
                                    title = stringResource(R.string.bookshelf_cover_radius),
                                    value = profile.coverRadius,
                                    valueRange = BookshelfLayoutProfile.MIN_COVER_RADIUS..BookshelfLayoutProfile.MAX_COVER_RADIUS,
                                    onValueChange = { value ->
                                        updateProfile { it.copy(coverRadius = value) }
                                    },
                                )
                                NgFormGroupDivider()
                                if (selectedMode == BookshelfLayoutMode.GRID) {
                                    GridCoverSettings(profile.cover) { cover ->
                                        updateProfile { it.copy(cover = cover) }
                                    }
                                    NgFormGroupDivider()
                                }
                            }
                            NgFormSliderRow(
                                title = stringResource(R.string.bookshelf_book_spacing),
                                value = profile.spacing,
                                valueRange = 0..60,
                                onValueChange = { value ->
                                    updateProfile { it.copy(spacing = value) }
                                },
                            )
                            if (!isGridBooks) {
                                NgFormGroupDivider()
                                NgFormNavigationRow(
                                    title = stringResource(R.string.bookshelf_card_appearance),
                                    value = bookshelfCardMaterialTitle(cardAppearance.forNight(NgTheme.snapshot.isDark).material),
                                    onClick = { showCardAppearance = !showCardAppearance },
                                    arrowIcon = painterResource(
                                        if (showCardAppearance) R.drawable.ic_expand_more else R.drawable.ic_arrow_right,
                                    ),
                                )
                                AnimatedVisibility(
                                    visible = showCardAppearance,
                                    enter = expandVertically(),
                                    exit = shrinkVertically(),
                                ) {
                                    BookshelfCardAppearanceFields(
                                        appearance = cardAppearance,
                                        onChange = { cardAppearance = it },
                                    )
                                }
                            }
                        }
                    }
                    if (selectedMode != BookshelfLayoutMode.GROUP_GRID) {
                        item {
                            NgFormGroup(title = stringResource(R.string.bookshelf_display_content)) {
                                val unreadTitle = if (selectedMode == BookshelfLayoutMode.GRID) {
                                    R.string.show_unread_badge
                                } else {
                                    R.string.show_unread_count
                                }
                                NgFormSwitchSettingRow(
                                    title = stringResource(unreadTitle),
                                    checked = profile.showUnread,
                                    onCheckedChange = { checked ->
                                        updateProfile { it.copy(showUnread = checked) }
                                    },
                                )
                                if (!isGridBooks) {
                                    NgFormGroupDivider()
                                    NgFormSwitchSettingRow(
                                        title = stringResource(R.string.bookshelf_highlight_unread),
                                        checked = highlightUnread,
                                        enabled = profile.showUnread,
                                        onCheckedChange = { highlightUnread = it },
                                    )
                                }
                                if (selectedMode == BookshelfLayoutMode.LIST) {
                                    NgFormGroupDivider()
                                    NgFormSwitchSettingRow(
                                        title = stringResource(R.string.show_last_update_time),
                                        checked = profile.showLastUpdateTime,
                                        onCheckedChange = { checked ->
                                            updateProfile { it.copy(showLastUpdateTime = checked) }
                                        },
                                    )
                                }
                                if (selectedMode == BookshelfLayoutMode.GRID) {
                                    NgFormGroupDivider()
                                    NgFormSwitchSettingRow(
                                        title = stringResource(R.string.bookshelf_show_background),
                                        checked = showGridBackground,
                                        onCheckedChange = { showGridBackground = it },
                                    )
                                }
                                if (!isGridBooks) {
                                    NgFormGroupDivider()
                                    NgFormSwitchSettingRow(
                                        title = stringResource(R.string.bookshelf_show_reading_progress),
                                        checked = showReadingProgress,
                                        onCheckedChange = { showReadingProgress = it },
                                    )
                                }
                            }
                        }
                    }
                    item(key = "openAnimation") {
                        BookshelfOpenAnimationFields(openAnimation) { openAnimation = it }
                    }
                    item {
                        NgFormGroup(title = stringResource(if (settingsMode) R.string.bookshelf_reminders else R.string.bookshelf_global_settings)) {
                            NgFormSwitchSettingRow(
                                title = stringResource(R.string.show_wait_up_count),
                                checked = showWaitUpCount,
                                onCheckedChange = { checked ->
                                    showWaitUpCount = checked
                                },
                            )
                        }
                    }
                    item {
                        NgFormGroup(title = stringResource(R.string.sort)) {
                            NgFormSelectRow(
                                title = stringResource(R.string.sort),
                                selectedValue = profile.sort.toString(),
                                options = listOf(
                                    NgFormSelectOption(stringResource(R.string.bookshelf_px_0), "0"),
                                    NgFormSelectOption(stringResource(R.string.bookshelf_px_1), "1"),
                                    NgFormSelectOption(stringResource(R.string.bookshelf_px_2), "2"),
                                    NgFormSelectOption(stringResource(R.string.bookshelf_px_3), "3"),
                                    NgFormSelectOption(stringResource(R.string.bookshelf_px_4), "4"),
                                    NgFormSelectOption(stringResource(R.string.bookshelf_px_5), "5"),
                                ),
                                onValueChange = { value ->
                                    updateProfile { it.copy(sort = value.toIntOrNull() ?: 0) }
                                },
                                arrowIcon = arrow,
                                menuVariant = NgFormSelectMenuVariant.END_ANCHORED_COMPACT,
                            )
                        }
                    }
                } else {
                    item(key = "settings:$tab") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            BookshelfSettingsFields(tab, settings) { settings = it }
                        }
                    }
                }
            }
            NgFormActionButton(
                text = stringResource(R.string.complete),
                onClick = {
                    onConfirm(
                        BookshelfLayoutDraft(
                            selectedMode = selectedMode,
                            profiles = profiles,
                            showWaitUpCount = showWaitUpCount,
                            highlightUnread = highlightUnread,
                            showReadingProgress = showReadingProgress,
                            showGridBackground = showGridBackground,
                            settings = settings.takeIf { settingsMode },
                            cardAppearance = cardAppearance,
                            openAnimation = openAnimation,
                        )
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                variant = NgButtonVariant.PRIMARY,
            )
        }
    }
}

@Composable
private fun GridCoverSettings(
    cover: BookshelfCoverOptions,
    onChange: (BookshelfCoverOptions) -> Unit,
) {
    val eInk = NgTheme.snapshot.isEInk
    val enabled = cover.enabled && !eInk
    NgFormSwitchSettingRow(
        title = stringResource(R.string.bookshelf_cover_3d),
        checked = enabled,
        enabled = !eInk,
        onCheckedChange = { onChange(cover.copy(enabled = it)) },
    )
    AnimatedVisibility(
        visible = enabled,
        enter = expandVertically(),
        exit = shrinkVertically(),
    ) {
        Column {
            NgFormGroupDivider()
            NgFormSwitchSettingRow(
                title = stringResource(R.string.bookshelf_spine_title),
                checked = cover.showTitle,
                onCheckedChange = { onChange(cover.copy(showTitle = it)) },
            )
            NgFormGroupDivider()
            NgFormSwitchSettingRow(
                title = stringResource(R.string.bookshelf_cover_lighting),
                checked = cover.lighting,
                onCheckedChange = { onChange(cover.copy(lighting = it)) },
            )
            NgFormGroupDivider()
            NgFormSelectRow(
                title = stringResource(R.string.bookshelf_scroll_effect),
                selectedValue = cover.scrollEffect.value.toString(),
                options = BookshelfScrollEffect.entries.map { effect ->
                    val label = when (effect) {
                        BookshelfScrollEffect.OFF -> R.string.bookshelf_scroll_effect_off
                        BookshelfScrollEffect.TURN -> R.string.bookshelf_scroll_effect_turn
                        BookshelfScrollEffect.FOCUS -> R.string.bookshelf_scroll_effect_focus
                    }
                    NgFormSelectOption(stringResource(label), effect.value.toString())
                },
                onValueChange = { value ->
                    onChange(cover.copy(scrollEffect = BookshelfScrollEffect.fromValue(value.toInt())))
                },
                arrowIcon = painterResource(R.drawable.ic_ng_spinner_arrow_down),
                menuVariant = NgFormSelectMenuVariant.END_ANCHORED_CONTENT,
            )
            NgFormGroupDivider()
            NgFormSliderRow(
                title = stringResource(R.string.bookshelf_spine_width),
                value = cover.spineWidth,
                valueRange = BookshelfCoverOptions.WIDTH_RANGE,
                onValueChange = { onChange(cover.copy(spineWidth = it)) },
            )
            NgFormGroupDivider()
            NgFormSliderRow(
                title = stringResource(R.string.bookshelf_cover_angle),
                value = cover.angleDegrees,
                valueRange = BookshelfCoverOptions.ANGLE_RANGE,
                onValueChange = { onChange(cover.copy(angleDegrees = it)) },
            )
        }
    }
}

private val layoutProfilesSaver = listSaver<BookshelfLayoutProfiles, Any>(
    save = { profiles -> BookshelfLayoutMode.entries.flatMap { mode ->
        profiles[mode].let {
            listOf(
                it.columns, it.innerColumns, it.showBookName, it.coverRadius, it.spacing,
                it.showUnread, it.showLastUpdateTime, it.sort,
                it.cover.enabled, it.cover.showTitle, it.cover.spineWidth, it.cover.lighting, it.cover.angleDegrees,
                it.cover.scrollEffect.value,
            )
        }
    } },
    restore = { values ->
        val profiles = values.chunked(14).map {
            BookshelfLayoutProfile(
                it[0] as Int, it[1] as Int, it[2] as Int, it[3] as Int, it[4] as Int,
                it[5] as Boolean, it[6] as Boolean, it[7] as Int,
                BookshelfCoverOptions(
                    enabled = it[8] as Boolean,
                    showTitle = it[9] as Boolean,
                    spineWidth = it[10] as Int,
                    lighting = it[11] as Boolean,
                    angleDegrees = it[12] as Int,
                    scrollEffect = BookshelfScrollEffect.fromValue(it[13] as Int),
                ),
            )
        }
        BookshelfLayoutProfiles(profiles[0], profiles[1], profiles[2], profiles[3])
    },
)

private val bookshelfSettingsSaver = listSaver<BookshelfSettingsDraft, Any>(
    save = { listOf(it.topStyle, it.searchPosition, it.topDistance, it.topTransparency, it.floatingBottom, it.bottomDistance, it.bottomTransparency, it.swipeMode) },
    restore = { BookshelfSettingsDraft(it[0] as Int, it[1] as Int, it[2] as Int, it[3] as Int, it[4] as Boolean, it[5] as Int, it[6] as Int, it[7] as Int) },
)
