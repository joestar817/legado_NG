package io.legado.app.ui.config

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.data.entities.TtsReadingProfile
import io.legado.app.help.tts.ReadingVoiceDefaults
import io.legado.app.help.tts.ReadingVoiceSettings
import io.legado.app.help.tts.TtsEngineSetting
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.help.tts.TtsEngineType
import io.legado.app.help.tts.TtsVoice
import io.legado.app.ui.book.read.aloud.ModeDrawerState
import io.legado.app.ui.book.read.aloud.ModeMainContent
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h720dp-xxhdpi", application = InterfaceFontTestApplication::class)
class ReadAloudVoiceOptionsTest {
    @get:Rule val compose = createComposeRule()

    private val snapshot = NgThemeResolver.resolve(NgLegacyThemeInput(
        primaryColor = 0xFFFFF1E8.toInt(), accentColor = 0xFF008577.toInt(),
        backgroundColor = 0xFFFFF9F5.toInt(), bottomBackground = 0xFFFFF1E8.toInt(),
        errorColor = 0xFFB3261E.toInt(), isDark = false, isEInk = false,
    ))
    private val engine = TtsEngineSetting(id = "one", name = "云端甲", type = TtsEngineType.SCRIPT,
        voices = listOf(TtsVoice("v", "明月")))

    private val voices = VoiceSettingsState(
        single = "云希 · Next Edge TTS", narrator = "说书先生 · Fish Audio",
        roleEngine = "Fish Audio", multiSummary = "Fish Audio · 说书先生"
    )

