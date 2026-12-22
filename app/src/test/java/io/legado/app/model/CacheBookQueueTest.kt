package io.legado.app.model

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.os.ResultReceiver
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.sun.net.httpserver.HttpServer
import io.legado.app.App
import io.legado.app.R
import io.legado.app.constant.BookType
import io.legado.app.constant.IntentAction
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.TocRule
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.BookHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.service.CacheBookService
import io.legado.app.ui.main.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import splitties.init.appCtx
import splitties.init.injectAsAppCtx
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
@Config(sdk = [35], application = CacheBookQueueApplication::class, manifest = Config.NONE)
class CacheBookQueueTest {
    private val source = BookSource(bookSourceUrl = "https://queue.invalid")
    private val book = Book(bookUrl = "queue-test", name = "缓存测试", origin = source.bookSourceUrl)
    private val chapter = BookChapter(bookUrl = book.bookUrl, index = 0, title = "第一章", url = "chapter-0")
    private lateinit var model: CacheBook.CacheBookModel
    private var originalCountWords = false
    private var originalThreadCount = 0
    private val delegate = Class.forName("io.legado.app.data.AppDatabaseKt")
        .getDeclaredField("appDb\$delegate").apply { isAccessible = true }.get(null)
    private val databaseValue = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
    private val previousDatabase = databaseValue.get(delegate)
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(appCtx, AppDatabase::class.java)
            .allowMainThreadQueries().build()
        databaseValue.set(delegate, database)
        originalCountWords = AppConfig.tocCountWords
        originalThreadCount = AppConfig.threadCount
        AppConfig.tocCountWords = false
        appDb.bookDao.insert(book)
        appDb.bookChapterDao.insert(chapter)
        model = CacheBook.getOrCreate(source, book)
    }

    @After
    fun tearDown() {
        CacheBook.close()
        databaseValue.set(delegate, previousDatabase)
        database.close()
        File(BookHelp.cachePath, book.getFolderName()).deleteRecursively()
        AppConfig.tocCountWords = originalCountWords
        AppConfig.threadCount = originalThreadCount
    }

    @Test
    fun lastCachedChapterRetiresWithoutAnExtraDispatch() = runBlocking {
        BookHelp.saveText(book, chapter, "已缓存的正文")
        model.addDownload(0, 0)
        model.download(this, Dispatchers.Unconfined)
        assertFalse(CacheBook.cacheBookMap.containsKey(book.bookUrl))
        assertEquals("已缓存的正文", BookHelp.getContent(book, chapter))
    }

    @Test
    fun missingChapterAndVolumeCanFinishTheBatch() = runBlocking {
        appDb.bookChapterDao.update(chapter.copy(isVolume = true))
        model.addDownload(0, 1)
        model.download(this, Dispatchers.Unconfined)
        assertSame(model, CacheBook.cacheBookMap[book.bookUrl])
        model.download(this, Dispatchers.Unconfined)
        assertFalse(CacheBook.cacheBookMap.containsKey(book.bookUrl))
    }

    @Test
    fun emptyOrCancelledQueueDoesNotKeepServiceAlive() = runTest {
        model.addDownload(0, 0)
        model.stop()
        withTimeout(3500) { CacheBook.startProcessJob(StandardTestDispatcher(testScheduler)) }
        assertFalse(CacheBook.cacheBookMap.containsKey(book.bookUrl))
    }

    @Test
    fun retryKeepsItsBookWhenAnotherWorkerFindsTheQueueEmpty() = runTest {
        // An empty source rule yields the URL without saving a body. The cache check
        // then fails locally and suspends for the normal retry delay.
        model.addDownload(0, 0)
        val dispatcher = StandardTestDispatcher(testScheduler)
        model.download(this, dispatcher)
        runCurrent()
        assertEquals(1, CacheBook.errorDownloadMap[chapter.primaryStr()])
        assertEquals(0, model.onDownloadCount)
        assertThrows(NoStackTraceException::class.java) { CacheBook.withIdleBook(book.bookUrl) {} }
        model.download(this, dispatcher)
        assertSame(model, CacheBook.cacheBookMap[book.bookUrl])
        assertTrue(CacheBook.isRun)
        BookHelp.saveText(book, chapter, "下一次命中")
        withTimeout(3500) { CacheBook.startProcessJob(dispatcher) }
        assertFalse(CacheBook.cacheBookMap.containsKey(book.bookUrl))
        assertEquals(0, model.waitCount)
        assertTrue(CacheBook.errorDownloadMap.isEmpty())
    }

    @Test
    fun cancellingDuringRetryDoesNotResurrectTheOldRangeOnRestart() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val second = chapter.copy(index = 1, url = "chapter-1")
        appDb.bookChapterDao.insert(second)
        model.addDownload(0, 0)
        model.download(this, dispatcher)
        runCurrent()
        assertEquals(1, CacheBook.errorDownloadMap[chapter.primaryStr()])
        model.stop()
        val next = CacheBook.getOrCreate(source, book)
        BookHelp.saveText(book, second, "重新下载另一章")
        next.addDownload(1, 1)
        advanceTimeBy(1100)
        assertSame(next, CacheBook.cacheBookMap[book.bookUrl])
        assertEquals(1, next.waitCount)
        withTimeout(3500) { CacheBook.startProcessJob(dispatcher) }
        assertTrue(CacheBook.cacheBookMap.isEmpty())
        assertEquals(1, CacheBook.errorDownloadMap[chapter.primaryStr()])
    }

    @Test
    fun restartingTheSameChapterBeforeTheCancelledCallbackRunsKeepsTheNewRequest() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        model.addDownload(0, 0)
        model.download(this, dispatcher)
        assertEquals(1, model.onDownloadCount)
        model.stop()
        val next = CacheBook.getOrCreate(source, book)
        next.addDownload(0, 0)
        runCurrent()
        assertSame(next, CacheBook.cacheBookMap[book.bookUrl])
        assertEquals(1, next.waitCount)
        BookHelp.saveText(book, chapter, "第二次下载")
        withTimeout(3500) { CacheBook.startProcessJob(dispatcher) }
        assertTrue(CacheBook.cacheBookMap.isEmpty())
    }

    @Test
    fun emptyRangeDoesNotLeaveAnIdleBookInTheQueue() = runTest {
        model.addDownload(2, 1)
        withTimeout(3500) { CacheBook.startProcessJob(StandardTestDispatcher(testScheduler)) }
        assertTrue(CacheBook.cacheBookMap.isEmpty())
    }

    @Test
    fun lateTocSuccessOrFailureCannotOverwriteANewerRequest() {
        val first = model.setLoading()
        model.stop()
        val next = CacheBook.getOrCreate(source, book)
        val current = next.setLoading()
        model.finishToc(first, 0..3)
        model.finishToc(first, null)
        assertSame(next, CacheBook.cacheBookMap[book.bookUrl])
        assertTrue(next.ownsToc(current))
        assertFalse(model.isRun())
        next.finishToc(current, 1..1)
        assertEquals(1, next.waitCount)
        assertFalse(next.isLoading())
        assertFalse(next.ownsToc(current))
    }

    @Test
    fun separateRangesWaitingOnTheSameTocAreBothKept() {
        val first = model.setLoading()
        val second = model.setLoading()
        model.finishToc(first, 0..2)
        assertTrue(model.isLoading())
        assertEquals(3, model.waitCount)
        model.finishToc(second, 2..4)
        assertFalse(model.isLoading())
        assertEquals(5, model.waitCount)
    }

    @Test
    fun failedCurrentTocReleasesBookAndKeepsOtherBooksQueued() {
        val other = CacheBook.getOrCreate(source, book.copy(bookUrl = "other"))
        other.addDownload(0, 2)
        val request = model.setLoading()
        model.finishToc(request, null)
        assertFalse(CacheBook.cacheBookMap.containsKey(book.bookUrl))
        assertEquals(3, other.waitCount)
        assertTrue(other.isRun())
    }

    @Test
    fun cancellingLastBookWhileShelfUpdatesHavePausedDownloadsEndsWorker() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        model.setLoading()
        val worker = launch { CacheBook.startProcessJob(dispatcher) }
        runCurrent()
        CacheBook.setWorkingState(false)
        advanceTimeBy(1100)
        assertTrue(worker.isActive)
        model.stop()
        try {
            withTimeout(2500) { worker.join() }
            assertTrue(CacheBook.cacheBookMap.isEmpty())
        } finally {
            CacheBook.setWorkingState(true)
            worker.cancel()
        }
    }

    @Test
    fun lowerUserLimitAndThreeAttemptBudgetAreRespected() = runTest {
        AppConfig.threadCount = 1
        val dispatcher = StandardTestDispatcher(testScheduler)
        val second = chapter.copy(index = 1, url = "chapter-1")
        appDb.bookChapterDao.insert(second)
        model.addDownload(0, 1)
        val worker = launch { CacheBook.startProcessJob(dispatcher) }
        runCurrent()
        assertEquals(1, CacheBook.errorDownloadMap[chapter.primaryStr()])
        assertEquals(0, model.onDownloadCount)
        assertEquals(1, model.waitCount)
        withTimeout(12000) { worker.join() }
        assertEquals(3, CacheBook.errorDownloadMap[chapter.primaryStr()])
        assertEquals(3, CacheBook.errorDownloadMap[second.primaryStr()])
        assertTrue(CacheBook.cacheBookMap.isEmpty())
    }

    @Test
    fun foregroundReadDoesNotWaitForRetryOrLeaveDuplicateWork() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        model.addDownload(0, 0)
        model.download(this, dispatcher)
        runCurrent()
        assertEquals(1, CacheBook.errorDownloadMap[chapter.primaryStr()])
        BookHelp.saveText(book, chapter, "前台正文")
        val text = withTimeout(250) { model.downloadAwait(chapter, generation = null) }
        assertEquals("前台正文", text)
        withTimeout(3500) { CacheBook.startProcessJob(dispatcher) }
        assertEquals("前台正文", BookHelp.getContent(book, chapter))
        assertEquals(0, model.waitCount)
        assertTrue(CacheBook.errorDownloadMap.isEmpty())
        assertTrue(CacheBook.cacheBookMap.isEmpty())
    }

    @Test
    fun overlappingRetriesSurviveAnotherChaptersCompletion() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val second = chapter.copy(index = 1, url = "chapter-1")
        appDb.bookChapterDao.insert(second)
        model.addDownload(0, 1)
        model.download(this, dispatcher)
        advanceTimeBy(500)
        model.download(this, dispatcher)
        advanceTimeBy(600)
        BookHelp.saveText(book, chapter, "第一章已完成")
        model.download(this, dispatcher)
        assertTrue(model.isRun())
        assertSame(model, CacheBook.cacheBookMap[book.bookUrl])
        BookHelp.saveText(book, second, "第二章已完成")
        withTimeout(3500) { CacheBook.startProcessJob(dispatcher) }
        assertTrue(CacheBook.errorDownloadMap.isEmpty())
        assertFalse(model.isRun())
    }

    @Test
    fun cancellingTheWorkerKeepsUnfinishedWorkForItsSuccessor() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        model.addDownload(0, 0)
        val worker = launch { CacheBook.startProcessJob(dispatcher) }
        runCurrent()
        worker.cancelAndJoin()
        runCurrent()
        assertEquals(1, model.waitCount)
        assertSame(model, CacheBook.cacheBookMap[book.bookUrl])
        BookHelp.saveText(book, chapter, "已恢复")
        withTimeout(3500) { CacheBook.startProcessJob(dispatcher) }
        assertTrue(CacheBook.cacheBookMap.isEmpty())
    }

    @Test
    fun queueClaimsEachChapterOnceAndRetriesOnlyTheFailedOne() = runBlocking {
        val calls = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/body") { exchange ->
            val html = if (calls.incrementAndGet() == 1) "<p>empty</p>" else "<p id='body'>recovered</p>"
            val bytes = html.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            source.ruleContent = ContentRule(content = "id.body@text")
            source.enabledCookieJar = false
            source.header = """{"User-Agent":"QueueTest"}"""
            val first = chapter.copy(url = "http://127.0.0.1:${server.address.port}/body")
            val last = chapter.copy(index = 1, url = "chapter-1")
            appDb.bookChapterDao.insert(first, last)
            BookHelp.saveText(book, last, "already cached")
            model.addDownload(0, 1)
            withTimeout(15000) { CacheBook.startProcessJob(Dispatchers.IO) }
            assertEquals(2, calls.get())
            assertEquals("recovered", BookHelp.getContent(book, first)?.trim())
            assertEquals("already cached", BookHelp.getContent(book, last))
            assertTrue(CacheBook.cacheBookMap.isEmpty())
            assertTrue(CacheBook.errorDownloadMap.isEmpty())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun consecutiveShelfRefreshesDownloadOnlyNewChapters() {
        val previousLimit = AppConfig.preDownloadNum
        val store = ViewModelStore()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = "http://127.0.0.1:${server.address.port}"
        val refreshes = AtomicInteger()
        val downloads = List(3) { AtomicInteger() }
        server.createContext("/toc") { exchange ->
            val count = if (refreshes.incrementAndGet() == 1) 2 else 3
            val bytes = (1..count).joinToString("") {
                """<a class="entry" href="$base/body/$it">第${it}章</a>"""
            }.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/body/") { exchange ->
            val number = exchange.requestURI.path.substringAfterLast('/').toInt()
            downloads[number - 1].incrementAndGet()
            val bytes = "<p id='body'>content $number</p>".toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            AppConfig.preDownloadNum = 2
            source.enabledCookieJar = false
            source.header = """{"User-Agent":"QueueTest"}"""
            source.ruleToc = TocRule(chapterList = "class.entry", chapterName = "text", chapterUrl = "href")
            source.ruleContent = ContentRule(content = "id.body@text")
            appDb.bookSourceDao.insert(source)
            model.stop()
            appDb.bookDao.delete(book)
            book.bookUrl = "$base/book"
            book.tocUrl = "$base/toc"
            appDb.bookDao.insert(book)
            // BaseViewModel 需要 App 类型，沿用测试上下文，不启动真实应用的后台服务。
            val app = App().apply { ReflectionHelpers.setField(this, "mBase", appCtx) }
            val shelf = MainViewModel(app)
            store.put("shelf", shelf)
            val scopeJob = shelf.viewModelScope.coroutineContext.job
            for (round in 1..3) {
                shelf.upToc(listOf(book), onlyUpdateRead = false)
                // 等到本轮任务退出，防止上一轮仍在执行的下载任务顺带处理下一轮。
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
                while (scopeJob.children.any() && System.nanoTime() < deadline) {
                    shadowOf(Looper.getMainLooper()).idle()
                    Thread.sleep(10)
                }
                assertFalse("第 ${round} 轮书架任务超时", scopeJob.children.any())
                assertEquals(round, refreshes.get())
                assertFalse(shelf.isUpdate(book.bookUrl))
                val expected = if (round == 1) listOf(1, 1, 0) else listOf(1, 1, 1)
                assertEquals("第 ${round} 轮累计请求数", expected, downloads.map { it.get() })
                assertFalse("第 ${round} 轮仍有待下载章节", CacheBook.isRun)
                val chapters = appDb.bookChapterDao.getChapterList(book.bookUrl)
                assertEquals(if (round == 1) 2 else 3, chapters.size)
                chapters.forEach {
                    assertEquals("content ${it.index + 1}", BookHelp.getContent(book, it)?.trim())
                }
            }
        } finally {
            store.clear()
            server.stop(0)
            AppConfig.preDownloadNum = previousLimit
        }
    }

    @Test
    fun manualStartDistinguishesMissingSourceFromMissingAndUnsupportedBooks() {
        val skipped = mutableListOf<CacheStartResult>()
        // 阅读器还持有旧书源时，手动缓存仍须以数据库为准。
        assertNull(CacheBook.getOrCreate(book.bookUrl) { skipped.add(it) })
        assertSame(model, CacheBook.cacheBookMap[book.bookUrl])
        assertFalse(model.isRun())
        assertNull(CacheBook.getOrCreate("deleted-book") { skipped.add(it) })
        val video = book.copy(bookUrl = "video", name = "视频", type = BookType.video)
        appDb.bookDao.insert(video)
        assertNull(CacheBook.getOrCreate(video.bookUrl) { skipped.add(it) })
        appDb.bookSourceDao.insert(source)
        assertSame(model, CacheBook.getOrCreate(book.bookUrl) { skipped.add(it) })
        assertEquals(
            listOf(CacheStartResult.SOURCE_MISSING, CacheStartResult.BOOK_MISSING, CacheStartResult.UNSUPPORTED),
            skipped
        )
    }

    @Test
    fun manualStartKeepsRangeAndRemoveDoesNotRequestFeedback() {
        val application = shadowOf(appCtx as Application)
        CacheBook.startManual(appCtx, book, 2, 11)
        val start = application.nextStartedService
        assertEquals(IntentAction.start, start.action)
        assertEquals(book.bookUrl, start.getStringExtra("bookUrl"))
        assertEquals(2, start.getIntExtra("start", -1))
        assertEquals(11, start.getIntExtra("end", -1))
        assertTrue(start.hasExtra(CacheBookService.EXTRA_START_FEEDBACK))
        CacheBook.remove(appCtx, book.bookUrl)
        val cancel = application.nextStartedService
        assertEquals(IntentAction.remove, cancel.action)
        assertEquals(book.bookUrl, cancel.getStringExtra("bookUrl"))
        assertFalse(cancel.hasExtra(CacheBookService.EXTRA_START_FEEDBACK))
        CacheBook.start(appCtx, book, 0, 0)
        assertFalse(application.nextStartedService.hasExtra(CacheBookService.EXTRA_START_FEEDBACK))
    }

    @Test
    fun batchUsesOneReceiverForDownloadableBooksAndSkipsUnsupportedItems() {
        val application = shadowOf(appCtx as Application)
        val other = book.copy(bookUrl = "other", totalChapterNum = 9)
        CacheBook.startBatch(appCtx, listOf(book, book.copy(type = BookType.video), other))
        val first = application.nextStartedService
        val second = application.nextStartedService
        assertEquals(book.bookUrl, first.getStringExtra("bookUrl"))
        assertEquals(other.bookUrl, second.getStringExtra("bookUrl"))
        assertEquals(8, second.getIntExtra("end", -1))
        assertNull(application.nextStartedService)
        fun receiver(intent: Intent) = IntentCompat.getParcelableExtra(
            intent, CacheBookService.EXTRA_START_FEEDBACK, ResultReceiver::class.java
        )
        assertSame(checkNotNull(receiver(first)), receiver(second))
    }

    @Test
    fun oneMessagePerClickEvenWithInterleavedResultsAndCancelledItems() {
        val messages = mutableListOf<String>()
        fun feedback(count: Int) = CacheStartFeedback(count) { messages.add(it) }
        fun send(receiver: ResultReceiver, result: CacheStartResult) {
            receiver.send(result.ordinal, null)
            shadowOf(Looper.getMainLooper()).idle()
        }
        val mixed = feedback(3)
        val missing = feedback(2)
        send(mixed, CacheStartResult.SOURCE_MISSING)
        send(missing, CacheStartResult.SOURCE_MISSING)
        send(mixed, CacheStartResult.SUBMITTED)
        send(feedback(1), CacheStartResult.SUBMITTED)
        send(feedback(1), CacheStartResult.CANCELLED)
        assertTrue(messages.isEmpty())
        send(missing, CacheStartResult.SOURCE_MISSING)
        send(mixed, CacheStartResult.SOURCE_MISSING)
        send(feedback(1), CacheStartResult.SOURCE_MISSING)
        send(feedback(1), CacheStartResult.BOOK_MISSING)
        assertEquals(
            listOf(
                appCtx.getString(R.string.cache_all_sources_missing),
                appCtx.getString(R.string.cache_sources_skipped, 1, 2),
                appCtx.getString(R.string.cache_source_missing),
                appCtx.getString(R.string.cache_book_missing)
            ), messages
        )
        val combined = feedback(4)
        send(combined, CacheStartResult.UNSUPPORTED)
        send(combined, CacheStartResult.SOURCE_MISSING)
        send(combined, CacheStartResult.CANCELLED)
        send(combined, CacheStartResult.SUBMITTED)
        assertEquals(5, messages.size)
        assertTrue(messages.last().contains(appCtx.getString(R.string.cache_missing_source_count, 1)))
        assertTrue(messages.last().contains(appCtx.getString(R.string.cache_unsupported_count, 1)))
    }

    @Test
    fun serviceReportsMissingSourceOnceAndStillDrainsTheValidBook() {
        val valid = book.copy(bookUrl = "valid", name = "正常书", origin = "https://valid.invalid", totalChapterNum = 1)
        val cached = chapter.copy(bookUrl = valid.bookUrl)
        appDb.bookDao.insert(valid)
        appDb.bookSourceDao.insert(BookSource(bookSourceUrl = valid.origin))
        appDb.bookChapterDao.insert(cached)
        BookHelp.saveText(valid, cached, "已缓存")
        val controller = Robolectric.buildService(CacheBookService::class.java).create()
        val messages = mutableListOf<String>()
        val feedback = CacheStartFeedback(2) { messages.add(it) }
        try {
            val service = controller.get()
            listOf(book, valid).forEachIndexed { index, item ->
                val intent = Intent(appCtx, CacheBookService::class.java)
                    .setAction(IntentAction.start)
                    .putExtra("bookUrl", item.bookUrl)
                    .putExtra("start", 0).putExtra("end", 0)
                    .putExtra(CacheBookService.EXTRA_START_FEEDBACK, feedback)
                service.onStartCommand(intent, 0, index + 1)
            }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
            while ((messages.isEmpty() || shadowOf(service).stopSelfId != 2) && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(appCtx.getString(R.string.cache_sources_skipped, 1, 1)), messages)
            assertEquals(2, shadowOf(service).stopSelfId)
            assertFalse(CacheBook.cacheBookMap.containsKey(valid.bookUrl))
            assertTrue(CacheBook.errorDownloadMap.isEmpty())
            assertEquals("已缓存", BookHelp.getContent(valid, cached))
        } finally {
            controller.destroy()
            File(BookHelp.cachePath, valid.getFolderName()).deleteRecursively()
        }
    }

    @Test
    fun serviceDrainsNewBatchEvenWhenPreviousWorkerFinishedBeforeDestroy() {
        appDb.bookSourceDao.insert(source)
        book.totalChapterNum = 1
        appDb.bookDao.update(book)
        BookHelp.saveText(book, chapter, "已缓存的章节")
        val controller = Robolectric.buildService(CacheBookService::class.java).create()
        val service = controller.get()
        try {
            for (startId in 1..2) {
                val intent = Intent(appCtx, CacheBookService::class.java)
                    .setAction(IntentAction.start)
                    .putExtra("bookUrl", book.bookUrl)
                    .putExtra("start", 0)
                    .putExtra("end", 0)
                service.onStartCommand(intent, 0, startId)
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
                while (shadowOf(service).stopSelfId != startId && System.nanoTime() < deadline) {
                    shadowOf(Looper.getMainLooper()).idle()
                    Thread.sleep(10)
                }
                assertEquals(startId, shadowOf(service).stopSelfId)
                assertTrue(CacheBook.cacheBookMap.isEmpty())
            }
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun staleWorkerCannotRemoveReplacementForSameBook() = runBlocking {
        val replacement = CacheBook.CacheBookModel(source, book)
        replacement.addDownload(0, 0)
        model.download(this, Dispatchers.Unconfined)
        assertSame(replacement, CacheBook.cacheBookMap[book.bookUrl])
    }
}

class CacheBookQueueApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        injectAsAppCtx()
    }
}
