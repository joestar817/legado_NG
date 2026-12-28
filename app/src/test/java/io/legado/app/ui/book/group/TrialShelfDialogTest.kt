package io.legado.app.ui.book.group

import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.KeyboardAssist
import io.legado.app.help.DefaultData
import io.legado.app.help.book.isNotShelf
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadHighlightRule
import io.legado.app.ui.book.audio.AudioExitConfirmationDialog
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import splitties.init.appCtx

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35], qualifiers = "zh-rCN-w372dp-h640dp-xhdpi", application = InterfaceFontTestApplication::class,
    shadows = [TrialShelfDialogTest.Defaults::class],
)
class TrialShelfDialogTest {
    // 宿主为 Windows 时，Android 资源仍需使用斜杠。
    @Implements(DefaultData::class, isInAndroidSdk = false)
    class Defaults {
        @Implementation
        fun getReadConfigs(): List<ReadBookConfig.Config> = appCtx.assets.open("defaultData/readConfig.json")
            .bufferedReader().use { GSON.fromJsonArray<ReadBookConfig.Config>(it.readText()).getOrThrow() }

        @Implementation
        fun getKeyboardAssists(): List<KeyboardAssist> = appCtx.assets.open("defaultData/keyboardAssists.json")
            .bufferedReader().use { GSON.fromJsonArray<KeyboardAssist>(it.readText()).getOrThrow() }

        @Implementation
        fun getReadHighlightRules(): List<ReadHighlightRule> = emptyList()
    }

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val theme = NgThemeResolver.resolve(NgLegacyThemeInput(
        primaryColor = 0xFFFFF1E8.toInt(), accentColor = 0xFF008577.toInt(),
        backgroundColor = 0xFFFFF9F5.toInt(), bottomBackground = 0xFFFFF1E8.toInt(),
        errorColor = 0xFFB3261E.toInt(), isDark = false, isEInk = false,
    ))
    private val book = Book(bookUrl = "trial", name = "山海记", type = BookType.text or BookType.notShelf)
    private var current: Book? = book
    private val builtIns = listOf(
        BookGroup(BookGroup.IdAll, "全部"),
        BookGroup(BookGroup.IdNoGroup, "未分组", show = false),
        BookGroup(BookGroup.IdAudio, "音频"),
    )
    private val groups = MutableStateFlow(builtIns + listOf(
        BookGroup(4L, "科幻"), BookGroup(Long.MIN_VALUE, "收藏", show = false),
    ))
    private var added: Book? = null
    private var discarded = 0

    private fun open(confirm: Int = R.string.ok): ComponentDialog = compose.runOnIdle {
        showReadTrialShelfDialog(
            context = compose.activity,
            prompt = TrialShelfPrompt(book, groups) { current },
            confirmLabel = compose.activity.getString(confirm),
            themeSnapshot = theme,
            onAdded = { added = appDb.bookDao.getBook(it.bookUrl) },
            onDiscard = { discarded++ },
        )
    }

    private fun text(value: String) = compose.onNodeWithText(value)

