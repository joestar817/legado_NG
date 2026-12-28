package io.legado.app.ui.book.explore

import android.app.Application
import androidx.lifecycle.viewModelScope
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.help.book.isNotShelf
import io.legado.app.help.source.clearExploreKindsCache
import io.legado.app.help.source.exploreKinds
import io.legado.app.help.source.isOpenableExploreCategory
import io.legado.app.model.webBook.WebBook
import io.legado.app.ui.main.explore.ExploreInfoStore
import io.legado.app.utils.InfoMap
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.stackTraceStr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal data class ExploreShowUiState(
    val source: BookSource? = null,
    val sourceName: String = "",
    val infoMap: InfoMap? = null,
    val restoreAnchor: ExploreBookAnchor? = null,
    val kinds: List<ExploreKind> = emptyList(),
    val selectedKind: ExploreKind? = null,
    val books: List<SearchBook> = emptyList(),
    val bookPages: Map<String, Int> = emptyMap(),
    val bookshelfKeys: Set<String> = emptySet(),
    val isKindsLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isContentLoading: Boolean = false,
    val isLoadingPrevious: Boolean = false,
    val kindsError: String? = null,
    val contentError: String? = null,
    val firstLoadedPage: Int = 1,
    val lastLoadedPage: Int = 0,
    val hasMore: Boolean = true,
    val selectionRevision: Long = 0L
) {
    val displayPage: Int
        get() = lastLoadedPage.takeIf { it > 0 } ?: firstLoadedPage

    fun resetBooks() = copy(
        books = emptyList(),
        bookPages = emptyMap(),
        restoreAnchor = null,
        isContentLoading = false,
        isLoadingPrevious = false,
        contentError = null,
        firstLoadedPage = 1,
        lastLoadedPage = 0,
        hasMore = true,
        selectionRevision = selectionRevision + 1,
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
class ExploreShowViewModel(application: Application) : BaseViewModel(application) {

    private enum class Placement {
        RESET,
        APPEND,
        PREPEND
    }

    private val _uiState = MutableStateFlow(ExploreShowUiState())
    internal val uiState: StateFlow<ExploreShowUiState> = _uiState.asStateFlow()

    internal val sourceOptions by lazy { context.exploreSourceOptions() }

    private val anchors = mutableMapOf<String, ExploreBookAnchor>()
    private var kindsJob: Job? = null
    private var initialized = false
    private var contentJob: Job? = null
    private var contentRequestId = 0L
    private data class FailedPage(
        val page: Int,
        val placement: Placement,
        val kindUrl: String,
        val anchor: ExploreBookAnchor?,
    )
    private var failedPage: FailedPage? = null

    init {
        execute {
            appDb.bookDao.flowAll().mapLatest { books ->
                buildSet {
                    books.filterNot { it.isNotShelf }.forEach { book ->
                        add("${book.name}-${book.author}")
                        add(book.name)
                        add(book.bookUrl)
                    }
                }
            }.catch {
                AppLog.put("发现列表界面获取书籍数据失败\n${it.localizedMessage}", it)
            }.collect { keys ->
                _uiState.update { it.copy(bookshelfKeys = keys) }
            }
        }.onError {
            AppLog.put("加载书架数据失败", it)
        }
    }

    internal fun initData(
        sourceUrl: String?,
        sourceName: String?,
        initialExploreUrl: String?,
        initialExploreName: String?,
        restored: ExploreVisit? = null,
    ) {
        if (initialized) return
        initialized = true
        if (restored == null) {
            openSource(sourceUrl, sourceName.orEmpty(), initialExploreUrl, initialExploreName)
        } else {
            // 进程重建时可能已经切过书源。按当前访问位置恢复，只有外部直达入口沿用指定 URL。
            anchors[restored.sourceUrl] = restored.anchor
            val direct = restored.anchor.takeIf { it.kindIndex < 0 }
            openSource(restored.sourceUrl, restored.sourceName, direct?.kindUrl, direct?.kindTitle)
        }
    }

    internal fun switchSource(target: BookSourcePart, anchor: ExploreBookAnchor?) {
        val current = _uiState.value
        val url = current.source?.bookSourceUrl
        if (url == target.bookSourceUrl) return
        if (url != null && anchor != null && anchor.kindUrl == current.selectedKind?.url) {
            anchors[url] = anchor
        }
        openSource(target.bookSourceUrl, target.bookSourceName)
    }

    private fun openSource(
        url: String?,
        name: String,
        initialUrl: String? = null,
        initialName: String? = null,
    ) {
        kindsJob?.cancel()
        cancelContent()
        val previous = url?.let(anchors::get)
        _uiState.update { ExploreShowUiState(sourceName = name, bookshelfKeys = it.bookshelfKeys) }
        kindsJob = viewModelScope.launch {
            try {
                val source = withContext(IO) { url?.let { appDb.bookSourceDao.getBookSource(it) } }
                if (source == null) {
                    _uiState.update {
                        it.copy(isKindsLoading = false, kindsError = context.getString(R.string.explore_source_missing))
                    }
                    return@launch
                }
                val kinds = source.exploreKinds()
                val error = kinds.firstOrNull { it.title.startsWith("ERROR:") }?.url
                val selected = kinds.resolveExploreKind(initialUrl, initialName, previous)
                val anchor = previous?.takeIf { it.kindUrl == selected?.url }
                val info = withContext(IO) {
                    val key = source.bookSourceUrl
                    val map = ExploreInfoStore.infoMapList[key] ?: InfoMap(key).also {
                        ExploreInfoStore.infoMapList.put(key, it)
                    }
                    ensureActive()
                    if (error == null) context.recordExploreSource(key)
                    map
                }
                _uiState.update {
                    it.copy(
                        source = source, sourceName = source.bookSourceName, infoMap = info,
                        restoreAnchor = anchor,
                        kinds = kinds, selectedKind = selected, isKindsLoading = false, kindsError = error,
                    )
                }
                if (error == null && selected != null) {
                    loadPage(anchor?.page ?: 1, Placement.RESET, anchor)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ensureActive()
                _uiState.update { it.copy(isKindsLoading = false, kindsError = e.stackTraceStr) }
            }
        }
    }

    private fun cancelContent() {
        contentJob?.cancel()
        contentRequestId++
        failedPage = null
    }

    fun selectKind(kind: ExploreKind) {
        val state = _uiState.value
        if (!kind.isOpenableExploreCategory() || state.isKindsLoading || kind === state.selectedKind) return
        cancelContent()
        _uiState.update { it.copy(selectedKind = kind).resetBooks() }
        loadPage(1, Placement.RESET)
    }

    fun reloadKinds() = updateKinds(refreshContent = false)

    fun refresh() = updateKinds(refreshContent = true)

    /** 功能控件只重算分类，主动刷新才无条件重载书单。两条路径都随换源取消。 */
    private fun updateKinds(refreshContent: Boolean) {
        val source = _uiState.value.source ?: return
        if (_uiState.value.isRefreshing) return
        kindsJob?.cancel()
        kindsJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRefreshing = refreshContent,
                    isKindsLoading = true,
                    kindsError = null,
                    contentError = if (refreshContent) null else it.contentError,
                )
            }
            try {
                source.clearExploreKindsCache()
                val kinds = source.exploreKinds()
                ensureActive()
                val error = kinds.firstOrNull { it.title.startsWith("ERROR:") }?.url
                val state = _uiState.value
                val current = state.selectedKind
                val selected = current?.url?.let { url ->
                    kinds.matchExploreKind(url, current.title, state.kinds.indexOfExploreKind(current))
                } ?: kinds.firstOrNull { it.isOpenableExploreCategory() }
                val reset = refreshContent || selected?.url != current?.url
                if (reset) cancelContent()
                _uiState.update {
                    val updated = it.copy(
                        kinds = kinds, selectedKind = selected, isKindsLoading = false, kindsError = error,
                    )
                    if (reset) updated.resetBooks() else updated
                }
                if (reset && error == null && selected != null) {
                    loadPage(1, Placement.RESET)
                    if (refreshContent) contentJob?.join()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ensureActive()
                e.printOnDebug()
                _uiState.update { it.copy(isKindsLoading = false, kindsError = e.stackTraceStr) }
            } finally {
                if (isActive && refreshContent) _uiState.update { it.copy(isRefreshing = false) }
            }
        }
    }

    fun retryContent() {
        val state = _uiState.value
        if (state.selectedKind == null || state.isContentLoading) return
        val failed = failedPage ?: return
        if (failed.kindUrl != state.selectedKind.url) return
        loadPage(failed.page, failed.placement, failed.anchor)
    }

    fun loadNextPage() {
        val state = _uiState.value
        if (state.selectedKind == null || state.isContentLoading || state.isKindsLoading || !state.hasMore) return
        val page = (state.lastLoadedPage + 1).coerceAtLeast(1)
        loadPage(page, if (state.books.isEmpty()) Placement.RESET else Placement.APPEND)
    }

    fun loadPreviousPage() {
        val state = _uiState.value
        if (state.selectedKind == null || state.isContentLoading || state.firstLoadedPage <= 1) return
        loadPage(state.firstLoadedPage - 1, Placement.PREPEND)
    }

    fun navigateToPage(page: Int) {
        val state = _uiState.value
        if (state.isContentLoading || state.isKindsLoading || state.isRefreshing) return
        if (page > state.lastLoadedPage && !state.hasMore) return
        jumpToPage(page)
    }

    fun jumpToPage(page: Int) {
        if (page <= 0 || _uiState.value.selectedKind == null) return
        // Keep the accepted page until the requested page proves it has content.
        // A duplicate/empty response or a failed request must not invent a new page.
        loadPage(page, Placement.RESET)
    }

    private fun loadPage(page: Int, placement: Placement, anchor: ExploreBookAnchor? = null) {
        val state = _uiState.value
        val source = state.source ?: return
        val selected = state.selectedKind ?: return
        val url = selected.url ?: return
        failedPage = null
        val requestId = ++contentRequestId
        contentJob?.cancel()
        _uiState.update {
            it.copy(
                isContentLoading = true,
                isLoadingPrevious = placement == Placement.PREPEND,
                contentError = null
            )
        }
        contentJob = viewModelScope.launch(IO) {
            try {
                val searchBooks = if (BuildConfig.DEBUG) {
                    WebBook.exploreBookAwait(source, url, page)
                } else {
                    withTimeout(60_000L) {
                        WebBook.exploreBookAwait(source, url, page)
                    }
                }
                ensureActive()
                if (anchor != null && page > 1 && searchBooks.isEmpty()) {
                    withContext(Main.immediate) {
                        if (requestId == contentRequestId) loadPage(1, Placement.RESET)
                    }
                    return@launch
                }
                val before = state.books
                val decision = evaluateExplorePage(
                    knownUrls = before.mapTo(hashSetOf()) { it.bookUrl },
                    incomingUrls = searchBooks.map { it.bookUrl },
                    targetPage = page,
                    lastAcceptedPage = state.lastLoadedPage
                )
                if (decision != ExplorePageDecision.ACCEPT) {
                    withContext(Main.immediate) {
                        if (requestId != contentRequestId) return@withContext
                        _uiState.update {
                            it.copy(
                                isContentLoading = false,
                                isLoadingPrevious = false,
                                contentError = null,
                                hasMore = if (decision == ExplorePageDecision.END) false else it.hasMore
                            )
                        }
                    }
                    return@launch
                }
                val merged = when (placement) {
                    Placement.RESET -> searchBooks
                    Placement.APPEND -> before + searchBooks
                    Placement.PREPEND -> searchBooks + before
                }.distinctBy { it.bookUrl }
                val pages = buildMap {
                    if (placement != Placement.RESET) putAll(state.bookPages)
                    searchBooks.forEach { book ->
                        if (placement == Placement.PREPEND || book.bookUrl !in this) put(book.bookUrl, page)
                    }
                }
                // 解析和分页合并在后台完成。与切源、刷新在同一线程提交结果，取消后不再写回。
                withContext(Main.immediate) {
                    if (requestId != contentRequestId) return@withContext
                    _uiState.update {
                        it.copy(
                            books = merged,
                            bookPages = pages,
                            restoreAnchor = if (placement == Placement.RESET) anchor else it.restoreAnchor,
                            isContentLoading = false,
                            isLoadingPrevious = false,
                            contentError = null,
                            firstLoadedPage = when (placement) {
                                Placement.RESET, Placement.PREPEND -> page
                                Placement.APPEND -> it.firstLoadedPage
                            },
                            lastLoadedPage = when (placement) {
                                Placement.RESET, Placement.APPEND -> page
                                Placement.PREPEND -> it.lastLoadedPage
                            },
                            hasMore = if (placement == Placement.PREPEND) it.hasMore
                                else searchBooks.isNotEmpty(),
                            selectionRevision = if (placement == Placement.RESET) {
                                it.selectionRevision + 1
                            } else it.selectionRevision
                        )
                    }
                }
                appDb.searchBookDao.insert(*searchBooks.toTypedArray())
            } catch (e: Throwable) {
                // 切源或换分类取消整个任务时直接退出。仅请求超时则结束加载并保留重试入口。
                ensureActive()
                e.printOnDebug()
                withContext(Main.immediate) {
                    if (requestId != contentRequestId) return@withContext
                    failedPage = FailedPage(page, placement, url, anchor)
                    _uiState.update {
                        it.copy(
                            isContentLoading = false,
                            isLoadingPrevious = false,
                            contentError = e.stackTraceStr
                        )
                    }
                }
            }
        }
    }
}
