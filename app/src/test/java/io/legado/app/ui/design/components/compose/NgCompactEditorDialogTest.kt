package io.legado.app.ui.design.components.compose

import androidx.appcompat.view.ContextThemeWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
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
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h640dp-xxhdpi", application = InterfaceFontTestApplication::class)
class NgCompactEditorDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun toolsDoNotShiftTitleAndScrollingDoesNotMoveSave() {
        val actions = mutableListOf<String>()
        display {
            NgCompactEditorDialog(
                title = "编辑规则",
                modifier = Modifier.testTag("window"),
                leadingTool = {
                    NgEditorTool(R.drawable.ic_code, R.string.edit_content) { actions += "edit" }
                },
                trailingTools = {
                    NgEditorClipboardTools({ actions += "copy" }, { actions += "paste" })
                },
                actions = { NgEditorSaveActions({ actions += "cancel" }, { actions += "save" }) },
            ) {
                repeat(12) { NgCompactEditorLabel("字段" + it) }
            }
        }
        val title = compose.onNodeWithText("编辑规则").assertIsDisplayed()
        val window = compose.onNodeWithTag("window").fetchSemanticsNode().boundsInRoot
        val heading = title.fetchSemanticsNode().boundsInRoot
        assertEquals(window.center.x, heading.center.x, 1f)
        val edit = compose.onNodeWithContentDescription("编辑内容").assertIsDisplayed()
        val copy = compose.onNodeWithContentDescription("拷贝规则").assertIsDisplayed()
        val paste = compose.onNodeWithContentDescription("粘贴规则").assertIsDisplayed()
        assertTrue(edit.fetchSemanticsNode().boundsInRoot.right <= heading.left)
        assertTrue(copy.fetchSemanticsNode().boundsInRoot.left >= heading.right)
        edit.performClick()
        copy.performClick()
        paste.performClick()
        val save = compose.onNodeWithText("保存").assertIsDisplayed()
        val before = save.fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText("字段11").performScrollTo().assertIsDisplayed()
        assertEquals(heading, title.fetchSemanticsNode().boundsInRoot)
        assertEquals(before, save.fetchSemanticsNode().boundsInRoot)
        val cancel = compose.onNodeWithText("取消").assertIsDisplayed()
        assertEquals(before.width, cancel.fetchSemanticsNode().boundsInRoot.width, 1f)
        cancel.performClick()
        save.performClick()
        compose.runOnIdle { assertEquals(listOf("edit", "copy", "paste", "cancel", "save"), actions) }
    }

    @Test
    fun shortWindowStartsWithAWholeFieldAndCanReachTheLast() {
        display {
            NgCompactEditorDialog(
                title = "新建规则",
                actions = { NgEditorSaveActions({}, {}) },
            ) {
                repeat(4) { Box(Modifier.width(80.dp).height(50.dp).testTag("row$it")) }
            }
        }
        compose.onNodeWithTag("row0").assertIsDisplayed()
        compose.onNodeWithTag("row1").assertIsNotDisplayed()
        compose.onNodeWithTag("row3").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("保存").assertIsDisplayed()
    }

    @Test
    fun landscapeKeyboardLeavesRoomForTheFirstInputAndBothActions() {
        display {
            Box(Modifier.height(188.dp)) {
                NgCompactEditorDialog(
                    title = "新建规则",
                    actions = { NgEditorSaveActions({}, {}) },
                ) {
                    NgCompactEditorTextField("名称", "测试规则", {})
                    repeat(5) { Box(Modifier.width(80.dp).height(48.dp).testTag("field$it")) }
                }
            }
        }
        val label = compose.onNodeWithText("名称").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val input = compose.onNode(hasSetTextAction()).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val save = compose.onNodeWithText("保存").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(input.top >= label.bottom)
        assertTrue(input.height >= with(compose.density) { 20.dp.toPx() })
        assertTrue(input.bottom < save.top)
        compose.onNodeWithTag("field4").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("取消").assertIsDisplayed()
        assertEquals(save, compose.onNodeWithText("保存").fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun viewportRecoversFromTemporaryHeightLimitWithoutMovingTitleOrActionsOnScroll() {
        val available = mutableStateOf(245.dp)
        display {
            Box(Modifier.heightIn(max = available.value)) {
                NgCompactEditorDialog(
                    title = "新建规则",
                    modifier = Modifier.testTag("window"),
                    actions = { NgEditorSaveActions({}, {}) },
                ) {
                    repeat(8) { Box(Modifier.width(80.dp).height(50.dp).testTag("field$it")) }
                }
            }
        }
        val title = compose.onNodeWithText("新建规则")
        val save = compose.onNodeWithText("保存")
        val originalTitle = title.fetchSemanticsNode().boundsInRoot
        val originalSave = save.fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("field7").performScrollTo().assertIsDisplayed()
        assertEquals(originalTitle, title.fetchSemanticsNode().boundsInRoot)
        assertEquals(originalSave, save.fetchSemanticsNode().boundsInRoot)
        compose.runOnIdle { available.value = 210.dp }
        save.assertIsDisplayed()
        compose.onNodeWithTag("field7").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { available.value = 245.dp }
        assertEquals(originalTitle, title.fetchSemanticsNode().boundsInRoot)
        assertEquals(originalSave, save.fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithTag("field0").performScrollTo().assertIsDisplayed()
        assertEquals(originalSave, save.fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun choiceListUsesTheLastCompleteRowFromTheFirstFrame() {
        val second = mutableStateOf(0)
        val measured = mutableListOf<Int>()
        display {
            val height = second.value
            if (height > 0) key(height) {
                Box(Modifier.heightIn(max = 230.dp).onSizeChanged { measured += it.height }) {
                    NgChoiceDialogList(maxRows = 4) {
                        items(12) { index ->
                            Box(Modifier.width(80.dp).height(if (index == 1) height.dp else 48.dp))
                        }
                    }
                }
            }
        }
        // 直接记录每次布局，包含首次显示。62dp 时四条能放下，86dp 时只能放下三条。
        for ((rowHeight, expected) in listOf(62 to 218, 86 to 190)) {
            compose.runOnIdle {
                measured.clear()
                second.value = rowHeight
            }
            compose.runOnIdle {
                assertEquals(listOf(with(compose.density) { expected.dp.roundToPx() }), measured.distinct())
            }
        }
    }

    @Test
    fun loadingPlaceholderDoesNotSetTheHeightForWrappedChoices() {
        val ready = mutableStateOf(false)
        val measured = mutableListOf<Int>()
        display {
            // 和 ImportRssSourcePanel 一样，条目和页高来自同一份加载状态。
            val itemsReady = ready.value
            Box(Modifier.heightIn(max = 230.dp).onSizeChanged { measured += it.height }) {
                NgChoiceDialogList(maxRows = 4, itemsReady = itemsReady) {
                    if (!itemsReady) {
                        item { Box(Modifier.width(80.dp).height(112.dp)) }
                    } else {
                        items(12) { index ->
                            Box(Modifier.width(80.dp).height(if (index == 1) 86.dp else 48.dp))
                        }
                    }
                }
            }
        }
        compose.runOnIdle {
            assertEquals(with(compose.density) { 112.dp.roundToPx() }, measured.last())
            measured.clear()
            ready.value = true
        }
        compose.runOnIdle {
            assertEquals(listOf(with(compose.density) { 190.dp.roundToPx() }), measured.distinct())
        }
    }

    @Test
    fun emptyListCanSettleBeforeItsFirstRealPage() {
        val count = mutableStateOf(0)
        display {
            Box(Modifier.heightIn(max = 230.dp)) {
                NgChoiceDialogList(maxRows = 4) {
                    items(count.value) { index ->
                        Box(Modifier.width(80.dp).height(if (index == 1) 86.dp else 48.dp))
                    }
                }
            }
        }
        compose.runOnIdle { count.value = 12 }
        val list = compose.onNode(hasScrollToIndexAction())
        val expected = with(compose.density) { 190.dp.toPx() }
        assertEquals(expected, list.fetchSemanticsNode().boundsInRoot.height, 1f)
    }

    @Test
    fun compactEditorNeverShowsAnEstimatedHeightBeforeTheFirstCompleteField() {
        val measured = mutableListOf<Int>()
        display {
            NgCompactEditorDialog(
                title = "新建规则",
                modifier = Modifier.onSizeChanged { measured += it.height },
                actions = { NgEditorSaveActions({}, {}) },
            ) {
                repeat(8) { Box(Modifier.width(80.dp).height(48.dp).testTag("option$it")) }
            }
        }
        compose.onNodeWithTag("option0").assertIsDisplayed()
        compose.onNodeWithTag("option7").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, measured.distinct().size)
            assertTrue(measured.first() < with(compose.density) { 245.dp.roundToPx() })
        }
    }

    @Test
    fun choiceListKeepsFirstViewportAfterScrollAndTemporaryConstraintChange() {
        val available = mutableStateOf(230.dp)
        display {
            Box(Modifier.heightIn(max = available.value)) {
                NgChoiceDialogList(maxRows = 4) {
                    items(12) { index ->
                        Box(Modifier.width(80.dp).height(if (index == 1) 74.dp else 48.dp)
                            .testTag("option$index"))
                    }
                }
            }
        }
        val list = compose.onNode(hasScrollToIndexAction())
        val initial = list.fetchSemanticsNode().boundsInRoot
        list.performScrollToIndex(11)
        compose.onNodeWithTag("option11").assertIsDisplayed()
        assertEquals(initial.height, list.fetchSemanticsNode().boundsInRoot.height, 1f)
        compose.runOnIdle { available.value = 180.dp }
        list.performScrollToIndex(11)
        compose.onNodeWithTag("option11").assertIsDisplayed()
        compose.runOnIdle { available.value = 230.dp }
        assertEquals(initial.height, list.fetchSemanticsNode().boundsInRoot.height, 1f)
    }

    @Test
    fun centeredEditorOnlyDismissesFromOutsidePanel() {
        var outside = 0
        display {
            Box(Modifier.fillMaxSize().testTag("host")) {
                NgCompactEditorDialog(
                    title = "短表单",
                    modifier = Modifier.testTag("panel"),
                    actions = null,
                    onOutsideTap = { outside++ },
                ) {
                    NgCompactEditorLabel("字段")
                }
            }
        }
        val host = compose.onNodeWithTag("host")
        val panel = compose.onNodeWithTag("panel")
        host.performTouchInput { click(Offset(center.x, 2f)) }
        compose.runOnIdle { assertEquals(1, outside) }
        panel.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, outside) }
    }

    @Test
    fun editingUsesTheLatestDraftAndOnlySaveSubmits() {
        val results = mutableListOf<String>()
        display {
            var draft by remember { mutableStateOf("初始值") }
            NgCompactEditorDialog(
                title = "编辑规则",
                actions = { NgEditorSaveActions({ draft = "初始值" }, { results += draft }) },
            ) {
                NgCompactEditorTextField("正则", draft, { draft = it }, maxLines = 4)
            }
        }
        val save = compose.onNodeWithText("保存")
        val field = compose.onNode(hasSetTextAction())
        save.performClick()
        field.performTextReplacement("不保存的文字")
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertEquals(listOf("初始值"), results) }
        field.performTextReplacement("第一行\n第二行")
        save.performClick()
        compose.runOnIdle { assertEquals(listOf("初始值", "第一行\n第二行"), results) }
    }

    @Test
    fun mixedScriptRuleHasRoomForTheLastVisibleLine() {
        val lines = listOf("^第[0-9]+章", "第一卷", "序章|后记", "卷末（番外）", "尾声")
        display {
            NgCompactEditorTextField("正则", lines.joinToString("\n"), {}, minLines = 3, maxLines = 4)
        }
        val field = compose.onNode(hasSetTextAction())
        val layouts = mutableListOf<TextLayoutResult>()
        field.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val height = field.fetchSemanticsNode().boundsInRoot.height
        assertTrue(height >= layout.getLineBottom(3) - 1f)
        assertTrue(height < layout.getLineBottom(4))
    }

    @Test
    fun busyTestDoesNotDisableCancelOrSave() {
        val actions = mutableListOf<String>()
        display {
            NgCompactEditorDialog(
                title = "直链上传配置",
                actions = {
                    NgEditorSaveActions(
                        onCancel = { actions += "cancel" },
                        onSave = { actions += "save" },
                        onTest = { actions += "test" },
                        testEnabled = false,
                    )
                },
            ) { NgCompactEditorLabel("上传 URL") }
        }
        compose.onNodeWithText("测试").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle { assertEquals(listOf("cancel", "save"), actions) }
    }

    private fun display(content: @Composable () -> Unit) {
        compose.setContent {
            val context = LocalContext.current
            val themed = remember(context) { ContextThemeWrapper(context, R.style.AppTheme_Light) }
            val snapshot = NgThemeResolver.resolve(
                NgLegacyThemeInput(
                    primaryColor = 0xFFFFF1E8.toInt(),
                    accentColor = 0xFF007D69.toInt(),
                    backgroundColor = 0xFFFFF9F5.toInt(),
                    bottomBackground = 0xFFFFF1E8.toInt(),
                    errorColor = 0xFFB3261E.toInt(),
                    isDark = false,
                    isEInk = false,
                )
            )
            CompositionLocalProvider(
                LocalContext provides themed,
                LocalDensity provides Density(LocalDensity.current.density, 1.3f),
            ) {
                NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                    Box(Modifier.width(280.dp).heightIn(max = 245.dp)) { content() }
                }
            }
        }
    }
}
