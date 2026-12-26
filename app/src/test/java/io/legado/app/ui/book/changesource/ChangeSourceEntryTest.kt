package io.legado.app.ui.book.changesource

import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.inspector.WindowInspector
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.view.allViews
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.BookSourceType
import io.legado.app.constant.PreferKey
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.info.BookInfoActivity
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.utils.putPrefBoolean
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.time.Duration
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
@OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35], qualifiers = "zh-rCN-w411dp-h891dp", application = InterfaceFontTestApplication::class,
    shadows = [ChangeSourceEntryTest.TestContext::class],
)
class ChangeSourceEntryTest {
    // BaseViewModel 将 Application 强转为生产 App。使用无后台服务的测试 Application。
    @Implements(BaseViewModel::class, isInAndroidSdk = false)
    class TestContext {
        @Implementation
        fun getContext(): Context = ApplicationProvider.getApplicationContext()
    }

    @get:Rule val compose = createEmptyComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val delegate = Class.forName("io.legado.app.data.AppDatabaseKt")
        .getDeclaredField("appDb\$delegate").apply { isAccessible = true }.get(null)
    private val dbValue = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
    private val previous = dbValue.get(delegate)

    private val sources = listOf(
        BookSource("https://a.test", "源甲", "搜索失效；A"),
        BookSource("https://b.test", "源乙", "B"),
        BookSource("https://audio.test", "听书", "A", BookSourceType.audio),
        BookSource("https://disabled.test", "停用", "A", enabled = false),
        BookSource("https://prefix.test", "前缀", "AB"),
    )

    @Before
    fun useIsolatedDatabase() {
        dbValue.set(delegate, Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().build())
        context.putPrefBoolean(PreferKey.autoLoadBookOtherWorks, false)
        appDb.bookSourceDao.insert(*sources.toTypedArray())
    }

    @After
    fun closeDatabase() {
        val db = appDb
        dbValue.set(delegate, previous)
        db.close()
    }

