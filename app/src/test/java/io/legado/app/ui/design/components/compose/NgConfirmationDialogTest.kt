package io.legado.app.ui.design.components.compose

import androidx.appcompat.view.ContextThemeWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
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
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h640dp-xxhdpi", application = InterfaceFontTestApplication::class)
class NgConfirmationDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun discardRequiresTheExplicitExitAction() {
        val actions = mutableListOf<String>()
        display {
            NgDiscardChangesDialog(
                onDismiss = { actions += "continue" },
                onConfirm = { actions += "discard" },
            )
        }
        compose.onNodeWithText("继续编辑").performClick()
        compose.runOnIdle { assertEquals(listOf("continue"), actions) }
        compose.onNodeWithText("放弃并退出").performClick()
        compose.runOnIdle { assertEquals(listOf("continue", "discard"), actions) }
    }

    @Test
    fun narrowScreenAndLargeFontKeepCenteredCopyAndBothActions() {
        val message = "确定删除「中文网文周刊（历史小说精选）」吗？"
        display {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
                Box(Modifier.width(280.dp)) {
                    NgConfirmationContent("删除订阅源", message, "删除", {}, {})
                }
            }
        }
        for (text in listOf("删除订阅源", message)) {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(text, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            val style = layout.layoutInput.style
            assertEquals(if (text == message) 15.sp else 18.sp, style.fontSize)
            assertEquals(if (text == message) 21.sp else 24.sp, style.lineHeight)
            assertEquals(TextAlign.Center, style.textAlign)
            assertEquals(FontWeight.Normal, style.fontWeight)
            assertFalse(layout.hasVisualOverflow)
        }
        compose.onNodeWithText("取消").assertIsDisplayed()
        compose.onNodeWithText("删除").assertIsDisplayed()
    }

    @Test
    fun longConfirmationTitleWrapsWithoutEllipsis() {
        val title = "删除这本书的全部分镜和角色配音记录"
        display {
            Box(Modifier.width(280.dp)) {
                NgConfirmationContent(title, "删除后无法恢复。", "删除", {}, {})
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(title, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertTrue(layout.lineCount > 1)
        assertFalse(layout.hasVisualOverflow)
        assertFalse(layout.isLineEllipsized(layout.lineCount - 1))
        compose.onNodeWithText("取消").assertIsDisplayed()
        compose.onNodeWithText("删除").assertIsDisplayed()
    }

    @Test
    fun busyConfirmationKeepsActionsVisibleOutsideLongScrollContent() {
        display {
            Box(Modifier.width(280.dp).heightIn(max = 210.dp)) {
                NgConfirmationContent(
                    title = "删除字体",
                    message = "需切回系统字体的使用位置。".repeat(32),
                    confirmText = "删除并切换",
                    onCancel = { error("Unexpected cancellation") },
                    onConfirm = { error("Duplicate submission") },
                    enabled = false,
                )
            }
        }
        compose.onNodeWithText("取消").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("删除并切换").assertIsDisplayed().assertIsNotEnabled()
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
