package io.legado.app.ui.tasks

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import io.legado.app.R
import io.legado.app.help.tasks.*
import io.legado.app.ui.design.components.*
import io.legado.app.ui.design.components.compose.*
import io.legado.app.ui.design.theme.NgTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun ScheduledTasksScreen(
    rows: List<ScheduledTaskRow>, error: Boolean, onBack: () -> Unit,
    onBackgroundSettings: () -> Unit,
    onAutoChanged: (String, Boolean) -> Unit,
) {
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var historyId by rememberSaveable { mutableStateOf<String?>(null) }
    val enabled = rows.count { it.saved.config.enabled }
    val completed = rows.count { it.saved.config.enabled && it.completedToday }
    val busy = rows.any { it.running }
    Column(Modifier.fillMaxSize()) {
        NgFloatingTitleToolbar(
            title = stringResource(R.string.scheduled_tasks),
            onBack = onBack,
            titleFontWeight = FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 16.dp),
        ) {
            Box {
                val menu = remember { NgPopupToggleState() }
                NgFloatingToolbarActionButton(
                    iconRes = R.drawable.ic_grid_menu,
                    contentDescription = stringResource(R.string.menu),
                    onClick = menu::onAnchorClick,
                )
                NgExpandableActionMenu(
                    expanded = menu.expanded,
                    onDismissRequest = menu::onDismissRequest,
                    items = listOf(
                        NgExpandableActionMenuItem(1, R.string.scheduled_task_history, R.drawable.ic_history),
                        NgExpandableActionMenuItem(2, R.string.scheduled_task_refresh, R.drawable.ic_menu_tabler_refresh),
                        NgExpandableActionMenuItem(3, R.string.scheduled_task_background_title, R.drawable.ic_menu_tabler_settings),
                    ),
                    variant = NgExpandableActionMenuVariant.SIDE_SLIDE,
                    menuContainerColor = colorResource(R.color.ng_surface_card),
                    properties = PopupProperties(focusable = true, clippingEnabled = false),
                    widthVariant = NgExpandableActionMenuWidthVariant.VISIBLE_CONTENT,
                    onItemClick = {
                        menu.close()
                        when (it.itemId) {
                            1 -> historyId = "*"
                            2 -> ScheduledTasks.refresh()
                            3 -> onBackgroundSettings()
                        }
                    },
                )
            }
        }
        LazyColumn(
            Modifier.fillMaxSize().navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item("summary") {
                TaskGlassCard {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.scheduled_task_today), fontSize = 16.sp,
                                color = Color(NgTheme.colors.onSurface))
                            Text(stringResource(R.string.scheduled_task_summary_counts, completed, enabled, rows.size - enabled),
                                fontSize = 12.sp, color = Color(NgTheme.colors.onSurfaceVariant))
                        }
                        NgFormActionButton(
                            text = stringResource(R.string.scheduled_task_run_all),
                            onClick = ScheduledTasks::runAll,
                            enabled = !busy && rows.any { it.saved.config.enabled && it.canRunManually },
                            appearance = NgFormActionButtonAppearance.OUTLINE_WHITE_CONTAINER,
                            buttonHeight = 32.dp, textSize = 13.sp,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            leadingIcon = {
                                Icon(painterResource(R.drawable.ic_menu_tabler_player_play), null,
                                    Modifier.size(16.dp))
                            },
                        )
                    }
                }
            }
            if (error) item("error") {
                NgCompactSettingsGroup {
                    NgCompactSettingsItem(stringResource(R.string.scheduled_task_store_error),
                        onClick = ScheduledTasks::refresh)
                }
            }
            if (rows.isEmpty() && !error) item("empty") {
                Text(stringResource(R.string.scheduled_task_empty), color = Color(NgTheme.colors.onSurfaceVariant),
                    modifier = Modifier.padding(12.dp), fontSize = 13.sp)
            }
            rows.groupBy { it.definition.category }.forEach { (category, tasks) ->
                item("category_" + category.name) {
                    Text(stringResource(category.titleRes()), fontSize = 13.sp,
                        color = Color(NgTheme.colors.primary), modifier = Modifier.padding(start = 4.dp, top = 5.dp))
                }
                items(tasks, key = { it.definition.id }) { row ->
                    val label = stringResource(R.string.scheduled_task_auto)
                    TaskGlassCard {
                        NgManagementListCard(
                            title = row.definition.displayTitle,
                            summary = stringResource(row.definition.actionRes),
                            detailTags = listOf(row.statusTag()),
                            detailCaption = stringResource(R.string.scheduled_task_every_day, row.saved.config.minuteOfDay.timeText()),
                            variant = NgManagementListCardVariant.TASK_COMPACT,
                            containerColor = Color.Transparent,
                            onClick = { detailId = row.definition.id },
                            trailingContent = {
                                NgSwitchControl(row.saved.config.enabled, { checked ->
                                    onAutoChanged(row.definition.id, checked)
                                }, enabled = !busy && (row.definition.available || row.saved.config.enabled),
                                    variant = NgSwitchControlVariant.COMPACT,
                                    modifier = Modifier.semantics { contentDescription = label + " " + row.definition.displayTitle })
                            },
                            leading = {
                                NgSettingsIcon(
                                    painter = painterResource(row.definition.iconRes),
                                    contentDescription = null,
                                )
                            },
                        )
                    }
                }
            }
        }
    }
    val detail = rows.firstOrNull { it.definition.id == detailId }
    if (detail != null && historyId == null) {
        TaskDetailSheet(detail, busy, onDismiss = { detailId = null },
            onHistory = { historyId = detail.definition.id },
            onAutoChanged = { onAutoChanged(detail.definition.id, it) })
    }
    if (historyId != null) {
        TaskHistorySheet(rows.filter { historyId == "*" || it.definition.id == historyId },
            onDismiss = { historyId = null })
    }
}

