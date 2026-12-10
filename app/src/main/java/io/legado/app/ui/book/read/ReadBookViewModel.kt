package io.legado.app.ui.book.read

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookProgress
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppWebDav
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ReaderSceneIllustrations
import io.legado.app.help.book.ReaderScenePreferences
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.getBookSource
import io.legado.app.help.book.isEpub
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isLocalModified
import io.legado.app.help.book.removeType
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.book.withChapterCachePublication
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.ImageProvider
import io.legado.app.model.BookCacheManager
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.model.SourceCallBack
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.searchContent.SearchResult
import io.legado.app.utils.DocumentUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.mapParallelSafe
import io.legado.app.utils.postEvent
import io.legado.app.utils.toStringArray
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onEmpty
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream

/**
 * 阅读界面数据处理
 */
class ReadBookViewModel(application: Application) : BaseViewModel(application) {
    val permissionDenialLiveData = MutableLiveData<Int>()
    var isInitFinish = false
    @Volatile
    internal var readingRecordBookKey: String? = null
        private set
    var searchContentQuery = ""
    var searchResultList: List<SearchResult>? = null
    var searchResultIndex: Int = 0
    private var changeSourceCoroutine: Coroutine<*>? = null
    private var catalogTitlePreparation: Job? = null

    @Synchronized
    fun prepareCatalogTitles() {
        catalogTitlePreparation?.cancel()
        val book = ReadBook.book?.copy() ?: return
        if (!AppConfig.tocUiUseReplace || !book.getUseReplaceRule()) return
        catalogTitlePreparation = viewModelScope.launch(Dispatchers.IO) {
            try {
                val rules = appDb.replaceRuleDao.findEnabledByTitleScope(book.name, book.origin)
                val replaceBook = book.toReplaceBook()
                val converter = AppConfig.chineseConverterType
                val cache = CatalogTitleCache.shared
                val count = appDb.bookChapterDao.getChapterCount(book.bookUrl)
                cache.reserve(count)
                var offset = 0
                while (offset < count) {
                    currentCoroutineContext().ensureActive()
                    if (ReadBook.book?.bookUrl != book.bookUrl || !AppConfig.tocUiUseReplace) return@launch
                    val chapters = appDb.bookChapterDao.getChapterPage(book.bookUrl, offset, 64)
                    if (chapters.isEmpty()) break
                    for (chapter in chapters) {
                        currentCoroutineContext().ensureActive()
                        cache.title(chapter, rules, true, replaceBook, converter) { titleRules ->
                            chapter.getDisplayTitle(titleRules, true, replaceBook = replaceBook)
                        }
                        yield()
                    }
                    offset += chapters.size
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("目录标题后台净化失败", e)
            }
        }
    }
    private var enterReplaceRuleResetBookUrl: String? = null
    private var enterReplaceRuleResetScheduled = false
    private var enterReplaceRuleResetDone = false

    init {
        AppConfig.detectClickArea()
    }

    fun initReadBookConfig(intent: Intent) {
        val bookUrl = intent.getStringExtra("bookUrl")
        val book = when {
            bookUrl.isNullOrEmpty() -> appDb.bookDao.lastReadBook
            else -> appDb.bookDao.getBook(bookUrl)
        } ?: return
        ReadBook.upReadBookConfig(book, reloadContent = false)
    }

    /**
     * 初始化
     */
    fun initData(intent: Intent, onBookBound: ((String) -> Unit)? = null, success: (() -> Unit)? = null) {
        execute {
            ReadBook.inBookshelf = intent.getBooleanExtra("inBookshelf", true)
            ReadBook.chapterChanged = intent.getBooleanExtra("chapterChanged", false)
            val bookUrl = intent.getStringExtra("bookUrl")
            val book = when {
                bookUrl.isNullOrEmpty() -> appDb.bookDao.lastReadBook
                else -> appDb.bookDao.getBook(bookUrl)
            } ?: ReadBook.book
            val index = intent.getIntExtra("index", -1)
            val chapterPos = intent.getIntExtra("chapterPos", -1)
            val bookmarkTime = intent.getLongExtra("bookmarkTime", -1L)
            val bookmark = book?.takeIf { bookmarkTime >= 0 }?.let {
                appDb.bookmarkDao.getByBook(it.name, it.author).firstOrNull { mark -> mark.time == bookmarkTime }
            }
            val hasExplicitPosition = bookmark != null || (index >= 0 && chapterPos >= 0)
            when {
                book != null -> initBook(book, hasExplicitPosition, onBookBound)
                else -> {
                    ReadBook.upMsg(context.getString(R.string.no_book))
                    AppLog.put("未找到书籍\nbookUrl:$bookUrl")
                }
            }
            if (bookmark != null) {
                ReadBook.saveCurrentBookProgress()
                ReadBook.openBookmark(bookmark)
            } else if (index >= 0 && chapterPos >= 0) { //从书签打开的正文，有进度传递
                ReadBook.saveCurrentBookProgress() //启用恢复进度提示
                openChapter(index, chapterPos)
            }
        }.onSuccess {
            success?.invoke()
        }.onError {
            val msg = "初始化数据失败\n${it.localizedMessage}"
            ReadBook.upMsg(msg)
            AppLog.put(msg, it)
        }.onFinally {
            ReadBook.saveRead()
        }
    }

    private suspend fun initBook(book: Book, hasExplicitPosition: Boolean, onBookBound: ((String) -> Unit)?) {
        readingRecordBookKey = book.bookUrl
        val startup = if (book.isEpub) io.legado.app.ui.book.read.epub.EpubStartupTiming("book-init") else null
        val isSameBook = ReadBook.book?.bookUrl == book.bookUrl
        if (isSameBook) {
            ReadBook.upData(book)
        } else {
            ReadBook.resetData(book)
        }
        if (!applyBookReadConfig(book, reloadContent = isSameBook)) return
        startup?.mark("reader-bound")
        prepareReplaceRuleResetOnEnter(book)
        isInitFinish = true
        if (onBookBound != null) withContext(Dispatchers.Main) { onBookBound(book.bookUrl) }
        if (!book.isLocal && book.tocUrl.isEmpty() && !loadBookInfo(book)) {
            return
        }
        if (book.isLocal && !checkLocalBookFileExist(book)) {
            return
        }
        startup?.mark("file-check-ready")
        if ((ReadBook.chapterSize == 0 || book.isLocalModified()) && !loadChapterListAwait(book)) {
            return
        }
        startup?.mark("chapter-list-ready")
        prepareCatalogTitles()
        ReadBook.upMsg(null)
        if (!isSameBook) {
            ReadBook.loadContent(resetPageOffset = true) {
                ReadBook.bookSource?.let {
                    SourceCallBack.callBackBook(SourceCallBack.START_READ, it, book, ReadBook.curTextChapter?.chapter)
                }
            }
        } else {
            ReadBook.loadOrUpContent {
                ReadBook.bookSource?.let {
                    SourceCallBack.callBackBook(SourceCallBack.START_READ, it, book, ReadBook.curTextChapter?.chapter)
                }
            }
        }
        if (ReadBook.chapterChanged || hasExplicitPosition) {
            // 显式定位（含同章书签）优先于入场自动同步。
            ReadBook.chapterChanged = false
        } else if (!(isSameBook && BaseReadAloudService.isRun) && ReadBook.inBookshelf) {
            if (AppConfig.syncBookProgressPlus) {
                ReadBook.syncProgress({ progress -> ReadBook.callBack?.sureNewProgress(progress) })
            } else {
                syncBookProgress(book)
            }
        }
        if (!book.isLocal && ReadBook.bookSource == null) {
            autoChangeSource(book.name, book.author)
            return
        }
    }

    private fun prepareReplaceRuleResetOnEnter(book: Book) {
        enterReplaceRuleResetBookUrl = if (book.getUseReplaceRule()) book.bookUrl else null
        enterReplaceRuleResetScheduled = false
        enterReplaceRuleResetDone = false
    }

    fun resetReplaceRuleStateAfterResume() {
        if (BaseReadAloudService.isRun) {
            AppLog.putDebug("替换净化调试: 朗读运行中跳过进入阅读页重置")
            return
        }
        scheduleReplaceRuleStateReset("onResume", force = true)
    }

    private fun scheduleReplaceRuleStateReset(reason: String, force: Boolean) {
        val book = ReadBook.book ?: return
        if (enterReplaceRuleResetBookUrl != book.bookUrl) {
            prepareReplaceRuleResetOnEnter(book)
        }
        if (!book.getUseReplaceRule()) return
        if (enterReplaceRuleResetScheduled) return
        if (enterReplaceRuleResetDone && !force) return
        if (force) {
            enterReplaceRuleResetDone = false
        }
        enterReplaceRuleResetScheduled = true
        AppLog.putDebug(
            "替换净化调试: 进入阅读页重置已调度\n" +
                    "书籍: ${book.name}\n" +
                    "书源: ${book.origin}\n" +
                    "章节: ${ReadBook.curTextChapter?.title}\n" +
                    "触发: $reason"
        )
        executeReplaceRuleRefresh {
            val curBook = ReadBook.book ?: return@executeReplaceRuleRefresh
            enterReplaceRuleResetScheduled = false
            if (enterReplaceRuleResetBookUrl != curBook.bookUrl || !curBook.getUseReplaceRule()) {
                AppLog.putDebug(
                    "替换净化调试: 进入阅读页重置已取消\n" +
                            "书籍: ${curBook.name}\n" +
                            "书源: ${curBook.origin}\n" +
                            "触发: $reason"
                )
                return@executeReplaceRuleRefresh
            }
            enterReplaceRuleResetDone = true
            AppLog.putDebug(
                "替换净化调试: 进入阅读页执行重置\n" +
                        "书籍: ${curBook.name}\n" +
                        "书源: ${curBook.origin}\n" +
                        "章节: ${ReadBook.curTextChapter?.title}\n" +
                        "触发: $reason"
            )
            replaceRuleChangedAwait(curBook.bookUrl)
        }
    }

    private fun checkLocalBookFileExist(book: Book): Boolean {
        try {
            LocalBook.getBookInputStream(book).use { }
            return true
        } catch (e: Throwable) {
            ReadBook.upMsg("打开本地书籍出错: ${e.localizedMessage}")
            if (e is SecurityException || e is FileNotFoundException) {
                permissionDenialLiveData.postValue(0)
            }
            return false
        }
    }

    /**
     * 加载详情页
     */
    private suspend fun loadBookInfo(book: Book): Boolean {
        val source = ReadBook.bookSource ?: return true
        try {
            WebBook.getBookInfoAwait(source, book, canReName = false)
            return true
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            ReadBook.upMsg("详情页出错: ${e.localizedMessage}")
            return false
        }
    }

    /**
     * 加载目录
     */
    fun loadChapterList(book: Book, complete: ((Boolean) -> Unit)? = null) {
        execute {
            val success = loadChapterListAwait(book)
            if (success) {
                ReadBook.upMsg(null)
            }
            success
        }.onSuccess {
            complete?.invoke(it)
        }.onError {
            complete?.invoke(false)
        }
    }

    private suspend fun loadChapterListAwait(book: Book): Boolean {
        if (book.isLocal) {
            kotlin.runCatching {
                LocalBook.getChapterList(book).let {
                    appDb.bookChapterDao.delByBook(book.bookUrl)
                    appDb.bookChapterDao.insert(*it.toTypedArray())
                    appDb.bookDao.update(book)
                    ReadBook.onChapterListUpdated(book)
                    prepareCatalogTitles()
                }
                return true
            }.onFailure {
                when (it) {
                    is SecurityException, is FileNotFoundException -> {
                        permissionDenialLiveData.postValue(1)
                    }

                    else -> {
                        AppLog.put("LoadTocError:${it.localizedMessage}", it)
                        ReadBook.upMsg("LoadTocError:${it.localizedMessage}")
                    }
                }
                return false
            }
        } else {
            ReadBook.bookSource?.let {
                val oldBook = book.copy()
                WebBook.getChapterListAwait(it, book, true)
                    .onSuccess { cList ->
                        if (oldBook.bookUrl == book.bookUrl) {
                            appDb.bookDao.update(book)
                        } else {
                            appDb.bookDao.replace(oldBook, book)
                            BookHelp.updateCacheFolder(oldBook, book)
                        }
                        appDb.bookChapterDao.delByBook(oldBook.bookUrl)
                        appDb.bookChapterDao.insert(*cList.toTypedArray())
                        ReadBook.onChapterListUpdated(book)
                        prepareCatalogTitles()
                        return true
                    }.onFailure {
                        currentCoroutineContext().ensureActive()
                        ReadBook.upMsg(context.getString(R.string.error_load_toc))
                        return false
                    }
            }
        }
        return true
    }

    /**
     * 同步进度
     */
    fun syncBookProgress(
        book: Book,
        alertSync: ((progress: BookProgress) -> Unit)? = null
    ) {
        if (!AppConfig.syncBookProgress) return
        val syncToken = ReadBook.captureProgressSync(book) ?: return
        execute {
            AppWebDav.getBookProgress(book)
        }.onError {
            AppLog.put("拉取阅读进度失败《${book.name}》\n${it.localizedMessage}", it)
        }.onSuccess { progress ->
            if (!AppConfig.syncBookProgress || !ReadBook.isProgressSyncCurrent(syncToken)) return@onSuccess
            progress ?: return@onSuccess
            if (progress.durChapterIndex == book.durChapterIndex && progress.durChapterPos == book.durChapterPos) {
                return@onSuccess
            }
            if (progress.durChapterIndex < book.durChapterIndex ||
                (progress.durChapterIndex == book.durChapterIndex
                        && progress.durChapterPos < book.durChapterPos)
            ) {
                alertSync?.invoke(progress)
            } else if (progress.durChapterIndex < book.simulatedTotalChapterNum()) {
                ReadBook.setProgress(progress)
                AppLog.put("自动同步阅读进度成功《${book.name}》 ${progress.durChapterTitle}")
                context.toastOnUi("已同步最新阅读进度")
            }
        }
    }

    /**
     * 换源
     */
    fun changeTo(book: Book, toc: List<BookChapter>) {
        changeSourceCoroutine?.cancel()
        changeSourceCoroutine = execute {
            ReadBook.upMsg(context.getString(R.string.loading))
            val previous = ReadBook.book
            previous?.migrateTo(book, toc)
            previous?.let { ReaderSceneIllustrations.inherit(it.bookUrl, book.bookUrl, toc) }
            book.removeType(BookType.updateError)
            ReadBook.book?.delete()
            appDb.bookDao.insert(book)
            appDb.bookChapterDao.insert(*toc.toTypedArray())
            previous?.let { ReaderScenePreferences.inherit(it, book) }
            ReadBook.resetData(book)
            if (!applyBookReadConfig(book, reloadContent = false)) return@execute
            prepareCatalogTitles()
            ReadBook.upMsg(null)
            ReadBook.loadContent(resetPageOffset = true)
        }.onError {
            AppLog.put("换源失败\n$it", it, true)
            ReadBook.upMsg(null)
        }.onFinally {
            postEvent(EventBus.SOURCE_CHANGED, book.bookUrl)
        }
    }

    private suspend fun applyBookReadConfig(book: Book, reloadContent: Boolean): Boolean =
        withContext(Dispatchers.Main.immediate) {
            if (ReadBook.book !== book) return@withContext false
            ReadBook.upReadBookConfig(book, reloadContent)
            true
        }

    /**
     * 自动换源
     */
    private fun autoChangeSource(name: String, author: String) {
        if (!AppConfig.autoChangeSource) return
        execute {
            val sources = appDb.bookSourceDao.allTextEnabledPart
            flow {
                for (source in sources) {
                    source.getBookSource()?.let {
                        emit(it)
                    }
                }
            }.onStart {
                ReadBook.upMsg(context.getString(R.string.source_auto_changing))
            }.mapParallelSafe(AppConfig.threadCount) { source ->
                val book = WebBook.preciseSearchAwait(source, name, author).getOrThrow()
                if (book.tocUrl.isEmpty()) {
                    WebBook.getBookInfoAwait(source, book)
                }
                val toc = WebBook.getChapterListAwait(source, book).getOrThrow()
                val chapter = toc.getOrElse(book.durChapterIndex) {
                    toc.last()
                }
                val nextChapter = toc.getOrElse(chapter.index) {
                    toc.first()
                }
                WebBook.getContentAwait(
                    bookSource = source,
                    book = book,
                    bookChapter = chapter,
                    nextChapterUrl = nextChapter.url
                )
                book to toc
            }.take(1).onEach { (book, toc) ->
                changeTo(book, toc)
            }.onEmpty {
                throw NoStackTraceException("没有合适书源")
            }.onCompletion {
                ReadBook.upMsg(null)
            }.catch {
                AppLog.put("自动换源失败\n${it.localizedMessage}", it)
                context.toastOnUi("自动换源失败\n${it.localizedMessage}")
            }.collect()
        }
    }

    fun openChapter(index: Int, durChapterPos: Int = 0, success: (() -> Unit)? = null) {
        ReadBook.openChapter(index, durChapterPos, success = success)
    }

    fun removeFromBookshelf(success: (() -> Unit)?) {
        val book = ReadBook.book
        Coroutine.async {
            book?.delete()
        }.onSuccess {
            success?.invoke()
        }
    }

    fun upBookSource(success: (() -> Unit)?) {
        execute {
            ReadBook.book?.let { book ->
                ReadBook.bookSource = appDb.bookSourceDao.getBookSource(book.origin)
            }
        }.onSuccess {
            success?.invoke()
        }
    }

    fun refreshContentDur(book: Book) {
        execute {
            appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
                ?.let { chapter ->
                    BookHelp.delContent(book, chapter)
                    ReadBook.loadContent(ReadBook.durChapterIndex, resetPageOffset = false)
                }
        }
    }

    fun refreshContentAfter(book: Book) {
        execute {
            appDb.bookChapterDao.getChapterList(
                book.bookUrl,
                ReadBook.durChapterIndex,
                book.totalChapterNum
            ).forEach { chapter ->
                BookHelp.delContent(book, chapter)
            }
            ReadBook.loadContent(false)
        }
    }

    fun refreshContentAll(book: Book) {
        execute {
            BookCacheManager.clear(book)
            ReadBook.loadContent(false)
        }
    }

    /**
     * 保存内容
     */
    fun saveContent(book: Book, content: String) {
        val chapterIndex = ReadBook.durChapterIndex
        val generation = ReadBook.captureLoadGeneration(book.bookUrl) ?: return
        val chapterUrl = ReadBook.curTextChapter?.chapter
            ?.takeIf { it.bookUrl == book.bookUrl && it.index == chapterIndex }
            ?.url
        execute {
            val saved = withChapterCachePublication(book.bookUrl) {
                val chapter = if (chapterUrl != null) {
                    appDb.bookChapterDao.getChapterByUrl(book.bookUrl, chapterUrl)
                } else if (ReadBook.isLoadCurrent(book.bookUrl, generation)) {
                    // A loading/error page may have no TextChapter; only trust its unchanged epoch.
                    appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex)
                } else null
                if (chapter == null) return@withChapterCachePublication false
                BookHelp.saveText(book, chapter, content)
                true
            }
            if (saved && ReadBook.book?.bookUrl == book.bookUrl) {
                ReadBook.loadContent(ReadBook.durChapterIndex, resetPageOffset = false)
            }
        }
    }

