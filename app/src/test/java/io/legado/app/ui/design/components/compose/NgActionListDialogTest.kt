package io.legado.app.ui.design.components.compose

import android.content.Context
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.ui.config.defaultUploadRuleLabel
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h640dp-xxhdpi", application = InterfaceFontTestApplication::class)
class NgActionListDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun addressActionsHaveButtonSemanticsAndNoSelectionOrCancel() {
        val events = mutableListOf<String>()
        display {
            NgActionListContent {
                item { NgActionListRow("复制地址") { events += "copy" } }
                item { NgActionListRow("浏览器打开") { events += "open" } }
            }
        }
        compose.onNodeWithText("取消").assertDoesNotExist()
        compose.onNodeWithText("复制地址")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .performClick()
        compose.onNodeWithText("浏览器打开").performClick()
        compose.runOnIdle { assertEquals(listOf("copy", "open"), events) }
    }

    @Test
    fun descriptionPicksTheOriginalItemAndCancelStaysOutsideTheScrollingList() {
        val events = mutableListOf<Int>()
        display {
            NgActionListContent(title = "导入默认规则", onCancel = { events += -1 }) {
                items(30, key = { it }) { index ->
                    NgActionListRow("同名规则", "有效期 ${index + 1} 天") { events += index }
                }
            }
        }
        val title = compose.onNodeWithText("导入默认规则").assertIsDisplayed()
        val cancel = compose.onNodeWithText("取消").assertIsDisplayed()
        val top = title.fetchSemanticsNode().boundsInRoot
        val bottom = cancel.fetchSemanticsNode().boundsInRoot
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("有效期 30 天"))
        compose.onNodeWithText("有效期 30 天").assertIsDisplayed().performClick()
        assertEquals(top, title.fetchSemanticsNode().boundsInRoot)
        assertEquals(bottom, cancel.fetchSemanticsNode().boundsInRoot)
        cancel.performClick()
        compose.runOnIdle { assertEquals(listOf(29, -1), events) }
    }

    @Test
    fun builtInRulesKeepTheirOriginalNameAndTerms() {
        val assets = ApplicationProvider.getApplicationContext<Context>().assets
        val rules = assets.open("defaultData/directLinkUpload.json").bufferedReader().use {
            JSONArray(it.readText())
        }
        val labels = (0 until rules.length()).map {
            defaultUploadRuleLabel(rules.getJSONObject(it).getString("summary"))
        }
        assertEquals(
            listOf(
                "喵公子网盘①" to "有效期 30 天 · 香港 G 口",
                "喵公子网盘②" to "有效期 7 天",
                "橘涂书源网盘 2.0 Beta" to "永久有效",
            ),
            labels,
        )
        assertEquals("其他网盘(备用)" to null, defaultUploadRuleLabel("其他网盘(备用)"))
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
