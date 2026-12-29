package io.legado.app.ui.book.read.aloud

import android.os.Bundle
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.ui.design.components.compose.NgConfirmationDialog
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.help.IntentHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ListeningFluidType
import io.legado.app.help.config.ListeningFireStyle
import io.legado.app.help.config.ListeningMotionConfig
import io.legado.app.help.config.ListeningMotionColorMode
import io.legado.app.help.config.ListeningMotionEffect
import io.legado.app.help.config.ListeningMotionSettings
import io.legado.app.help.config.ReadAloudPlayerBackground
import io.legado.app.help.config.ReadAloudPlayerDisplayConfig
import io.legado.app.help.config.ReadAloudPlayerDisplaySettings
import io.legado.app.help.config.ReadAloudDialogueSettings
import io.legado.app.help.tts.BookTtsAutomationConfig
import io.legado.app.help.tts.ReadAloudAudioCacheBudget
import io.legado.app.help.tts.ReadAloudCacheManager
import io.legado.app.help.tts.ReadAloudVoices
import io.legado.app.help.tts.VoiceUse
import io.legado.app.ui.config.ReadAloudVoiceActions
import io.legado.app.ui.config.VoiceSettingsState
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.design.components.compose.NgSwitchControl
import io.legado.app.ui.design.components.compose.NgBottomDrawerSurface
import io.legado.app.ui.design.components.compose.NgFormNavigationRow
import io.legado.app.ui.design.components.compose.NgFormSwitchSettingRow
import io.legado.app.ui.design.components.compose.LocalNgListeningDrawerGlass
import io.legado.app.ui.design.components.compose.ngDrawerContentCardColor
import io.legado.app.ui.design.components.compose.NgLongDrawerHeader
import io.legado.app.ui.design.components.compose.NgSegmentedChoiceRow
import io.legado.app.ui.design.components.compose.NgSlider
import io.legado.app.ui.design.components.compose.NgSliderVariant
import io.legado.app.ui.design.components.compose.ngDrawerImageContentCardColor
import io.legado.app.ui.design.components.compose.ngDrawerImageContentCardShadow
import io.legado.app.ui.design.components.compose.ngSegmentedLabelsFit
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.postEvent
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefString
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal data class ModeDrawerState(
    val multiRole: Boolean = AppConfig.readAloudMultiRole,
    val roleEngine: String? = null,
    val singleVoice: String? = null,
    val singleEngine: String? = null,
    val automation: BookTtsAutomationConfig.Settings = BookTtsAutomationConfig.Settings()
)

