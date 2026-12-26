package io.legado.app.ui.book.read.config

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.PageKeyBindings
import io.legado.app.help.config.ReadBottomTool
import io.legado.app.help.config.ReadBottomToolbarSettings
import io.legado.app.ui.book.read.readFloatingGlassStyle
import io.legado.app.ui.design.components.compose.NgDrawerDragHandle
import io.legado.app.ui.design.components.compose.NgDrawerDragHandleVariant
import io.legado.app.ui.design.components.compose.NgGlassSurface
import io.legado.app.ui.design.components.compose.NgFormGroup
import io.legado.app.ui.design.components.compose.NgFormGroupDivider
import io.legado.app.ui.design.components.compose.NgFormPanel
import io.legado.app.ui.design.components.compose.NgLongDrawerHeader
import io.legado.app.ui.design.components.compose.NgSlider
import io.legado.app.ui.design.components.compose.NgSliderVariant
import io.legado.app.ui.design.components.compose.NgSwitchControl
import io.legado.app.ui.design.theme.NgTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

internal const val PAGE_TOUCH_SLOP_MAX = 9999
internal const val PAGE_TOUCH_CLICK_MAX = 399

internal object ReadMoreConfigKeys {
    const val CLICK_REGIONAL_CONFIG = "clickRegionalConfig"
    const val BOOK_IMAGE_STYLE = "bookImageStyle"
}

internal data class ReadMoreConfigOption(
    val value: String,
    val label: String,
    @param:DrawableRes val iconRes: Int = 0,
)

internal data class ReadMoreConfigUiState(
    val booleans: Map<String, Boolean>,
    val values: Map<String, String>,
    val options: Map<String, List<ReadMoreConfigOption>>,
    val thresholdValues: Map<String, Int>,
    val pageAnim: Int,
    val pageEffect: Int = 4,
    val pageEffectColor: Int = 0xFFB4402C.toInt(),
    val pageEffectCustomDuration: Boolean = false,
    val pageEffectDuration: Float = 1.1f,
) {
    fun boolean(key: String): Boolean = booleans[key] == true

    fun value(key: String): String = values[key].orEmpty()

    fun options(key: String): List<ReadMoreConfigOption> = options[key].orEmpty()

    fun thresholdValue(key: String): Int = thresholdValues[key] ?: 0
}

internal data class ReadMoreConfigActions(
    val onBooleanChanged: (String, Boolean) -> Unit,
    val onValueChanged: (String, String) -> Unit,
    val onAction: (String) -> Unit,
    val onPageAnimChanged: (Int) -> Unit,
    val onPageEffectChanged: (Int) -> Unit = {},
    val onPageEffectColorChanged: (Int) -> Unit = {},
    val onPageEffectCustomDurationChanged: (Boolean) -> Unit = {},
    val onPageEffectDurationChanged: (Float) -> Unit = {},
    val onThresholdChanged: (String, Int) -> Unit,
    val onPageKeysChanged: (String, String) -> Unit,
    val pageKeyCapture: PageKeyCaptureController,
)