/** 与角色朗读卡片同一语义材质；紧凑列表的布局仍由公共管理卡片负责。 */
@Composable
private fun TaskGlassCard(content: @Composable ColumnScope.() -> Unit) {
    NgGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        style = NgGlassDefaults.bookDetailStyle(),
        role = NgMaterialRole.CONTENT,
        liquidCornerRadius = 12.dp,
        content = content,
    )
}

@Composable
private fun ScheduledTaskRow.statusTag(latest: Boolean = false): NgStatusTagSpec {
    val outcome = (if (latest) saved.runs else runsToday).firstOrNull()?.outcome
    val (label, variant) = when {
        running -> R.string.scheduled_task_running to NgStatusTagVariant.INFO
        !latest && nextRetryAt != null -> R.string.scheduled_task_retry_pending to NgStatusTagVariant.WARNING
        outcome != null -> outcome.labelRes() to outcome.variant()
        !definition.available -> R.string.scheduled_task_requires_action to NgStatusTagVariant.WARNING
        saved.config.enabled -> R.string.scheduled_task_pending to NgStatusTagVariant.INFO
        else -> R.string.scheduled_task_disabled to NgStatusTagVariant.NEUTRAL
    }
    return NgStatusTagSpec(stringResource(label), variant, NgStatusTagStyle.COMPACT)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TaskDetailSheet(
    row: ScheduledTaskRow, busy: Boolean, onDismiss: () -> Unit,
    onHistory: () -> Unit, onAutoChanged: (Boolean) -> Unit,
) {
    val def = row.definition
    var showTimePicker by rememberSaveable(def.id) { mutableStateOf(false) }
    val config = row.saved.config
    val time = config.minuteOfDay.timeText()
    ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.Transparent, shape = RectangleShape, dragHandle = null) {
        NgBottomDrawerSurface(Modifier.fillMaxWidth()) {
            Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NgLongDrawerHeader(title = stringResource(def.actionRes), centerTitle = true,
                    titleFontWeight = FontWeight.Normal)
                NgCompactSettingsGroup {
                    TaskValueRow(stringResource(R.string.scheduled_task_owner), def.displayTitle)
                    NgCompactSettingsDivider()
                    NgCompactSettingsItem(stringResource(R.string.scheduled_task_auto),
                        trailing = NgSettingsTrailing.CUSTOM,
                        customTrailing = {
                            NgSwitchControl(config.enabled, onAutoChanged, enabled = !busy && (def.available || config.enabled), variant = NgSwitchControlVariant.COMPACT)
                        })
                    NgCompactSettingsDivider()
                    TaskValueRow(stringResource(R.string.scheduled_task_time),
                        stringResource(R.string.scheduled_task_every_day, time) + " ›",
                        onClick = if (busy) null else { { showTimePicker = true } })
                    NgCompactSettingsDivider()
                    NgCompactSettingsItem(stringResource(R.string.scheduled_task_catch_up),
                        trailing = NgSettingsTrailing.CUSTOM,
                        customTrailing = {
                            NgSwitchControl(config.catchUp, { checked ->
                                ScheduledTasks.configure(def.id) { it.copy(catchUp = checked) }
                            }, enabled = !busy, variant = NgSwitchControlVariant.COMPACT)
                        })
                }
                if (!def.available) def.setupHintRes?.let {
                    Text(stringResource(it), fontSize = 12.sp, color = Color(NgTheme.colors.onSurfaceVariant))
                }
                NgCompactSettingsGroup {
                    NgCompactSettingsItem(stringResource(R.string.scheduled_task_retry_enabled),
                        trailing = NgSettingsTrailing.CUSTOM,
                        customTrailing = {
                            NgSwitchControl(config.retryEnabled, { checked ->
                                ScheduledTasks.configure(def.id) { it.copy(retryEnabled = checked) }
                            }, enabled = !busy, variant = NgSwitchControlVariant.COMPACT)
                        })
                    if (config.retryEnabled) {
                        NgCompactSettingsDivider()
                        TaskRetryNumberEditor(
                            title = stringResource(R.string.scheduled_task_retry_interval_minutes_label),
                            value = config.retryIntervalMinutes,
                            range = DailyTaskPolicy.MIN_RETRY_INTERVAL..DailyTaskPolicy.MAX_RETRY_INTERVAL,
                            enabled = !busy,
                        ) { value ->
                            ScheduledTasks.configure(def.id) { it.copy(retryIntervalMinutes = value) }
                        }
                        NgCompactSettingsDivider()
                        TaskRetryNumberEditor(
                            title = stringResource(R.string.scheduled_task_retry_count),
                            value = config.maxRetries,
                            range = DailyTaskPolicy.MIN_RETRIES..DailyTaskPolicy.MAX_RETRIES,
                            enabled = !busy,
                        ) { value ->
                            ScheduledTasks.configure(def.id) { it.copy(maxRetries = value) }
                        }
                    }
                    row.nextRetryAt?.let { at ->
                        NgCompactSettingsDivider()
                        TaskValueRow(stringResource(R.string.scheduled_task_retry_next), formatRunTime(at))
                    }
                }
                NgCompactSettingsGroup {
                    TaskValueRow(stringResource(R.string.scheduled_task_last_run),
                        row.saved.runs.firstOrNull()?.let { formatRunTime(it.atMillis) }
                            ?: stringResource(R.string.scheduled_task_never))
                    NgCompactSettingsDivider()
                    NgCompactSettingsItem(stringResource(R.string.scheduled_task_result),
                        trailing = NgSettingsTrailing.CUSTOM, customTrailing = { NgStatusTag(row.statusTag(latest = true)) })
                    NgCompactSettingsDivider()
                    NgCompactSettingsItem(stringResource(R.string.scheduled_task_history), onClick = onHistory)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NgFormActionButton(text = stringResource(R.string.scheduled_task_close),
                        onClick = onDismiss, modifier = Modifier.weight(1f),
                        buttonHeight = 42.dp, appearance = NgFormActionButtonAppearance.OUTLINE_WHITE_CONTAINER)
                    NgFormActionButton(text = stringResource(R.string.scheduled_task_run_now),
                        onClick = { ScheduledTasks.runNow(def.id) }, variant = NgButtonVariant.PRIMARY,
                        buttonHeight = 42.dp, enabled = !busy && row.canRunManually,
                        modifier = Modifier.weight(1f))
                }
            }
        }
    }
    if (showTimePicker) {
        NgTimePickerDialog(
            title = stringResource(R.string.scheduled_task_time),
            initialMinuteOfDay = config.minuteOfDay,
            onDismiss = { showTimePicker = false },
            onConfirm = { minuteOfDay ->
                showTimePicker = false
                if (minuteOfDay != config.minuteOfDay) {
                    ScheduledTasks.configure(def.id) { it.copy(minuteOfDay = minuteOfDay) }
                }
            },
        )
    }
}