    /**
     * 反转内容
     */
    fun reverseContent(book: Book) {
        val chapterIndex = ReadBook.durChapterIndex
        val generation = ReadBook.captureLoadGeneration(book.bookUrl) ?: return
        val chapterUrl = ReadBook.curTextChapter?.chapter
            ?.takeIf { it.bookUrl == book.bookUrl && it.index == chapterIndex }
            ?.url
        execute {
            val saved = withChapterCachePublication(book.bookUrl) {
                val chapter = if (chapterUrl != null) {
                    appDb.bookChapterDao.getChapterByUrl(book.bookUrl, chapterUrl)
                } else if (ReadBook.isLoadCurrent(book.bookUrl, generation)) {
                    appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex)
                } else null
                if (chapter == null) return@withChapterCachePublication false
                val content = BookHelp.getContent(book, chapter)
                    ?: return@withChapterCachePublication false
                val stringBuilder = StringBuilder()
                content.toStringArray().forEach {
                    stringBuilder.insert(0, it)
                }
                BookHelp.saveText(book, chapter, stringBuilder.toString())
                true
            }
            if (saved && ReadBook.book?.bookUrl == book.bookUrl) {
                ReadBook.loadContent(ReadBook.durChapterIndex, resetPageOffset = false)
            }
        }
    }

    /**
     * 内容搜索跳转
     */
    fun searchResultPositions(
        textChapter: TextChapter,
        searchResult: SearchResult
    ): Array<Int> {
        // calculate search result's pageIndex
        val pages = textChapter.pages
        val content = textChapter.getContent()
        var queryLength = searchContentQuery.length

        var index: Int
        if (searchResult.isRegex) {
            val regex = Regex(searchContentQuery)
            val matches = regex.findAll(content)
            val match = matches.elementAtOrNull(searchResult.resultCountWithinChapter)
            queryLength = match?.value?.length ?: 0
            index = match?.range?.first ?: -1
        } else {
            var count = 0
            index = content.indexOf(searchContentQuery)
            while (index >= 0 && count != searchResult.resultCountWithinChapter) {
                index = content.indexOf(searchContentQuery, index + queryLength)
                count += 1
            }
        }
        val contentPosition = index
        if (contentPosition < 0 || queryLength <= 0 || pages.isEmpty()) {
            return arrayOf(0, 0, 0, 0, 0, queryLength, -1)
        }
        var pageIndex = 0
        var length = pages[pageIndex].text.length
        while (length < contentPosition && pageIndex + 1 < pages.size) {
            pageIndex += 1
            length += pages[pageIndex].text.length
        }

        // calculate search result's lineIndex
        val currentPage = pages[pageIndex]
        val curTextLines = currentPage.lines
        var lineIndex = 0
        var curLine = curTextLines[lineIndex]
        length = length - currentPage.text.length + curLine.text.length
        if (curLine.isParagraphEnd) length++
        while (length <= contentPosition && lineIndex + 1 < curTextLines.size) {
            lineIndex += 1
            curLine = curTextLines[lineIndex]
            length += curLine.text.length
            if (curLine.isParagraphEnd) length++
        }

        // charIndex
        val currentLine = currentPage.lines[lineIndex]
        var curLineLength = currentLine.text.length
        if (currentLine.isParagraphEnd) curLineLength++
        length -= curLineLength

        val charIndex = contentPosition - length
        var addLine = 0
        var charIndex2 = 0
        // change line
        if ((charIndex + queryLength) > curLineLength) {
            addLine = 1
            charIndex2 = charIndex + queryLength - curLineLength - 1
        }
        // changePage
        if ((lineIndex + addLine + 1) > currentPage.lines.size) {
            addLine = -1
            charIndex2 = charIndex + queryLength - curLineLength - 1
        }
        // Keep the exact shared match as well as native geometry. Another layout must
        // not interpret a native page number as a position or search the text again.
        return arrayOf(pageIndex, lineIndex, charIndex, addLine, charIndex2, queryLength, contentPosition)
    }

    /**
     * 刷新图片
     */
    fun refreshImage(src: String) {
        execute {
            ReadBook.book?.let { book ->
                val vFile = BookHelp.getImage(book, src)
                ImageProvider.bitmapLruCache.remove(vFile.absolutePath)
                vFile.delete()
            }
        }.onFinally {
            ReadBook.loadContent(false)
        }
    }

    /**
     * 保存图片
     */
    fun saveImage(src: String?, uri: Uri) {
        src ?: return
        val book = ReadBook.book ?: return
        execute {
            val image = BookHelp.getImage(book, src).takeIf { it.isFile }
                ?: ImageProvider.cacheImage(book, src, book.getBookSource())
            FileInputStream(image).use { input ->
                if (uri.isContentScheme()) {
                    DocumentFile.fromTreeUri(context, uri)?.let { doc ->
                        val imageDoc = DocumentUtils.createFileIfNotExist(doc, image.name)!!
                        context.contentResolver.openOutputStream(imageDoc.uri)!!.use { output ->
                            input.copyTo(output)
                        }
                    }
                } else {
                    val dir = File(uri.path ?: uri.toString())
                    val file = FileUtils.createFileIfNotExist(dir, image.name)
                    FileOutputStream(file).use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }.onError {
            AppLog.put("保存图片出错\n${it.localizedMessage}", it)
            context.toastOnUi("保存图片出错\n${it.localizedMessage}")
        }
    }

    /**
     * 替换规则变化
     */
    fun replaceRuleChanged(expectedBookUrl: String? = null) {
        executeReplaceRuleRefresh {
            replaceRuleChangedAwait(expectedBookUrl)
        }
    }

    private fun executeReplaceRuleRefresh(block: suspend () -> Unit) {
        val callback = ReadBook.callBack
        callback?.beginReplaceRuleRenderBatch()
        execute {
            try {
                block()
            } finally {
                callback?.endReplaceRuleRenderBatch()
            }
        }
    }

    private suspend fun replaceRuleChangedAwait(expectedBookUrl: String? = null) {
        val book = ReadBook.book ?: return
        val bookUrl = expectedBookUrl ?: book.bookUrl
        if (book.bookUrl != bookUrl) return
        val useReplaceRule = book.getUseReplaceRule()
        val contentProcessor = ContentProcessor.get(book.name, book.origin)
        contentProcessor.upReplaceRules()
        if (useReplaceRule) {
            try {
                book.setUseReplaceRule(false)
                if (ReadBook.book?.bookUrl != bookUrl) return
                ReadBook.reloadContentForReplaceRuleChangedAwait(resetPageOffset = false)
            } finally {
                book.setUseReplaceRule(true)
            }
        }
        if (ReadBook.book?.bookUrl != bookUrl) return
        ReadBook.reloadContentForReplaceRuleChangedAwait(resetPageOffset = false)
        prepareCatalogTitles()
    }

    fun setSourceEnabled(enabled: Boolean) {
        val bookSource = ReadBook.bookSource ?: return
        bookSource.enabled = enabled
        execute {
            appDb.bookSourceDao.update(bookSource)
        }
    }

    override fun onCleared() {
        super.onCleared()
        if (BaseReadAloudService.isRun && !BaseReadAloudService.isPlay()) {
            ReadAloud.stop(context)
        }
    }

}
