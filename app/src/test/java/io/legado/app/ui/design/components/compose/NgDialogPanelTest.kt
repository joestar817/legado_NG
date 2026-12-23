package io.legado.app.ui.design.components.compose

import androidx.appcompat.view.ContextThemeWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h640dp-xxhdpi", application = InterfaceFontTestApplication::class)
class NgDialogPanelTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun longBodyKeepsActionsVisibleAndDisabledStateIndependent() {
        val events = mutableListOf<String>()
        display {
            NgMessageContent(
                title = "检查书源",
                message = "一段较长的说明。".repeat(250),
                confirmText = "开始",
                onConfirm = { events += "start" },
                cancelText = "取消",
                onCancel = { events += "cancel" },
                centered = false,
                confirmEnabled = false,
            )
        }
        compose.onNodeWithText("开始").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("取消").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("cancel"), events) }
    }

    @Test
    fun threeActionsStillDispatchSeparatelyWithLargeType() {
        val events = mutableListOf<String>()
        display {
            NgDialogPanel(
                title = "远程书籍",
                actions = listOf(
                    NgPanelAction("取消", { events += "cancel" }),
                    NgPanelAction("仅下载", { events += "download" }),
                    NgPanelAction("入架并更新", { events += "add" }, variant = NgButtonVariant.PRIMARY),
                ),
            ) { NgDialogBody("测试.txt") }
        }
        listOf("仅下载", "入架并更新", "取消").forEach {
            compose.onNodeWithText(it).assertIsDisplayed().performClick()
        }
        compose.runOnIdle { assertEquals(listOf("download", "add", "cancel"), events) }
    }

    @Test
    fun outsideTapOnlyDismissesFromEnabledEdges() {
        var dismissals = 0
        val dismissible = mutableStateOf(true)
        display {
            Box(Modifier.fillMaxWidth().testTag("frame")) {
                NgDialogFrame(onDismiss = { dismissals++ }, dismissible = dismissible.value) {
                    Box(Modifier.fillMaxWidth().height(60.dp))
                }
            }
        }
        val frame = compose.onNodeWithTag("frame")
        frame.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(0, dismissals) }
        frame.performTouchInput { click(Offset(8f, center.y)) }
        frame.performTouchInput { click(Offset(width - 8f, center.y)) }
        compose.runOnIdle {
            assertEquals(2, dismissals)
            dismissible.value = false
        }
        frame.performTouchInput { click(Offset(8f, center.y)) }
        compose.runOnIdle { assertEquals(2, dismissals) }
    }

    @Test
    fun independentListScrollDoesNotMoveTheFooter() {
        display {
            NgDialogPanel(
                title = "传输结果",
                actions = listOf(NgPanelAction("完成", {})),
                scrollBody = false,
            ) {
                LazyColumn { items(100) { NgDialogBody("项目 $it") } }
            }
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("项目 99"))
        compose.onNodeWithText("项目 99").assertIsDisplayed()
        compose.onNodeWithText("完成").assertIsDisplayed()
    }

    @Test
    fun logDocumentCanRemoveBackgroundWithoutChangingBodyGeometry() {
        val showBackground = mutableStateOf(true)
        display {
            NgDialogPanel(
                title = "日志",
                actions = listOf(NgPanelAction("关闭", {})),
                scrollBody = false,
            ) {
                NgDialogDocument(showBackground = showBackground.value) {
                    LazyColumn(Modifier.testTag("document")) {
                        items(100) { NgDialogBody("记录 $it") }
                    }
                }
            }
        }
        val document = compose.onNodeWithTag("document")
        val before = document.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { showBackground.value = false }
        assertEquals(before, document.fetchSemanticsNode().boundsInRoot)
        document.performScrollToNode(hasText("记录 99"))
        compose.onNodeWithText("记录 99").assertIsDisplayed()
        compose.onNodeWithText("关闭").assertIsDisplayed()
    }

    private fun display(content: @Composable () -> Unit) {
        compose.setContent {
            val context = LocalContext.current
            val themed = remember(context) { ContextThemeWrapper(context, R.style.AppTheme_Light) }
            val snapshot = NgThemeResolver.resolve(
                NgLegacyThemeInput(
                    primaryColor = 0xFFFFF1E8.toInt(), accentColor = 0xFF007D69.toInt(),
                    backgroundColor = 0xFFFFF9F5.toInt(), bottomBackground = 0xFFFFF1E8.toInt(),
                    errorColor = 0xFFB3261E.toInt(), isDark = false, isEInk = false,
                ),
            )
            CompositionLocalProvider(
                LocalContext provides themed,
                LocalDensity provides Density(LocalDensity.current.density, 1.3f),
            ) {
                NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                    Box(Modifier.width(280.dp).heightIn(max = 260.dp)) { content() }
                }
            }
        }
    }
}