    @Test
    fun bookDetailsApplyThePreferenceOncePerDrawerAndKeepManualSelections() {
        val first = seedBook("样本一", sources[0])
        val second = seedBook("样本二", sources[1])
        AppConfig.searchGroup = "B"
        assertFalse(AppConfig.changeSourceFollowCurrentGroup)
        compose.mainClock.autoAdvance = false
        openDetails(first).use { details ->
            openDrawer()
            expectResults("源乙")
            openSettings()
            awaitText(context.getString(R.string.change_source_group_remember))
            clickText(context.getString(R.string.change_source_default_group))
            clickText(context.getString(R.string.change_source_group_follow))
            assertTrue(AppConfig.changeSourceFollowCurrentGroup)
            closeDrawer(details)

            openDrawer()
            expectResults("源甲")
            assertEquals("B", AppConfig.searchGroup)
            openSettings()
            clickText(context.getString(R.string.change_source_same_type_only))
            clickIcon(R.string.back)
            expectResults("源甲", "听书")

            clickIcon(R.string.menu)
            clickText("${context.getString(R.string.group)}(A)")
            awaitText("B")
            assertFalse(nodes().any(hasText("搜索失效")::matches))
            clickText("B")
            expectResults("源乙")
            appDb.bookSourceDao.update(sources[0].copy(bookSourceGroup = "A,C"))
            clickIcon(R.string.menu)
            clickText("${context.getString(R.string.group)}(B)")
            awaitText("C")
            clickText("B")
            expectResults("源乙")
            closeDrawer(details)

            openDrawer()
            expectResults("源甲", "听书")
            clickIcon(R.string.menu)
            clickText("${context.getString(R.string.group)}(A)")
            clickText("A")
            assertEquals("A", AppConfig.searchGroup)
            closeDrawer(details)
        }
        openDetails(second).use {
            openDrawer()
            expectResults("源乙")
            closeDrawer(it)
        }
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun chapterRefreshUsesTheManualGroupAndInvalidatesItsLateEmptyPrompt() {
        val book = seedBook("样本", sources[0])
        val args = ChangeChapterSourceDialog(book.name, book.author, 0, "章节").requireArguments()
        AppConfig.changeSourceFollowCurrentGroup = true
        AppConfig.searchGroup = "B"
        val model = ChangeChapterSourceViewModel(ApplicationProvider.getApplicationContext())
        val empty = AtomicReference<ChangeSourceRequestGuard.Request>()
        model.onEmptySearch = empty::set
        try {
            runBlocking { model.initData(args, book, true) }
            assertEquals("A", model.selectedGroup)
            assertTrue(model.selectGroup("B"))
            runBlocking { model.initData(args, book, true) }
            model.startSearch()
            await { empty.get() != null }
            val request = empty.get()
            assertEquals("B", request.filter.group)
            assertEquals(1 to "源乙", model.changeSourceProgress.value)
            assertEquals(1, model.totalSourceCount)
            assertEquals(
                setOf("源甲", "听书", "停用", "前缀"),
                sources.filter { appDb.searchBookDao.getSearchBook("${it.bookSourceUrl}/${book.name}") != null }
                    .map { it.bookSourceName }.toSet(),
            )
            assertTrue(model.isCurrent(request))
            model.selectGroup("A")
            assertFalse(model.isCurrent(request))
        } finally {
            model.stopSearch()
        }
    }

    @Test
    fun deletedCurrentSourceFallsBackToAllGroupsBeforeReadingTheCache() = runBlocking {
        val book = seedBook("样本", sources[0])
        appDb.bookSourceDao.delete(book.origin)
        AppConfig.changeSourceFollowCurrentGroup = true
        AppConfig.searchGroup = "B"
        val model = ChangeBookSourceViewModel(ApplicationProvider.getApplicationContext())
        val args = ChangeBookSourceDrawer(book.name, book.author).requireArguments()
        model.initData(args, book, false)
        assertEquals("", model.selectedGroup)
        val results = withTimeout(5_000) { model.searchDataFlow.first() }
        assertEquals(setOf("候选源乙", "候选前缀"), results.map { it.originName }.toSet())
        assertEquals("B", AppConfig.searchGroup)
    }

    // 只提供本地目录和搜索缓存，合成书源没有搜索 URL。
    private fun seedBook(name: String, current: BookSource): Book {
        val book = Book(
            bookUrl = "${current.bookSourceUrl}/$name", tocUrl = "toc", name = name, author = "作者",
            origin = current.bookSourceUrl, originName = current.bookSourceName,
            coverUrl = "android.resource://${context.packageName}/${R.drawable.ic_exchange}",
        )
        appDb.bookDao.insert(book)
        appDb.bookChapterDao.insert(BookChapter(bookUrl = book.bookUrl, url = "chapter", title = "章节"))
        sources.forEach {
            appDb.searchBookDao.insert(
                SearchBook(
                    bookUrl = "${it.bookSourceUrl}/$name", name = name, author = book.author,
                    origin = it.bookSourceUrl, originName = "候选${it.bookSourceName}",
                )
            )
        }
        return book
    }

    private fun openDetails(book: Book) = ActivityScenario.launch<BookInfoActivity>(
        Intent(context, BookInfoActivity::class.java).putExtra("bookUrl", book.bookUrl)
    )

    private fun openDrawer() = clickIcon(R.string.change_origin)

    private fun closeDrawer(details: ActivityScenario<BookInfoActivity>) {
        details.onActivity {
            it.supportFragmentManager.fragments.filterIsInstance<ChangeBookSourceDrawer>().single().dismissNow()
        }
    }

    private fun openSettings() {
        clickIcon(R.string.menu)
        clickText(context.getString(R.string.change_source_settings))
    }

    private fun expectResults(vararg expected: String) {
        expected.forEach { awaitText("候选$it") }
        sources.filter { it.bookSourceName !in expected }.forEach {
            assertFalse(nodes().any(hasText("候选${it.bookSourceName}")::matches))
        }
    }

    // 底部抽屉和两级菜单有独立窗口。只操作前台窗口，避免等待被遮挡的详情页停止重绘。
    private fun nodes() = WindowInspector.getGlobalWindowViews().last().allViews
        .filterIsInstance<ViewRootForTest>()
        .flatMap { root ->
            root.measureAndLayoutForTest()
            root.semanticsOwner.getAllSemanticsNodes(true)
        }.toList()

    private fun clickIcon(id: Int) = click(hasContentDescription(context.getString(id)))
    private fun clickText(text: String) = click(hasText(text))
    private fun awaitText(text: String) = await { nodes().any(hasText(text)::matches) }

    private fun click(matcher: SemanticsMatcher) = await {
        val node = nodes().singleOrNull(matcher::matches) ?: return@await false
        check(node.config[SemanticsActions.OnClick].action!!.invoke())
        true
    }

    private fun await(condition: () -> Boolean) {
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            compose.mainClock.advanceTimeBy(100)
            condition()
        }
    }
}
