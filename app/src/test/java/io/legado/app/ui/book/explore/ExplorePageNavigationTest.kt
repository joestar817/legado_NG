package io.legado.app.ui.book.explore

import android.content.Context
import android.os.Parcel
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.data.entities.rule.FlexChildStyle
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import kotlinx.coroutines.flow.flowOf
import kotlinx.parcelize.parcelableCreator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-xxhdpi", application = InterfaceFontTestApplication::class)
class ExplorePageNavigationTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun cachedPageJumpUpdatesPageAndEnablesPreviousImmediately() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val kind = ExploreKind(title = "Fixture", url = "https://example.invalid/fixture")
        val books = (1..36).map { number ->
            SearchBook(bookUrl = "https://example.invalid/book/$number", name = "Book $number")
        }
        val pages = books.mapIndexed { index, book -> book.bookUrl to if (index < 18) 1 else 2 }.toMap()
        val state = ExploreShowUiState(
            kinds = listOf(kind), selectedKind = kind, books = books, bookPages = pages,
            isKindsLoading = false, firstLoadedPage = 1, lastLoadedPage = 2, hasMore = false,
        )
        show(state)

        composeRule.onNodeWithContentDescription(context.getString(R.string.next_page)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.menu_page, 2)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.prev_page)).assertIsEnabled()
        composeRule.onNodeWithContentDescription(context.getString(R.string.prev_page)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.menu_page, 1)).assertIsDisplayed()
    }

    @Test
    fun restoringTheScreenDoesNotReplayTheInitialJumpOrRequestAnotherPage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val restorer = StateRestorationTester(composeRule)
        val categories = listOf(ExploreKind("Rank", "/rank"), ExploreKind("New", "/new"))
        val books = List(72) { SearchBook(bookUrl = "book/$it", name = "Book $it") }
        var requests = 0
        show(
            ExploreShowUiState(
                kinds = categories, selectedKind = categories.first(), books = books,
                bookPages = books.mapIndexed { i, book -> book.bookUrl to i / 18 + 1 }.toMap(),
                lastLoadedPage = 4, isKindsLoading = false, selectionRevision = 1,
            ),
            restorer = restorer, onLoadNext = { requests++ },
        )
        val page = context.getString(R.string.menu_page, 3)
        composeRule.onNodeWithTag("explore_books").performScrollToIndex(36)
        composeRule.onNodeWithText(page).assertIsDisplayed()
        val first = composeRule.onNodeWithText("Book 36").getUnclippedBoundsInRoot()
        restorer.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText(page).assertIsDisplayed()
        assertEquals(first, composeRule.onNodeWithText("Book 36").getUnclippedBoundsInRoot())
        composeRule.runOnIdle { assertEquals(0, requests) }
        composeRule.onNodeWithTag("explore_books").performScrollToIndex(71)
        composeRule.runOnIdle { assertEquals(1, requests) }
    }

    @Test
    fun savedVisitRestoresTheCurrentSourceCategoryAndOffsetWithinTheReloadedPage() {
        val categories = listOf(ExploreKind("Weekly", "/rank"), ExploreKind("Monthly", "/rank"))
        val books = List(72) { SearchBook(bookUrl = "book/$it", name = "Book $it") }
        val original = ExploreShowUiState(
            source = BookSource("current", "Current"), sourceName = "Current",
            kinds = categories, selectedKind = categories.last(), books = books,
            bookPages = books.mapIndexed { i, book -> book.bookUrl to i / 18 + 1 }.toMap(),
            isKindsLoading = false, lastLoadedPage = 4, selectionRevision = 1,
        )
        val restorer = StateRestorationTester(composeRule)
        var reloaded: ExploreShowUiState? = null
        var requests = 0
        show(
            original, layoutMode = ExploreShowLayoutMode.LIST, restorer = restorer,
            restoredState = { reloaded }, onLoadNext = { requests++ },
        )
        composeRule.onNodeWithTag("explore_books").performScrollToIndex(42)
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 21f) }
        val first = composeRule.onNodeWithText("Book 42").getUnclippedBoundsInRoot()
        val visit = requireNotNull(original.visit(42, 21, ExploreShowLayoutMode.LIST))
        val parcel = Parcel.obtain()
        val saved = try {
            visit.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            parcelableCreator<ExploreVisit>().createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
        assertEquals("current", saved.sourceUrl)
        assertEquals("Current", saved.sourceName)
        assertEquals(3, saved.anchor.page)
        assertEquals(21, saved.anchor.offset)
        assertEquals(categories.last(), categories.resolveExploreKind(null, null, saved.anchor))

        val page = saved.anchor.page
        // 新进程可能在首帧之前就拿到第 3 页，此时旧列表下标 42 已经无效。
        reloaded = original.copy(
            books = books.filter { original.bookPages[it.bookUrl] == page },
            bookPages = original.bookPages.filterValues { it == page },
            firstLoadedPage = page, lastLoadedPage = page, restoreAnchor = saved.anchor,
        )
        restorer.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Monthly").assertIsSelected()
        val restored = composeRule.onNodeWithText("Book 42").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(first, restored)
        composeRule.runOnIdle { assertEquals(0, requests) }
    }

    private fun header(name: String) = ExploreKind(title = name, style = FlexChildStyle(layout_flexBasisPercent = 1f))

    @Test
    fun sourceAndArrowAreCenteredAndChannelAlignsWithFirstTag() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val all = ExploreKind("全部", "/all")
        show(
            ExploreShowUiState(
                sourceName = "QQ阅读正版",
                kinds = listOf(header("男频推荐榜"), all, header("我的QQ阅读"), ExploreKind("个人书架", "/shelf")),
                selectedKind = all, isKindsLoading = false,
            )
        )
        fun textBounds(text: String) = composeRule.onNodeWithText(text, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        fun arrowBounds(description: Int) = composeRule.onNodeWithContentDescription(
            context.getString(description), useUnmergedTree = true,
        ).getUnclippedBoundsInRoot()

        val source = textBounds("QQ阅读正版")
        val channel = textBounds("男频推荐榜")
        val sourceArrow = arrowBounds(R.string.explore_switch_source)
        val channelArrow = arrowBounds(R.string.explore_show_categories)
        val strip = composeRule.onNodeWithTag("explore_categories").getUnclippedBoundsInRoot()
        val tag = composeRule.onNodeWithText("全部").getUnclippedBoundsInRoot()
        assertEquals((strip.left + strip.right).value / 2, (source.left + sourceArrow.right).value / 2, 0.5f)
        assertEquals(tag.left, channel.left)
        listOf(source to sourceArrow, channel to channelArrow).forEach { (label, arrow) ->
            assertEquals(1f, (arrow.left - label.right).value, 0.1f)
            assertEquals(16f, (arrow.right - arrow.left).value, 0.1f)
        }
    }

    @Test
    fun singleCategoryKeepsASeparateTagAndDoesNotSwipeIntoAnotherChannel() {
        val shelf = ExploreKind("个人书架", "/shelf")
        val choices = mutableListOf<ExploreKind>()
        show(
            ExploreShowUiState(
                kinds = listOf(header("我的QQ阅读"), shelf, header("男频推荐榜"), ExploreKind("全部", "/rank")),
                selectedKind = shelf, isKindsLoading = false,
            ),
            onKind = { choices += it },
        )
        composeRule.onNodeWithText("我的QQ阅读").assertIsDisplayed()
        composeRule.onNodeWithText("个人书架").assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithTag("explore_books").performTouchInput { swipeLeft() }
        composeRule.runOnIdle { assertEquals(emptyList<ExploreKind>(), choices) }
    }

    @Test
    fun scrollingTagsOnlyBrowsesThemAndSwipingGridMovesOneCategoryAtATime() {
        val items = (1..15).map { ExploreKind("Category$it", "/$it") }
        val choices = mutableListOf<ExploreKind>()
        show(
            ExploreShowUiState(kinds = items, selectedKind = items.first(), isKindsLoading = false),
            onKind = { choices += it },
        )
        composeRule.onNodeWithTag("explore_categories").performTouchInput { swipeLeft() }
        composeRule.runOnIdle { assertEquals(emptyList<ExploreKind>(), choices) }
        composeRule.onNodeWithTag("explore_books").performTouchInput { swipeLeft() }
        composeRule.onNodeWithText("Category2").assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithTag("explore_books").performTouchInput { swipeRight() }
        composeRule.onNodeWithText("Category1").assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithTag("explore_books").performTouchInput { swipeRight() }
        composeRule.runOnIdle { assertEquals(listOf(items[1], items[0]), choices) }
    }

    @Test
    fun swipingChangesHighlightWithoutResizingOrMovingTheTags() {
        val items = listOf(ExploreKind("全部", "/all"), ExploreKind("轻小说", "/novels"), ExploreKind("仙侠", "/fantasy"))
        show(ExploreShowUiState(kinds = items, selectedKind = items.first(), isKindsLoading = false))
        fun bounds() = items.map { composeRule.onNodeWithText(it.title).fetchSemanticsNode().boundsInRoot }
        composeRule.onNodeWithText("全部").assertIsSelected()
        val initial = bounds()
        composeRule.onNodeWithTag("explore_books").performTouchInput { swipeLeft() }
        composeRule.onNodeWithText("轻小说").assertIsSelected()
        assertEquals(initial, bounds())
        composeRule.onNodeWithText("仙侠").performClick().assertIsSelected()
        assertEquals(initial, bounds())
    }

    @Test
    fun swipingBetweenCategoriesWithEqualUrlsAndTitlesKeepsTheBookListAttached() {
        val weekly = ExploreKind("Rank", "/rank", viewName = "'Weekly'")
        val monthly = weekly.copy(viewName = "'Monthly'")
        val last = ExploreKind("New", "/new")
        show(ExploreShowUiState(kinds = listOf(weekly, monthly, last), selectedKind = weekly, isKindsLoading = false))

        composeRule.onNodeWithTag("explore_books").performTouchInput { swipeLeft() }
        composeRule.onNodeWithText("Monthly").assertIsSelected()
        composeRule.onNodeWithTag("explore_books").assertIsDisplayed().performTouchInput { swipeLeft() }
        composeRule.onNodeWithText("New").assertIsSelected()
    }

    @Test
    fun sameCategoryInTwoChannelsKeepsTheChosenChannel() {
        val first = ExploreKind("All", "/all")
        val second = first.copy()
        show(
            ExploreShowUiState(
                kinds = listOf(header("First"), first, header("Second"), second),
                selectedKind = first, isKindsLoading = false,
            )
        )
        composeRule.onNodeWithText("First").performClick()
        composeRule.onNodeWithText("Second").performClick()
        val secondAll = hasText("All") and hasAnyAncestor(hasTestTag("explore_category_grid"))
        composeRule.onNode(secondAll).performClick()
        composeRule.onNodeWithText("Second").assertIsDisplayed()
        composeRule.onNodeWithText("First").assertDoesNotExist()
    }

    @Test
    fun listModeKeepsVerticalCollapseIndependentOfHorizontalCategoryChanges() {
        val items = listOf(ExploreKind("Novels", "/one"), ExploreKind("History", "/two"))
        val choices = mutableListOf<ExploreKind>()
        show(
            ExploreShowUiState(
                kinds = items, selectedKind = items.first(), isKindsLoading = false, hasMore = false,
                books = (1..30).map { SearchBook(bookUrl = "book/$it", name = "Book $it") },
            ),
            layoutMode = ExploreShowLayoutMode.LIST,
            onKind = { choices += it },
        )
        composeRule.onNodeWithTag("explore_books").performTouchInput { swipeUp() }
        composeRule.onNodeWithTag("explore_categories").assertDoesNotExist()
        composeRule.onNodeWithTag("explore_books").performTouchInput { swipeDown() }
        composeRule.onNodeWithText("History").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("History").assertIsSelected()
        composeRule.onNodeWithTag("explore_books").performTouchInput { swipeRight() }
        composeRule.runOnIdle { assertEquals(listOf(items[1], items[0]), choices) }
    }

    @Test
    fun channelPreviewOnlyCommitsTheChosenCategory() {
        val first = ExploreKind("History", "/history")
        val second = ExploreKind("Fantasy", "/fantasy")
        val choices = mutableListOf<ExploreKind>()
        show(
            ExploreShowUiState(
                kinds = listOf(header("First"), first, ExploreKind("Games", "/games"),
                    header("Second"), ExploreKind("All", "/all"), second),
                selectedKind = first, isKindsLoading = false,
            ),
            onKind = { choices += it },
        )
        composeRule.onNodeWithText("First").performClick()
        composeRule.onNodeWithText("Second").performClick()
        composeRule.onNodeWithText("Fantasy").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(emptyList<ExploreKind>(), choices) }
        composeRule.onNodeWithText("Fantasy").performClick()
        composeRule.runOnIdle { assertEquals(listOf(second), choices) }
    }

    private fun categoryPanelHeight() =
        composeRule.onNodeWithTag("explore_category_panel").getUnclippedBoundsInRoot().let { it.bottom - it.top }

    @Test
    fun elevenChannelsAndFourteenCategoriesAreVisibleWithoutScrolling() {
        val shelf = ExploreKind("个人书架", "/shelf")
        val genres = listOf("全部", "轻小说", "仙侠", "都市", "玄幻", "科幻", "历史",
            "诸天无限", "游戏", "悬疑", "军事", "奇幻", "武侠", "体育")
        val kinds = buildList {
            add(header("我的QQ阅读"))
            add(shelf)
            add(header("男频会员榜"))
            genres.forEach { add(ExploreKind(it, "/$it")) }
            repeat(9) {
                add(header("频道$it"))
                add(ExploreKind("分类$it", "/other/$it"))
            }
        }
        show(ExploreShowUiState(kinds = kinds, selectedKind = shelf, isKindsLoading = false))
        composeRule.onNodeWithText("我的QQ阅读").performClick()
        val initial = categoryPanelHeight()
        val shelfTag = hasText("个人书架") and hasAnyAncestor(hasTestTag("explore_category_grid"))
        val chip = composeRule.onNode(shelfTag).assertIsSelected().fetchSemanticsNode().boundsInRoot
        val label = composeRule.onNode(shelfTag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(chip.center.x, label.center.x, 1f)
        composeRule.onNodeWithText("频道8").assertIsDisplayed()
        composeRule.onNodeWithText("男频会员榜").performClick()
        genres.forEach { composeRule.onNodeWithText(it).assertIsDisplayed() }
        assertEquals(initial, categoryPanelHeight())
    }

    @Test
    fun previewFitsItsOwnRowsAndOnlyTheOverflowScrolls() {
        val first = ExploreKind("One", "/one")
        val kinds = buildList {
            add(header("Short"))
            add(first)
            add(header("Medium"))
            repeat(14) { add(ExploreKind("Mid$it", "/mid/$it")) }
            add(header("Long"))
            repeat(100) { add(ExploreKind("End$it", "/end/$it")) }
        }
        show(ExploreShowUiState(kinds = kinds, selectedKind = first, isKindsLoading = false))
        composeRule.onNodeWithText("Short").performClick()
        val short = categoryPanelHeight()
        composeRule.onNodeWithText("Medium").performClick()
        val medium = categoryPanelHeight()
        assertTrue(short < medium)
        composeRule.onNodeWithText("Mid0").assertIsDisplayed()
        composeRule.onNodeWithText("Mid13").assertIsDisplayed()
        composeRule.onNodeWithText("Long").performClick()
        val capped = categoryPanelHeight()
        assertTrue(capped > medium && capped <= 480.dp)
        composeRule.onNodeWithTag("explore_category_grid").performScrollToIndex(99)
        composeRule.onNodeWithText("End99").assertIsDisplayed()
        assertEquals(capped, categoryPanelHeight())
        composeRule.onNodeWithText("Medium").performClick()
        assertEquals(medium, categoryPanelHeight())
    }

    @Test
    @Config(qualifiers = "en-rUS-w360dp-h540dp-xxhdpi")
    fun shortViewportLeavesSpaceBelowAFlatCategoryList() {
        val kinds = List(90) { ExploreKind("Genre$it", "/genre/$it") }
        show(ExploreShowUiState(kinds = kinds, selectedKind = kinds.first(), isKindsLoading = false))
        val context = ApplicationProvider.getApplicationContext<Context>()
        composeRule.onNodeWithContentDescription(context.getString(R.string.explore_show_categories)).performClick()
        val height = categoryPanelHeight()
        assertTrue(height > 0.dp && height <= (540 - 64 - 44).dp * 0.75f)
        composeRule.onNodeWithTag("explore_category_grid").performScrollToIndex(89)
        composeRule.onNodeWithText("Genre89").assertIsDisplayed()
        assertEquals(height, categoryPanelHeight())
    }

    private fun openLongSourcePanel() {
        val sources = (1..30).map { BookSourcePart("url$it", "Source $it", if (it == 30) "Comic" else "Novel") }
        show(
            ExploreShowUiState(sourceName = "Current", isKindsLoading = false),
            options = buildExploreSourceOptions(
                sources, listOf("Novel", "Comic"), emptyList(), "All", "Recent", "None",
            ),
        )
        composeRule.onNodeWithText("Current").performClick()
    }

    private fun sourcePanelHeight() =
        composeRule.onNodeWithTag("explore_source_panel").getUnclippedBoundsInRoot().let { it.bottom - it.top }

    @Test
    fun sourcePanelShowsTenRowsAndKeepsItsHeightWhenChangingGroups() {
        openLongSourcePanel()
        val height = sourcePanelHeight()
        assertEquals(480.dp, height)
        composeRule.onNodeWithText("Source 10").assertIsDisplayed()
        composeRule.onNodeWithTag("explore_sources").performScrollToIndex(29)
        composeRule.onNodeWithText("Source 30").assertIsDisplayed()
        assertEquals(height, sourcePanelHeight())
        composeRule.onNodeWithText("Comic").performClick()
        composeRule.onNodeWithText("Source 30").assertIsDisplayed()
        composeRule.onNodeWithText("Source 29").assertDoesNotExist()
        assertEquals(height, sourcePanelHeight())
    }

    @Test
    @Config(qualifiers = "en-rUS-w360dp-h540dp-xxhdpi")
    fun shortSourcePanelLeavesSpaceBelowAndCanStillReachTheLastSource() {
        openLongSourcePanel()
        val height = sourcePanelHeight()
        assertTrue(height > 0.dp && height <= (540 - 64).dp * 0.75f)
        composeRule.onNodeWithTag("explore_sources").performScrollToIndex(29)
        composeRule.onNodeWithText("Source 30").assertIsDisplayed()
        assertEquals(height, sourcePanelHeight())
    }

    @Test
    fun sourceSearchFindsAnEntryOutsideTheSelectedGroup() {
        val first = BookSourcePart("one", "First source", "Novel")
        val second = BookSourcePart("two", "Other source", "Comic")
        val options = buildExploreSourceOptions(
            listOf(first, second), listOf("Novel", "Comic"), listOf("one"), "All", "Recent", "None",
        )
        val switches = mutableListOf<String>()
        show(
            ExploreShowUiState(sourceName = "Current", isKindsLoading = false),
            options = options,
            onSource = { switches += it.bookSourceUrl },
        )
        composeRule.onNodeWithText("Current").performClick()
        composeRule.onNodeWithText("Novel").performClick()
        composeRule.onNodeWithText("First source").assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).performTextInput("other")
        composeRule.onNodeWithText("Other source").performClick()
        composeRule.runOnIdle { assertEquals(listOf("two"), switches) }
    }

    private fun show(
        state: ExploreShowUiState,
        options: ExploreSourceOptions = ExploreSourceOptions(),
        layoutMode: ExploreShowLayoutMode = ExploreShowLayoutMode.GRID,
        onKind: (ExploreKind) -> Unit = {},
        onSource: (BookSourcePart) -> Unit = {},
        restorer: StateRestorationTester? = null,
        restoredState: () -> ExploreShowUiState? = { null },
        onLoadNext: () -> Unit = {},
    ) {
        val snapshot = NgThemeResolver.resolve(NgLegacyThemeInput(
            primaryColor = 0xFFFFF1E8.toInt(), accentColor = 0xFF008577.toInt(),
            backgroundColor = 0xFFFFF9F5.toInt(), bottomBackground = 0xFFFFF1E8.toInt(),
            errorColor = 0xFFB3261E.toInt(), isDark = false, isEInk = false,
        ))
        val sources = flowOf(options)
        val content: @Composable () -> Unit = {
            var displayed by remember { mutableStateOf(restoredState() ?: state) }
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                ExploreShowScreen(
                    state = displayed, layoutMode = layoutMode,
                    onBack = {}, onRefresh = {}, onRefreshKinds = {},
                    onSelectKind = {
                        displayed = displayed.copy(selectedKind = it).resetBooks()
                        onKind(it)
                    },
                    sourceOptions = sources, onSwitchSource = { source, _ -> onSource(source) },
                    onLayoutModeChange = {}, onSelectPage = {}, onJumpToPage = {},
                    onLoadNext = onLoadNext, onRetryContent = {}, onOpenBook = {}, onShowError = {},
                )
            }
        }
        if (restorer == null) composeRule.setContent(content) else restorer.setContent(content)
    }
}
