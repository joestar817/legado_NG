package io.legado.app.ui.main.bookshelf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.data.entities.Book
import io.legado.app.help.config.BookshelfCardMaterial
import io.legado.app.help.config.BookshelfCardStyle
import io.legado.app.help.config.BookshelfLayoutMode
import io.legado.app.ui.design.components.NgStatusTagSpec
import io.legado.app.ui.design.components.NgStatusTagStyle
import io.legado.app.ui.design.components.NgStatusTagVariant
import io.legado.app.ui.design.components.compose.NgBookshelfManageCard
import io.legado.app.ui.design.components.compose.NgBookshelfManageCardVariant
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import io.legado.app.ui.main.bookshelf.style1.books.BookshelfBooksScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w375dp-h812dp-xhdpi", application = InterfaceFontTestApplication::class)
class BookshelfTypographyTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val title = "测试书名 ABC 2026"
    private val snapshot = NgThemeResolver.resolve(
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

    private fun assertLine(label: String, size: Int, height: Int) {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(label, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val result = results.single()
        val style = result.layoutInput.style
        assertEquals(label, FontWeight.Normal, style.fontWeight)
        assertEquals(label, size.sp, style.fontSize)
        assertEquals(label, height.sp, style.lineHeight)
        assertEquals(label, 1, result.lineCount)
        assertTrue(label, result.size.width > 0)
        assertTrue(label, result.size.height + 0.5f >= result.getLineBottom(0))
    }

    @Test
    fun coverCardKeepsItsDefaultHeightAndLetsTheLastRowGrow() {
        var scale by mutableStateOf(1f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, scale)) {
                NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                        NgBookshelfManageCard(
                            title = title,
                            supportingText = "作者",
                            metadataText = "本地书籍",
                            cacheText = "4.74 M",
                            groupTag = NgStatusTagSpec(
                                text = "未分组",
                                variant = NgStatusTagVariant.NEUTRAL,
                                style = NgStatusTagStyle.INLINE,
                            ),
                            variant = NgBookshelfManageCardVariant.COVER_CARD,
                            appearance = BookshelfCardStyle(BookshelfCardMaterial.TRANSPARENT),
                            coverContent = {},
                            dragHandleContentDescription = "排序",
                            modifier = Modifier.testTag("card"),
                            onClick = {},
                            onLongClick = {},
                        )
                    }
                }
            }
        }
        fun cardHeight() = compose.onNodeWithTag("card").fetchSemanticsNode().boundsInRoot.height
        assertEquals(152f, cardHeight(), 1f)
        assertLine(title, 15, 18)
        compose.runOnIdle { scale = 1.6f }
        assertTrue(cardHeight() > 152f)
        assertLine(title, 15, 18)
        assertLine("作者 · 本地书籍", 12, 15)
        assertLine("4.74 M", 12, 15)
        assertLine("未分组", 10, 12)
        compose.runOnIdle { scale = 1f }
        assertEquals(152f, cardHeight(), 1f)
    }

    @Test
    fun shelfKeepsNameAndChapterLinesSeparateWithLargeFonts() {
        var mode by mutableStateOf(BookshelfLayoutMode.LIST)
        val books = listOf(
            Book(
                name = title,
                bookUrl = "local-test",
                author = "作者名称很长时仍然需要给当前章节留出位置",
                durChapterTitle = "当前章节",
                latestChapterTitle = "最新章节",
                totalChapterNum = 42,
            )
        )
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 1.6f)) {
                NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                    Box(Modifier.width(320.dp)) {
                        BookshelfBooksScreen(
                            books = books,
                            layoutMode = mode,
                            columns = 3,
                            spacing = 8,
                            showBookName = 0,
                            coverRadius = 4,
                            showUnread = true,
                            highlightUnread = false,
                            showLastUpdateTime = false,
                            showReadingProgress = true,
                            showGridBackground = false,
                            bottomInset = 0.dp,
                            scrollToTopToken = 0L,
                            coverRevision = 0,
                            lastUpdateTick = 0L,
                            isEInk = false,
                            updatingBookUrls = emptySet(),
                            refreshEnabled = false,
                            isRefreshing = false,
                            onRefresh = {},
                            onOpenBook = { _, _ -> },
                            onOpenBookInfo = {},
                            onOpenBookActions = {},
                        )
                    }
                }
            }
        }
        for (layout in listOf(BookshelfLayoutMode.LIST, BookshelfLayoutMode.COMPACT)) {
            compose.runOnIdle { mode = layout }
            assertLine(title, 16, 19)
            assertLine("当前章节", 13, 16)
            assertLine("最新章节", 13, 16)
            val lines = listOf(title, "当前章节", "最新章节").map {
                compose.onNodeWithText(it, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            }
            assertTrue(layout.name, lines.zipWithNext().all { (a, b) -> a.bottom <= b.top })
        }
    }
}
