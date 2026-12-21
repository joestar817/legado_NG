package io.legado.app.ui.config

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.tts.TtsEngineSetting
import io.legado.app.help.tts.TtsEngineType
import io.legado.app.help.tts.TtsVoice
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h720dp-xxhdpi", application = InterfaceFontTestApplication::class)
class TtsVoiceGroupedUiTest {
    @get:Rule val compose = createComposeRule()

    private val snapshot = NgThemeResolver.resolve(NgLegacyThemeInput(
        primaryColor = 0xFFFFF1E8.toInt(), accentColor = 0xFF008577.toInt(),
        backgroundColor = 0xFFFFF9F5.toInt(), bottomBackground = 0xFFFFF1E8.toInt(),
        errorColor = 0xFFB3261E.toInt(), isDark = false, isEInk = false,
    ))
    private val engine = TtsEngineSetting(id = "fish", name = "Fish Audio", type = TtsEngineType.SCRIPT)
    private val calls = mutableListOf<String>()

    private fun card(id: String, name: String, tag: String, selected: Boolean = false) = TtsVoiceOption(
        engine, TtsVoice(id, name, "zh-CN", "male", tags = listOf(tag)), false,
    ).toDrawerCard(selected)

    private fun showDrawer(cards: List<TtsVoiceDrawerCard>) {
        val groups = listOf(
            TtsVoiceDrawerGroup("another", "其他引擎", emptyList()),
            TtsVoiceDrawerGroup(engine.id, engine.name, cards),
        )
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                TtsVoiceSelectionDrawerContent(
                    title = "陆行舟", searchHint = "搜索", emptyText = "暂无",
                    state = TtsVoiceDrawerState(loading = false, groups = groups),
                    preferredEngineId = engine.id,
                    onSelect = { calls += "select:" + it.voice.id },
                    onPreview = { calls += "preview:" + it.voice.id },
                    onEditParams = { calls += "params:" + it.voice.id },
                    enableLongPressPreview = true,
                )
            }
        }
    }

    @Test
    fun multipleStagesOpenOnBookEngineAndDoNotSelectANameTwin() {
        showDrawer(listOf(
            card("other", "腹黑公子", "男青年"),
            card("child", "早熟男孩", "男童", true),
            card("youth", "腹黑公子", "男青年", true),
        ))
        compose.onNodeWithText(engine.name).assertIsSelected()
        compose.onNodeWithContentDescription("定位已选发音人").assertIsNotEnabled()
        compose.onNode(hasText("男童") and hasText("早熟男孩")).assertIsDisplayed()
        compose.onNode(hasText("男青年") and hasText("腹黑公子")).performClick()
        val current = compose.onNode(hasText("腹黑公子") and hasText("当前") and hasText("中"))
        current.assertIsSelected().performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onAllNodesWithContentDescription("调整发音人参数")[0].performClick()
        compose.onAllNodesWithContentDescription("试听")[1].performClick()
        compose.onNodeWithContentDescription("列表视图").performClick()
        compose.onNodeWithContentDescription("分组视图").performClick()
        current.assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(listOf("preview:youth", "params:youth", "preview:other", "select:youth"), calls)
        }
    }

    @Test
    fun searchListsMatchesTemporarilyAndLocateRestoresTheSelectedGroup() {
        showDrawer(listOf(
            card("child", "早熟男孩", "男童"),
            card("youth", "腹黑公子", "男青年", true),
        ))
        compose.onNodeWithText("当前").assertIsDisplayed()
        compose.onNodeWithText("男童").performClick()
        compose.onNodeWithText("早熟男孩").assertIsDisplayed()
        compose.onNodeWithContentDescription("筛选发音人").performClick()
        val field = compose.onNode(hasSetTextAction())
        field.performTextReplacement("男孩")
        compose.onNodeWithContentDescription("分组视图").assertIsDisplayed().performClick()
        compose.onNodeWithText("男童").assertIsDisplayed()
        field.performTextReplacement("")
        compose.onNodeWithText("早熟男孩").assertIsDisplayed()
        field.performTextReplacement("不存在")
        compose.onNodeWithText("没有匹配的发音人").assertIsDisplayed()
        compose.onNodeWithContentDescription("定位已选发音人").performClick()
        compose.onNode(hasText("腹黑公子") and hasText("当前")).assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(LocalConfig.ttsVoiceDrawerGrouped)
            assertTrue(calls.isEmpty())
        }
    }

    @OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
    @Test
    fun stickyHeaderDoesNotShowVoiceLabelsOrActionsBehindTheGlass() {
        showDrawer(List(93) {
            TtsVoiceOption(
                engine, TtsVoice("v" + it, "元气甜嗓" + it, "zh-CN", "female", tags = listOf("女青年")), false,
            ).toDrawerCard(false)
        })
        val header = compose.onNodeWithText("女青年")
        // 绘制整个宿主在组头范围内的内容，单独截组头节点会漏掉其下方的列表。
        fun captureHeader(): Bitmap {
            val node = header.fetchSemanticsNode()
            val area = node.boundsInRoot
            return compose.runOnIdle {
                val image = Bitmap.createBitmap(area.width.toInt(), area.height.toInt(), Bitmap.Config.ARGB_8888)
                val canvas = Canvas(image)
                canvas.translate(-area.left, -area.top)
                (node.root as ViewRootForTest).view.draw(canvas)
                image
            }
        }
        val top = captureHeader()
        val list = compose.onNode(
            hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
        )
        list.performScrollToIndex(20)
        compose.onNodeWithText("元气甜嗓22").assertIsDisplayed()
        assertTrue("吸顶组头透出了底下的发音人", top.sameAs(captureHeader()))
        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 78f) }
        assertTrue("半行滚动时组头透出了文字或操作", top.sameAs(captureHeader()))
        val handleLeft = header.fetchSemanticsNode().boundsInRoot.right - with(compose.density) { 24.dp.toPx() }
        val headphones = compose.onAllNodesWithContentDescription("试听", useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(headphones.isNotEmpty())
        assertTrue("浮动手柄与试听图标重叠", headphones.all { it.boundsInRoot.right <= handleLeft })
    }

    @Test
    fun aLongGroupAndOriginalListRetainIndependentPositionsAcrossEngineSwitches() {
        showDrawer(listOf(card("first", "童声", "男童")) + List(834) {
            card("v" + it, "青年" + it, "男青年", selected = it == 0)
        })
        val header = compose.onNodeWithText("男青年")
        val initialTop = header.fetchSemanticsNode().boundsInRoot.top
        val list = compose.onNode(
            hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
        )
        list.performScrollToIndex(402)
        val middle = compose.onNodeWithText("青年403").assertIsDisplayed()
        val groupedTop = middle.fetchSemanticsNode().boundsInRoot.top
        assertEquals(initialTop, header.fetchSemanticsNode().boundsInRoot.top, 1f)
        compose.onNodeWithContentDescription("列表视图").performClick()
        list.performScrollToIndex(652)
        val flat = compose.onNodeWithText("青年653").assertIsDisplayed()
        val flatTop = flat.fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithContentDescription("分组视图").performClick()
        assertEquals(groupedTop, middle.fetchSemanticsNode().boundsInRoot.top, 1f)
        compose.onNodeWithText("其他引擎").performClick()
        compose.onNodeWithText("暂无").assertIsDisplayed()
        compose.onNodeWithText("Fish Audio").performClick()
        assertEquals(groupedTop, middle.fetchSemanticsNode().boundsInRoot.top, 1f)
        compose.onNodeWithContentDescription("列表视图").performClick()
        assertEquals(flatTop, flat.fetchSemanticsNode().boundsInRoot.top, 1f)
        compose.onNodeWithContentDescription("分组视图").performClick()
        compose.onNodeWithContentDescription("定位已选发音人").performClick()
        compose.onNode(hasText("青年0") and hasText("当前")).assertIsDisplayed()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
    }

    @Test
    fun managerKeepsTogglePreviewEditAndSearchSeparateFromDrawer() {
        var query by mutableStateOf("")
        val actions = mutableListOf<TtsEngineVoiceListAction>()
        val items = listOf(
            TtsEngineVoiceListItemUiModel(
                id = "a", previewKey = "a", name = "清冷女声", genderLabel = "女",
                languageLabels = listOf("中", "英", "日"), style = null, tags = listOf("温柔"),
                checked = true, dimmed = false, canEditParams = true, hasVoiceParams = true,
                category = TtsVoiceCategory.YOUNG_FEMALE,
            ),
            TtsEngineVoiceListItemUiModel(
                id = "b", previewKey = "b", name = "说书先生", genderLabel = "男",
                languageLabels = listOf("中"), style = null, tags = listOf("旁白"),
                checked = false, dimmed = true, canEditParams = true,
                category = TtsVoiceCategory.NARRATOR_MALE,
            ),
        )
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                val mode = rememberTtsVoiceViewMode(drawer = false, searching = query.isNotBlank())
                Column {
                    TtsEngineVoiceControlsScreen(
                        state = TtsEngineVoiceControlsState(query = query, canToggleAll = true),
                        viewMode = mode, paramPanelState = TtsVoiceParamPanelState(), paramPanelExpanded = false,
                        onBack = {}, onQueryChange = { query = it }, onOpenParams = {}, onDismissParams = {},
                        onParamSpeedChange = {}, onParamVolumeChange = {}, onParamPitchChange = {},
                        onParamValueChangeFinished = {}, onToggleLanguage = {}, onToggleGender = {},
                        onToggleAll = { calls += "all" }, onSystemSpeedChange = {}, onSystemPitchChange = {},
                        onSystemValueChangeFinished = {},
                    )
                    TtsEngineVoiceListScreen(
                        state = TtsEngineVoiceListScreenState(
                            engineId = engine.id,
                            filter = TtsEngineVoiceFilter(query, emptySet(), emptySet()).takeIf { it.active },
                            items = items.filter { it.name.contains(query) },
                        ),
                        grouped = mode.grouped,
                        onAction = { actions += it },
                    )
                }
            }
        }
        compose.onNodeWithText("女青年").performClick()
        compose.onNode(hasText("清冷女声") and hasText("中") and hasText("+2")).performClick()
        compose.onNode(isToggleable()).performClick()
        compose.onNodeWithContentDescription("朗读").performClick()
            .performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithContentDescription("列表视图").performClick()
        compose.onNodeWithText("温柔").assertIsDisplayed()
        compose.runOnIdle {
            assertFalse(LocalConfig.ttsVoiceManagerGrouped)
            assertTrue(LocalConfig.ttsVoiceDrawerGrouped)
        }
        compose.onNodeWithContentDescription("分组视图").performClick()
        compose.onNodeWithText("清冷女声").assertIsDisplayed()
        val search = compose.onNode(hasSetTextAction())
        search.performTextReplacement("说书")
        compose.onNodeWithText("说书先生").assertIsDisplayed()
        search.performTextReplacement("")
        compose.onNodeWithText("清冷女声").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(calls.isEmpty())
            assertEquals(listOf(
                TtsEngineVoiceListAction.EditParams("a"),
                TtsEngineVoiceListAction.EnabledChanged("a", false),
                TtsEngineVoiceListAction.Preview("a"),
                TtsEngineVoiceListAction.PreviewStyle("a"),
            ), actions)
        }
    }
}
