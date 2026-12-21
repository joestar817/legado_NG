package io.legado.app.ui.book.character

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h780dp-xhdpi", application = InterfaceFontTestApplication::class)
class BookStoryboardDetailScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun bothSummaryMetricsFitOnNarrowScreens() {
        var width by mutableStateOf(360.dp)
        compose.setContent {
            NgAppTheme(updateSystemBars = false) {
                Box(Modifier.width(width)) {
                    BookStoryboardDetailHeader(
                        chapterTitle = "第二百八十章 圣主降临",
                        summary = StoryboardDetailSummaryUi(4, 111, 31, 5),
                        refreshEnabled = true,
                        onBack = {},
                        onRefresh = {},
                    )
                }
            }
        }

        for (dpWidth in listOf(360, 340, 320)) {
            compose.runOnIdle { width = dpWidth.dp }
            for (label in listOf("个片段", "个角色")) {
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(label, substring = true, useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                assertFalse("${dpWidth}dp $label", layouts.single().isLineEllipsized(0))
            }
        }
    }

    @Test
    fun onlyThoughtIsTaggedAndPreviewKeepsTheOriginalSegment() {
        val title = "第二百八十章 圣主降临（求月票，求订阅）"
        val dialogue = StoryboardSegment(StoryboardSegmentType.DIALOGUE, 1, "我知道了。", "慕容青云", "")
        val thought = dialogue.copy(type = StoryboardSegmentType.THOUGHT, paragraphIndex = 2)
        val narration = dialogue.copy(type = StoryboardSegmentType.NARRATION, paragraphIndex = 3, speakerName = null)
        val segments = listOf(dialogue, thought, narration)
        val scene = StoryboardScene(1, "山门前", "", listOf("慕容青云"), segments)
        val rows = segments.map { segment ->
            StoryboardSegmentUi(
                key = segment.paragraphIndex.toString(),
                identity = segment.speakerName ?: "旁白",
                meta = "第 ${segment.paragraphIndex + 1} 段",
                status = null,
                voice = "本章发音人",
                text = segment.text,
                details = "",
                source = segment,
            )
        }
        var expanded by mutableStateOf(true)
        var preview: StoryboardSegment? = null
        compose.setContent {
            NgAppTheme(updateSystemBars = false) {
                BookStoryboardDetailScreen(
                    chapterTitle = title,
                    summary = StoryboardDetailSummaryUi(1, 3, 1, 1),
                    scenes = listOf(StoryboardSceneUi(1, scene.title, "", scene, rows)),
                    expandedSceneIndexes = if (expanded) setOf(1) else emptySet(),
                    expandedSegmentKeys = emptySet(),
                    refreshEnabled = false,
                    loading = false,
                    loadingMessage = "",
                    errorMessage = null,
                    onBack = {},
                    onRefresh = {},
                    onToggleScene = { expanded = !expanded },
                    onToggleSegmentDetails = {},
                    onPreview = { _, segment -> preview = segment },
                )
            }
        }

        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(title).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(FontWeight.Normal, layouts.single().layoutInput.style.fontWeight)
        assertTrue(layouts.single().isLineEllipsized(0))
        val identityLayouts = mutableListOf<TextLayoutResult>()
        compose.onAllNodesWithText("慕容青云", useUnmergedTree = true)[0]
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(identityLayouts) }
        val identity = identityLayouts.single()
        assertEquals(FontWeight.Normal, identity.layoutInput.style.fontWeight)
        assertEquals(4, identity.getLineEnd(identity.lineCount - 1, visibleEnd = true))
        assertFalse(identity.isLineEllipsized(identity.lineCount - 1))
        compose.onNodeWithContentDescription("重新分镜").assertIsNotEnabled()
        compose.onAllNodesWithText("心声", useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithText("第 3 段", useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithContentDescription("试听")[1].performClick()
        compose.runOnIdle { assertSame(thought, preview) }
        compose.onNodeWithText(scene.title).performClick()
        compose.onNodeWithText("心声", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText(scene.title).performClick()
        compose.onNodeWithText("心声", useUnmergedTree = true).assertIsDisplayed()
    }
}
