package io.legado.app.ui.design.components.compose

import androidx.appcompat.view.ContextThemeWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