internal class ReadAloudModeDialog : ReadAloudComposeBottomSheet() {
    private var state by mutableStateOf(ModeDrawerState())
    private var refreshJob: kotlinx.coroutines.Job? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val actions = ReadAloudVoiceActions(requireActivity(), viewLifecycleOwner.lifecycleScope) {
            refreshState()
        }
        (view as ComposeView).setContent {
            ListeningSheetTheme {
                NgBottomDrawerSurface(
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.80f).dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        val workerCount by AppConfig.readAloudWorkerCounts.collectAsState()
                        ModeMainContent(
                            state = state,
                            onDismiss = { dismissAllowingStateLoss() },
                            workerCount = workerCount,
                            onWorkerCountChange = ::setWorkerCount,
                            onOpenEngine = {
                                (activity as? ReadAloudPlayerActivity)?.openEngineConfig()
                                dismissAllowingStateLoss()
                            },
                            onOpenSystemTts = IntentHelp::openTTSSetting,
                            onModeChange = { enabled ->
                                (activity as? ReadAloudPlayerActivity)?.setMultiRoleEnabled(enabled)
                                refreshState()
                            },
                            onChooseVoice = {
                                if (state.multiRole) {
                                    (activity as? ReadAloudPlayerActivity)?.openCharacterTtsBindings()
                                } else {
                                    workKey()?.let { actions.choose(it, VoiceUse.SINGLE) }
                                }
                            },
                            onChooseRoleEngine = { workKey()?.let(actions::chooseRoleEngine) },
                            onStagedVoiceChange = ::setStagedVoice,
                            onThoughtEffectChange = ::setThoughtEffect,
                            onStoryboard = {
                                (activity as? ReadAloudPlayerActivity)?.openStoryboardResult()
                                dismissAllowingStateLoss()
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshState()
    }

    private fun refreshState() {
        refreshJob?.cancel()
        val key = workKey() ?: return
        val multi = AppConfig.readAloudMultiRole
        state = ModeDrawerState(multiRole = multi, automation = BookTtsAutomationConfig.get(key))
        refreshJob = viewLifecycleOwner.lifecycleScope.launch {
            val (label, singleEngine) = withContext(IO) {
                if (multi) {
                    VoiceSettingsState.load(key, multi = true).roleEngine to null
                } else {
                    ReadAloudVoices.prepare(key, multi = false)
                    val engine = ReadAloudVoices.playback(key, multi = false).engine
                    val voice = engine?.activeVoice()?.name?.takeIf { it.isNotBlank() } ?: engine?.name
                    voice to (engine?.name ?: "未选择")
                }
            }
            if (workKey() != key || state.multiRole != multi) return@launch
            state = if (multi) state.copy(roleEngine = label) else {
                state.copy(
                    singleVoice = label ?: getString(R.string.read_aloud_player_choose_voice),
                    singleEngine = singleEngine,
                )
            }
        }
    }

    private fun setWorkerCount(count: Int) {
        // 调度器直接观察并发设置，重启朗读会取消在途合成。
        context?.putPrefString(PreferKey.readAloudWorkerCount, count.coerceIn(1, 5).toString())
    }

    private fun setStagedVoice(enabled: Boolean) {
        val key = workKey() ?: return
        BookTtsAutomationConfig.setStagedVoices(key, enabled)
        state = state.copy(automation = state.automation.copy(stagedVoices = enabled))
        val player = activity as? ReadAloudPlayerActivity ?: return
        if (BaseReadAloudService.isRun && AppConfig.readAloudMultiRole) {
            ReadAloud.refreshTtsRoute(player)
        }
    }

    private fun setThoughtEffect(enabled: Boolean) {
        val key = workKey() ?: return
        BookTtsAutomationConfig.setThoughtEffect(key, enabled)
        state = state.copy(automation = state.automation.copy(thoughtEffect = enabled))
        if (AppConfig.readAloudMultiRole) activity?.let { ReadAloud.refreshTtsPlaybackParams(it) }
    }

    private fun workKey(): String? {
        val book = ReadBook.book ?: return null
        return BookCharacterProfile.workKey(book.name, book.author).takeIf { it.isNotBlank() }
    }
}

@Composable
internal fun ColumnScope.ModeMainContent(
    state: ModeDrawerState,
    onDismiss: () -> Unit,
    workerCount: Int,
    onWorkerCountChange: (Int) -> Unit,
    onOpenEngine: () -> Unit,
    onOpenSystemTts: () -> Unit,
    onModeChange: (Boolean) -> Unit,
    onChooseVoice: () -> Unit,
    onChooseRoleEngine: () -> Unit,
    onStagedVoiceChange: (Boolean) -> Unit,
    onThoughtEffectChange: (Boolean) -> Unit,
    onStoryboard: () -> Unit,
) {
    var showEngineSettings by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val onBack = { showEngineSettings = false }
    BackHandler(enabled = showEngineSettings, onBack = onBack)
    if (showEngineSettings) {
        EngineSettingsContent(
            engineSummary = if (state.multiRole) stringResource(R.string.tts_engine_settings_summary)
                else state.singleEngine ?: "正在读取…",
            workerCount = workerCount,
            onBack = onBack,
            onOpenEngine = onOpenEngine,
            onOpenSystemTts = onOpenSystemTts,
            onWorkerCountChange = onWorkerCountChange,
        )
        return
    }
    NgLongDrawerHeader(
        title = stringResource(R.string.read_aloud_player_voices),
        centerTitle = true,
        onNavigationClick = onDismiss,
        actionIconRes = R.drawable.ic_settings,
        actionContentDescription = stringResource(R.string.read_aloud_player_engine_settings),
        onActionClick = { showEngineSettings = true },
    )
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f, fill = false),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ModeChoiceCard(
                    icon = Icons.Rounded.Person,
                    title = "单人模式",
                    summary = "单一音色朗读",
                    selected = !state.multiRole,
                    onClick = { onModeChange(false) },
                    modifier = Modifier.weight(1f),
                )
                ModeChoiceCard(
                    icon = Icons.Rounded.Groups,
                    title = "多人模式",
                    summary = "多角色朗读",
                    selected = state.multiRole,
                    onClick = { onModeChange(true) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (state.multiRole) {
            item {
                ListeningSettingsGroup(title = stringResource(R.string.ng_multi_reading)) {
                    ListeningActionRow(
                        title = stringResource(R.string.speak_engine),
                        summary = state.roleEngine ?: "正在读取…",
                        onClick = onChooseRoleEngine
                    )
                    ListeningDivider()
                    ListeningActionRow(
                        title = stringResource(R.string.read_aloud_player_role_voices),
                        summary = stringResource(R.string.read_aloud_player_role_voices_summary),
                        onClick = onChooseVoice,
                    )
                }
            }
            item {
                ListeningSettingsGroup(title = null) {
                    NgFormSwitchSettingRow(
                        title = "分阶段配音",
                        summary = "自动配音随人物年龄变化，手选声音全书固定",
                        checked = state.automation.stagedVoices,
                        onCheckedChange = onStagedVoiceChange,
                    )
                    ListeningDivider()
                    NgFormSwitchSettingRow(
                        title = "心声音效",
                        summary = "为角色的内心独白加上轻混响",
                        checked = state.automation.thoughtEffect,
                        onCheckedChange = onThoughtEffectChange,
                    )
                }
            }
            item {
                ListeningActionRow(
                    title = "分镜结果",
                    summary = "查看当前书的分镜缓存与片段路由",
                    leadingIcon = Icons.Rounded.Movie,
                    enabled = state.multiRole,
                    onClick = onStoryboard,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(listeningCardColor(0.82f)),
                )
            }
        } else {
            item {
                ListeningSettingsGroup(title = null) {
                    ListeningActionRow(
                        title = stringResource(R.string.tts_voices),
                        summary = state.singleVoice ?: "正在读取…",
                        onClick = onChooseVoice,
                    )
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.EngineSettingsContent(
    engineSummary: String,
    workerCount: Int,
    onBack: () -> Unit,
    onOpenEngine: () -> Unit,
    onOpenSystemTts: () -> Unit,
    onWorkerCountChange: (Int) -> Unit,
) {
    ListeningSubDrawerHeader(
        title = stringResource(R.string.read_aloud_player_engine_settings),
        onBack = onBack,
    )
    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
        item {
            ListeningSettingsGroup(title = null) {
                ListeningActionRow(
                    title = "朗读引擎管理",
                    summary = engineSummary,
                    onClick = onOpenEngine,
                )
                ListeningDivider()
                ListeningActionRow(
                    title = "系统 TTS 设置",
                    summary = "打开 Android 系统发音设置",
                    onClick = onOpenSystemTts,
                )
                ListeningDivider()
                WorkerCountRow(
                    value = workerCount,
                    onValueChangeFinished = onWorkerCountChange,
                )
            }
        }
    }
}

@Composable
private fun listeningCardColor(alpha: Float): Color =
    if (LocalNgListeningDrawerGlass.current) ngDrawerContentCardColor() else Color(NgTheme.colors.surface).copy(alpha = alpha)

@Composable
private fun ModeChoiceCard(
    icon: ImageVector,
    title: String,
    summary: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(17.dp)
    Column(
        modifier = modifier
            .height(124.dp)
            .clip(shape)
            .background(
                if (selected) {
                    Color(NgTheme.colors.selectedContainer)
                } else {
                    listeningCardColor(0.82f)
                }
            )
            .border(
                1.dp,
                if (selected) Color(NgTheme.colors.primary) else Color.Transparent,
                shape,
            )
            .clickable(onClick = onClick)
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) Color(NgTheme.colors.primary)
            else Color(NgTheme.colors.onSurfaceVariant),
            modifier = Modifier.size(28.dp),
        )
        Text(
            text = title,
            modifier = Modifier.padding(top = 8.dp),
            color = Color(NgTheme.colors.onSurface),
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = summary,
            modifier = Modifier.padding(top = 4.dp),
            color = Color(NgTheme.colors.onSurfaceVariant),
            fontSize = 12.sp,
        )
    }
}

private data class MoreDrawerState(
    val ignoreAudioFocus: Boolean,
    val pauseOnCall: Boolean,
    val wakeLock: Boolean,
    val mediaButtonPerNext: Boolean,
    val readByPage: Boolean,
    val skipChapterTitle: Boolean,
    val displaySettings: ReadAloudPlayerDisplaySettings,
    val audioCacheLimitGiB: Int = ReadAloudAudioCacheBudget.DEFAULT_GIB,
    val audioCacheUsageBytes: Long? = null,
)

private enum class MoreDrawerScreen {
    SETTINGS,
    DIALOGUE,
    MOTION,
    TASK_LOG,
}

internal class ReadAloudMoreDialog : ReadAloudComposeBottomSheet() {
    private var state by mutableStateOf<MoreDrawerState?>(null)
    private var motionState by mutableStateOf(ListeningMotionConfig.current())
    private var screen by mutableStateOf(MoreDrawerScreen.SETTINGS)
    private var requestedPackageId by mutableStateOf<String?>(null)
    private var showClearCacheConfirmation by mutableStateOf(false)
    private var clearingCache by mutableStateOf(false)
    private var showAudioCacheSettings by mutableStateOf(false)
    private var audioCacheUsageJob: kotlinx.coroutines.Job? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        state = loadState()
        refreshAudioCacheUsage()
        motionState = ListeningMotionConfig.current()
        requestedPackageId = (savedInstanceState ?: arguments)?.getString(LISTENING_EFFECT_REQUEST)
        screen = when {
            savedInstanceState?.getBoolean("taskLog") == true -> MoreDrawerScreen.TASK_LOG
            savedInstanceState?.getBoolean("motionScreen") ?: (requestedPackageId != null) -> MoreDrawerScreen.MOTION
            savedInstanceState?.getBoolean("dialogueScreen") == true &&
                (activity as? ReadAloudPlayerActivity)?.showingDialogue == true -> MoreDrawerScreen.DIALOGUE
            else -> MoreDrawerScreen.SETTINGS
        }
        (view as ComposeView).setContent {
            ListeningSheetTheme {
                val settingsListState = rememberLazyListState()
                BackHandler(enabled = screen != MoreDrawerScreen.SETTINGS, onBack = ::closeSubpage)
                when (screen) {
                    MoreDrawerScreen.SETTINGS -> state?.let { current ->
                        ReadAloudMoreSheetContent(
                            state = current,
                            listState = settingsListState,
                            motionState = motionState,
                            onOpenMotion = { screen = MoreDrawerScreen.MOTION },
                            showingDialogue = (activity as? ReadAloudPlayerActivity)?.showingDialogue == true,
                            onOpenDialogue = { screen = MoreDrawerScreen.DIALOGUE },
                            onToggle = ::toggle,
                            onSelectBackground = ::selectBackground,
                            clearingCache = clearingCache,
                            onClearCache = { showClearCacheConfirmation = true },
                            onAudioCacheLimitClick = { showAudioCacheSettings = true },
                            onOpenTaskLog = { screen = MoreDrawerScreen.TASK_LOG },
                            onStop = {
                                val player = activity as? ReadAloudPlayerActivity
                                    ?: return@ReadAloudMoreSheetContent
                                ReadAloud.stop(player)
                                dismissAllowingStateLoss()
                                player.finish()
                            },
                        )
                    }

                    MoreDrawerScreen.TASK_LOG -> MoreDrawerSurface {
                        ReadAloudTaskLogSheetContent(onBack = ::closeSubpage)
                    }

                    MoreDrawerScreen.DIALOGUE -> state?.displaySettings?.dialogue?.let { settings ->
                        DialogueSettingsSheet(
                            settings = settings,
                            onBack = ::closeSubpage,
                            onPreview = ::previewDialogue,
                            onCommit = ::commitDialogue,
                            onPreviewHeight = { (activity as? ReadAloudPlayerActivity)?.previewDialogueHeight(it) },
                        )
                    }

                    MoreDrawerScreen.MOTION -> ReadAloudMotionSheetContent(
                        state = motionState,
                        onBack = ::closeSubpage,
                        onEnabledChange = null,
                        onEffectChange = ::setMotionEffect,
                        onFireStyleChange = ::setFireStyle,
                        onFluidTypeChange = ::setFluidType,
                        requestedPackageId = requestedPackageId,
                        onPackageRequestConsumed = { id -> if (requestedPackageId == id) requestedPackageId = null },
                        onPackageSelected = ::selectEffectPackage,
                        onPackageLibraryChanged = ::reloadMotionSettings,
                        onColorModeChange = ::setMotionColorMode,
                        onCustomColorChange = ::setMotionCustomColor,
                        onIntensityPreview = ::previewMotionIntensity,
                        onIntensityCommitted = ::commitMotionIntensity,
                    )
                }
                if (showAudioCacheSettings) state?.let { current ->
                    ReadAloudAudioCacheLimitDialog(
                        limitGiB = current.audioCacheLimitGiB,
                        usageBytes = current.audioCacheUsageBytes,
                        onDismiss = { showAudioCacheSettings = false },
                        onChange = ::setAudioCacheLimit,
                    )
                }
                if (showClearCacheConfirmation) {
                    NgConfirmationDialog(
                        title = stringResource(R.string.ng_clear_listening_title),
                        message = stringResource(R.string.ng_clear_listening_message),
                        confirmText = stringResource(R.string.ng_clear_listening_action),
                        onDismiss = { showClearCacheConfirmation = false },
                        onConfirm = {
                            showClearCacheConfirmation = false
                            clearReadAloudCaches()
                        },
                    )
                }
            }
        }
    }

    private fun refreshAudioCacheUsage(trim: Boolean = false) {
        if (view == null || !isAdded) return
        audioCacheUsageJob?.cancel()
        val context = requireContext().applicationContext
        audioCacheUsageJob = viewLifecycleOwner.lifecycleScope.launch {
            val bytes = withContext(IO) {
                if (trim) ReadAloudCacheManager.trimAudioCacheIfIdle(
                    ReadAloudCacheManager.ttsCacheRootDirectory(context),
                )
                ReadAloudCacheManager.audioCacheUsageBytes(context)
            }
            state = state?.copy(audioCacheUsageBytes = bytes)
        }
    }

    private fun setAudioCacheLimit(gib: Int) {
        ReadAloudCacheManager.setAudioCacheLimitGiB(gib)
        state = state?.copy(audioCacheLimitGiB = gib)
        refreshAudioCacheUsage(trim = true)
    }

    private fun clearReadAloudCaches() {
        val player = activity as? ReadAloudPlayerActivity ?: return
        val book = ReadBook.book ?: run {
            player.toastOnUi("当前书籍为空")
            return
        }
        if (clearingCache) return
        val wasRunning = BaseReadAloudService.isRun
        val shouldResume = player.wantsPlayback()
        val pageIndex = ReadBook.durPageIndex
        val startPos = ReadBook.durChapterPos
        if (wasRunning) ReadAloud.pause(player)
        clearingCache = true
        player.lifecycleScope.launch {
            try {
                val result = withContext(IO) { ReadAloudCacheManager.clearCurrentBook(book) }
                player.toastOnUi(
                    if (result.storyboardChapterCount == 0 && result.ttsFileCount == 0) {
                        "当前书籍暂无分镜或 TTS 缓存"
                    } else {
                        "已清理当前书籍缓存：分镜 ${result.storyboardChapterCount} 章，" +
                            "TTS ${result.ttsFileCount} 个"
                    }
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                player.toastOnUi("清理朗读缓存失败\n${error.localizedMessage ?: "未知错误"}")
            } finally {
                if (wasRunning && BaseReadAloudService.isRun) {
                    ReadAloud.playByEventBus(
                        play = shouldResume,
                        pageIndex = pageIndex,
                        startPos = startPos,
                        forceRebuild = true,
                    )
                }
                clearingCache = false
                refreshAudioCacheUsage()
            }
        }
    }

    private fun loadState(): MoreDrawerState {
        val context = requireContext()
        return MoreDrawerState(
            ignoreAudioFocus = context.getPrefBoolean(PreferKey.ignoreAudioFocus, false),
            pauseOnCall = context.getPrefBoolean(PreferKey.pauseReadAloudWhilePhoneCalls, false),
            wakeLock = context.getPrefBoolean(PreferKey.readAloudWakeLock, false),
            mediaButtonPerNext = context.getPrefBoolean("mediaButtonPerNext", false),
            readByPage = context.getPrefBoolean(PreferKey.readAloudByPage, false),
            skipChapterTitle = context.getPrefBoolean(PreferKey.skipReadAloudChapterTitle, false),
            displaySettings = ReadAloudPlayerDisplayConfig.forReadAloud(),
            audioCacheLimitGiB = ReadAloudCacheManager.audioCacheLimitGiB,
        )
    }

    private fun toggle(key: MoreToggle, enabled: Boolean) {
        val context = context ?: return
        when (key) {
            MoreToggle.IGNORE_AUDIO_FOCUS -> {
                context.putPrefBoolean(PreferKey.ignoreAudioFocus, enabled)
                state = state?.copy(ignoreAudioFocus = enabled)
            }
            MoreToggle.PAUSE_ON_CALL -> {
                context.putPrefBoolean(PreferKey.pauseReadAloudWhilePhoneCalls, enabled)
                state = state?.copy(pauseOnCall = enabled)
            }
            MoreToggle.WAKE_LOCK -> {
                context.putPrefBoolean(PreferKey.readAloudWakeLock, enabled)
                state = state?.copy(wakeLock = enabled)
            }
            MoreToggle.MEDIA_BUTTON_NEXT -> {
                context.putPrefBoolean("mediaButtonPerNext", enabled)
                state = state?.copy(mediaButtonPerNext = enabled)
            }
            MoreToggle.READ_BY_PAGE -> {
                context.putPrefBoolean(PreferKey.readAloudByPage, enabled)
                state = state?.copy(readByPage = enabled)
                if (BaseReadAloudService.isRun) {
                    // The player may be the only open screen. Restart from speech progress,
                    // not the original reader's page start, and retain the paused state.
                    ReadAloud.play(
                        context = context,
                        play = BaseReadAloudService.isPlay(),
                        forceRebuild = true,
                        engineVerified = true,
                        contentPosition = ReadBook.durChapterPos,
                    )
                }
            }
            MoreToggle.SKIP_CHAPTER_TITLE -> {
                context.putPrefBoolean(PreferKey.skipReadAloudChapterTitle, enabled)
                state = state?.copy(skipChapterTitle = enabled)
                notifyRuntimeChanged()
            }
            MoreToggle.LIQUID_DRAWER -> {
                val display = state?.displaySettings ?: return
                ReadAloudPlayerDisplayConfig.liquidDrawer = enabled
                updateDisplaySettings(display.copy(liquidDrawer = enabled))
            }
            MoreToggle.SHOW_PAGE_INDICATOR -> {
                ReadAloudPlayerDisplayConfig.showPageIndicator = enabled
                updateDisplaySettings(
                    state?.displaySettings?.copy(showPageIndicator = enabled) ?: return
                )
            }
            MoreToggle.SHOW_COVER -> {
                ReadAloudPlayerDisplayConfig.showCover = enabled
                updateDisplaySettings(state?.displaySettings?.copy(showCover = enabled) ?: return)
            }
            MoreToggle.SHOW_BOOK_NAME -> {
                ReadAloudPlayerDisplayConfig.showBookName = enabled
                updateDisplaySettings(state?.displaySettings?.copy(showBookName = enabled) ?: return)
            }
            MoreToggle.SHOW_SUBTITLE -> {
                ReadAloudPlayerDisplayConfig.showSubtitle = enabled
                updateDisplaySettings(state?.displaySettings?.copy(showSubtitle = enabled) ?: return)
            }
            MoreToggle.SIMPLE_SUBTITLE -> {
                ReadAloudPlayerDisplayConfig.simpleSubtitle = enabled
                updateDisplaySettings(state?.displaySettings?.copy(simpleSubtitle = enabled) ?: return)
            }
            MoreToggle.AUTO_HIDE_CONTROLS -> {
                ReadAloudPlayerDisplayConfig.autoHideControls = enabled
                updateDisplaySettings(state?.displaySettings?.copy(autoHideControls = enabled) ?: return)
            }
        }
    }

    private fun previewDialogue(settings: ReadAloudDialogueSettings) {
        val current = state?.displaySettings ?: return
        updateDisplaySettings(current.copy(dialogue = settings))
    }

    private fun commitDialogue() {
        state?.displaySettings?.dialogue?.let(ReadAloudPlayerDisplayConfig::saveDialogue)
    }

    private fun updateDisplaySettings(settings: ReadAloudPlayerDisplaySettings) {
        state = state?.copy(displaySettings = settings)
        (activity as? ReadAloudPlayerActivity)?.previewDisplaySettings(settings)
    }

    private fun selectBackground(background: ReadAloudPlayerBackground) {
        val display = state?.displaySettings ?: return
        if (display.background(motionState.enabled) == background) return
        ReadAloudPlayerDisplayConfig.selectBackground(background)
        updateDisplaySettings(display.copy(softLight = ReadAloudPlayerDisplayConfig.softLight))
        motionState = motionState.copy(enabled = background == ReadAloudPlayerBackground.MOTION)
        notifyMotionChanged()
    }

    private fun setMotionEffect(effect: ListeningMotionEffect) {
        ListeningMotionConfig.effect = effect
        // 资源中心可从静态背景直接定位到动效包。只有用户明确选用后才启用动效。
        if (!motionState.enabled) ReadAloudPlayerDisplayConfig.selectBackground(ReadAloudPlayerBackground.MOTION)
        val intensity = ListeningMotionConfig.intensityFor(effect)
        motionState = motionState.copy(enabled = true, effect = effect, intensity = intensity)
        notifyMotionChanged()
    }

    private fun setFireStyle(style: ListeningFireStyle) {
        ListeningMotionConfig.fireStyle = style
        motionState = motionState.copy(fireStyle = style)
        notifyMotionChanged()
    }

    private fun setFluidType(type: ListeningFluidType) {
        ListeningMotionConfig.fluidType = type
        motionState = motionState.copy(fluidType = type)
        notifyMotionChanged()
    }

    internal fun showEffectPackage(id: String) {
        requestedPackageId = id
        screen = MoreDrawerScreen.MOTION
    }

    private fun closeSubpage() {
        requestedPackageId = null
        screen = MoreDrawerScreen.SETTINGS
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("motionScreen", screen == MoreDrawerScreen.MOTION)
        outState.putBoolean("dialogueScreen", screen == MoreDrawerScreen.DIALOGUE)
        outState.putBoolean("taskLog", screen == MoreDrawerScreen.TASK_LOG)
        outState.putString(LISTENING_EFFECT_REQUEST, requestedPackageId)
    }

    private fun selectEffectPackage(id: String) {
        ListeningMotionConfig.selectPackage(id)
        val selected = ListeningMotionConfig.current()
        if (selected.effect != ListeningMotionEffect.PACKAGE || selected.packageId != id) return
        if (!selected.enabled) ReadAloudPlayerDisplayConfig.selectBackground(ReadAloudPlayerBackground.MOTION)
        motionState = selected.copy(enabled = true)
        notifyMotionChanged()
    }

    private fun reloadMotionSettings() {
        motionState = ListeningMotionConfig.current()
        notifyMotionChanged()
    }

    private fun setMotionColorMode(mode: ListeningMotionColorMode) {
        ListeningMotionConfig.colorMode = mode
        motionState = motionState.copy(colorMode = mode)
        notifyMotionChanged()
    }

    private fun setMotionCustomColor(color: Int) {
        ListeningMotionConfig.customColor = color
        motionState = motionState.copy(customColor = color)
        notifyMotionChanged()
    }

    private fun previewMotionIntensity(intensity: Int) {
        motionState = motionState.copy(intensity = intensity.coerceIn(0, 100))
        notifyMotionChanged()
    }

    private fun commitMotionIntensity() {
        when (motionState.effect) {
            ListeningMotionEffect.FLAME -> {
                ListeningMotionConfig.intensity = motionState.intensity
            }
            ListeningMotionEffect.FLUID -> {
                ListeningMotionConfig.fluidIntensity = motionState.intensity
            }
            ListeningMotionEffect.PACKAGE -> {
                motionState.packageId?.let { ListeningMotionConfig.setPackageIntensity(it, motionState.intensity) }
            }
        }
        notifyMotionChanged()
    }

    private fun notifyMotionChanged() {
        (activity as? ReadAloudPlayerActivity)?.previewMotionSettings(motionState)
        refreshListeningSheetTheme(motionState)
    }

    private fun notifyRuntimeChanged() {
        if (BaseReadAloudService.isRun) postEvent(EventBus.MEDIA_BUTTON, false)
    }
}

private enum class MoreToggle {
    LIQUID_DRAWER,
    AUTO_HIDE_CONTROLS,
    SIMPLE_SUBTITLE,
    SHOW_PAGE_INDICATOR,
    SHOW_COVER,
    SHOW_BOOK_NAME,
    SHOW_SUBTITLE,
    IGNORE_AUDIO_FOCUS,
    PAUSE_ON_CALL,
    WAKE_LOCK,
    MEDIA_BUTTON_NEXT,
    READ_BY_PAGE,
    SKIP_CHAPTER_TITLE,
}

@Composable
private fun PlayerDisplayChoice(
    title: String,
    labels: List<String>,
    selectedIndex: Int,
    containerColor: Color,
    onSelected: (Int) -> Unit,
) {
    Text(
        text = title,
        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 6.dp),
        color = Color(NgTheme.colors.primary),
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
    )
    PlayerSegments(labels, selectedIndex, containerColor, onSelected)
}

@Composable
private fun PlayerSegments(
    labels: List<String>,
    selectedIndex: Int,
    containerColor: Color,
    onSelected: (Int) -> Unit,
) {
    val colors = NgTheme.colors
    val dark = NgTheme.snapshot.isDark
    NgSegmentedChoiceRow(
        labels = labels,
        selectedIndex = selectedIndex,
        containerColor = containerColor,
        contentColor = Color(colors.onSurface),
        selectedContainerColor = Color(if (dark) colors.primary else colors.selectedContainer),
        selectedContentColor = Color(if (dark) colors.onPrimary else colors.onSurface),
        onSelected = onSelected,
    )
}

@Composable
internal fun PlayerBackgroundChoice(
    display: ReadAloudPlayerDisplaySettings,
    motion: ListeningMotionSettings,
    containerColor: Color,
    onSelected: (ReadAloudPlayerBackground) -> Unit,
    onOpenMotion: () -> Unit,
) {
    PlayerDisplayChoice(
        title = stringResource(R.string.read_aloud_player_background),
        labels = listOf(
            stringResource(R.string.read_aloud_player_soft_light),
            stringResource(R.string.read_aloud_player_cover_fill),
            stringResource(R.string.read_aloud_player_motion),
        ),
        selectedIndex = display.background(motion.enabled).ordinal,
        containerColor = containerColor,
        onSelected = { onSelected(ReadAloudPlayerBackground.entries[it]) },
    )
    if (!motion.enabled) return
    val current = when (motion.effect) {
        ListeningMotionEffect.FLAME -> stringResource(R.string.listening_motion_flame_summary, motion.fireStyle.label())
        ListeningMotionEffect.FLUID -> stringResource(R.string.listening_motion_fluid_summary, motion.fluidType.label())
        ListeningMotionEffect.PACKAGE -> motion.effectPackageSummary(includeType = false)
    }
    Spacer(Modifier.height(6.dp))
    ListeningSettingsGroup(title = null, backgroundColor = containerColor, shape = RoundedCornerShape(12.dp)) {
        NgFormNavigationRow(
            title = stringResource(R.string.read_aloud_player_motion_settings),
            value = "",
            onClick = onOpenMotion,
            arrowIcon = painterResource(R.drawable.ic_chevron_right_20),
            modifier = Modifier.semantics { stateDescription = current },
            valueContent = {
                // 导入的包名可能很长，为操作标题留出空间。
                Text(
                    text = current,
                    modifier = Modifier.widthIn(max = 160.dp),
                    color = Color(NgTheme.colors.onSurfaceVariant),
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        )
    }
}

@Composable
internal fun PlayerDisplayChoiceRow(
    title: String,
    labels: List<String>,
    selectedIndex: Int,
    containerColor: Color,
    onSelected: (Int) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 7.dp, bottom = 7.dp)) {
        // 默认与字幕样式同宽，较长的翻译或放大字体时给选项多留一些空间。
        val fraction = if (ngSegmentedLabelsFit(labels, (constraints.maxWidth * .51f).roundToInt())) .51f else .65f
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                modifier = Modifier.weight(1f - fraction).padding(end = 6.dp),
                color = Color(NgTheme.colors.onSurface),
                fontSize = 14.sp,
            )
            Box(Modifier.weight(fraction).height(35.dp)) {
                PlayerSegments(
                    labels = labels,
                    selectedIndex = selectedIndex,
                    containerColor = containerColor,
                    onSelected = onSelected,
                )
            }
        }
    }
}

@Composable
private fun PlayerDisplaySettingsGroup(
    display: ReadAloudPlayerDisplaySettings,
    showingDialogue: Boolean,
    backgroundColor: Color,
    onToggle: (MoreToggle, Boolean) -> Unit,
    onOpenDialogue: () -> Unit,
) {
    ListeningSettingsGroup(
        title = stringResource(R.string.listening_display_settings),
        backgroundColor = backgroundColor,
    ) {
        PlayerDisplayChoiceRow(
            title = stringResource(R.string.ng_drawer_appearance),
            labels = listOf(
                stringResource(R.string.read_aloud_player_cover_tint),
                stringResource(R.string.ng_visual_system_liquid_glass),
            ),
            selectedIndex = if (display.liquidDrawer) 1 else 0,
            containerColor = backgroundColor,
            onSelected = { onToggle(MoreToggle.LIQUID_DRAWER, it == 1) },
        )
        ListeningDivider()
        NgFormSwitchSettingRow(
            title = stringResource(R.string.read_aloud_player_auto_hide),
            summary = stringResource(R.string.read_aloud_player_auto_hide_summary, PLAYER_AUTO_HIDE_SECONDS),
            checked = display.autoHideControls,
            onCheckedChange = { onToggle(MoreToggle.AUTO_HIDE_CONTROLS, it) },
        )
        ListeningDivider()
        NgFormSwitchSettingRow(
            title = stringResource(R.string.listening_display_page_indicator),
            summary = stringResource(R.string.read_aloud_player_pages_summary),
            checked = display.showPageIndicator,
            onCheckedChange = { onToggle(MoreToggle.SHOW_PAGE_INDICATOR, it) },
        )
        ListeningDivider()
        NgFormSwitchSettingRow(
            title = stringResource(R.string.listening_display_cover),
            checked = display.showCover,
            onCheckedChange = { onToggle(MoreToggle.SHOW_COVER, it) },
        )
        ListeningDivider()
        NgFormSwitchSettingRow(
            title = stringResource(R.string.listening_display_book_name),
            checked = display.showBookName,
            onCheckedChange = { onToggle(MoreToggle.SHOW_BOOK_NAME, it) },
        )
        ListeningDivider()
        NgFormSwitchSettingRow(
            title = stringResource(R.string.listening_display_realtime_subtitle),
            summary = stringResource(R.string.read_aloud_player_subtitle_summary),
            checked = display.showSubtitle,
            onCheckedChange = { onToggle(MoreToggle.SHOW_SUBTITLE, it) },
        )
        if (display.showSubtitle) {
            ListeningDivider()
            PlayerDisplayChoiceRow(
                title = stringResource(R.string.read_aloud_player_subtitle_style),
                labels = listOf(
                    stringResource(R.string.read_aloud_player_subtitle_card),
                    stringResource(R.string.read_aloud_player_subtitle_simple),
                ),
                selectedIndex = if (display.simpleSubtitle) 1 else 0,
                containerColor = backgroundColor,
                onSelected = { onToggle(MoreToggle.SIMPLE_SUBTITLE, it == 1) },
            )
        }
        if (showingDialogue && display.dialogue != null) {
            ListeningDivider()
            NgFormNavigationRow(
                title = stringResource(R.string.read_aloud_dialogue_settings),
                value = stringResource(
                    if (display.dialogue.separateSides) R.string.read_aloud_dialogue_sides
                    else R.string.read_aloud_dialogue_left
                ),
                onClick = onOpenDialogue,
                arrowIcon = painterResource(R.drawable.ic_chevron_right_20),
            )
        }
    }
}

@Composable
private fun MoreDrawerSurface(content: @Composable ColumnScope.() -> Unit) {
    val drawerHeight = (LocalConfiguration.current.screenHeightDp * 0.85f).dp
    NgBottomDrawerSurface(Modifier.fillMaxWidth().height(drawerHeight), content = content)
}

@Composable
private fun ReadAloudMoreSheetContent(
    state: MoreDrawerState,
    listState: LazyListState,
    motionState: ListeningMotionSettings,
    onOpenMotion: () -> Unit,
    showingDialogue: Boolean,
    onOpenDialogue: () -> Unit,
    onToggle: (MoreToggle, Boolean) -> Unit,
    onSelectBackground: (ReadAloudPlayerBackground) -> Unit,
    clearingCache: Boolean,
    onClearCache: () -> Unit,
    onAudioCacheLimitClick: () -> Unit,
    onOpenTaskLog: () -> Unit,
    onStop: () -> Unit,
) {
    val bgmContext = LocalContext.current
    val bgmSettings by io.legado.app.help.bgm.BgmRepository.settings.collectAsState()
    MoreDrawerSurface {
        val groupBackgroundColor = ngDrawerImageContentCardColor(
            listeningCardColor(0.84f)
        )
        val actionBackgroundColor = ngDrawerImageContentCardColor(
            listeningCardColor(0.82f)
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            NgLongDrawerHeader(title = "朗读设置", centerTitle = true)
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "playback-background") {
                    PlayerBackgroundChoice(
                        display = state.displaySettings,
                        motion = motionState,
                        containerColor = groupBackgroundColor,
                        onSelected = onSelectBackground,
                        onOpenMotion = onOpenMotion,
                    )
                }
                item(key = "display-settings") {
                    PlayerDisplaySettingsGroup(
                        display = state.displaySettings,
                        showingDialogue = showingDialogue,
                        backgroundColor = groupBackgroundColor,
                        onToggle = onToggle,
                        onOpenDialogue = onOpenDialogue,
                    )
                }
                item {
                    ListeningSettingsGroup(
                        title = "播放设置",
                        backgroundColor = groupBackgroundColor,
                    ) {
                        ListeningBgmRow(
                            title = stringResource(R.string.bgm_title),
                            summary = bgmSettings.currentTrack?.let { if (bgmSettings.enabled) it.title else "已关闭" } ?: "未选择音乐",
                            checked = bgmSettings.enabled,
                            enabled = bgmSettings.queue.isNotEmpty(),
                            onOpenLibrary = { io.legado.app.ui.book.bgm.BgmActivity.selectForPlayback(bgmContext) },
                            onCheckedChange = { io.legado.app.help.bgm.BgmRepository.setEnabled(it) },
                        )
                        ListeningDivider()
                        NgFormSwitchSettingRow(
                            title = "忽略音频焦点",
                            summary = "允许与其他应用同时播放",
                            checked = state.ignoreAudioFocus,
                            onCheckedChange = { onToggle(MoreToggle.IGNORE_AUDIO_FOCUS, it) },
                        )
                        ListeningDivider()
                        NgFormSwitchSettingRow(
                            title = "来电暂停",
                            summary = "需要忽略音频焦点后启用",
                            checked = state.pauseOnCall,
                            enabled = state.ignoreAudioFocus,
                            onCheckedChange = { onToggle(MoreToggle.PAUSE_ON_CALL, it) },
                        )
                        ListeningDivider()
                        NgFormSwitchSettingRow(
                            title = "朗读唤醒锁",
                            summary = "朗读时保持设备唤醒",
                            checked = state.wakeLock,
                            onCheckedChange = { onToggle(MoreToggle.WAKE_LOCK, it) },
                        )
                        ListeningDivider()
                        NgFormSwitchSettingRow(
                            title = "媒体键切段",
                            summary = "关闭时使用系统默认媒体键行为",
                            checked = state.mediaButtonPerNext,
                            onCheckedChange = { onToggle(MoreToggle.MEDIA_BUTTON_NEXT, it) },
                        )
                        ListeningDivider()
                        NgFormSwitchSettingRow(
                            title = "按页朗读",
                            summary = "翻页时短暂停顿",
                            checked = state.readByPage,
                            onCheckedChange = { onToggle(MoreToggle.READ_BY_PAGE, it) },
                        )
                        ListeningDivider()
                        NgFormSwitchSettingRow(
                            title = "跳过章名",
                            summary = "换章时不朗读章节标题",
                            checked = state.skipChapterTitle,
                            onCheckedChange = { onToggle(MoreToggle.SKIP_CHAPTER_TITLE, it) },
                        )
                    }
                }
                item(key = "listening-log") {
                    ListeningActionRow(
                        title = LISTENING_LOG_TITLE,
                        summary = listeningLogSummary(),
                        leadingIcon = Icons.Outlined.Description,
                        onClick = onOpenTaskLog,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = with(LocalDensity.current) { 48.sp.toDp() + 8.dp })
                            .ngDrawerImageContentCardShadow(RoundedCornerShape(16.dp))
                            .clip(RoundedCornerShape(16.dp))
                            .background(actionBackgroundColor),
                    )
                }
                item {
                    ListeningActionRow(
                        title = stringResource(R.string.read_aloud_audio_cache_limit),
                        summary = state.audioCacheUsageBytes?.let {
                            stringResource(R.string.read_aloud_audio_cache_summary, formatReadAloudAudioCacheSize(it), state.audioCacheLimitGiB)
                        } ?: stringResource(R.string.read_aloud_audio_cache_loading, state.audioCacheLimitGiB),
                        leadingIcon = ImageVector.vectorResource(R.drawable.ic_storage_black_24dp),
                        onClick = onAudioCacheLimitClick,
                        modifier = Modifier
                            .fillMaxWidth()
                            .ngDrawerImageContentCardShadow(RoundedCornerShape(16.dp))
                            .clip(RoundedCornerShape(16.dp))
                            .background(actionBackgroundColor),
                    )
                }
                item {
                    ListeningActionRow(
                        title = "清理缓存",
                        summary = if (clearingCache) {
                            "正在清理当前书籍的分镜与 TTS 缓存…"
                        } else {
                            "清理当前书籍的分镜与 TTS 音频缓存"
                        },
                        leadingIcon = Icons.Outlined.CleaningServices,
                        enabled = !clearingCache,
                        onClick = onClearCache,
                        modifier = Modifier
                            .fillMaxWidth()
                            .ngDrawerImageContentCardShadow(RoundedCornerShape(16.dp))
                            .clip(RoundedCornerShape(16.dp))
                            .background(actionBackgroundColor),
                    )
                }
                item {
                    ListeningActionRow(
                        title = "停止朗读",
                        summary = "停止服务并关闭播放器",
                        leadingIcon = Icons.Rounded.StopCircle,
                        danger = true,
                        onClick = onStop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .ngDrawerImageContentCardShadow(RoundedCornerShape(16.dp))
                            .clip(RoundedCornerShape(16.dp))
                            .background(actionBackgroundColor),
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkerCountRow(
    value: Int,
    onValueChangeFinished: (Int) -> Unit,
) {
    var draft by remember(value) { mutableStateOf(value) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(62.dp)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.width(96.dp)) {
            Text(
                text = "并发预缓存",
                color = Color(NgTheme.colors.onSurface),
                fontSize = 14.sp,
            )
            Text(
                text = "$draft",
                color = Color(NgTheme.colors.primary),
                fontSize = 12.sp,
            )
        }
        NgSlider(
            value = draft.toFloat(),
            onValueChange = { draft = it.roundToInt().coerceIn(1, 5) },
            valueRange = 1f..5f,
            steps = 3,
            variant = NgSliderVariant.DISCRETE,
            onValueChangeFinished = { onValueChangeFinished(draft) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun ListeningSettingsGroup(
    title: String?,
    backgroundColor: Color = listeningCardColor(0.84f),
    shape: RoundedCornerShape = RoundedCornerShape(16.dp),
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                color = Color(NgTheme.colors.primary),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 14.dp, bottom = 6.dp),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .ngDrawerImageContentCardShadow(
                    shape = shape,
                    fallback = BorderStroke(
                        0.6.dp,
                        Color(NgTheme.colors.outlineVariant).copy(alpha = 0.22f),
                    ),
                )
                .clip(shape)
                .background(backgroundColor),
        ) {
            content()
        }
    }
}

@Composable
internal fun ListeningDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(1.dp)
            .background(Color(NgTheme.colors.outlineVariant).copy(alpha = 0.22f)),
    )
}

/** The library target and playback switch have disjoint hit areas. */
@Composable
internal fun ListeningBgmRow(
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean,
    onOpenLibrary: () -> Unit,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f).fillMaxHeight()
                .clickable(role = Role.Button, onClick = onOpenLibrary),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Color(NgTheme.colors.onSurface), fontSize = 14.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(summary, color = Color(NgTheme.colors.onSurfaceVariant), fontSize = 11.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = Color(NgTheme.colors.onSurfaceVariant),
                modifier = Modifier.padding(end = 8.dp).size(20.dp),
            )
        }
        NgSwitchControl(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}

@Composable
internal fun ListeningActionRow(
    title: String,
    summary: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true,
    danger: Boolean = false,
) {
    Row(
        modifier = modifier
            .height(56.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leadingIcon?.let {
            Icon(
                imageVector = it,
                contentDescription = null,
                tint = if (danger) Color(NgTheme.colors.error) else Color(NgTheme.colors.primary),
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(10.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (danger) Color(NgTheme.colors.error) else Color(NgTheme.colors.onSurface),
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = summary,
                color = Color(NgTheme.colors.onSurfaceVariant),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!danger) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = Color(NgTheme.colors.onSurfaceVariant),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
