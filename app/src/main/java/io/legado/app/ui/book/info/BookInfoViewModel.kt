package io.legado.app.ui.book.info

import android.app.Application
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.SystemClock
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.script.rhino.runScriptWithContext
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.exception.NoBooksDirException
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.ReaderSceneIllustrations
import io.legado.app.help.book.ReaderScenePreferences
import io.legado.app.help.book.addType
import io.legado.app.help.book.getExportFileName
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isNotShelf
import io.legado.app.help.book.publishOnlineChaptersLocked
import io.legado.app.help.book.isSameNameAuthor
import io.legado.app.help.book.isWebFile
import io.legado.app.help.book.removeType
import io.legado.app.help.book.updateTo
import io.legado.app.help.book.withChapterCachePublication
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.source.SourceInteractionBlockedException
import io.legado.app.help.source.SourceInteractionPolicy
import io.legado.app.model.AudioPlay
import io.legado.app.model.BookCacheManager
import io.legado.app.model.BookCover
import io.legado.app.model.ReadBook
import io.legado.app.model.ReadManga
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.model.SourceCallBack
import io.legado.app.ui.login.SourceLoginJsExtensions
import io.legado.app.utils.ArchiveUtils
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.UrlUtil
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefLong
import io.legado.app.utils.postEvent
import io.legado.app.utils.putPrefLong
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

internal const val EXTRA_BOOK_INFO_SEARCH_RESULT = "book_info_search_result"

class BookInfoViewModel(application: Application) : BaseViewModel(application) {
    private val mutableBookInfo = MutableLiveData<BookInfoSnapshot?>()
    internal val bookInfo: LiveData<BookInfoSnapshot?> = mutableBookInfo
    val otherWorksData = MutableLiveData<OtherWorksState>(OtherWorksState.Idle)
    val otherWorksLoadingData = MutableLiveData(false)
    val bookshelfChanged = MutableLiveData<Unit>()
    val webFiles = mutableListOf<WebFile>()
    private class BookRequest(
        val scope: CoroutineScope,
        @Volatile var inBookshelf: Boolean = false,
        @Volatile var hasCustomBtn: Boolean = false,
        @Volatile var bookSource: BookSource? = null,
    ) {
        val loadedChapters = BookInfoLoadedChapters()
        @Volatile var onlineLoadVersion = 0L
        var onlineLoad: Coroutine<*>? = null
    }

    private suspend fun <T> withRequestChapterPublication(
        request: BookRequest,
        bookUrl: String,
        block: () -> T,
    ): T = request.loadedChapters.withPublication { withChapterCachePublication(bookUrl, block) }

    private fun newBookRequest(previous: BookRequest? = null): BookRequest {
        val job = SupervisorJob(viewModelScope.coroutineContext[Job])
        return BookRequest(
            scope = CoroutineScope(viewModelScope.coroutineContext + job),
            inBookshelf = previous?.inBookshelf ?: false,
            hasCustomBtn = previous?.hasCustomBtn ?: false,
            bookSource = previous?.bookSource,
        )
    }

    private val bookRequests = BookInfoRequestGate(newBookRequest()) { update ->
        viewModelScope.launch(Dispatchers.Main.immediate) { update() }
    }

    private fun beginBookRequest(keepBook: Boolean = false): BookRequest {
        val previous = bookRequests.current
        val request = newBookRequest(previous.takeIf { keepBook })
        bookRequests.begin(request)
        previous.scope.cancel()
        return request
    }