    private fun checkExpansionFrames(confirm: String = "确认") {
        fun panelBounds() = listOf("放入书架", "选择分组", "否", confirm).map {
            text(it).assertIsDisplayed().fetchSemanticsNode().boundsInWindow
        }
        val folded = panelBounds()
        compose.mainClock.autoAdvance = false
        try {
            // 第一帧就要到位，不能只检查 waitForIdle 之后的最终尺寸。
            repeat(2) {
                text("选择分组").performClick()
                compose.mainClock.advanceTimeByFrame()
                val expanded = panelBounds()
                assertTrue(expanded.first().top < folded.first().top)
                assertTrue(expanded.last().bottom > folded.last().bottom)
                text("分组4").assertIsDisplayed()
                repeat(24) {
                    compose.mainClock.advanceTimeByFrame()
                    assertEquals(expanded, panelBounds())
                }
                text("选择分组").performClick()
                repeat(24) {
                    compose.mainClock.advanceTimeByFrame()
                    assertEquals(folded, panelBounds())
                }
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        text("选择分组").performClick()
        val expanded = panelBounds()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("分组11"))
        text("分组11").assertIsDisplayed().performClick()
        assertEquals(expanded, panelBounds())
        text("放入书架").performTouchInput { click() }
        text("已选 1 组").assertIsDisplayed()
        compose.onNode(isRoot() and hasAnyDescendant(hasText("放入书架"))).performTouchInput {
            click(Offset(center.x, 2f))
        }
        text("放入书架").assertDoesNotExist()
        assertNull(added)
        assertEquals(0, discarded)
    }

    @Test
    @Config(qualifiers = "zh-rCN-w372dp-h827dp-xhdpi")
    fun readingWindowStaysFixedWhileGroupsExpandCollapseAndScroll() {
        book.name = "都重生了才告诉我全家是恐怖分子"
        groups.value = List(12) { BookGroup(1L shl it, "分组$it") }
        val dialog = open()
        assertEquals(MATCH_PARENT, dialog.window!!.attributes.height)
        checkExpansionFrames()
        assertFalse(dialog.isShowing)
    }

    @Test
    @Config(fontScale = 1.3f)
    fun mangaUsesTheSameStableWindowWithLargeText() {
        book.type = BookType.image or BookType.notShelf
        groups.value = List(12) { BookGroup(1L shl it, "分组$it") }
        val dialog = open(R.string.yes)
        assertEquals(MATCH_PARENT, dialog.window!!.attributes.height)
        checkExpansionFrames(confirm = "是")
        assertFalse(dialog.isShowing)
    }

    @Test
    fun audioWindowStaysFixedWhileGroupsExpandCollapseAndScroll() {
        book.type = BookType.audio or BookType.notShelf
        groups.value = List(12) { BookGroup(1L shl it, "分组$it") }
        val prompt = TrialShelfPrompt(book, groups) { current }
        var visible by mutableStateOf(true)
        compose.setContent {
            NgAppTheme(snapshot = theme, updateSystemBars = false) {
                if (visible) {
                    AudioExitConfirmationDialog(
                        prompt = prompt,
                        onDismiss = { visible = false },
                        onAddToShelf = { added = prompt.add(it) },
                        onDiscard = { discarded++ },
                    )
                }
            }
        }
        checkExpansionFrames()
        assertFalse(visible)
    }

    @Test
    fun readerOnlyWritesOnConfirmAndKeepsBothGroupsAfterFolding() {
        book.save()
        open()
        text("未分组已隐藏").assertIsDisplayed()
        text("科幻").assertDoesNotExist()
        text("选择分组").performClick()
        text("全部").assertDoesNotExist()
        text("音频").assertDoesNotExist()
        text("可多选").assertIsDisplayed()
        text("科幻").assertIsOff().performClick()
        text("选择分组").performClick()
        text("科幻").assertIsDisplayed()
        text("选择分组").performClick()
        text("科幻").assertIsOn()
        text("收藏（已隐藏）").performClick()
        text("选择分组").performClick()
        text("已选 2 组").assertIsDisplayed()
        assertTrue(book.isNotShelf)
        assertEquals(0L, appDb.bookDao.getBook(book.bookUrl)!!.group)
        book.durChapterPos = 17
        text("确认").performClick()
        compose.runOnIdle {
            val saved = requireNotNull(added)
            assertEquals(4L or Long.MIN_VALUE, saved.group)
            assertEquals(BookType.text, saved.type)
            assertEquals(17, saved.durChapterPos)
            assertEquals(0, discarded)
            assertEquals(listOf(book.bookUrl), appDb.bookDao.getBooksByGroup(4L).map { it.bookUrl })
            assertEquals(listOf(book.bookUrl), appDb.bookDao.getBooksByGroup(Long.MIN_VALUE).map { it.bookUrl })
        }
    }

    @Test
    fun backClearsDraftAndOnlyNoDiscardsTheBook() {
        val dialog = open()
        text("选择分组").performClick()
        text("科幻").performClick()
        compose.runOnIdle { dialog.onBackPressedDispatcher.onBackPressed() }
        text("放入书架").assertDoesNotExist()
        assertEquals(0, discarded)
        open()
        text("未分组已隐藏").assertIsDisplayed()
        text("选择分组").performClick()
        text("科幻").assertIsOff().performClick()
        text("否").performClick()
        compose.runOnIdle {
            assertEquals(1, discarded)
            assertNull(added)
            assertTrue(book.isNotShelf)
            assertEquals(0L, book.group)
        }
    }

    @Test
    fun noCustomGroupsUsesTheOriginalMangaConfirmation() {
        groups.value = builtIns
        book.type = BookType.image or BookType.notShelf
        open(R.string.yes)
        text("是否将《山海记》放入书架？").assertIsDisplayed()
        text("选择分组").assertDoesNotExist()
        text("是").performClick()
        compose.runOnIdle {
            assertEquals(BookType.image, added?.type)
            assertEquals(0L, added?.group)
        }
    }

    @Test
    fun collapsedPromptCanConfirmWithNoSelectionEvenWhenUngroupedIsHidden() {
        open()
        text("未分组已隐藏").assertIsDisplayed()
        text("确认").performClick()
        compose.runOnIdle {
            assertEquals(BookType.text, added?.type)
            assertEquals(0L, added?.group)
        }
    }

    @Test
    fun longNameFoldsToCountAndCanBeUncheckedBeforeConfirming() {
        val longName = "这是一条需要换行显示的自定义分组名称"
        groups.value = listOf(BookGroup(1L, longName))
        open()
        text("未分组").assertIsDisplayed()
        text("选择分组").performClick()
        text(longName).performClick()
        text("选择分组").performClick()
        text("已选 1 组").assertIsDisplayed()
        text(longName).assertDoesNotExist()
        text("选择分组").performClick()
        text(longName).assertIsOn().performClick()
        text("可多选").assertIsDisplayed()
        text("确认").performClick()
        compose.runOnIdle { assertEquals(0L, added?.group) }
    }

    @Test
    fun readerSkipsStaleActionsAfterSwitchingBooks() {
        open()
        current = Book(bookUrl = "next", type = BookType.notShelf)
        text("确认").performClick()
        open()
        text("否").performClick()
        compose.runOnIdle {
            assertTrue(book.isNotShelf)
            assertTrue(current!!.isNotShelf)
            assertNull(added)
            assertEquals(0, discarded)
        }
    }

    @Test
    fun deletedGroupsDoNotLeakFromTheDraftAndDirectConfirmPreservesExistingBits() {
        book.group = 2L
        open()
        text("选择分组").performClick()
        text("科幻").performClick()
        groups.value = groups.value.filterNot { it.groupId == 4L }
        text("科幻").assertDoesNotExist()
        text("确认").performClick()
        compose.runOnIdle { assertEquals(2L, added?.group) }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w600dp-h320dp-land-xhdpi")
    fun shortAudioWindowScrollsToLastGroupWhileKeepingBothActionsVisible() {
        book.type = BookType.audio or BookType.notShelf
        book.name = "很长的有声书标题".repeat(12)
        groups.value = List(24) { BookGroup(1L shl it, "分组$it") }
        val prompt = TrialShelfPrompt(book, groups) { current }
        var visible by mutableStateOf(true)
        compose.setContent {
            NgAppTheme(snapshot = theme, updateSystemBars = false) {
                if (visible) {
                    AudioExitConfirmationDialog(
                        prompt = prompt,
                        onDismiss = { visible = false },
                        onAddToShelf = { added = prompt.add(it); visible = false },
                        onDiscard = { discarded++ },
                    )
                }
            }
        }
        text("未分组").assertIsDisplayed()
        text("选择分组").performClick()
        text("分组0").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("分组23"))
        text("分组23").assertIsDisplayed().performClick()
        text("否").assertIsDisplayed()
        text("确认").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertFalse(visible)
            assertEquals((1L shl 23) or 1L, added?.group)
            assertEquals(BookType.audio, added?.type)
            assertEquals(0, discarded)
        }
    }
}