/** 与服务管理端口编辑复用同一紧凑数字输入和左右步进，完成输入才写入。 */
@Composable
private fun TaskRetryNumberEditor(
    title: String, value: Int, range: IntRange, enabled: Boolean, onCommit: (Int) -> Unit,
) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    var submittedValue by remember(value) { mutableIntStateOf(value) }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val invalid = text.toIntOrNull()?.let { it !in range } ?: true
    fun finishInput(revertInvalid: Boolean): Boolean {
        val candidate = text.toIntOrNull()?.takeIf { it in range }
        if (candidate == null) {
            if (revertInvalid) text = submittedValue.toString()
            return false
        }
        text = candidate.toString()
        if (candidate != submittedValue) {
            submittedValue = candidate
            onCommit(candidate)
        }
        return true
    }
    fun submitAndCloseKeyboard() {
        if (finishInput(revertInvalid = false)) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }
    NgFormNumberSettingRow(
        title = title,
        summary = if (invalid) stringResource(R.string.scheduled_task_retry_range, range.first, range.last) else null,
        value = text,
        onValueChange = { candidate ->
            if (candidate.length <= range.last.toString().length && candidate.all(Char::isDigit)) text = candidate
        },
        modifier = Modifier.padding(top = 3.dp, bottom = 3.dp, end = 10.dp),
        enabled = enabled,
        valueWidth = 56.dp * LocalDensity.current.fontScale.coerceAtLeast(1f),
        keyboardActions = KeyboardActions(onDone = { submitAndCloseKeyboard() }),
        onFocusLost = { finishInput(revertInvalid = true) },
        valueRange = range,
        onStepValueChange = { text = it.toString() },
        onStepValueChangeFinished = ::submitAndCloseKeyboard,
        variant = NgFormNumberSettingRowVariant.COMPACT_CHEVRONS,
        isError = invalid,
        stepFallbackValue = submittedValue,
        commitStepsOnRelease = true,
    )
}