    @Test
    fun defaultsExposeSingleVoiceAndTheMultiRoleSubmenu() {
        val actions = mutableListOf<String>()
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                ReadAloudConfigScreen(
                    state = ReadAloudConfigScreenState(voices = voices),
                    onOpenTtsEngine = { actions += "manage" },
                    onChooseSingle = { actions += "single" },
                    onOpenMulti = { actions += "multi" },
                    onOpenBgm = { actions += "music" },
                    onShowListeningCapsuleOnMainChanged = {},
                    onMediaButtonOnExitChanged = {},
                    onReadAloudByMediaButtonChanged = {},
                    onIgnoreAudioFocusChanged = {}
                )
            }
        }
        listOf("多人旁白", "角色配音", "朗读引擎", "默认旁白").forEach {
            compose.onNodeWithText(it).assertDoesNotExist()
        }
        compose.onNodeWithText("默认配音").assertIsDisplayed()
        listOf("引擎管理", "背景音乐", "单人朗读", "多人朗读").forEach {
            compose.onNodeWithText(it).performScrollTo().assertIsDisplayed().performClick()
        }
        listOf(voices.single, voices.multiSummary, "播放控制", "主界面显示听书胶囊").forEach {
            compose.onNodeWithText(it).performScrollTo().assertIsDisplayed()
        }
        compose.runOnIdle { assertEquals(listOf("manage", "music", "single", "multi"), actions) }
    }

    @Test
    fun multiRoleDefaultsOpenIndependentEngineAndNarratorPickers() {
        val actions = mutableListOf<String>()
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                MultiReadAloudConfigScreen(
                    voices = voices,
                    onChooseRoleEngine = { actions += "engine" },
                    onChooseNarrator = { actions += "narrator" }
                )
            }
        }
        compose.onNodeWithText("朗读引擎").assertIsDisplayed().performClick()
        compose.onNodeWithText(voices.roleEngine).assertIsDisplayed()
        compose.onNodeWithText("默认旁白").assertIsDisplayed().performClick()
        compose.onNodeWithText(voices.narrator).assertIsDisplayed()
        listOf("单人朗读", "分阶段配音", "心声音效", "分镜结果").forEach {
            compose.onNodeWithText(it).assertDoesNotExist()
        }
        compose.runOnIdle { assertEquals(listOf("engine", "narrator"), actions) }
    }

    @Test
    fun modeDrawerAddsOneVoiceEntryForTheActiveModeAndKeepsMultiRoleOptions() {
        val actions = mutableListOf<String>()
        val workers = mutableStateOf(3)
        val state = mutableStateOf(
            ModeDrawerState(
                multiRole = false, roleEngine = voices.roleEngine, singleVoice = "云希", singleEngine = "Next Edge TTS"
            )
        )
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                Column {
                    ModeMainContent(
                        state = state.value, onDismiss = {},
                        workerCount = workers.value,
                        onWorkerCountChange = { workers.value = it },
                        onOpenEngine = { actions += "manage" },
                        onOpenSystemTts = { actions += "system" },
                        onModeChange = { state.value = state.value.copy(multiRole = it) },
                        onChooseVoice = { actions += if (state.value.multiRole) "roles" else "single" },
                        onChooseRoleEngine = { actions += "engine" },
                        onStagedVoiceChange = { actions += "stage" },
                        onThoughtEffectChange = { actions += "thought" },
                        onStoryboard = { actions += "storyboard" }
                    )
                }
            }
        }
        val multiOnly = listOf("多人朗读", "朗读引擎", "角色音色", "分阶段配音", "心声音效", "分镜结果")
        val absent = listOf("单人朗读", "旁白", "本书旁白", "角色配音")
        (multiOnly + absent).forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithText("声音").assertIsDisplayed()
        compose.onNodeWithText("朗读模式").assertDoesNotExist()
        compose.onNodeWithText("云希").assertIsDisplayed()
        compose.onNodeWithText("发音人").performClick()
        val gear = compose.onNodeWithContentDescription("引擎设置")
        val back = compose.onNodeWithContentDescription("返回")
        val engineRows = listOf("朗读引擎管理", "系统 TTS 设置", "并发预缓存")
        engineRows.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        gear.assertIsDisplayed().performClick()
        compose.onNodeWithText("引擎设置").assertIsDisplayed()
        back.assertWidthIsEqualTo(40.dp).assertHeightIsEqualTo(40.dp)
        val firstRow = compose.onNodeWithText("朗读引擎管理").getUnclippedBoundsInRoot()
        assertTrue(firstRow.top - back.getUnclippedBoundsInRoot().bottom >= 8.dp)
        compose.onNodeWithText("Next Edge TTS").assertIsDisplayed()
        compose.onNodeWithText("发音人").assertDoesNotExist()
        compose.onNodeWithText("朗读引擎管理").performClick()
        compose.onNodeWithText("系统 TTS 设置").performClick()
        compose.onNodeWithText("并发预缓存").assertIsDisplayed()
        compose.onNodeWithText("3").assertIsDisplayed()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(5f) }
        compose.runOnIdle { assertEquals(5, workers.value) }
        back.performClick()
        compose.onNodeWithText("云希").assertIsDisplayed()
        compose.onNodeWithText("多人模式").performClick()
        compose.onNodeWithText("声音").assertIsDisplayed()
        gear.assertIsDisplayed().performClick()
        engineRows.forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        compose.onNodeWithText("管理引擎和发音人").assertIsDisplayed()
        compose.onNodeWithText("5").assertIsDisplayed()
        compose.onNodeWithText("角色音色").assertDoesNotExist()
        back.performClick()
        engineRows.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        (absent + listOf("发音人", "云希")).forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithText("多人朗读").assertIsDisplayed()
        compose.onNodeWithText(voices.roleEngine).assertIsDisplayed()
        multiOnly.drop(1).forEach { compose.onNodeWithText(it).performScrollTo().assertIsDisplayed().performClick() }
        compose.onNodeWithText("单人模式").performScrollTo().performClick()
        (multiOnly + absent).forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithText("发音人").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf("single", "manage", "system", "engine", "roles", "stage", "thought", "storyboard"), actions)
        }
    }

    @Test
    fun pickerListsEnabledSynthesisEnginesAndSelectsOneDirectly() {
        var picked: String? = null
        val system = engine.copy(id = "tts", name = "系统通道", type = TtsEngineType.SYSTEM)
        val disabled = engine.copy(id = "off", name = "停用引擎", enabled = false)
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                TtsEngineSelectionDrawerContent(
                    title = "朗读引擎", searchHint = "搜索", emptyText = "暂无引擎",
                    engines = listOf(system, disabled, engine), selectedEngineId = null,
                    onSelect = { picked = it.id }
                )
            }
        }
        compose.onNodeWithText("系统通道").assertDoesNotExist()
        compose.onNodeWithText("停用引擎").assertDoesNotExist()
        compose.onNodeWithText("云端甲").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("one", picked) }
    }

    @Test
    fun explicitBookEngineCanBeClearedWithoutSelectingAnotherOne() {
        var cleared = 0
        var selections = 0
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                TtsEngineSelectionDrawerContent(
                    title = "朗读引擎", searchHint = "搜索", emptyText = "暂无引擎",
                    engines = listOf(engine), selectedEngineId = engine.id,
                    onSelect = { selections++ }, onClear = { cleared++ }, clearLabel = "恢复默认"
                )
            }
        }
        compose.onNodeWithContentDescription("跟随全局").assertDoesNotExist()
        compose.onNodeWithContentDescription("恢复默认").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, cleared)
            assertEquals(0, selections)
        }
    }

    @Test
    fun globalAndInheritedDefaultsDisplayResolvedNamesEvenIfTheEngineIsMissing() {
        val empty = TtsReadingProfile("")
        val book = TtsReadingProfile("test")
        val next = engine.copy(id = ReadingVoiceDefaults.single.engineId, name = "Next Edge TTS",
            voices = listOf(TtsVoice("zh-CN-YunxiNeural", "云希")))
        val fish = engine.copy(id = TtsEngineStore.FISH_AUDIO_ID, name = voices.roleEngine,
            voices = listOf(TtsVoice(requireNotNull(ReadingVoiceDefaults.narrator.voiceId), "说书先生")))
        val settings = ReadingVoiceSettings(book, empty)
        assertEquals(voices, VoiceSettingsState.from(ReadingVoiceSettings(empty, empty), listOf(next, fish)))
        assertEquals(voices, VoiceSettingsState.from(settings, listOf(next, fish)))
        val missing = VoiceSettingsState.from(settings, listOf(next))
        assertEquals(voices.single, missing.single)
        assertEquals("不可用 · 说书先生 · Fish Audio", missing.narrator)
        assertEquals("不可用 · Fish Audio", missing.roleEngine)
        val override = book.copy(narratorEngine = "one", narratorVoice = "v")
        val state = VoiceSettingsState.from(settings.copy(local = override), listOf(next, fish, engine))
        assertEquals("明月 · 云端甲", state.narrator)
        assertEquals("Fish Audio · 明月", state.multiSummary)
    }
}