@Composable
internal fun ReadMoreConfigScreen(
    state: ReadMoreConfigUiState,
    actions: ReadMoreConfigActions,
    hiddenTools: Set<ReadBottomTool>,
    onOpenBottomToolbar: () -> Unit,
    onOpenShortcut: (ReadBottomTool) -> Unit,
) {
    val color = Color(NgTheme.colors.onSurface)
    val shortcuts = ReadBottomToolbarSettings.shortcuts(hiddenTools)
    ReadSettingsDrawer(
        title = stringResource(R.string.read_more_settings_title),
        maxHeight = LocalConfiguration.current.screenHeightDp.dp * 0.72f,
    ) {
        NgFormPanel {
            MoreConfigRow {
                EditorNavigationRow(
                    title = stringResource(R.string.read_bottom_toolbar),
                    color = color,
                    rowHeight = 48.dp,
                    onClick = onOpenBottomToolbar,
                )
            }
        }
        if (shortcuts.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            NgFormGroup(stringResource(R.string.read_bottom_toolbar_shortcuts)) {
                shortcuts.forEachIndexed { index, tool ->
                    if (index > 0) NgFormGroupDivider()
                    MoreConfigRow {
                        EditorNavigationRow(
                            title = stringResource(tool.titleRes),
                            color = color,
                            leadingIconRes = tool.iconRes,
                            rowHeight = 48.dp,
                            onClick = { onOpenShortcut(tool) },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        InterfaceSettingsGroup(state, actions)
        Spacer(Modifier.height(12.dp))
        ContentSettingsGroups(state, actions)
    }
}

@Composable
internal fun ReadBottomToolbarConfigScreen(
    tools: List<ReadBottomTool>,
    hiddenTools: Set<ReadBottomTool>,
    onMoveTool: (Int, Int) -> Unit,
    onVisibilityChanged: (ReadBottomTool, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        onMoveTool(from.index, to.index)
    }
    val colors = NgTheme.colors
    ReadSettingsDrawer(
        title = stringResource(R.string.read_bottom_toolbar),
        onBack = onBack,
        scrollContent = false,
    ) {
        NgFormPanel {
            LazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
                itemsIndexed(tools, key = { _, tool -> tool.key }) { index, tool ->
                    ReorderableItem(reorderState, key = tool.key) { isDragging ->
                        Column(
                            Modifier.background(
                                if (isDragging) Color(colors.primary).copy(alpha = 0.10f)
                                else Color.Transparent,
                            ),
                        ) {
                            if (index > 0) NgFormGroupDivider()
                            MoreConfigRow {
                                val title = stringResource(tool.titleRes)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_drag_handle),
                                        contentDescription = "${stringResource(R.string.sort)} · $title",
                                        modifier = Modifier.draggableHandle()
                                            .size(width = 30.dp, height = 48.dp)
                                            .padding(6.dp),
                                        tint = Color(colors.onSurfaceVariant),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    if (tool == ReadBottomTool.MORE) {
                                        Icon(
                                            painter = painterResource(tool.iconRes),
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = Color(colors.onSurface),
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Text(title, color = Color(colors.onSurface), fontSize = 16.sp)
                                    } else {
                                        SwitchSettingRow(
                                            title = title,
                                            checked = tool !in hiddenTools,
                                            onCheckedChange = { onVisibilityChanged(tool, it) },
                                            modifier = Modifier.weight(1f),
                                            leadingIconRes = tool.iconRes,
                                            titleFontSize = 16.sp,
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
}

@Composable
internal fun ReadBottomToolbarReplacementScreen(
    tools: List<ReadBottomTool>,
    onReplace: (ReadBottomTool) -> Unit,
    onBack: () -> Unit,
) {
    ReadSettingsDrawer(title = stringResource(R.string.read_bottom_replace_tool), onBack = onBack) {
        NgFormPanel {
            tools.forEachIndexed { index, tool ->
                if (index != 0) NgFormGroupDivider()
                MoreConfigRow {
                    EditorNavigationRow(
                        title = stringResource(tool.titleRes),
                        color = Color(NgTheme.colors.onSurface),
                        leadingIconRes = tool.iconRes,
                        onClick = { onReplace(tool) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun ReadSettingsDrawer(
    title: String,
    onBack: (() -> Unit)? = null,
    maxHeight: Dp = Dp.Infinity,
    scrollContent: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    NgGlassSurface(
        modifier = Modifier
            .padding(top = 8.dp)
            .fillMaxWidth()
            .heightIn(max = maxHeight),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        style = readFloatingGlassStyle(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 8.dp),
        ) {
            if (onBack == null) {
                NgLongDrawerHeader(title = title, centerTitle = true, titleFontWeight = FontWeight.Normal)
            } else {
                val color = Color(NgTheme.colors.onSurface)
                NgDrawerDragHandle(variant = NgDrawerDragHandleVariant.COMPACT)
                Box(
                    modifier = Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.padding(horizontal = 44.dp),
                        color = color,
                        fontSize = 17.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ReadSettingsBackButton(
                        onClick = onBack,
                        modifier = Modifier.align(Alignment.CenterStart),
                    )
                }
            }
            val scrollModifier = if (scrollContent) Modifier.verticalScroll(rememberScrollState()) else Modifier
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .then(scrollModifier)
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp, bottom = 8.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun InterfaceSettingsGroup(
    state: ReadMoreConfigUiState,
    actions: ReadMoreConfigActions,
) {
    NgFormGroup(stringResource(R.string.read_settings_tab_interface)) {
        MoreConfigRow {
            ReadMoreChoiceSettingRow(
                title = stringResource(R.string.screen_direction),
                selectedValue = state.value(PreferKey.screenOrientation),
                options = state.options(PreferKey.screenOrientation),
                onSelected = { actions.onValueChanged(PreferKey.screenOrientation, it) },
            )
        }
        NgFormGroupDivider()
        MoreConfigRow {
            ReadMoreChoiceSettingRow(
                title = stringResource(R.string.keep_light),
                selectedValue = state.value(PreferKey.keepLight),
                options = state.options(PreferKey.keepLight),
                onSelected = { actions.onValueChanged(PreferKey.keepLight, it) },
            )
        }
        NgFormGroupDivider()
        MoreConfigRow {
            SwitchSettingRow(
                title = stringResource(R.string.pt_hide_status_bar),
                checked = state.boolean(PreferKey.hideStatusBar),
                onCheckedChange = { actions.onBooleanChanged(PreferKey.hideStatusBar, it) },
            )
        }
        NgFormGroupDivider()
        MoreConfigRow {
            SwitchSettingRow(
                title = stringResource(R.string.read_body_to_lh),
                checked = state.boolean(PreferKey.readBodyToLh),
                onCheckedChange = { actions.onBooleanChanged(PreferKey.readBodyToLh, it) },
            )
        }
        NgFormGroupDivider()
        MoreConfigRow {
            SwitchSettingRow(
                title = stringResource(R.string.read_content_avoid_cutout),
                checked = state.boolean(PreferKey.paddingDisplayCutouts),
                onCheckedChange = { actions.onBooleanChanged(PreferKey.paddingDisplayCutouts, it) },
            )
        }
    }
}

@Composable
internal fun ReadPageTurningScreen(
    state: ReadMoreConfigUiState,
    actions: ReadMoreConfigActions,
) {
    val contentColor = Color(NgTheme.colors.onSurface)
    val accentColor = Color(NgTheme.colors.primary)
    ReadSettingsDrawer(title = stringResource(R.string.read_settings_tab_page)) {
        NgFormGroup(stringResource(R.string.page_anim)) {
            ReadStyleDock(
                labels = listOf(
                    stringResource(R.string.page_anim_cover),
                    stringResource(R.string.page_anim_slide),
                    stringResource(R.string.page_anim_simulation),
                    stringResource(R.string.page_anim_scroll),
                    stringResource(R.string.page_anim_none),
                    stringResource(R.string.page_anim_effect),
                ),
                selectedIndex = state.pageAnim,
                contentColor = contentColor,
                selectedContainerColor = accentColor,
                selectedContentColor = Color(NgTheme.colors.onPrimary),
                onSelected = actions.onPageAnimChanged,
                height = 42.dp,
                fontSize = 12.sp,
                modifier = Modifier.padding(1.dp),
            )
        }
        if (state.pageAnim == io.legado.app.constant.PageAnim.effectPageAnim) {
            Spacer(Modifier.height(8.dp))
            NgFormGroup(stringResource(R.string.page_effect)) {
                PageTurningRow {
                    val effectOptions = remember {
                        io.legado.app.ui.book.read.page.effect.PageEffects.names
                            .mapIndexed { index, label -> ReadMoreConfigOption(index.toString(), label) }
                    }
                    ChoiceSettingRow(
                        title = stringResource(R.string.page_effect),
                        selectedValue = state.pageEffect.toString(),
                        options = effectOptions,
                        onSelected = { actions.onPageEffectChanged(it.toIntOrNull() ?: 0) },
                        preferPopupBelow = true,
                        menuWidth = 168.dp,
                        scrollablePopup = true,
                    )
                }
                NgFormGroupDivider()
                PageTurningRow {
                    val colorOptions = remember {
                        listOf(
                            "墨黑" to 0xFF1B1B1F.toInt(),
                            "朱砂" to 0xFFB4402C.toInt(),
                            "茜红" to 0xFFA33B4E.toInt(),
                            "藕粉" to 0xFFC98B91.toInt(),
                            "杏橙" to 0xFFD9843B.toInt(),
                            "赭金" to 0xFFB08A3E.toInt(),
                            "松绿" to 0xFF3F6B52.toInt(),
                            "竹青" to 0xFF7A9364.toInt(),
                            "湖蓝" to 0xFF2F7E8C.toInt(),
                            "靛青" to 0xFF2C5F8A.toInt(),
                            "藏蓝" to 0xFF26344F.toInt(),
                            "藤紫" to 0xFF6B4E71.toInt(),
                            "茶褐" to 0xFF7A5C43.toInt(),
                            "烟灰" to 0xFF6E6A65.toInt(),
                            "月白" to 0xFFCFD8DC.toInt(),
                            "雾白" to 0xFFE8E4DA.toInt(),
                        ).map { (label, value) -> ReadMoreConfigOption(value.toString(), label) }
                    }
                    ChoiceSettingRow(
                        title = stringResource(R.string.page_effect_color),
                        selectedValue = state.pageEffectColor.toString(),
                        options = colorOptions,
                        onSelected = { actions.onPageEffectColorChanged(it.toIntOrNull() ?: 0) },
                        preferPopupBelow = true,
                        menuWidth = 120.dp,
                        scrollablePopup = true,
                    )
                }
                NgFormGroupDivider()
                PageTurningRow {
                    SwitchSettingRow(
                        title = stringResource(R.string.page_effect_custom_duration),
                        summary = if (state.pageEffectCustomDuration) {
                            stringResource(R.string.page_effect_duration_now, state.pageEffectDuration)
                        } else {
                            stringResource(R.string.page_effect_duration_off)
                        },
                        checked = state.pageEffectCustomDuration,
                        onCheckedChange = { actions.onPageEffectCustomDurationChanged(it) },
                    )
                }
                if (state.pageEffectCustomDuration) {
                    val scaleDraft = remember(state.pageEffectDuration) {
                        androidx.compose.runtime.mutableFloatStateOf(state.pageEffectDuration)
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 10.dp)) {
                        NgSlider(
                            value = scaleDraft.floatValue,
                            onValueChange = { scaleDraft.floatValue = it },
                            valueRange = 0.3f..2.5f,
                            steps = 0,
                            visualSteps = 0,
                            variant = NgSliderVariant.CONTINUOUS,
                            onValueChangeFinished = { actions.onPageEffectDurationChanged(scaleDraft.floatValue) },
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                stringResource(R.string.page_effect_duration_fast),
                                color = contentColor.copy(alpha = 0.65f),
                                fontSize = 12.sp,
                            )
                            Text(
                                stringResource(R.string.page_effect_duration_slow),
                                color = contentColor.copy(alpha = 0.65f),
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        NgFormGroup(stringResource(R.string.read_page_section_layout)) {
            PageTurningRow {
                val options = state.options(PreferKey.doublePageHorizontal)
                ChoiceSettingRow(
                    title = stringResource(R.string.double_page_horizontal),
                    selectedValue = state.value(PreferKey.doublePageHorizontal),
                    options = options,
                    onSelected = { actions.onValueChanged(PreferKey.doublePageHorizontal, it) },
                    preferPopupBelow = true,
                    menuWidth = pageLayoutMenuWidth(options),
                    scrollablePopup = true,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        NgFormGroup(stringResource(R.string.read_page_section_keys)) {
            PageTurningRow {
                SwitchSettingRow(
                    title = stringResource(R.string.volume_key_page),
                    checked = state.boolean(PreferKey.volumeKeyPage),
                    onCheckedChange = { actions.onBooleanChanged(PreferKey.volumeKeyPage, it) },
                )
            }
            NgFormGroupDivider()
            PageTurningRow {
                SwitchSettingRow(
                    title = stringResource(R.string.key_page_on_long_press),
                    summary = stringResource(R.string.key_page_on_long_press_summary),
                    checked = state.boolean(PreferKey.keyPageOnLongPress),
                    onCheckedChange = { actions.onBooleanChanged(PreferKey.keyPageOnLongPress, it) },
                )
            }
            NgFormGroupDivider()
            ReadPageKeyExpandableSetting(
                bindings = PageKeyBindings(
                    previous = state.value(PreferKey.prevKeys),
                    next = state.value(PreferKey.nextKeys),
                ),
                capture = actions.pageKeyCapture,
                onBindingsChanged = { actions.onPageKeysChanged(it.previous, it.next) },
            )
        }
        Spacer(Modifier.height(8.dp))
        NgFormGroup(stringResource(R.string.read_page_section_touch)) {
            ReadThresholdExpandableSetting(
                title = stringResource(R.string.page_touch_slop_title),
                value = state.thresholdValue(PreferKey.pageTouchSlop),
                maxValue = PAGE_TOUCH_SLOP_MAX,
                systemDefaultAtZero = true,
                onValueChanged = { actions.onThresholdChanged(PreferKey.pageTouchSlop, it) },
            )
            NgFormGroupDivider()
            ReadThresholdExpandableSetting(
                title = stringResource(R.string.page_touch_click_title),
                value = state.thresholdValue(PreferKey.pageTouchClick),
                maxValue = PAGE_TOUCH_CLICK_MAX,
                systemDefaultAtZero = false,
                onValueChanged = { actions.onThresholdChanged(PreferKey.pageTouchClick, it) },
            )
            NgFormGroupDivider()
            PageTurningRow {
                ActionSettingRow(
                    title = stringResource(R.string.click_regional_config),
                    onClick = { actions.onAction(ReadMoreConfigKeys.CLICK_REGIONAL_CONFIG) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReadThresholdExpandableSetting(
    title: String,
    value: Int,
    maxValue: Int,
    systemDefaultAtZero: Boolean,
    onValueChanged: (Int) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val draft = rememberSaveable(maxValue) { mutableIntStateOf(value.coerceIn(0, maxValue)) }
    val committed = remember(maxValue) { mutableIntStateOf(value.coerceIn(0, maxValue)) }
    val currentOnValueChanged = rememberUpdatedState(onValueChanged)
    val bringIntoView = remember { BringIntoViewRequester() }
    val contentColor = Color(NgTheme.colors.onSurface)

    LaunchedEffect(value, maxValue) {
        val updated = value.coerceIn(0, maxValue)
        if (updated != committed.intValue) {
            committed.intValue = updated
            draft.intValue = updated
        }
    }

    fun commit() {
        val selected = draft.intValue.coerceIn(0, maxValue)
        if (selected != committed.intValue) {
            committed.intValue = selected
            currentOnValueChanged.value(selected)
        }
    }

    DisposableEffect(maxValue) {
        onDispose { commit() }
    }

    val currentLabel = if (systemDefaultAtZero && draft.intValue == 0) {
        stringResource(R.string.read_settings_system_default)
    } else {
        stringResource(R.string.read_settings_pixels, draft.intValue)
    }
    val minimumLabel = if (systemDefaultAtZero) {
        stringResource(R.string.read_settings_system_default)
    } else {
        stringResource(R.string.read_settings_pixels, 0)
    }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(bringIntoView)) {
        PageTurningRow {
            EditorNavigationRow(
                title = title,
                summary = currentLabel,
                color = contentColor,
                expanded = expanded,
                rowHeight = 48.dp,
                arrowVariant = EditorNavigationArrowVariant.RIGHT_TO_DOWN,
                onClick = {
                    if (expanded) commit()
                    expanded = !expanded
                },
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp)) {
                NgSlider(
                    value = draft.intValue.toFloat(),
                    onValueChange = { draft.intValue = it.roundToInt().coerceIn(0, maxValue) },
                    valueRange = 0f..maxValue.toFloat(),
                    steps = maxValue - 1,
                    visualSteps = 0,
                    variant = NgSliderVariant.CONTINUOUS,
                    onValueChangeFinished = { commit() },
                    modifier = Modifier.semantics { contentDescription = title },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(minimumLabel, color = contentColor.copy(alpha = 0.65f), fontSize = 12.sp)
                    Text(
                        stringResource(R.string.read_settings_pixels, maxValue),
                        color = contentColor.copy(alpha = 0.65f),
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
    LaunchedEffect(expanded) {
        if (expanded) {
            delay(250)
            bringIntoView.bringIntoView()
        }
    }
}

@Composable
private fun PageTurningRow(content: @Composable () -> Unit) {
    Box(Modifier.padding(horizontal = 14.dp)) { content() }
}

@Composable
private fun ContentSettingsGroups(
    state: ReadMoreConfigUiState,
    actions: ReadMoreConfigActions,
) {
    NgFormGroup(stringResource(R.string.read_settings_current_book)) {
        MoreConfigRow {
            ReadMoreChoiceSettingRow(
                title = stringResource(R.string.image_style),
                selectedValue = state.value(ReadMoreConfigKeys.BOOK_IMAGE_STYLE),
                options = state.options(ReadMoreConfigKeys.BOOK_IMAGE_STYLE),
                onSelected = {
                    actions.onValueChanged(ReadMoreConfigKeys.BOOK_IMAGE_STYLE, it)
                },
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    NgFormGroup(stringResource(R.string.read_settings_all_books)) {
        MoreConfigRow {
            SwitchSettingRow(
                title = stringResource(R.string.auto_change_source),
                checked = state.boolean(PreferKey.autoChangeSource),
                onCheckedChange = { actions.onBooleanChanged(PreferKey.autoChangeSource, it) },
            )
        }
        NgFormGroupDivider()
        MoreConfigRow {
            ReadMoreChoiceSettingRow(
                title = stringResource(R.string.click_image_way),
                selectedValue = state.value(PreferKey.clickImgWay),
                options = state.options(PreferKey.clickImgWay),
                onSelected = { actions.onValueChanged(PreferKey.clickImgWay, it) },
            )
        }
    }
}

@Composable
private fun MoreConfigRow(content: @Composable () -> Unit) {
    Box(Modifier.padding(horizontal = 14.dp)) { content() }
}

internal enum class SwitchSettingRowVariant { DEFAULT, NAVIGATION_GROUP }

@Composable
internal fun SwitchSettingRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    summary: String? = null,
    @DrawableRes leadingIconRes: Int? = null,
    titleFontSize: TextUnit = ReadSettingTextSize.switchLabel,
    variant: SwitchSettingRowVariant = SwitchSettingRowVariant.DEFAULT,
) {
    val contentColor = Color(NgTheme.colors.onSurface)
    val navigationGroup = variant == SwitchSettingRowVariant.NAVIGATION_GROUP
    val labelSize = if (navigationGroup) ReadSettingTextSize.navigationLabel else titleFontSize
    val minHeight = when {
        !summary.isNullOrBlank() -> 64.dp
        navigationGroup -> 52.dp
        else -> 48.dp
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled, role = Role.Switch) {
                onCheckedChange(!checked)
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIconRes != null && navigationGroup) {
            AppearanceSettingIcon(leadingIconRes)
        } else if (leadingIconRes != null) {
            Icon(
                painterResource(leadingIconRes),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = contentColor,
            )
            Spacer(Modifier.width(12.dp))
        }
        if (summary.isNullOrBlank()) {
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                color = contentColor,
                fontSize = labelSize,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Column(
                modifier = Modifier.weight(1f).padding(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = title,
                    color = contentColor,
                    fontSize = labelSize,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = summary,
                    color = Color(NgTheme.colors.onSurfaceVariant),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        NgSwitchControl(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.size(width = 52.dp, height = 36.dp),
        )
    }
}

@Composable
private fun ReadMoreChoiceSettingRow(
    title: String,
    selectedValue: String,
    options: List<ReadMoreConfigOption>,
    onSelected: (String) -> Unit,
) {
    ChoiceSettingRow(
        title = title,
        selectedValue = selectedValue,
        options = options,
        onSelected = onSelected,
        preferPopupBelow = true,
        menuWidth = readSettingsMenuWidth(options),
        scrollablePopup = true,
        useVisibleWindowBounds = true,
    )
}

internal fun readSettingsPopupWidth(longestLabel: Dp, screenWidth: Dp): Dp =
    (longestLabel + 40.dp).coerceAtLeast(120.dp)
        .coerceAtMost((screenWidth - 16.dp).coerceAtLeast(0.dp))

@Composable
private fun readSettingsMenuWidth(options: List<ReadMoreConfigOption>): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val textStyle = LocalTextStyle.current.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium)
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    return remember(options, measurer, density, textStyle, screenWidth) {
        val longest = options.maxOfOrNull { option ->
            with(density) { measurer.measure(option.label, textStyle, maxLines = 1).size.width.toDp() }
        } ?: 0.dp
        readSettingsPopupWidth(longest, screenWidth)
    }
}

@Composable
private fun pageLayoutMenuWidth(options: List<ReadMoreConfigOption>): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val textStyle = LocalTextStyle.current.copy(fontSize = 14.sp)
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    return remember(options, measurer, density, textStyle, screenWidth) {
        val longest = options.maxOfOrNull { option ->
            with(density) { measurer.measure(option.label, textStyle, maxLines = 1).size.width.toDp() }
        } ?: 0.dp
        (longest + 40.dp).coerceIn(120.dp, (screenWidth - 16.dp).coerceAtLeast(120.dp))
    }
}

@Composable
private fun ChoiceSettingRow(
    title: String,
    selectedValue: String,
    options: List<ReadMoreConfigOption>,
    onSelected: (String) -> Unit,
    preferPopupBelow: Boolean = false,
    menuWidth: Dp = 156.dp,
    scrollablePopup: Boolean = false,
    useVisibleWindowBounds: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.value == selectedValue }?.label
        ?: options.firstOrNull()?.label.orEmpty()
    val contentColor = Color(NgTheme.colors.onSurface)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            color = contentColor,
            fontSize = ReadSettingTextSize.navigationLabel,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier = Modifier
                .wrapContentWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { expanded = true },
            contentAlignment = Alignment.CenterEnd,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = selectedLabel,
                    color = contentColor.copy(alpha = 0.68f),
                    fontSize = ReadSettingTextSize.trailingValue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_right),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = contentColor.copy(alpha = 0.72f),
                )
            }
            ReadChoicePopup(
                expanded = expanded,
                options = options,
                selectedValue = selectedValue,
                onDismissRequest = { expanded = false },
                onSelected = onSelected,
                preferPopupBelow = preferPopupBelow,
                menuWidth = menuWidth,
                scrollable = scrollablePopup,
                variant = if (scrollablePopup) ReadChoicePopupVariant.ADAPTIVE else ReadChoicePopupVariant.STANDARD,
                useVisibleWindowBounds = useVisibleWindowBounds,
            )
        }
    }
}

@Composable
internal fun ActionSettingRow(
    title: String,
    value: String? = null,
    onClick: () -> Unit,
) {
    ValueSettingRow(
        title = title,
        value = value,
        onClick = onClick,
    )
}

@Composable
private fun ValueSettingRow(
    title: String,
    value: String?,
    onClick: () -> Unit,
) {
    val contentColor = Color(NgTheme.colors.onSurface)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            color = contentColor,
            fontSize = ReadSettingTextSize.navigationLabel,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!value.isNullOrBlank()) {
            Text(
                text = value,
                color = contentColor.copy(alpha = 0.68f),
                fontSize = ReadSettingTextSize.trailingValue,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        Icon(
            painter = painterResource(R.drawable.ic_arrow_right),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = contentColor.copy(alpha = 0.72f),
        )
    }
}