@Composable
private fun TaskValueRow(title: String, value: String, onClick: (() -> Unit)? = null) {
    NgCompactSettingsItem(title, onClick = onClick, trailing = NgSettingsTrailing.CUSTOM,
        customTrailing = { Text(value, color = Color(NgTheme.colors.onSurfaceVariant), fontSize = 13.sp) })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TaskHistorySheet(rows: List<ScheduledTaskRow>, onDismiss: () -> Unit) {
    val records = rows.flatMap { row -> row.saved.runs.map { row to it } }.sortedByDescending { it.second.atMillis }
    ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.Transparent, shape = RectangleShape, dragHandle = null) {
        NgBottomDrawerSurface(Modifier.fillMaxWidth()) {
            Column(Modifier.navigationBarsPadding().padding(16.dp)) {
                NgLongDrawerHeader(title = stringResource(R.string.scheduled_task_history),
                    centerTitle = true, titleFontWeight = FontWeight.Normal)
                if (records.isEmpty()) {
                    Text(stringResource(R.string.scheduled_task_never), Modifier.padding(16.dp),
                        color = Color(NgTheme.colors.onSurfaceVariant))
                } else LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(records) { (row, run) ->
                        val text = stringResource(run.outcome.labelRes())
                        NgCompactSettingsGroup {
                            NgCompactSettingsItem(
                                row.definition.displayTitle,
                                summary = formatRunTime(run.atMillis) + " · " +
                                    stringResource(run.triggerLabelRes()) +
                                    if (run.retryNumber > 0) " · " + stringResource(R.string.scheduled_task_retry_attempt, run.retryNumber) else "",
                                trailing = NgSettingsTrailing.CUSTOM,
                                customTrailing = { NgStatusTag(text, run.outcome.variant(), style = NgStatusTagStyle.COMPACT) })
                        }
                    }
                }
            }
        }
    }
}

private fun Int.timeText() = String.format(Locale.ROOT, "%02d:%02d", this / 60, this % 60)
private fun formatRunTime(millis: Long) =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))

private fun ScheduledTaskCategory.titleRes() = when (this) {
    ScheduledTaskCategory.AI_PROVIDER -> R.string.scheduled_task_ai
    ScheduledTaskCategory.TTS_ENGINE -> R.string.scheduled_task_tts
    ScheduledTaskCategory.BOOK_SOURCE -> R.string.scheduled_task_source
}

private fun TaskRunRecord.triggerLabelRes() = when (trigger) {
    TaskTrigger.MANUAL -> R.string.scheduled_task_manual
    TaskTrigger.SYSTEM -> R.string.scheduled_task_trigger_system
    TaskTrigger.FOREGROUND -> R.string.scheduled_task_trigger_foreground
    TaskTrigger.CONFIGURATION -> R.string.scheduled_task_trigger_configuration
    null -> if (automatic) R.string.scheduled_task_auto else R.string.scheduled_task_manual
}

private fun TaskOutcome.labelRes() = if (completed) R.string.scheduled_task_done else R.string.scheduled_task_failed
private fun TaskOutcome.variant() = if (completed) NgStatusTagVariant.SUCCESS else NgStatusTagVariant.ERROR