    var inBookshelf: Boolean
        get() = bookRequests.current.inBookshelf
        set(value) { bookRequests.current.inBookshelf = value }
    var hasCustomBtn: Boolean
        get() = bookRequests.current.hasCustomBtn
        set(value) { bookRequests.current.hasCustomBtn = value }
    var bookSource: BookSource?
        get() = bookRequests.current.bookSource
        set(value) { bookRequests.current.bookSource = value }
    private var changeSourceCoroutine: Coroutine<*>? = null
    private var otherWorksBookKey: String? = null
    private var otherWorksCacheCoroutine: Coroutine<*>? = null
    private var otherWorksSearchCoroutine: Coroutine<*>? = null
    private var otherWorksSearchKey: String? = null
    private var otherWorksSearchInBackground = false
    private var lastManualOtherWorksSearchAt = 0L
    private var otherWorksAutoLoadPrepared = false
    private val otherWorksPrefs = application.defaultSharedPreferences
    private val mutableOtherWorksPreferences =
        MutableLiveData(BookInfoOtherWorksPreferences.read(otherWorksPrefs))
    internal val otherWorksPreferences: LiveData<BookInfoOtherWorksPreferences> =
        mutableOtherWorksPreferences
    private val otherWorksPreferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key != null && key != BookInfoLayoutStore.KEY && key != PreferKey.autoLoadBookOtherWorks) {
            return@OnSharedPreferenceChangeListener
        }
        val preferences = BookInfoOtherWorksPreferences.read(prefs)
        if (preferences == mutableOtherWorksPreferences.value) return@OnSharedPreferenceChangeListener

        if (!preferences.allowsSearch(background = true)) otherWorksAutoLoadPrepared = false
        if (!preferences.displayed) {
            otherWorksBookKey = null
            cancelOtherWorksCacheLoad()
            cancelOtherWorksSearch()
            otherWorksData.value = OtherWorksState.Idle
        } else if (!preferences.autoLoad && otherWorksSearchInBackground) {
            cancelOtherWorksSearch()
        }
        mutableOtherWorksPreferences.value = preferences
    }
    private val bookshelf: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val waitDialogData = MutableLiveData<Boolean>()
    val actionLive = MutableLiveData<String>()

    init {
        otherWorksPrefs.registerOnSharedPreferenceChangeListener(otherWorksPreferenceListener)
        execute {
            appDb.bookDao.flowAll()
                .catch {
                    AppLog.put("书籍详情页获取书架数据失败\n${it.localizedMessage}", it)
                }.collect { books ->
                    val keys = arrayListOf<String>()
                    books.filterNot { it.isNotShelf }
                        .forEach {
                            keys.add("${it.name}-${it.author}")
                            keys.add(it.name)
                            keys.add(it.bookUrl)
                        }
                    bookshelf.clear()
                    bookshelf.addAll(keys)
                    bookshelfChanged.postValue(Unit)
                }
        }.onError {
            AppLog.put("加载书架数据失败", it)
        }
    }

    override fun onCleared() {
        otherWorksPrefs.unregisterOnSharedPreferenceChangeListener(otherWorksPreferenceListener)
        super.onCleared()
    }

    private data class ResolvedBook(
        val book: Book,
        val inBookshelf: Boolean,
        val source: BookSource?,
    )

    // 优先使用选中的书源。只有原来在架的书换源后才按书名和作者找回来。
    private fun findVisitedBook(url: String, name: String, author: String, wasOnShelf: Boolean): Book? =
        appDb.bookDao.getBook(url) ?: if (wasOnShelf) appDb.bookDao.getBook(name, author) else null

    internal fun initData(intent: Intent, visit: BookInfoVisit? = null) {
        val request = beginBookRequest()
        // 解析目标期间不能再对上一页的书执行阅读、入架或换源操作。
        mutableBookInfo.value = null
        otherWorksBookKey = null
        cancelOtherWorksCacheLoad()
        cancelOtherWorksSearch()
        otherWorksData.value = OtherWorksState.Idle
        lastManualOtherWorksSearchAt = 0L
        execute(request.scope) {
            val name = visit?.name ?: intent.getStringExtra("name").orEmpty()
            val author = visit?.author ?: intent.getStringExtra("author").orEmpty()
            val bookUrl = visit?.bookUrl ?: intent.getStringExtra("bookUrl").orEmpty()
            val selection = IntentCompat.getParcelableExtra(intent, EXTRA_BOOK_INFO_SEARCH_RESULT, SearchBook::class.java)
                ?.takeIf { visit == null || it.bookUrl == bookUrl }
            val saved = when {
                visit != null -> findVisitedBook(bookUrl, name, author, visit.wasOnShelf)
                selection != null -> appDb.bookDao.getBook(selection.bookUrl)?.takeIf {
                    it.isSameNameAuthor(selection) && selection.sameBookTypeLocal(it.type)
                }
                else -> appDb.bookDao.getBook(name, author)
                    ?: bookUrl.takeIf(String::isNotBlank)?.let { appDb.bookDao.getBook(it) }
            }
            val book = saved
                ?: selection?.toBook()
                ?: bookUrl.takeIf(String::isNotBlank)?.let { appDb.searchBookDao.getSearchBook(it)?.toBook() }
                ?: visit?.let {
                    // 进程重建时搜索缓存可能已过期，仍按原书源重新加载。
                    Book(
                        bookUrl = bookUrl, name = name, author = author,
                        origin = it.origin, originName = it.originName, type = it.type,
                    )
                }
                ?: appDb.searchBookDao.getFirstByNameAuthor(name, author)?.toBook()
                ?: throw NoStackTraceException("未找到书籍")
            val source = if (book.isLocal) null else appDb.bookSourceDao.getBookSource(book.origin)
            ResolvedBook(book, saved != null && !saved.isNotShelf, source)
        }.onSuccess {
            showResolvedBook(request, it)
        }.onError {
            if (!bookRequests.isCurrent(request)) return@onError
            AppLog.put(it.localizedMessage, it)
            context.toastOnUi(it.localizedMessage)
        }
    }

    fun upBook() {
        val current = getBook(false) ?: return
        val request = bookRequests.current
        execute(request.scope) {
            val latest = findVisitedBook(current.bookUrl, current.name, current.author, request.inBookshelf)
            latest?.let { book ->
                val source = if (book.isLocal) null else appDb.bookSourceDao.getBookSource(book.origin)
                ResolvedBook(book, request.inBookshelf, source)
            }
        }.onSuccess {
            it?.let { resolved -> showResolvedBook(request, resolved, updateShelf = false) }
        }
    }

    private fun showResolvedBook(request: BookRequest, resolved: ResolvedBook, updateShelf: Boolean = true) {
        if (!bookRequests.isCurrent(request)) return
        val book = resolved.book
        if (updateShelf) request.inBookshelf = resolved.inBookshelf
        request.bookSource = resolved.source
        request.hasCustomBtn = resolved.source?.customButton ?: false
        if (bookInfo.value?.book?.bookUrl != book.bookUrl) {
            webFiles.clear()
        }
        updateDisplayedBook(book)
        upCoverByRule(book, request)
        if (book.tocUrl.isEmpty() && !book.isLocal) {
            loadBookInfoForRequest(book, true, request.inBookshelf, request.scope, request)
        } else {
            val version = request.onlineLoadVersion
            execute(request.scope) {
                appDb.bookChapterDao.getChapterList(book.bookUrl)
            }.onSuccess { chapterList ->
                val displayed = getBook(false) ?: return@onSuccess
                if (!bookRequests.isCurrent(request) || request.onlineLoadVersion != version ||
                    displayed.bookUrl != book.bookUrl || displayed.origin != book.origin
                ) return@onSuccess
                if (chapterList.isNotEmpty()) {
                    request.loadedChapters.record(displayed.bookUrl, chapterList)
                    mutableBookInfo.value = BookInfoSnapshot(displayed, chapterList)
                } else {
                    loadChapterForRequest(displayed, true, request.scope, true, request)
                }
            }
        }
    }

    private fun upCoverByRule(book: Book, request: BookRequest) {
        execute(request.scope) {
            if (book.coverUrl.isNullOrBlank() && book.customCoverUrl.isNullOrBlank()) {
                BookCover.searchCover(book)
            } else null
        }.onSuccess { coverUrl ->
            if (!bookRequests.isCurrent(request) || getBook(false) !== book) return@onSuccess
            if (!coverUrl.isNullOrBlank()) {
                val updated = book.copyForBookInfo().apply { customCoverUrl = coverUrl }
                updateDisplayedBook(updated)
                if (request.inBookshelf) {
                    saveBook(updated)
                }
            }
        }
    }

    fun prepareOtherWorks(book: Book) {
        val preferences = BookInfoOtherWorksPreferences.read(otherWorksPrefs)
        if (!preferences.displayed) return
        val key = "${book.name}\n${book.author}\n${book.origin}"
        val bookChanged = otherWorksBookKey != key
        if (bookChanged) {
            cancelOtherWorksCacheLoad()
            cancelOtherWorksSearch()
            otherWorksBookKey = key
            otherWorksAutoLoadPrepared = false
            otherWorksData.value = OtherWorksState.Idle
        }
        if (bookChanged || (preferences.autoLoad && !otherWorksAutoLoadPrepared)) {
            loadCachedOtherWorks(book, preferences.autoLoad)
        }
    }

    private fun cancelOtherWorksCacheLoad() {
        otherWorksCacheCoroutine?.cancel()
        otherWorksCacheCoroutine = null
    }

    private fun cancelOtherWorksSearch() {
        otherWorksSearchCoroutine?.cancel()
        otherWorksSearchCoroutine = null
        otherWorksSearchKey = null
        otherWorksSearchInBackground = false
        otherWorksLoadingData.value = false
    }

    private fun allowsOtherWorksSearch(background: Boolean): Boolean =
        BookInfoOtherWorksPreferences.read(otherWorksPrefs).allowsSearch(background)

    private fun loadCachedOtherWorks(book: Book, autoLoad: Boolean) {
        if (book.isLocal) return
        val source = bookSource ?: return
        val author = normalizeAuthor(book.author)
        if (author.isBlank()) return
        otherWorksAutoLoadPrepared = autoLoad
        cancelOtherWorksCacheLoad()
        val bookKey = "${book.name}\n${book.author}\n${book.origin}"
        val requestKey = otherWorksRequestKey(source, author)
        var cacheLoad: Coroutine<CachedOtherWorks>? = null
        cacheLoad = execute {
            val cached = filterOtherWorks(
                book,
                appDb.searchBookDao.getByOriginAuthor(source.bookSourceUrl, author),
            )
            CachedOtherWorks(
                items = cached,
                isFresh = maxOf(
                    cached.maxOfOrNull(SearchBook::time) ?: 0L,
                    context.getPrefLong(otherWorksLastCheckKey(requestKey)),
                ).let { newest ->
                    newest > 0L &&
                        System.currentTimeMillis() - newest <= OTHER_WORKS_CACHE_TTL
                },
            )
        }.onSuccess {
            if (otherWorksBookKey != bookKey || otherWorksCacheCoroutine !== cacheLoad) {
                return@onSuccess
            }
            if (it.items.isNotEmpty()) {
                otherWorksData.value = OtherWorksState.Success(it.items)
            }
            if (autoLoad && !it.isFresh) {
                searchOtherWorks(
                    book = book,
                    source = source,
                    author = author,
                    requestKey = requestKey,
                    background = true,
                )
            }
        }.onError {
            AppLog.put("加载作者其它作品缓存失败\n${it.localizedMessage}", it)
            if (otherWorksBookKey != bookKey || otherWorksCacheCoroutine !== cacheLoad) {
                return@onError
            }
            if (autoLoad) {
                searchOtherWorks(
                    book = book,
                    source = source,
                    author = author,
                    requestKey = requestKey,
                    background = true,
                )
            }
        }.onFinally {
            if (otherWorksCacheCoroutine === cacheLoad) otherWorksCacheCoroutine = null
        }
        otherWorksCacheCoroutine = cacheLoad
    }

    fun searchOtherWorks() {
        if (!allowsOtherWorksSearch(background = false)) return
        if (otherWorksSearchCoroutine?.isActive == true && !otherWorksSearchInBackground) {
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastManualOtherWorksSearchAt < OTHER_WORKS_REFRESH_DEBOUNCE) {
            return
        }
        lastManualOtherWorksSearchAt = now
        val book = getBook(false) ?: return
        val source = bookSource ?: let {
            otherWorksData.value = OtherWorksState.Error(context.getString(R.string.error_no_source))
            return
        }
        val author = normalizeAuthor(book.author)
        if (author.isBlank()) {
            otherWorksData.value = OtherWorksState.Empty
            return
        }
        searchOtherWorks(
            book = book,
            source = source,
            author = author,
            requestKey = otherWorksRequestKey(source, author),
            background = false,
        )
    }

    private fun searchOtherWorks(
        book: Book,
        source: BookSource,
        author: String,
        requestKey: String,
        background: Boolean,
    ) {
        if (!allowsOtherWorksSearch(background)) return
        if (background && otherWorksSearchCoroutine?.isActive == true) {
            if (!otherWorksSearchInBackground || otherWorksSearchKey == requestKey) {
                return
            }
        }
        otherWorksSearchCoroutine?.cancel()
        otherWorksSearchKey = requestKey
        otherWorksSearchInBackground = background
        if (!background) {
            otherWorksData.value = OtherWorksState.Loading
        }
        otherWorksLoadingData.value = true
        val blockDialogs = background ||
            context.getPrefBoolean(PreferKey.searchBlockSourceDialogs)
        val bookKey = "${book.name}\n${book.author}\n${book.origin}"
        var coroutine: Coroutine<List<SearchBook>>? = null
        coroutine = execute(context = IO + SourceInteractionPolicy(blockDialogs)) {
            if (!allowsOtherWorksSearch(background)) return@execute emptyList()
            val checkedAt = System.currentTimeMillis()
            val items = try {
                WebBook.searchBookAwait(
                    bookSource = source,
                    key = author,
                    page = 1,
                    filter = { _, itemAuthor, _ ->
                        normalizeAuthor(itemAuthor) == author
                    },
                )
            } catch (error: SourceInteractionBlockedException) {
                currentCoroutineContext().ensureActive()
                AppLog.putDebug("${source.bookSourceName}\n${error.localizedMessage}")
                emptyList()
            } catch (error: Throwable) {
                currentCoroutineContext().ensureActive()
                if (!background) throw error
                AppLog.putDebug(
                    "后台加载作者其它作品失败\n${source.bookSourceName}\n${error.localizedMessage}",
                )
                emptyList()
            } finally {
                currentCoroutineContext().ensureActive()
                if (allowsOtherWorksSearch(background)) {
                    context.putPrefLong(otherWorksLastCheckKey(requestKey), checkedAt)
                }
            }
            val filteredItems = filterOtherWorks(book, items.onEach { it.releaseHtmlData() })
            if (filteredItems.isNotEmpty()) {
                appDb.searchBookDao.insert(*filteredItems.toTypedArray())
            }
            filteredItems
        }.onSuccess { items ->
            if (otherWorksBookKey != bookKey || otherWorksSearchCoroutine !== coroutine ||
                !allowsOtherWorksSearch(background)
            ) {
                return@onSuccess
            }
            if (background) {
                if (items.isNotEmpty()) {
                    otherWorksData.value = OtherWorksState.Success(items)
                }
            } else {
                otherWorksData.value =
                    if (items.isEmpty()) {
                        OtherWorksState.Empty
                    } else {
                        OtherWorksState.Success(items)
                    }
            }
        }.onError { error ->
            AppLog.put("搜索作者其它作品失败\n${error.localizedMessage}", error)
            if (!background && otherWorksBookKey == bookKey && otherWorksSearchCoroutine === coroutine &&
                allowsOtherWorksSearch(background = false)
            ) {
                otherWorksData.value = OtherWorksState.Error(error.localizedMessage ?: error.javaClass.simpleName)
            }
        }.onFinally {
            if (otherWorksSearchCoroutine === coroutine) {
                otherWorksSearchCoroutine = null
                otherWorksSearchKey = null
                otherWorksSearchInBackground = false
                otherWorksLoadingData.value = false
            }
        }
        otherWorksSearchCoroutine = coroutine
    }

    fun isInBookShelf(book: SearchBook): Boolean {
        val name = book.name
        val author = book.author
        val bookUrl = book.bookUrl
        val key = if (author.isNotBlank()) "$name-$author" else name
        return bookshelf.contains(key) || bookshelf.contains(bookUrl)
    }

    private fun filterOtherWorks(book: Book, books: List<SearchBook>): List<SearchBook> {
        val author = normalizeAuthor(book.author)
        val currentName = book.name.trim()
        return books.filter {
            normalizeAuthor(it.author) == author && it.name.trim() != currentName
        }.distinctBy {
            it.bookUrl.ifBlank { "${it.name}-${it.author}-${it.origin}" }
        }
    }

    private fun normalizeAuthor(author: String): String {
        return author.replace(AppPattern.authorRegex, "").trim()
    }

    private fun otherWorksRequestKey(source: BookSource, author: String): String {
        return "${source.bookSourceUrl}\n$author"
    }

    private fun otherWorksLastCheckKey(requestKey: String): String {
        return PreferKey.bookOtherWorksLastCheckPrefix + MD5Utils.md5Encode16(requestKey)
    }

    fun refreshBook(book: Book) {
        val request = bookRequests.current
        loadBookInfoForRequest(book, false, true, request.scope, request, refresh = true)
    }

    fun loadBookInfo(
        book: Book,
        canReName: Boolean = true,
        runPreUpdateJs: Boolean = true,
        scope: CoroutineScope = bookRequests.current.scope
    ) {
        loadBookInfoForRequest(book, canReName, runPreUpdateJs, scope, bookRequests.current)
    }

    private fun loadBookInfoForRequest(
        book: Book,
        canReName: Boolean,
        runPreUpdateJs: Boolean,
        scope: CoroutineScope,
        request: BookRequest,
        refresh: Boolean = false,
    ) {
        if (!bookRequests.isCurrent(request)) return
        if (book.isLocal) {
            val updated = book.copyForBookInfo()
            if (refresh) updated.tocUrl = ""
            execute(scope) {
                LocalBook.upBookInfo(updated)
            }.onSuccess {
                if (!bookRequests.isCurrent(request)) return@onSuccess
                updateDisplayedBook(updated)
                loadChapterForRequest(updated, true, scope, false, request)
            }.onError {
                if (!bookRequests.isCurrent(request)) return@onError
                finishFailedBookLoad()
                AppLog.put("刷新书籍<${book.name}>失败", it)
                context.toastOnUi(R.string.error_get_book_info)
            }
        } else {
            loadOnlineBook(
                book, runPreUpdateJs, scope, isFromBookInfo = true, request = request,
                loadDetails = true, canReName = canReName, refreshSourceName = refresh,
            )
        }
    }

    fun loadChapter(
        book: Book,
        runPreUpdateJs: Boolean = true,
        scope: CoroutineScope = bookRequests.current.scope,
        isFromBookInfo: Boolean = false
    ) {
        loadChapterForRequest(book, runPreUpdateJs, scope, isFromBookInfo, bookRequests.current)
    }

    private fun loadChapterForRequest(
        book: Book,
        runPreUpdateJs: Boolean,
        scope: CoroutineScope,
        isFromBookInfo: Boolean,
        request: BookRequest,
    ) {
        if (!bookRequests.isCurrent(request)) return
        if (!book.isLocal) {
            loadOnlineBook(book, runPreUpdateJs, scope, isFromBookInfo, request)
            return
        }
        val requestBookUrl = book.bookUrl
        val requestReverseToc = book.getReverseToc()
        execute(scope) {
            val chapters = LocalBook.getChapterList(book)
            withRequestChapterPublication(request, requestBookUrl) {
                if (!bookRequests.isCurrent(request)) return@withRequestChapterPublication
                val latest = appDb.bookDao.getBook(requestBookUrl)
                if (latest != null && latest.getReverseToc() != requestReverseToc) {
                    val currentChapters = appDb.bookChapterDao.getChapterList(latest.bookUrl)
                    request.loadedChapters.record(latest.bookUrl, currentChapters)
                    bookRequests.publish(request) {
                        mutableBookInfo.value = BookInfoSnapshot(latest, currentChapters)
                    }
                    return@withRequestChapterPublication
                }
                if (!bookRequests.isCurrent(request)) return@withRequestChapterPublication
                request.loadedChapters.record(book.bookUrl, chapters)
                appDb.bookDao.update(book)
                appDb.bookChapterDao.delByBook(book.bookUrl)
                appDb.bookChapterDao.insert(*chapters.toTypedArray())
                ReadBook.onChapterListUpdated(book)
                bookRequests.publish(request) {
                    mutableBookInfo.value = BookInfoSnapshot(book, chapters)
                }
            }
        }.onError {
            if (!bookRequests.isCurrent(request)) return@onError
            context.toastOnUi("LoadTocError:${it.localizedMessage}")
        }
    }

    private data class OnlineBookContent(
        val snapshot: BookInfoSnapshot,
        val files: List<WebFile>? = null,
    )

    private fun loadOnlineBook(
        book: Book,
        runPreUpdateJs: Boolean,
        scope: CoroutineScope,
        isFromBookInfo: Boolean,
        request: BookRequest,
        loadDetails: Boolean = false,
        canReName: Boolean = false,
        refreshSourceName: Boolean = false,
    ) {
        val version = ++request.onlineLoadVersion
        request.onlineLoad?.cancel()
        fun isCurrentLoad() =
            bookRequests.isCurrent(request) && request.onlineLoadVersion == version

        val source = request.bookSource ?: run {
            finishFailedBookLoad()
            context.toastOnUi(R.string.error_no_source)
            return
        }
        val oldBook = book.copy(readConfig = book.readConfig?.copy())
        val draft = book.copyForBookInfo()
        if (refreshSourceName) draft.originName = source.bookSourceName
        val hasConfirmedChapters = currentChapterList(book)?.isNotEmpty() == true
        var errorMessage = if (loadDetails) R.string.error_get_book_info else R.string.error_get_chapter_list
        request.onlineLoad = executeLazy(scope) {
            val storedBefore = appDb.bookDao.getBook(oldBook.bookUrl)
            val updated = if (loadDetails) WebBook.getBookInfoAwait(source, draft, canReName) else draft
            // A search result can resolve to a book already on the shelf once its metadata is loaded.
            val shelfMatch = if (loadDetails && !request.inBookshelf) {
                appDb.bookDao.getBook(updated.name, updated.author)
                    ?.takeIf { !it.isNotShelf && it.origin == updated.origin }
                    ?.also { it.updateTo(updated) }
            } else null
            val files = if (loadDetails && updated.isWebFile) getWebFiles(updated, source) else null
            val chapters = if (files == null) {
                errorMessage = R.string.error_get_chapter_list
                WebBook.getChapterListAwait(
                    source, updated, runPreUpdateJs, isFromBookInfo,
                    // Start from the current effective type for a TOC-only refresh.
                    resetTypeFromSource = !loadDetails && !hasConfirmedChapters,
                ).getOrThrow()
            } else emptyList()
            val loadContext = currentCoroutineContext()
            request.loadedChapters.withPublication {
                val result = withChapterCachePublication(oldBook.bookUrl) {
                    if (!isCurrentLoad()) return@withChapterCachePublication null
                    val latest = appDb.bookDao.getBook(oldBook.bookUrl)
                    val baseline = shelfMatch ?: oldBook
                    if (latest != null && (
                            latest.getReverseToc() != baseline.getReverseToc() ||
                                latest.readConfig?.customBookType != baseline.readConfig?.customBookType
                        )
                    ) {
                        val currentChapters = appDb.bookChapterDao.getChapterList(latest.bookUrl)
                        return@withChapterCachePublication OnlineBookContent(BookInfoSnapshot(latest, currentChapters))
                    }
                    if (storedBefore != null && latest != null) {
                        updated.keepBookInfoEdits(storedBefore, latest)
                    }
                    getBook(false)?.let { updated.keepBookInfoEdits(oldBook, it) }
                    val inBookshelf = request.inBookshelf || shelfMatch != null
                    if (inBookshelf || latest != null) {
                        if (!inBookshelf && latest?.isNotShelf == true) updated.addType(BookType.notShelf)
                        if (files == null) {
                            updated.removeType(BookType.updateError)
                            val changed = publishOnlineChaptersLocked(
                                oldBook, updated, chapters, allowInsert = latest == null
                            ) {
                                loadContext.ensureActive()
                                if (!isCurrentLoad()) throw CancellationException()
                            }
                            if (!changed) ReadBook.onChapterListUpdated(updated)
                        } else {
                            updated.save()
                        }
                        request.inBookshelf = inBookshelf
                    }
                    OnlineBookContent(BookInfoSnapshot(updated, chapters), files)
                } ?: return@withPublication
                val snapshot = result.snapshot
                // Actions such as adding to the shelf take the same lock and must see the whole result.
                withContext(Dispatchers.Main.immediate) {
                    if (!isCurrentLoad()) return@withContext
                    request.loadedChapters.record(snapshot.book.bookUrl, snapshot.chapters.orEmpty())
                    if (result.files != null) {
                        webFiles.clear()
                        webFiles.addAll(result.files)
                        snapshot.book.latestChapterTitle = "已下载"
                    } else if (!snapshot.book.isWebFile) {
                        webFiles.clear()
                    }
                    mutableBookInfo.value = snapshot
                }
            }
        }.onError {
            if (!isCurrentLoad()) return@onError
            finishFailedBookLoad()
            AppLog.put("${context.getString(errorMessage)}\n${it.localizedMessage}", it)
            context.toastOnUi(errorMessage)
        }.onFinally {
            if (isCurrentLoad()) request.onlineLoad = null
        }.apply { start() }
    }

    private fun finishFailedBookLoad() {
        bookInfo.value?.let {
            mutableBookInfo.value = it.copy(chapters = it.chapters.orEmpty())
        }
    }


    fun loadGroup(groupId: Long, success: ((groupNames: String?) -> Unit)) {
        execute {
            appDb.bookGroupDao.getGroupNames(groupId).joinToString(",")
        }.onSuccess {
            success.invoke(it)
        }
    }

    private fun loadWebFile(book: Book, request: BookRequest) {
        execute(request.scope) {
            getWebFiles(book, request.bookSource)
        }.onError {
            if (!bookRequests.isCurrent(request)) return@onError
            context.toastOnUi("LoadWebFileError\n${it.localizedMessage}")
        }.onSuccess {
            if (!bookRequests.isCurrent(request)) return@onSuccess
            webFiles.clear()
            webFiles.addAll(it)
            book.latestChapterTitle = "已下载"
            mutableBookInfo.value = BookInfoSnapshot(book, emptyList())
        }
    }

    private suspend fun getWebFiles(book: Book, source: BookSource?): List<WebFile> {
        val coroutineContext = currentCoroutineContext()
        val fileNameNoExtension = if (book.author.isBlank()) book.name
        else "${book.name} 作者：${book.author}"
        return requireNotNull(book.downloadUrls).map { url ->
            val analyzeUrl = AnalyzeUrl(url, source = source, coroutineContext = coroutineContext)
            var fileName = UrlUtil.getFileName(analyzeUrl) ?: fileNameNoExtension
            analyzeUrl.type?.let { suffix -> fileName += ".$suffix" }
            WebFile(url, fileName)
        }
    }

    /* 导入或者下载在线文件 */
    fun <T> importOrDownloadWebFile(webFile: WebFile, success: ((T) -> Unit)?) {
        val request = bookRequests.current
        val source = request.bookSource ?: return
        val previousBook = getBook(false) ?: return
        execute {
            waitDialogData.postValue(true)
            if (webFile.isSupported) {
                val book = LocalBook.importFileOnLine(
                    webFile.url,
                    previousBook.getExportFileName(webFile.suffix),
                    source
                )
                changeToLocalBook(book, previousBook, request)
            } else {
                LocalBook.saveBookFile(
                    webFile.url,
                    previousBook.getExportFileName(webFile.suffix),
                    source
                )
            }
        }.onSuccess {
            if (!bookRequests.isCurrent(request)) return@onSuccess
            @Suppress("unchecked_cast")
            success?.invoke(it as T)
        }.onError {
            if (!bookRequests.isCurrent(request)) return@onError
            when (it) {
                is NoBooksDirException -> actionLive.postValue("selectBooksDir")
                else -> {
                    AppLog.put("ImportWebFileError\n${it.localizedMessage}", it)
                    context.toastOnUi("ImportWebFileError\n${it.localizedMessage}")
                    webFiles.remove(webFile)
                }
            }
        }.onFinally {
            waitDialogData.postValue(false)
        }
    }

    fun getArchiveFilesName(archiveFileUri: Uri, onSuccess: (List<String>) -> Unit) {
        execute {
            ArchiveUtils.getArchiveFilesName(archiveFileUri) {
                AppPattern.bookFileRegex.matches(it)
            }
        }.onError {
            AppLog.put("getArchiveEntriesName Error:\n${it.localizedMessage}", it)
            context.toastOnUi("getArchiveEntriesName Error:\n${it.localizedMessage}")
        }.onSuccess {
            onSuccess.invoke(it)
        }
    }

    fun importArchiveBook(
        archiveFileUri: Uri,
        archiveEntryName: String,
        success: ((Book) -> Unit)? = null
    ) {
        val request = bookRequests.current
        val previousBook = getBook(false) ?: return
        execute {
            val suffix = archiveEntryName.substringAfterLast(".")
            LocalBook.importArchiveFile(
                archiveFileUri,
                previousBook.getExportFileName(suffix)
            ) {
                it.contains(archiveEntryName)
            }.first()
        }.onSuccess {
            val book = changeToLocalBook(it, previousBook, request)
            if (bookRequests.isCurrent(request)) success?.invoke(book)
        }.onError {
            AppLog.put("importArchiveBook Error:\n${it.localizedMessage}", it)
            if (bookRequests.isCurrent(request)) {
                context.toastOnUi("importArchiveBook Error:\n${it.localizedMessage}")
            }
        }
    }

    fun changeTo(source: BookSource, book: Book, toc: List<BookChapter>) {
        changeSourceCoroutine?.cancel()
        val request = beginBookRequest(keepBook = true)
        val previousBook = getBook(false)
        changeSourceCoroutine = execute {
            if (!bookRequests.isCurrent(request)) return@execute
            request.bookSource = source
            request.hasCustomBtn = source.customButton
            previousBook?.migrateTo(book, toc)
            if (book.isWebFile) {
                loadWebFile(book, request)
            }
            previousBook?.let {
                ReaderSceneIllustrations.inherit(it.bookUrl, book.bookUrl, toc)
                ReaderScenePreferences.inherit(it, book)
            }
            if (request.inBookshelf) {
                book.removeType(BookType.updateError)
                previousBook?.delete()
                appDb.bookDao.insert(book)
                appDb.bookChapterDao.insert(*toc.toTypedArray())
            }
            request.loadedChapters.record(book.bookUrl, toc)
            bookRequests.publish(request) {
                mutableBookInfo.value = BookInfoSnapshot(book, toc)
            }
        }.onFinally {
            postEvent(EventBus.SOURCE_CHANGED, book.bookUrl)
        }
    }

    fun topBook() {
        val request = bookRequests.current
        val bookUrl = getBook(false)?.bookUrl ?: return
        execute {
            withRequestChapterPublication(request, bookUrl) {
                if (!bookRequests.isCurrent(request)) return@withRequestChapterPublication
                val book = getBook(false) ?: return@withRequestChapterPublication
                val minOrder = appDb.bookDao.minOrder
                book.order = minOrder - 1
                book.durChapterTime = System.currentTimeMillis()
                appDb.bookDao.update(book)
            }
        }
    }

    fun saveBook(book: Book?, success: ((Book) -> Unit)? = null) {
        book ?: return
        val request = bookRequests.current
        val displayed = bookInfo.value
        val savesDisplayedBook = book === displayed?.book
        execute {
            withRequestChapterPublication(request, book.bookUrl) {
                if (!bookRequests.isCurrent(request)) return@withRequestChapterPublication null
                // The load may finish while this action is waiting to save the displayed book.
                val current = if (savesDisplayedBook) getBook(false) ?: book else book
                if (current !== book && displayed != null) {
                    current.keepBookInfoEdits(displayed.initialBook, book)
                }
                if (!request.inBookshelf && book.isNotShelf) current.addType(BookType.notShelf)
                if (current.order == 0) {
                    current.order = appDb.bookDao.minOrder - 1
                }
                appDb.bookDao.getBook(current.name, current.author)?.let {
                    current.durChapterIndex = it.durChapterIndex
                    current.durChapterPos = it.durChapterPos
                    current.durChapterTitle = it.durChapterTitle
                }
                current.save()
                if (ReadBook.book?.isSameNameAuthor(current) == true) {
                    ReadBook.book = current
                } else if (AudioPlay.book?.isSameNameAuthor(current) == true) {
                    AudioPlay.book = current
                }
                current
            }
        }.onSuccess { saved ->
            if (saved != null && bookRequests.isCurrent(request)) {
                if (savesDisplayedBook && saved !== book && getBook(false) === saved) {
                    updateDisplayedBook(saved.copyForBookInfo())
                }
                success?.invoke(if (savesDisplayedBook) getBook(false) ?: saved else saved)
            }
        }
    }

    fun currentChapterList(book: Book? = getBook(false)): List<BookChapter>? {
        book ?: return null
        val snapshot = bookInfo.value ?: return null
        if (snapshot.book.origin != book.origin || snapshot.book.bookUrl != book.bookUrl) return null
        return chaptersForBook(book.bookUrl, snapshot.chapters)
    }

    internal fun updateDisplayedBook(book: Book) {
        mutableBookInfo.value = BookInfoSnapshot(book, currentChapterList(book))
    }

    fun saveChapterList(success: (() -> Unit)?) {
        val request = bookRequests.current
        val bookUrl = getBook(false)?.bookUrl ?: return
        execute {
            withRequestChapterPublication(request, bookUrl) {
                if (!bookRequests.isCurrent(request)) return@withRequestChapterPublication false
                val chapters = currentChapterList() ?: return@withRequestChapterPublication false
                appDb.bookChapterDao.insert(*chapters.toTypedArray())
                true
            }
        }.onSuccess { saved ->
            if (saved && bookRequests.isCurrent(request)) success?.invoke()
        }
    }

    fun addToBookshelf(success: (() -> Unit)?) { //点击书架按钮或在加分组时触发
        val request = bookRequests.current
        val requestBookUrl = getBook(false)?.bookUrl ?: return
        val source = request.bookSource
        execute {
            if (!bookRequests.isCurrent(request)) return@execute
            withRequestChapterPublication(request, requestBookUrl) {
                if (!bookRequests.isCurrent(request)) return@withRequestChapterPublication
                val book = getBook(false) ?: return@withRequestChapterPublication
                val displayedChapters = currentChapterList(book)
                book.removeType(BookType.notShelf)
                if (book.order == 0) {
                    book.order = appDb.bookDao.minOrder - 1
                }
                appDb.bookDao.getBook(book.name, book.author)?.let {
                    book.durChapterIndex = it.durChapterIndex
                    book.durChapterPos = it.durChapterPos
                    book.durChapterTitle = it.durChapterTitle
                }
                if (ReadBook.book?.isSameNameAuthor(book) == true) {
                    ReadBook.book = book
                } else if (AudioPlay.book?.isSameNameAuthor(book) == true) {
                    AudioPlay.book = book
                }
                book.save()
                SourceCallBack.callBackBook(SourceCallBack.ADD_BOOK_SHELF, source, book)
                request.loadedChapters.forBook(book.bookUrl, displayedChapters)?.let {
                    appDb.bookChapterDao.insert(*it.toTypedArray())
                }
                request.inBookshelf = true
            }
        }.onSuccess {
            if (bookRequests.isCurrent(request)) success?.invoke()
        }
    }

    fun getBook(toastNull: Boolean = true): Book? {
        val book = bookInfo.value?.book
        if (toastNull && book == null) {
            context.toastOnUi("book is null")
        }
        return book
    }

    fun delBook(deleteOriginal: Boolean = false, success: (() -> Unit)? = null) {
        val request = bookRequests.current
        val bookUrl = getBook(false)?.bookUrl ?: return
        execute {
            withRequestChapterPublication(request, bookUrl) {
                if (!bookRequests.isCurrent(request)) return@withRequestChapterPublication
                val book = getBook(false) ?: return@withRequestChapterPublication
                book.delete()
                request.inBookshelf = false
                if (book.isLocal) {
                    LocalBook.deleteBook(book, deleteOriginal)
                }
            }
        }.onSuccess {
            if (bookRequests.isCurrent(request)) success?.invoke()
        }
    }

    fun clearCache(book: Book) {
        execute {
            BookCacheManager.clear(book)
            if (ReadBook.book?.bookUrl == book.bookUrl) {
                ReadBook.clearTextChapter()
            }
            if (ReadManga.book?.bookUrl == book.bookUrl) {
                ReadManga.clearMangaChapter()
            }
        }.onSuccess {
            context.toastOnUi(R.string.clear_cache_success)
        }.onError {
            context.toastOnUi("清理缓存出错\n${it.localizedMessage}")
        }
    }

    fun upEditBook() {
        val request = bookRequests.current
        getBook(false)?.let {
            appDb.bookDao.getBook(it.bookUrl)?.let { book ->
                request.onlineLoadVersion++
                request.onlineLoad?.cancel()
                request.onlineLoad = null
                bookRequests.publish(request) { updateDisplayedBook(book) }
            }
        }
    }

    private fun changeToLocalBook(localBook: Book, previousBook: Book, request: BookRequest): Book {
        return LocalBook.mergeBook(localBook, previousBook).let {
            request.inBookshelf = true
            bookRequests.publish(request) {
                updateDisplayedBook(it)
            }
            loadChapterForRequest(it, true, request.scope, false, request)
            it
        }
    }

    fun onButtonClick(activity: AppCompatActivity, name: String, click: String) {
        val source = bookSource ?: return
        val book = getBook(false) ?: return
        execute {
            val java = SourceLoginJsExtensions(activity, source)
            runScriptWithContext {
                source.evalJS(click) {
                    put("result", null)
                    put("java", java)
                    put("book", book)
                }
            }
        }.onError {
            AppLog.put("${source.bookSourceName}: ${it.localizedMessage}", it)
            context.toastOnUi("$name click error\n${it.localizedMessage}")
        }
    }

    private data class CachedOtherWorks(
        val items: List<SearchBook>,
        val isFresh: Boolean,
    )

    data class WebFile(
        val url: String,
        val name: String,
    ) {

        override fun toString(): String {
            return name
        }

        // 后缀
        val suffix: String = UrlUtil.getSuffix(name)

        // txt epub umd pdf等文件
        val isSupported: Boolean = AppPattern.bookFileRegex.matches(name)

        // 压缩包形式的txt epub umd pdf文件
        val isSupportDecompress: Boolean = AppPattern.archiveFileRegex.matches(name)

    }

    sealed class OtherWorksState {
        object Idle : OtherWorksState()
        object Loading : OtherWorksState()
        object Empty : OtherWorksState()
        data class Success(val books: List<SearchBook>) : OtherWorksState()
        data class Error(val message: String) : OtherWorksState()
    }

    private companion object {
        const val OTHER_WORKS_CACHE_TTL = 24 * 60 * 60 * 1000L
        const val OTHER_WORKS_REFRESH_DEBOUNCE = 700L
    }

}
