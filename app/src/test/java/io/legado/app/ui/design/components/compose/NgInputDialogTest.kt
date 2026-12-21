package io.legado.app.ui.design.components.compose

import androidx.appcompat.view.ContextThemeWrapper
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.ui.association.RuleOnlineImportDialogContent
import io.legado.app.ui.book.explore.ExplorePageJumpDialog
import io.legado.app.ui.config.AiAddModelDialog
import io.legado.app.ui.config.BackupTextInputDialogContent
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import io.legado.app.ui.rss.source.manage.RssSourceTextDialog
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
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h640dp-xxhdpi", application = InterfaceFontTestApplication::class)
class NgInputDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun narrowDraftKeepsStartAlignmentAndCancelWhenInvalid() {
        var cancelled = 0
        display {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                Box(Modifier.width(280.dp).heightIn(max = 210.dp)) {
                    var name by remember { mutableStateOf("") }
                    NgInputDialogContent(
                        title = "新建分组",
                        value = name,
                        onValueChange = { name = it },
                        onCancel = { cancelled++ },
                        onConfirm = { error("invalid name") },
                        confirmText = "下一步",
                        confirmEnabled = name.isNotBlank() && name != "111",
                        isError = name == "111",
                        supportingText = if (name == "111") "已存在同名分组" else null,
                    )
                }
            }
        }
        compose.onNodeWithText("下一步").assertIsNotEnabled()
        val field = compose.onNode(hasSetTextAction())
        field.performTextReplacement("古风群像")
        compose.onNodeWithText("下一步").assertIsEnabled()
        val results = mutableListOf<TextLayoutResult>()
        field.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertEquals(TextAlign.Start, results.single().layoutInput.style.textAlign)
        val title = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("新建分组", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(title) }
        val style = title.single().layoutInput.style
        assertEquals(18.sp, style.fontSize)
        assertEquals(24.sp, style.lineHeight)
        assertEquals(FontWeight.Normal, style.fontWeight)
        assertEquals(TextAlign.Center, style.textAlign)
        field.performTextReplacement("111")
        compose.onNodeWithText("已存在同名分组").assertIsDisplayed()
        compose.onNodeWithText("下一步").assertIsNotEnabled()
        compose.onNodeWithText("取消").assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, cancelled) }
    }

    @Test
    fun backupEditorDoesNotNormalizeOrSaveChangesOnCancel() {
        val events = mutableListOf<String>()
        display {
            BackupTextInputDialogContent(
                title = "设备名称",
                initialValue = "原名",
                placeholder = "名称",
                cancelText = "取消",
                confirmText = "确定",
                password = false,
                onCancel = { events += "取消" },
                onConfirm = { events += it },
            )
        }
        compose.onNodeWithText("确定").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement(" 新名称 ")
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.onNode(hasSetTextAction()).performTextReplacement("未保存")
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertEquals(listOf("原名", " 新名称 ", "取消"), events) }
    }

    @Test
    fun jumpKeepsTheRangeAndCannotSubmitTwice() {
        val pages = mutableListOf<Int>()
        display { ExplorePageJumpDialog(12, {}) { pages += it } }
        val field = compose.onNode(hasSetTextAction())
        for (invalid in listOf("0", "1000")) {
            field.performTextReplacement(invalid)
            compose.onNodeWithText("跳转").assertIsNotEnabled()
        }
        field.performTextReplacement("999")
        field.performImeAction()
        compose.onNodeWithText("跳转").performClick()
        compose.runOnIdle { assertEquals(listOf(999), pages) }
    }

    @Test
    fun suggestionsOnlyFillTheFieldAndKeepTheRawValueForTheHost() {
        val events = mutableListOf<String>()
        display {
            RssSourceTextDialog(
                title = "添加分组",
                suggestions = listOf("书评", "每周精选"),
                onDismiss = { events += "取消" },
                onConfirm = { events += it },
            )
        }
        compose.onNodeWithText("每周精选").performClick()
        compose.runOnIdle { assertEquals(emptyList<String>(), events) }
        compose.onNodeWithText("确认").performClick()
        compose.runOnIdle { assertEquals(listOf("每周精选"), events) }
    }

    @Test
    fun ruleUrlHistoryFiltersAndFillsWithoutSubmissionOrDeletion() {
        val events = mutableListOf<String>()
        val url = "https://example.org/book"
        display {
            RuleOnlineImportDialogContent(
                history = listOf(url, "https://example.org/other"),
                onDeleteHistory = { error("unexpected deletion") },
                onCancel = { error("unexpected cancel") },
                onConfirm = { events += it },
            )
        }
        compose.onNode(hasSetTextAction()).performTextReplacement("BOOK")
        compose.onNodeWithText("https://example.org/other").assertDoesNotExist()
        compose.onNodeWithText(url).performClick()
        compose.runOnIdle { assertEquals(emptyList<String>(), events) }
        compose.onNode(hasSetTextAction()).performImeAction()
        compose.runOnIdle { assertEquals(listOf(url), events) }
    }

    @Test
    fun compactEditorUsesCenteredTitleAndThreeEqualActionsAtLargeFontScale() {
        val actions = mutableListOf<String>()
        val browse: () -> Unit = { actions += "选择文件" }
        display {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                // 320dp 屏宽减去书架窗口的两侧外边距各 16dp。
                Box(Modifier.width(288.dp)) {
                    NgEditorDialog(
                        title = stringResource(R.string.import_bookshelf),
                        leadingAction = stringResource(R.string.bookshelf_browse_file) to browse,
                        onCancel = { actions += "取消" },
                        onConfirm = { actions += "确认" },
                    ) {}
                }
            }
        }
        val title = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("导入书单", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(title) }
        val style = title.single().layoutInput.style
        assertEquals(18.sp, style.fontSize)
        assertEquals(24.sp, style.lineHeight)
        assertEquals(FontWeight.Normal, style.fontWeight)
        assertEquals(TextAlign.Center, style.textAlign)
        assertEquals(1, title.single().layoutInput.maxLines)
        val labels = listOf("选择文件", "取消", "确认")
        val bounds = labels.map { label ->
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            // 短标签的段落宽度可能沿用按钮可用宽度，按实际文字边界检查是否截断。
            val line = results.single()
            assertEquals(label, 1, line.lineCount)
            assertFalse(label, line.didOverflowHeight)
            assertFalse(label, line.isLineEllipsized(0))
            assertEquals(label, label.length, line.getLineEnd(0, visibleEnd = true))
            assertTrue(label, line.getLineLeft(0) >= 0f && line.getLineRight(0) <= line.size.width)
            compose.onNodeWithText(label).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        for ((left, right) in bounds.zipWithNext()) {
            assertEquals(left.width, right.width, 1f)
            assertEquals(left.center.y, right.center.y, 1f)
            assertTrue(left.right <= right.left)
        }
        labels.forEach { compose.onNodeWithText(it).performClick() }
        compose.runOnIdle { assertEquals(labels, actions) }
    }

    @Test
    fun addModelPreservesDuplicateActionAndTrimmedId() {
        val actions = mutableListOf<String>()
        display {
            AiAddModelDialog(
                existingModelIds = setOf("existing"),
                onDismissRequest = { actions += "cancel" },
                onViewExisting = { actions += "view $it" },
                onAdd = { id, _ -> actions += "add $id" },
            )
        }
        val input = compose.onNode(hasSetTextAction())
        compose.onNodeWithText("添加").assertIsNotEnabled()
        input.performTextReplacement(" existing ")
        compose.onNodeWithText("添加").assertIsNotEnabled()
        compose.onNodeWithText("查看模型").performClick()
        input.performTextReplacement(" next ")
        compose.onNodeWithText("添加").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf("view existing", "add next"), actions) }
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
            CompositionLocalProvider(LocalContext provides themed) {
                NgAppTheme(snapshot = snapshot, updateSystemBars = false, content = content)
            }
        }
    }
}
