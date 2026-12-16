package io.legado.app.ui.design.components.compose

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.ui.book.import.ImportSelectionDock
import io.legado.app.ui.book.source.manage.BookSourceManageAction
import io.legado.app.ui.book.source.manage.BookSourceManageBottomDock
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
@Config(sdk = [35], qualifiers = "zh-rCN-w375dp-h812dp-xhdpi", application = InterfaceFontTestApplication::class)
class NgSelectionActionRowTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var width by mutableStateOf(347.dp)
    private var scale by mutableStateOf(1f)
    private val theme = NgThemeResolver.resolve(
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

    private fun mount(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, scale)) {
                NgAppTheme(snapshot = theme, updateSystemBars = false) {
                    Box(Modifier.width(width).testTag("dock")) { content() }
                }
            }
        }
    }

    private fun bounds(label: String) =
        compose.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun checkText(label: String) {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(label, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val line = results.single()
        assertEquals(label, 1, line.lineCount)
        assertFalse(label, line.isLineEllipsized(0))
        assertTrue(label, line.getLineRight(0) <= bounds(label).width + 1)
        assertTrue(label, line.getLineBottom(0) <= bounds(label).height + 1)
    }

    private fun tap(label: String) {
        compose.onNodeWithText(label).performTouchInput { click() }
        compose.waitForIdle()
    }

    @Test
    fun sourceDockKeepsItsNormalHeightAndOnlyStacksWhenNeeded() {
        var selected by mutableStateOf(0)
        val actions = mutableListOf<BookSourceManageAction>()
        mount { BookSourceManageBottomDock(selected, 5000, onAction = actions::add) }
        val dock = compose.onNodeWithTag("dock")
        assertEquals(104f, dock.fetchSemanticsNode().boundsInRoot.height, 0.5f)
        compose.onNodeWithText("更多").assertIsNotEnabled()
        compose.runOnIdle { width = 292.dp }
        assertEquals(104f, dock.fetchSemanticsNode().boundsInRoot.height, 0.5f)
        compose.runOnIdle { selected = 5000 }
        assertTrue(bounds("已选 5000").bottom <= bounds("全选").top)
        compose.runOnIdle { scale = 2f }
        listOf("已选 5000", "全选", "反选", "更多").forEach(::checkText)
        tap("全选")
        tap("反选")
        assertEquals(listOf(BookSourceManageAction.SelectAll, BookSourceManageAction.InvertSelection), actions)
        tap("更多")
        compose.onNodeWithText(compose.activity.getString(R.string.book_source_capability_manage)).assertExists()
    }

    @Test
    fun importDockFitsLongButtonAndKeepsSelectionAndSubmitSeparate() {
        width = 288.dp
        scale = 2f
        val taps = mutableListOf<Int>()
        mount {
            ImportSelectionDock(
                selectedCount = 5000,
                itemCount = 5000,
                onSelectAll = { taps += 0 },
                onInvertSelection = { taps += 1 },
                onAddSelected = { taps += 2 },
                actionLabelRes = R.string.webdav_add_update,
            )
        }
        listOf("已选 5000 本", "全选", "反选", "入架/更新").forEach(::checkText)
        assertTrue(bounds("已选 5000 本").right <= bounds("入架/更新").left)
        assertTrue(bounds("入架/更新").bottom <= bounds("反选").top)
        tap("全选")
        tap("反选")
        tap("入架/更新")
        assertEquals(listOf(0, 1, 2), taps)
    }
}
