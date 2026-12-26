package io.legado.app.ui.book.info

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewGroup
import io.legado.app.ui.design.components.compose.NgActionMenuHostBinding
import io.legado.app.ui.widget.text.ScrollTextView
import android.view.textclassifier.TextClassifier
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.os.BundleCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.bumptech.glide.request.RequestOptions
import io.legado.app.R
import io.legado.app.ui.design.components.compose.showNgMessageDialog
import io.legado.app.ui.design.theme.NgInterfaceFontMarkwonPlugin
import io.legado.app.base.VMBaseActivity
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.constant.Theme
import io.legado.app.data.appDb
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.help.GlideImageGetter
import io.legado.app.help.TextViewTagHandler
import io.legado.app.help.source.webCacheObject
import io.legado.app.help.http.BookSourceCookieStore
import io.legado.app.help.book.addType
import io.legado.app.help.book.getRemoteUrl
import io.legado.app.help.book.isAudio
import io.legado.app.help.book.isImage
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.loadBookCacheStatus
import io.legado.app.help.book.menuCapabilities
import io.legado.app.help.book.isVideo
import io.legado.app.help.book.isWebFile
import io.legado.app.help.book.removeType
import io.legado.app.help.book.supportsReadAloud
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.webView.PooledWebView
import io.legado.app.help.webView.WebJsExtensions
import io.legado.app.help.webView.WebJsExtensions.Companion.getInjectionString
import io.legado.app.help.webView.WebJsExtensions.Companion.nameCache
import io.legado.app.help.webView.WebJsExtensions.Companion.nameJava
import io.legado.app.help.webView.WebJsExtensions.Companion.nameSource
import io.legado.app.help.webView.WebViewPool
import io.legado.app.model.CacheBook
import io.legado.app.model.ReadBook
import io.legado.app.model.SourceCallBack
import io.legado.app.model.remote.RemoteBookWebDav
import io.legado.app.model.remote.WebDavBookLocation
import io.legado.app.model.remote.webDavBookManager
import io.legado.app.ui.book.import.remote.RemoteBookActivity
import kotlinx.coroutines.CancellationException
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.ui.about.NetworkLogDialog
import io.legado.app.ui.book.audio.AudioPlayActivity
import io.legado.app.ui.book.changecover.ChangeCoverDialog
import io.legado.app.ui.book.character.BookCharacterActivity
import io.legado.app.ui.book.character.BookCharacterDetailActivity
import io.legado.app.ui.book.character.BookCharacterSilhouetteSettings
import io.legado.app.ui.book.character.BookCharacterSilhouetteStyle
import io.legado.app.ui.book.character.automaticCharacterSilhouetteStyle
import io.legado.app.ui.book.character.putAutomaticCharacterSilhouetteStyle
import io.legado.app.ui.book.changesource.ChangeBookSourceDialog
import io.legado.app.ui.book.changesource.ChangeBookSourceDrawer
import io.legado.app.ui.book.info.edit.BookInfoEditActivity
import io.legado.app.ui.book.manga.ReadMangaActivity
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.read.ReadBookActivity.Companion.RESULT_DELETED
import io.legado.app.ui.book.read.aloud.ReadAloudLauncher
import io.legado.app.ui.book.search.SearchActivity
import io.legado.app.ui.association.OnLineImportActivity
import io.legado.app.ui.book.source.edit.BookSourceEditActivity
import io.legado.app.ui.book.toc.TocActivityResult
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.utils.SelectDirectoryContract
import io.legado.app.ui.login.SourceLoginActivity
import io.legado.app.ui.main.bookshelf.BookshelfBookGroupSheet
import io.legado.app.ui.video.VideoPlayerActivity
import io.legado.app.ui.widget.dialog.PhotoDialog
import io.legado.app.ui.widget.dialog.WaitDialog
import io.legado.app.utils.ConvertUtils
import io.legado.app.utils.FileDoc
import io.legado.app.utils.GSON
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.StartActivityContract
import io.legado.app.utils.dpToPx
import io.legado.app.utils.longSnackbar
import io.legado.app.utils.longToastOnUi
import io.legado.app.utils.observeEvent
import io.legado.app.utils.openFileUri
import io.legado.app.utils.openUrl
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.sendToClip
import io.legado.app.utils.setHtml
import io.legado.app.utils.setMarkdown
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.noties.markwon.Markwon
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.html.HtmlPlugin
import io.noties.markwon.image.glide.GlideImagesPlugin
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BookInfoActivity :
    VMBaseActivity<NgActionMenuHostBinding, BookInfoViewModel>(toolBarTheme = Theme.Dark),
    ChangeBookSourceDialog.CallBack,
    ChangeCoverDialog.CallBack {

    private val tocActivityResult = registerForActivityResult(TocActivityResult()) {
        it?.let {
            viewModel.getBook(false)?.let { book ->
                lifecycleScope.launch {
                    val updatedBook = withContext(IO) {
                        val latestBook = appDb.bookDao.getBook(book.bookUrl)
                            ?: return@withContext null
                        val durChapterIndex = it[0] as Int
                        val durChapterPos = it[1] as Int
                        val durVolumeIndex = it[3] as Int
                        val chapterInVolumeIndex = it[4] as Int
                        latestBook.durChapterIndex = durChapterIndex
                        latestBook.durChapterPos = durChapterPos
                        latestBook.durVolumeIndex = durVolumeIndex
                        latestBook.chapterInVolumeIndex = chapterInVolumeIndex
                        appDb.bookDao.update(latestBook)
                        latestBook
                    } ?: return@launch
                    if (viewModel.getBook(false)?.bookUrl != book.bookUrl) return@launch
                    chapterChanged = it[2] as Boolean
                    viewModel.updateDisplayedBook(updatedBook)
                    startReadActivity(updatedBook, it.getOrNull(5) as? Long ?: -1L)
                }
            }
        } ?: let {
            if (!viewModel.inBookshelf) {
                viewModel.delBook() //进目录会保存book，此时退出目录触发的book删除，不通知书源回调
            }
        }
    }
    private val localBookTreeSelect = registerForActivityResult(SelectDirectoryContract()) {
        it.uri?.let { treeUri ->
            AppConfig.defaultBookTreeUri = treeUri.toString()
        }
    }
    private val readBookResult = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        when (it.resultCode) {
            RESULT_OK -> {
                viewModel.inBookshelf = true
                updateInBookshelfState()
            }

            RESULT_DELETED -> {
                finishDeletedBook()
                return@registerForActivityResult
            }
        }
        viewModel.upBook()
    }
    private val infoEditResult = registerForActivityResult(
        StartActivityContract(BookInfoEditActivity::class.java)
    ) {
        if (it.resultCode == RESULT_OK) {
            viewModel.upEditBook()
        }
    }
    private val editSourceResult = registerForActivityResult(
        StartActivityContract(BookSourceEditActivity::class.java)
    ) {
        if (it.resultCode == RESULT_CANCELED) {
            return@registerForActivityResult
        }
        book?.let { book ->
            viewModel.bookSource = appDb.bookSourceDao.getBookSource(book.origin)?.also { source ->
                viewModel.hasCustomBtn = source.customButton
            }
            viewModel.refreshBook(book)
        }
    }
    private var chapterChanged = false
    private val cloudBookResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        viewModel.initData(intent)
    }
    private val waitDialog by lazy { WaitDialog(this) }
    private var characterPreviewJob: Job? = null
    private var otherWorksRawBooks = emptyList<SearchBook>()
    private var otherWorksGroupCounts = emptyMap<String, Int>()
    private var otherWorksGroupPrimaryBookUrls = emptyMap<String, String>()
    private val expandedOtherWorksKeys = linkedSetOf<String>()
    private val detailList = LazyListState()
    private var navigation = BookInfoNavigation()
    private var restoringVisit: BookInfoVisit? = null
    private val book get() = viewModel.getBook(false)

    override val binding by viewBinding(NgActionMenuHostBinding::inflate)
    override val viewModel by viewModels<BookInfoViewModel>()
    override val bindNgToolbarMenu: Boolean = false
    private var uiState by mutableStateOf(
        BookInfoUiState(
            tocText = "",
            deleteAlertEnabled = LocalConfig.bookInfoDeleteAlert,
        ),
        referentialEqualityPolicy(),
    )
    internal val bookInfoSettingsState: BookInfoUiState
        get() = uiState
    internal val bookInfoSettingsSourceKey: String?
        get() = viewModel.bookSource?.getKey()
    private var layoutPreview by mutableStateOf<Pair<String, BookInfoLayout>?>(null)
    private var pendingWebFileSuccess: ((Book) -> Unit)? = null
    private var pendingArchiveUri: Uri? = null
    private var pendingUnsupportedWebFile: BookInfoViewModel.WebFile? = null
    private var initIntroView = false
    private var cacheProgressJob: Job? = null
    private val introContainer by lazy {
        FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
    }
    private val introTextView by lazy {
        initIntroView = true
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.view_book_intro, introContainer, false) as ScrollTextView
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            view.revealOnFocusHint = false
        }
        view
    }

    private var pooledWebView: PooledWebView? = null
    private var webIntroSourceUrl: String? = null
    private var webIntroLoadGeneration = 0

    private val imgAvailableWidth: Int
        get() {
        val textView = introTextView
        val measured = textView.width - textView.paddingLeft - textView.paddingRight - 8.dpToPx()
        return measured.takeIf { it > 0 }
            ?: (resources.displayMetrics.widthPixels - 64.dpToPx()).coerceAtLeast(1)
        }
    private var initGetter = false
    private val glideImageGetter by lazy {
        initGetter = true
        GlideImageGetter(
            this,
            introTextView,
            lifecycle,
            imgAvailableWidth,
            viewModel.bookSource?.bookSourceUrl
        )
    }

    private val textViewTagHandler by lazy {
        TextViewTagHandler(object : TextViewTagHandler.OnButtonClickListener {
            override fun onButtonClick(name: String, click: String) {
                viewModel.onButtonClick(this@BookInfoActivity, "info button $name" , click)
            }
        })
    }

    @SuppressLint("PrivateResource")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        savedInstanceState?.let {
            val visits = BundleCompat.getParcelableArrayList(it, STATE_VISITS, BookInfoVisit::class.java)
            navigation = BookInfoNavigation(visits.orEmpty())
            restoringVisit = navigation.current
            chapterChanged = restoringVisit?.chapterChanged == true
        }
        onBackPressedDispatcher.addCallback(this) {
            if (!returnToPreviousBook()) finish()
        }
        uiState = uiState.copy(
            tocText = getString(R.string.toc_s, getString(R.string.loading)),
        )
        binding.composeView.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
        )
        binding.setContent {
            NgAppTheme {
                BookInfoScreen(
                    state = uiState,
                    detailList = detailList,
                    introView = introContainer,
                    layoutPreview = layoutPreview?.takeIf { it.first == uiState.book?.bookUrl }?.second,
                    onEvent = ::handleUiEvent,
                )
            }
        }
        var displayedBook: Book? = null
        viewModel.bookInfo.observe(this) { snapshot ->
            if (snapshot == null) {
                displayedBook = null
                characterPreviewJob?.cancel()
                cacheProgressJob?.cancel()
                uiState = BookInfoUiState(
                    tocText = getString(R.string.toc_s, getString(R.string.loading)),
                    autoLoadOtherWorks = uiState.autoLoadOtherWorks,
                    scrollResetToken = uiState.scrollResetToken + 1,
                    deleteAlertEnabled = LocalConfig.bookInfoDeleteAlert,
                )
                return@observe
            }
            if (displayedBook !== snapshot.book) {
                displayedBook = snapshot.book
                showBook(snapshot.book)
            }
            snapshot.chapters?.let { upLoading(false, it) }
            upCacheProgress(snapshot)
        }
        viewModel.otherWorksData.observe(this) { showOtherWorks(it) }
        viewModel.otherWorksLoadingData.observe(this) {
            uiState = uiState.copy(otherWorksLoading = it)
        }
        viewModel.otherWorksPreferences.observe(this) { preferences ->
            uiState = uiState.copy(autoLoadOtherWorks = preferences.autoLoad)
            viewModel.getBook(false)?.let(viewModel::prepareOtherWorks)
        }
        viewModel.bookshelfChanged.observe(this) {
            updateOtherWorksUiItems()
        }
        viewModel.waitDialogData.observe(this) { upWaitDialogStatus(it) }
        if (viewModel.bookInfo.value == null) viewModel.initData(intent, navigation.current)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        currentVisit()?.let(navigation::updateCurrent)
        outState.putParcelableArrayList(STATE_VISITS, navigation.savedState())
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        val current = uiState.book ?: return
        if (!current.menuCapabilities.textContent) return
        val style = characterSilhouetteStyle(current)
        if (style != uiState.characterSilhouetteStyle) {
            uiState = uiState.copy(characterSilhouetteStyle = style)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        navigation = BookInfoNavigation()
        restoringVisit = null
        chapterChanged = false
        viewModel.initData(intent)
    }

    private fun handleUiEvent(event: BookInfoUiEvent) {
        when (event) {
            BookInfoUiEvent.Back -> onBackPressedDispatcher.onBackPressed()
            BookInfoUiEvent.Refresh -> refreshBook()
            BookInfoUiEvent.CustomButton -> clickCustomButton()
            is BookInfoUiEvent.Menu -> handleBookInfoMenuAction(event.action)
            BookInfoUiEvent.CoverClick -> changeCover()
            BookInfoUiEvent.CoverLongClick -> showCoverPreview()
            BookInfoUiEvent.NameClick -> clickBookName(false)
            BookInfoUiEvent.NameLongClick -> clickBookName(true)
            BookInfoUiEvent.AuthorClick -> clickAuthor(false)
            BookInfoUiEvent.AuthorLongClick -> clickAuthor(true)
            is BookInfoUiEvent.TagClick -> clickTag(event.tag, false)
            is BookInfoUiEvent.TagLongClick -> clickTag(event.tag, true)
            BookInfoUiEvent.OriginClick -> editCurrentSource()
            BookInfoUiEvent.ChangeSource -> changeSource()
            BookInfoUiEvent.ChangeGroup -> changeGroup()
            BookInfoUiEvent.OpenToc -> openChapterListFromUi()
            BookInfoUiEvent.CacheBook -> viewModel.getBook()?.let(::startCacheBook)
            BookInfoUiEvent.OpenCharacters -> viewModel.getBook()?.let { current ->
                openCharacterActivity(
                    current,
                    BookCharacterProfile.workKey(current.name, current.author),
                )
            }
            is BookInfoUiEvent.OpenCharacterDetail -> viewModel.getBook()?.let { current ->
                if (current.menuCapabilities.textContent) {
                    BookCharacterDetailActivity.open(
                        this,
                        BookCharacterProfile.workKey(current.name, current.author),
                        event.characterId,
                        current.automaticCharacterSilhouetteStyle(),
                    )
                }
            }
            BookInfoUiEvent.RefreshOtherWorks -> viewModel.searchOtherWorks()
            is BookInfoUiEvent.OpenOtherWork -> openOtherWork(event.book)
            BookInfoUiEvent.OtherWorksScrollRestored -> {
                uiState = uiState.copy(otherWorksOffset = null)
            }
            is BookInfoUiEvent.ExpandOtherWork -> showAllSources(event.book)
            BookInfoUiEvent.Shelf -> clickShelf()
            BookInfoUiEvent.Listen -> clickListen()
            BookInfoUiEvent.Read -> clickRead()
            BookInfoUiEvent.DeleteDialogDismiss -> {
                uiState = uiState.copy(deleteDialogVisible = false)
            }
            is BookInfoUiEvent.DeleteOriginalChange -> {
                uiState = uiState.copy(deleteOriginal = event.checked)
            }
            BookInfoUiEvent.DeleteConfirm -> confirmDeleteBook()
            BookInfoUiEvent.FileDialogDismiss -> dismissFileDialog()
            is BookInfoUiEvent.FileDialogItemClick -> selectFileDialogItem(event.index)
            BookInfoUiEvent.UnsupportedFileOpen -> openUnsupportedWebFile()
        }
    }

    private fun handleBookInfoMenuAction(action: BookInfoMenuAction) {
        when (action) {
            BookInfoMenuAction.Settings -> showBookInfoSettings()
            BookInfoMenuAction.Edit -> viewModel.getBook()?.let {
                infoEditResult.launch { putExtra("bookUrl", it.bookUrl) }
            }
            BookInfoMenuAction.Refresh -> refreshBook()
            BookInfoMenuAction.Share -> shareBook()
            BookInfoMenuAction.Upload -> uploadBookFromMenu()
            BookInfoMenuAction.Login -> viewModel.bookSource?.let {
                startActivity<SourceLoginActivity> {
                    putExtra("type", "bookSource")
                    putExtra("key", it.bookSourceUrl)
                    putExtra("bookUrl", book?.bookUrl)
                }
            }
            BookInfoMenuAction.Top -> viewModel.topBook()
            BookInfoMenuAction.SetSourceVariable -> showBookInfoSettings(BookInfoVariableKind.Source)
            BookInfoMenuAction.SetBookVariable -> showBookInfoSettings(BookInfoVariableKind.Book)
            BookInfoMenuAction.CopyBookUrl -> copyBookUrl()
            BookInfoMenuAction.CopyTocUrl -> copyTocUrl()
            BookInfoMenuAction.EditSource -> handleUiEvent(BookInfoUiEvent.OriginClick)
            BookInfoMenuAction.ChangeSource -> handleUiEvent(BookInfoUiEvent.ChangeSource)
            BookInfoMenuAction.ChangeGroup -> handleUiEvent(BookInfoUiEvent.ChangeGroup)
            BookInfoMenuAction.ViewToc -> handleUiEvent(BookInfoUiEvent.OpenToc)
            BookInfoMenuAction.CacheBook -> handleUiEvent(BookInfoUiEvent.CacheBook)
            BookInfoMenuAction.CanUpdate -> toggleCanUpdate()
            BookInfoMenuAction.SplitLongChapter -> toggleSplitLongChapter()
            BookInfoMenuAction.DeleteAlert -> {
                LocalConfig.bookInfoDeleteAlert = !LocalConfig.bookInfoDeleteAlert
                uiState = uiState.copy(deleteAlertEnabled = LocalConfig.bookInfoDeleteAlert)
            }
            BookInfoMenuAction.ClearCache -> viewModel.getBook()?.let {
                if (!uiState.hasClearableCache) return@let
                SourceCallBack.callBackBtn(
                    this,
                    SourceCallBack.CLICK_CLEAR_CACHE,
                    viewModel.bookSource,
                    it,
                    null,
                ) { viewModel.clearCache(it) }
            }
            BookInfoMenuAction.Log -> showDialogFragment<AppLogDialog>()
            BookInfoMenuAction.NetworkLog -> showDialogFragment<NetworkLogDialog>()
            BookInfoMenuAction.AutoLoadOtherWorks -> {
                putPrefBoolean(PreferKey.autoLoadBookOtherWorks, !uiState.autoLoadOtherWorks)
            }
        }
    }

    internal fun onBookInfoSettingsAction(bookUrl: String, action: BookInfoMenuAction) {
        if (viewModel.getBook(false)?.bookUrl == bookUrl) {
            handleBookInfoMenuAction(action)
        }
    }

    internal fun previewBookInfoLayout(bookUrl: String, layout: BookInfoLayout?) {
        if (layout != null) {
            layoutPreview = bookUrl to layout
        } else if (layoutPreview?.first == bookUrl) {
            layoutPreview = null
        }
    }

    internal fun scrollToBookInfoCover(bookUrl: String) {
        if (uiState.book?.bookUrl == bookUrl) {
            uiState = uiState.copy(scrollResetToken = uiState.scrollResetToken + 1)
        }
    }

    private fun showBookInfoSettings(initialVariable: BookInfoVariableKind? = null) {
        val current = viewModel.getBook(false) ?: return
        if (supportFragmentManager.findFragmentByTag(BookInfoSettingsDialog.TAG) != null) return
        showDialogFragment<BookInfoSettingsDialog> {
            putString(BookInfoSettingsDialog.ARG_BOOK_URL, current.bookUrl)
            putString(BookInfoSettingsDialog.ARG_INITIAL_VARIABLE, initialVariable?.name)
        }
    }

    private fun clickCustomButton() {
        if (!viewModel.hasCustomBtn) return
        viewModel.getBook()?.let { current ->
            SourceCallBack.callBackBtn(
                this,
                SourceCallBack.CLICK_CUSTOM_BUTTON,
                viewModel.bookSource,
                current,
                null,
            )
        }
    }

    private fun shareBook() {
        viewModel.getBook()?.let { current ->
            val bookJson = GSON.toJson(current)
            val shareStr = "${current.bookUrl}#$bookJson"
            SourceCallBack.callBackBtn(
                this,
                SourceCallBack.CLICK_SHARE_BOOK,
                viewModel.bookSource,
                current,
                null,
                result = shareStr,
            ) {
                val intent = Intent(Intent.ACTION_SEND)
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                intent.putExtra(Intent.EXTRA_TEXT, shareStr)
                intent.type = "text/plain"
                startActivity(Intent.createChooser(intent, current.name))
            }
        }
    }

    private fun copyBookUrl() {
        viewModel.getBook()?.let { current ->
            SourceCallBack.callBackBtn(
                this,
                SourceCallBack.CLICK_COPY_BOOK_URL,
                viewModel.bookSource,
                current,
                null,
                result = current.bookUrl,
            ) { sendToClip(current.bookUrl) }
        }
    }

    private fun copyTocUrl() {
        viewModel.getBook()?.let { current ->
            SourceCallBack.callBackBtn(
                this,
                SourceCallBack.CLICK_COPY_TOC_URL,
                viewModel.bookSource,
                current,
                null,
                result = current.tocUrl,
            ) { sendToClip(current.tocUrl) }
        }
    }

    private fun toggleCanUpdate() {
        viewModel.getBook()?.let { current ->
            current.canUpdate = !current.canUpdate
            if (viewModel.inBookshelf) {
                if (!current.canUpdate) current.removeType(BookType.updateError)
                viewModel.saveBook(current)
            }
            updateBookSnapshot(current)
        }
    }

    private fun toggleSplitLongChapter() {
        upLoading(true)
        viewModel.getBook()?.let { current ->
            val enabled = !current.getSplitLongChapter()
            current.setSplitLongChapter(enabled)
            updateBookSnapshot(current)
            viewModel.loadBookInfo(current, false)
            if (!enabled) longToastOnUi(R.string.need_more_time_load_content)
        }
    }

    private fun uploadBookFromMenu() {
        viewModel.getBook()?.let { current ->
            current.getRemoteUrl()?.let {
                showNgMessageDialog(
                    title = getString(R.string.draw),
                    message = getString(R.string.sure_upload),
                    onConfirm = { upLoadBook(current) },
                    cancelText = getString(android.R.string.cancel),
                )
            } ?: upLoadBook(current)
        }
    }

    override fun observeLiveBus() {
        viewModel.actionLive.observe(this) {
            when (it) {
                "selectBooksDir" -> localBookTreeSelect.launch(null)
            }
        }

        observeEvent<Boolean>(EventBus.REFRESH_BOOK_INFO) { //书源js函数触发刷新
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                refreshBook()
            }
        }

        observeEvent<Boolean>(EventBus.REFRESH_BOOK_TOC) { //书源js函数触发刷新
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                refreshToc()
            }
        }

        observeEvent<Pair<Book, BookChapter>>(EventBus.SAVE_CONTENT) { (eventBook, _) ->
            if (eventBook.bookUrl == viewModel.getBook(false)?.bookUrl) {
                upCacheProgress()
            }
        }

        observeEvent<String>(EventBus.UP_DOWNLOAD) { bookUrl ->
            if (bookUrl.isEmpty() || bookUrl == viewModel.getBook(false)?.bookUrl) {
                upCacheProgress()
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (initIntroView && ev.action == MotionEvent.ACTION_DOWN) {
            currentFocus?.let {
                if (it === introTextView && introTextView.hasSelection()) {
                    it.clearFocus()
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun refreshBook() {
        viewModel.getBook()?.let { current ->
            val location = try { WebDavBookLocation.fromBook(current) }
                catch (error: Exception) { toastOnUi(error.localizedMessage); return }
            if (location != null) {
                intent.putExtra("name", current.name).putExtra("author", current.author)
                cloudBookResult.launch(RemoteBookActivity.createIntent(this, location, checkUpdate = true))
            } else {
                upLoading(true)
                viewModel.refreshBook(current)
            }
        }
    }

    private fun refreshToc() {
        upLoading(true)
        viewModel.getBook()?.let {
            viewModel.loadChapter(it, true, isFromBookInfo = true)
        }
    }

    private fun upLoadBook(
        book: Book,
        bookWebDav: RemoteBookWebDav? = null,
    ) {
        lifecycleScope.launch {
            waitDialog.setText("上传中.....")
            waitDialog.show()
            try {
                val location = WebDavBookLocation.fromBook(book)
                val dav = bookWebDav ?: webDavBookManager(location?.serverId)
                dav.upload(book)
                //更新书籍最后更新时间,使之比远程书籍的时间新
                book.lastCheckTime = System.currentTimeMillis()
                viewModel.saveBook(book)
                WebDavBookLocation.fromBook(book)?.let { uploaded ->
                    binding.composeView.longSnackbar(getString(R.string.export_upload_success),
                        getString(R.string.webdav_view_cloud)) { RemoteBookActivity.open(this@BookInfoActivity, uploaded) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toastOnUi(e.localizedMessage)
            } finally {
                waitDialog.dismiss()
            }
        }
    }

    private fun showBook(book: Book) {
        navigation.updateCurrent(book.visit())
        updateBookSnapshot(book)
        showBookIntro(book)
        upKinds(book)
        upGroup(book)
        observeCharacterPreview(book)
        viewModel.prepareOtherWorks(book)
    }

    private fun updateBookSnapshot(book: Book) {
        val bookChanged = uiState.book?.bookUrl != book.bookUrl
        if (bookChanged) {
            otherWorksRawBooks = emptyList()
            otherWorksGroupCounts = emptyMap()
            otherWorksGroupPrimaryBookUrls = emptyMap()
            expandedOtherWorksKeys.clear()
        }
        uiState = uiState.copy(
            book = book.copy(),
            tocText = if (bookChanged) getString(R.string.toc_s, getString(R.string.loading)) else uiState.tocText,
            originText = getString(R.string.origin_show, book.originName),
            latestText = getString(
                R.string.lasted_show,
                if (book.isWebFile) "下载中..." else book.latestChapterTitle,
            ),
            inBookshelf = viewModel.inBookshelf,
            hasCustomButton = viewModel.hasCustomBtn,
            sourceAvailable = viewModel.bookSource != null,
            loginAvailable = !viewModel.bookSource?.loginUrl.isNullOrBlank(),
            showToc = !book.isWebFile,
            showCache = book.menuCapabilities.showCache,
            hasClearableCache = if (bookChanged) false else uiState.hasClearableCache,
            cache = if (bookChanged) BookInfoCacheUiState() else uiState.cache.copy(
                enabled = book.menuCapabilities.download && uiState.cache.total > 0,
            ),
            showListen = book.supportsReadAloud,
            primaryActionIsPlay = book.isAudio || book.isVideo,
            otherWorksVisible = !book.isLocal && book.getRealAuthor().isNotBlank(),
            tags = if (bookChanged) emptyList() else uiState.tags,
            charactersVisible = !bookChanged && book.menuCapabilities.textContent && uiState.charactersVisible,
            characters = if (bookChanged) emptyList() else uiState.characters,
            characterCount = if (bookChanged) 0 else uiState.characterCount,
            characterSilhouetteStyle = if (book.menuCapabilities.textContent) {
                characterSilhouetteStyle(book)
            } else BookCharacterSilhouetteStyle.GENERIC,
            otherWorksState = if (bookChanged) {
                BookInfoOtherWorksState.Idle
            } else {
                uiState.otherWorksState
            },
            otherWorksLoading = if (bookChanged) false else uiState.otherWorksLoading,
            otherWorks = if (bookChanged) emptyList() else uiState.otherWorks,
            deleteAlertEnabled = LocalConfig.bookInfoDeleteAlert,
        )
    }

    private fun updateInBookshelfState() {
        uiState = uiState.copy(inBookshelf = viewModel.inBookshelf)
    }

    private fun showOtherWorks(state: BookInfoViewModel.OtherWorksState) {
        when (state) {
            BookInfoViewModel.OtherWorksState.Idle -> {
                resetOtherWorksDisplay(BookInfoOtherWorksState.Idle)
            }

            BookInfoViewModel.OtherWorksState.Loading -> {
                resetOtherWorksDisplay(BookInfoOtherWorksState.Loading)
            }

            BookInfoViewModel.OtherWorksState.Empty -> {
                resetOtherWorksDisplay(BookInfoOtherWorksState.Empty)
            }

            is BookInfoViewModel.OtherWorksState.Success -> {
                updateOtherWorksDisplay(state.books)
            }

            is BookInfoViewModel.OtherWorksState.Error -> {
                resetOtherWorksDisplay(BookInfoOtherWorksState.Error(state.message))
            }
        }
    }

    private fun resetOtherWorksDisplay(state: BookInfoOtherWorksState) {
        otherWorksRawBooks = emptyList()
        otherWorksGroupCounts = emptyMap()
        otherWorksGroupPrimaryBookUrls = emptyMap()
        expandedOtherWorksKeys.clear()
        uiState = uiState.copy(otherWorksState = state, otherWorks = emptyList())
    }

    private fun updateOtherWorksDisplay(books: List<SearchBook>) {
        otherWorksRawBooks = books
        restoringVisit?.let { visit ->
            expandedOtherWorksKeys.addAll(visit.expandedWorks)
            uiState = uiState.copy(otherWorksOffset = visit.otherWorksOffset)
            restoringVisit = null
        }
        rebuildOtherWorksGroups()
        uiState = uiState.copy(otherWorksState = BookInfoOtherWorksState.Success)
        updateOtherWorksUiItems()
    }

    private fun rebuildOtherWorksGroups() {
        val groups = otherWorksRawBooks.groupBy(::otherWorksGroupKey)
        otherWorksGroupCounts = groups.mapValues { it.value.size }
        otherWorksGroupPrimaryBookUrls = groups.mapValues { it.value.first().bookUrl }
        expandedOtherWorksKeys.retainAll(groups.keys)
    }

    private fun buildOtherWorksItems(): List<SearchBook> {
        val items = arrayListOf<SearchBook>()
        otherWorksRawBooks.groupBy(::otherWorksGroupKey).forEach { (key, books) ->
            if (books.isEmpty()) {
                return@forEach
            }
            items.add(books.first())
            if (key in expandedOtherWorksKeys && books.size > 1) {
                items.addAll(books.drop(1))
            }
        }
        return items
    }

    private fun otherWorksGroupKey(book: SearchBook): String {
        return "${book.name.trim()}\n${book.author.trim()}"
    }

    private fun otherWorksGroupCount(book: SearchBook): Int {
        val key = otherWorksGroupKey(book)
        if (key in expandedOtherWorksKeys) {
            return 1
        }
        val primaryBookUrl = otherWorksGroupPrimaryBookUrls[key]
        return if (primaryBookUrl == book.bookUrl) {
            otherWorksGroupCounts[key] ?: 1
        } else {
            1
        }
    }

    private fun canExpandOtherWorks(book: SearchBook): Boolean {
        return (otherWorksGroupCounts[otherWorksGroupKey(book)] ?: 1) > 1
    }

    private fun updateOtherWorksUiItems() {
        uiState = uiState.copy(
            otherWorks = buildOtherWorksItems().map { otherBook ->
                BookInfoOtherWorkUiItem(
                    book = otherBook,
                    inBookshelf = viewModel.isInBookShelf(otherBook),
                    originCount = otherWorksGroupCount(otherBook),
                    canExpand = canExpandOtherWorks(otherBook),
                )
            },
        )
    }

    private fun observeCharacterPreview(book: Book) {
        characterPreviewJob?.cancel()
        if (!book.menuCapabilities.textContent) {
            uiState = uiState.copy(charactersVisible = false, characters = emptyList(), characterCount = 0)
            return
        }
        val workKey = BookCharacterProfile.workKey(book.name, book.author)
        characterPreviewJob = lifecycleScope.launch {
            appDb.bookCharacterDao.flowCharacters(workKey)
                .catch {
                    AppLog.put("角色卡预览加载失败\n${it.localizedMessage}", it)
                }
                .flowOn(IO)
                .collect { characters ->
                    if (uiState.book?.bookUrl == book.bookUrl &&
                        uiState.book?.menuCapabilities?.textContent == true
                    ) {
                        showCharacterPreview(characters)
                    }
                }
        }
    }

    private fun showCharacterPreview(characters: List<BookCharacter>) {
        uiState = uiState.copy(
            charactersVisible = true,
            characterCount = characters.size,
            characters = characters.take(6).map { character ->
                BookInfoCharacterUiItem(
                    id = character.id,
                    name = character.name,
                    gender = character.gender,
                    roleTag = character.roleTag,
                    intro = character.displayIntro(),
                    portraitUri = character.portraitUri,
                )
            },
        )
    }

    private fun Book.visit() = BookInfoVisit(
        bookUrl, name, author, origin, originName, type, wasOnShelf = viewModel.inBookshelf,
    )

    private fun currentVisit(): BookInfoVisit? {
        val current = book ?: return null
        // 用「其它作品」在可视区域中的位置作锚点，横竖屏的列表项顺序不同。
        val offset = detailList.layoutInfo.visibleItemsInfo
            .firstOrNull { it.key == BookInfoSection.OTHER_WORKS.key }
            ?.takeIf { detailList.canScrollBackward }?.offset
        return current.visit().copy(
            otherWorksOffset = restoringVisit?.otherWorksOffset ?: uiState.otherWorksOffset ?: offset,
            expandedWorks = restoringVisit?.expandedWorks ?: expandedOtherWorksKeys.toList(),
            chapterChanged = chapterChanged,
        )
    }

    private fun openOtherWork(target: SearchBook) {
        if (otherWorksRawBooks.none { it === target }) return
        val from = currentVisit() ?: return
        val next = BookInfoVisit(
            target.bookUrl, target.name, target.author, target.origin, target.originName, target.type,
        )
        if (!navigation.open(from, next)) return
        restoringVisit = null
        chapterChanged = false
        viewModel.initData(intent, next)
    }

    private fun returnToPreviousBook(): Boolean {
        val previous = navigation.back() ?: return false
        restoringVisit = previous
        chapterChanged = previous.chapterChanged
        viewModel.initData(intent, previous)
        return true
    }

    private fun finishDeletedBook() {
        // 阅读页只应收到它打开的那本书被删除的结果。
        if (returnToPreviousBook()) return
        setResult(RESULT_OK)
        finish()
    }

    private fun showAllSources(book: SearchBook) {
        val key = otherWorksGroupKey(book)
        if ((otherWorksGroupCounts[key] ?: 1) <= 1) {
            return
        }
        if (expandedOtherWorksKeys.add(key)) {
            updateOtherWorksUiItems()
        }
    }

    private fun characterSilhouetteStyle(book: Book): BookCharacterSilhouetteStyle =
        BookCharacterSilhouetteSettings.get(this, BookCharacterProfile.workKey(book.name, book.author))
            .resolve(book.automaticCharacterSilhouetteStyle())

    private fun openCharacterActivity(book: Book, workKey: String) {
        if (!book.menuCapabilities.textContent) return
        startActivity<BookCharacterActivity> {
            putExtra(BookCharacterActivity.EXTRA_WORK_KEY, workKey)
            putExtra(BookCharacterActivity.EXTRA_BOOK_NAME, book.name)
            putExtra(BookCharacterActivity.EXTRA_BOOK_AUTHOR, book.author)
            putExtra(BookCharacterActivity.EXTRA_BOOK_URL, book.bookUrl)
            putAutomaticCharacterSilhouetteStyle(book.automaticCharacterSilhouetteStyle())
        }
    }

    inner class CustomWebViewClient : WebViewClient() {
        private val jsStr = getInjectionString
        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?
        ): Boolean {
            request?.let {
                val uri = it.url
                return when (uri.scheme) {
                    "http", "https" -> false
                    "legado", "yuedu" -> {
                        startActivity<OnLineImportActivity> {
                            data = uri
                        }
                        true
                    }

                    else -> {
                        binding.composeView.longSnackbar(R.string.jump_to_another_app, R.string.confirm) {
                            openUrl(uri)
                        }
                        true
                    }
                }
            }
            return true
        }
        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            view?.let {
                it.evaluateJavascript(jsStr, null)
                applyWebIntroTheme(it)
            }
        }
        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            if (view != null && url != null) {
                BookSourceCookieStore.forBookSource(viewModel.bookSource)?.captureFromWebView(
                    pageUrl = url
                )
            }
            view?.let { webView ->
                applyWebIntroTheme(webView)
                val generation = webIntroLoadGeneration
                webView.post {
                    measureWebIntroHeight(webView, generation)
                    introContainer.requestLayout()
                }
                webView.postDelayed(
                    { measureWebIntroHeight(webView, generation) },
                    250L,
                )
                webView.postDelayed(
                    { measureWebIntroHeight(webView, generation) },
                    1_000L,
                )
            }
        }
    }

    private fun showBookIntro(book: Book) {
        val intro = book.getDisplayIntro()
        val webHtml = intro
            ?.takeIf { it.startsWith("<useweb>") }
            ?.let { value ->
                val lastIndex = value.lastIndexOf("<")
                if (lastIndex >= 8) value.substring(8, lastIndex) else null
            }
        if (webHtml != null) {
            val sourceUrl = viewModel.bookSource?.bookSourceUrl
            if (pooledWebView != null && webIntroSourceUrl != sourceUrl) {
                destroyWeb()
            }
            webIntroLoadGeneration += 1
            uiState = uiState.copy(
                introRevision = uiState.introRevision + 1,
                introRenderMode = BookInfoIntroRenderMode.WEB,
                webIntroHeightPx = 48.dpToPx(),
            )
            val pooledWebView = this.pooledWebView ?: let{
                val pooledWebView = WebViewPool.acquire(this)
                val webView = pooledWebView.realWebView
                webView.onResume()
                webView.webViewClient = CustomWebViewClient()
                val source = viewModel.bookSource
                webView.addJavascriptInterface(source.webCacheObject(), nameCache)
                source?.let {
                    webView.addJavascriptInterface(it as BaseSource, nameSource)
                    val webJsExtensions = WebJsExtensions(it, null, webView)
                    webView.addJavascriptInterface(webJsExtensions, nameJava)
                }
                pooledWebView
            }
            webIntroSourceUrl = sourceUrl
            val webView = pooledWebView.realWebView
            webView.setBackgroundColor(Color.TRANSPARENT)
            if (initIntroView || this.pooledWebView == null) {
                initIntroView = false
                this.pooledWebView = pooledWebView
                introContainer.removeAllViews()
                introContainer.addView(webView)
            }
            val bookUrl = viewModel.getBook()?.bookUrl
                ?.takeIf { it.startsWith("http", true) }
                ?.substringBefore(",")
            if (bookUrl != null) {
                BookSourceCookieStore.forBookSource(viewModel.bookSource)?.applyToWebView(
                    cookieUrl = bookUrl,
                    targetUrl = bookUrl
                )
            }
            webView.loadDataWithBaseURL(bookUrl, webHtml, "text/html", "utf-8", bookUrl)
            return
        }
        uiState = uiState.copy(
            introRevision = uiState.introRevision + 1,
            introRenderMode = BookInfoIntroRenderMode.TEXT,
            webIntroHeightPx = 0,
        )
        webIntroLoadGeneration += 1
        if (!initIntroView || pooledWebView != null) {
            destroyWeb()
            introContainer.removeAllViews()
            introContainer.addView(introTextView)
        }
        val textIntroGeneration = webIntroLoadGeneration
        if (intro.isNullOrBlank()) {
            introTextView.text = ""
            return
        }
        val tvIntro = introTextView
        if (intro.startsWith("<usehtml>")) {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 9) {
                tvIntro.text = intro
                return
            }
            val html = intro.substring(9, lastIndex)
            tvIntro.setHtml(
                html,
                glideImageGetter,
                textViewTagHandler,
                imgOnLongClickListener = {
                    showDialogFragment(PhotoDialog(it, viewModel.bookSource?.bookSourceUrl))
                },
                imgOnClickListener = {
                    viewModel.onButtonClick(this@BookInfoActivity, "info image" , it)
                }
            )
        } else if (intro.startsWith("<md>")) {
            val lastIndex = intro.lastIndexOf("<")
            if (lastIndex < 4) {
                tvIntro.text = intro
                return
            }
            val mark = intro.substring(4, lastIndex)
            lifecycleScope.launch {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    tvIntro.setTextClassifier(TextClassifier.NO_OP)
                }
                val context = this@BookInfoActivity
                val markwon: Markwon
                val markdown = withContext(IO) {
                    markwon = Markwon.builder(context)
                        .usePlugin(NgInterfaceFontMarkwonPlugin(context))
                        .usePlugin(
                            GlideImagesPlugin.create(
                                Glide.with(context)
                                    .applyDefaultRequestOptions(
                                        RequestOptions()
                                            .override(imgAvailableWidth)
                                            .encodeQuality(88)
                                    )
                            )
                        )
                        .usePlugin(HtmlPlugin.create())
                        .usePlugin(TablePlugin.create(context))
                        .build()
                    markwon.toMarkdown(mark)
                }
                if (webIntroLoadGeneration != textIntroGeneration ||
                    uiState.introRenderMode != BookInfoIntroRenderMode.TEXT
                ) return@launch
                tvIntro.setMarkdown(
                    markwon,
                    markdown,
                    imgOnLongClickListener = { source ->
                        showDialogFragment(PhotoDialog(source, viewModel.bookSource?.bookSourceUrl))
                    }
                )
            }
        } else {
            tvIntro.text = intro
        }
    }

    private fun applyWebIntroTheme(webView: WebView) {
        val isDark = AppConfig.isNightTheme
        val themeScript = if (isDark) {
            """
                try {
                    var root = document.documentElement;
                    if (root) {
                        root.classList.add('dark');
                        root.style.removeProperty('--card-bg');
                    }
                } catch (e) {}
            """.trimIndent()
        } else {
            """
                try {
                    var root = document.documentElement;
                    if (root) {
                        root.classList.remove('dark');
                        var cardBg = getComputedStyle(root).getPropertyValue('--card-bg').trim();
                        if (cardBg) root.style.setProperty('--card-bg', '#ffffff');
                    }
                } catch (e) {}
            """.trimIndent()
        }
        webView.evaluateJavascript(
            themeScript,
            null,
        )
    }

    private fun measureWebIntroHeight(webView: WebView, generation: Int) {
        if (
            pooledWebView?.realWebView !== webView ||
            uiState.introRenderMode != BookInfoIntroRenderMode.WEB ||
            webIntroLoadGeneration != generation
        ) {
            return
        }
        webView.evaluateJavascript(
            """
                (function() {
                    try {
                        var body = document.body;
                        if (!body) return 0;
                        var range = document.createRange();
                        range.selectNodeContents(body);
                        var rect = range.getBoundingClientRect();
                        var bottom = Math.max(0, rect.bottom + (window.scrollY || 0));
                        var ratio = window.devicePixelRatio || 1;
                        return Math.min(16700000, Math.ceil(bottom * ratio));
                    } catch (e) {
                        return 0;
                    }
                })();
            """.trimIndent(),
        ) { result ->
            val measuredHeight = result.trim().trim('"').toDoubleOrNull()?.toInt() ?: return@evaluateJavascript
            if (
                measuredHeight <= 0 ||
                pooledWebView?.realWebView !== webView ||
                uiState.introRenderMode != BookInfoIntroRenderMode.WEB ||
                webIntroLoadGeneration != generation
            ) {
                return@evaluateJavascript
            }
            val targetHeight = measuredHeight.coerceAtLeast(48.dpToPx())
            if (uiState.webIntroHeightPx != targetHeight) {
                uiState = uiState.copy(webIntroHeightPx = targetHeight)
                introContainer.requestLayout()
            }
        }
    }

    private fun upKinds(book: Book) {
        lifecycleScope.launch {
            var kinds = book.getKindList()
            if (book.isLocal) {
                withContext(IO) {
                    val size = FileDoc.fromFile(book.bookUrl).size
                    if (size > 0) {
                        kinds = kinds.toMutableList()
                        kinds.add(ConvertUtils.formatFileSize(size))
                    }
                }
            }
            if (viewModel.getBook(false)?.bookUrl == book.bookUrl) {
                uiState = uiState.copy(tags = kinds)
            }
        }
    }

    private fun upLoading(isLoading: Boolean, chapterList: List<BookChapter>? = null) {
        when {
            isLoading -> {
                uiState = uiState.copy(
                    tocText = getString(R.string.toc_s, getString(R.string.loading)),
                )
            }

            chapterList.isNullOrEmpty() -> {
                uiState = uiState.copy(
                    tocText = getString(
                        R.string.toc_s,
                        getString(R.string.error_load_toc),
                    ),
                    latestText = getString(R.string.lasted_show, book?.latestChapterTitle),
                )
            }

            else -> {
                book?.let {
                    uiState = uiState.copy(
                        book = it.copy(),
                        tocText = getString(R.string.toc_s, it.durChapterTitle),
                        latestText = getString(R.string.lasted_show, it.latestChapterTitle),
                    )
                }
            }
        }
    }

    private fun upGroup(book: Book) {
        uiState = uiState.copy(
            groupText = getString(R.string.group_s, getString(R.string.no_group)),
        )
        viewModel.loadGroup(book.group) {
            if (viewModel.getBook(false) !== book) return@loadGroup
            uiState = uiState.copy(
                groupText = getString(
                    R.string.group_s,
                    it?.takeIf(String::isNotEmpty) ?: getString(R.string.no_group),
                ),
            )
        }
    }

    private fun changeCover() {
        viewModel.getBook()?.let {
            showDialogFragment(ChangeCoverDialog(it))
        }
    }

    private fun showCoverPreview() {
        viewModel.getBook()?.getDisplayCover()?.let { path ->
            showDialogFragment(PhotoDialog(path, isBook = true))
        }
    }

    private fun clickRead() {
        viewModel.getBook()?.let { current ->
            if (current.isWebFile) {
                showWebFileDownloadAlert(::readBook)
            } else {
                readBook(current)
            }
        }
    }

    private fun clickListen() {
        viewModel.getBook()?.let { current ->
            if (!current.supportsReadAloud) return
            readAloudBook(current)
        }
    }

    private fun clickShelf() {
        viewModel.getBook()?.let { current ->
            if (viewModel.inBookshelf) {
                deleteBook()
            } else if (current.isWebFile) {
                showWebFileDownloadAlert()
            } else {
                viewModel.addToBookshelf(::updateInBookshelfState)
            }
        }
    }

    private fun changeGroup() {
        val book = viewModel.getBook() ?: return
        BookshelfBookGroupSheet(this, listOf(book)) { groupId ->
            if (viewModel.getBook(false) === book) {
                book.group = groupId
                val onSaved: (Book) -> Unit = { saved ->
                    updateBookSnapshot(saved)
                    upGroup(saved)
                }
                if (viewModel.inBookshelf) {
                    viewModel.saveBook(book, onSaved)
                } else if (groupId != 0L) {
                    viewModel.addToBookshelf { viewModel.getBook(false)?.let(onSaved) }
                }
            }
        }.show()
    }

    private fun editCurrentSource() {
        viewModel.getBook()?.let { current ->
            if (current.isLocal) return
            if (!appDb.bookSourceDao.has(current.origin)) {
                toastOnUi(R.string.error_no_source)
                return
            }
            editSourceResult.launch { putExtra("sourceUrl", current.origin) }
        }
    }

    private fun changeSource() {
        viewModel.getBook()?.let { current ->
            if (!current.menuCapabilities.changeSource) return
            showDialogFragment(ChangeBookSourceDrawer(current.name, current.author))
        }
    }

    private fun openChapterListFromUi() {
        if (viewModel.currentChapterList().isNullOrEmpty()) {
            toastOnUi(R.string.chapter_list_empty)
            return
        }
        viewModel.getBook()?.let { current ->
            if (!viewModel.inBookshelf) {
                viewModel.saveBook(current) {
                    viewModel.saveChapterList(::openChapterList)
                }
            } else {
                openChapterList()
            }
        }
    }

    private fun clickAuthor(longClick: Boolean) {
        viewModel.getBook(false)?.let { current ->
            SourceCallBack.callBackBtn(
                this,
                if (longClick) SourceCallBack.LONG_CLICK_AUTHOR else SourceCallBack.CLICK_AUTHOR,
                viewModel.bookSource,
                current,
                null,
                result = current.author,
            ) { SearchActivity.start(this, current.author) }
        }
    }

    private fun clickBookName(longClick: Boolean) {
        viewModel.getBook(false)?.let { current ->
            SourceCallBack.callBackBtn(
                this,
                if (longClick) {
                    SourceCallBack.LONG_CLICK_BOOK_NAME
                } else {
                    SourceCallBack.CLICK_BOOK_NAME
                },
                viewModel.bookSource,
                current,
                null,
                result = current.name,
            ) { SearchActivity.start(this, current.name) }
        }
    }

    private fun clickTag(tag: String, longClick: Boolean) {
        val source = viewModel.bookSource ?: return
        val current = viewModel.getBook(false) ?: return
        SourceCallBack.callBackBtn(
            this,
            if (longClick) {
                SourceCallBack.LONG_CLICK_BOOK_LABEL
            } else {
                SourceCallBack.CLICK_BOOK_LABEL
            },
            source,
            current,
            null,
            result = tag,
        ) {
            if (!longClick) SearchActivity.start(this, source, tag)
        }
    }

    private fun upCacheProgress(
        snapshot: BookInfoSnapshot? = viewModel.bookInfo.value,
    ) {
        cacheProgressJob?.cancel()
        if (snapshot == null) {
            uiState = uiState.copy(
                showCache = false,
                hasClearableCache = false,
                cache = BookInfoCacheUiState(),
            )
            return
        }
        val book = snapshot.book.copy()
        uiState = uiState.copy(
            showCache = book.menuCapabilities.showCache,
        )
        cacheProgressJob = lifecycleScope.launch {
            val status = withContext(IO) {
                val chapters = chaptersForBook(book.bookUrl, snapshot.chapters)
                    ?: appDb.bookChapterDao.getChapterList(book.bookUrl)
                val scanContext = currentCoroutineContext()
                loadBookCacheStatus(book, chapters) { scanContext.ensureActive() }
            }
            if (viewModel.bookInfo.value === snapshot) {
                uiState = uiState.copy(
                    hasClearableCache = status.hasCache,
                    cache = BookInfoCacheUiState(
                        cached = status.cached,
                        total = status.total,
                        enabled = book.menuCapabilities.download && status.total > 0,
                    ),
                )
            }
        }
    }

    private fun startCacheBook(book: Book) {
        if (!book.menuCapabilities.download) {
            return
        }
        val chapterList = viewModel.currentChapterList(book)
        if (chapterList.isNullOrEmpty()) {
            toastOnUi(R.string.chapter_list_empty)
            return
        }
        val startCache = {
            val end = chapterList.lastIndex.coerceAtLeast(book.lastChapterIndex)
            CacheBook.cacheBookMap[book.bookUrl]?.let {
                if (!it.isStop()) {
                    CacheBook.remove(this, book.bookUrl)
                } else {
                    CacheBook.startManual(this, book, 0, end)
                }
            } ?: CacheBook.startManual(this, book, 0, end)
        }
        if (!viewModel.inBookshelf) {
            viewModel.saveBook(book) {
                viewModel.saveChapterList {
                    startCache()
                }
            }
        } else {
            startCache()
        }
    }

    internal suspend fun loadBookInfoVariables(
        bookUrl: String,
        sourceKey: String,
    ): BookInfoVariableDraft? {
        val current = viewModel.getBook(false) ?: return null
        val source = viewModel.bookSource ?: return null
        if (current.bookUrl != bookUrl || source.getKey() != sourceKey) return null
        val draft = withContext(IO) {
            BookInfoVariableDraft(
                bookUrl = bookUrl,
                sourceKey = sourceKey,
                initialBookValue = current.getCustomVariable(),
                initialSourceValue = source.getVariable(),
                bookComment = source.getDisplayVariableComment(
                    """书籍变量可在js中通过book.getVariable("custom")获取""",
                ),
                sourceComment = source.getDisplayVariableComment("源变量可在js中通过source.getVariable()获取"),
            )
        }
        return draft.takeIf {
            viewModel.getBook(false) === current && viewModel.bookSource === source &&
                draft.matchesContext(current.bookUrl, source.getKey())
        }
    }

    internal fun saveBookInfoVariables(
        draft: BookInfoVariableDraft,
        onCommitted: (BookInfoVariableDraft) -> Unit,
    ): Boolean {
        val current = viewModel.getBook(false) ?: return false
        val source = viewModel.bookSource ?: return false
        return commitBookInfoVariableDraft(
            draft = draft,
            isCurrent = {
                viewModel.getBook(false) === current && viewModel.bookSource === source &&
                    draft.matchesContext(current.bookUrl, source.getKey())
            },
            write = { kind, value ->
                when (kind) {
                    BookInfoVariableKind.Book -> {
                        current.putCustomVariable(value)
                        if (viewModel.inBookshelf) viewModel.saveBook(current)
                    }
                    BookInfoVariableKind.Source -> source.setVariable(value)
                }
            },
            onCommitted = onCommitted,
        )
    }

    private fun deleteBook() {
        viewModel.getBook()?.let { current ->
            if (LocalConfig.bookInfoDeleteAlert) {
                uiState = uiState.copy(
                    deleteDialogVisible = true,
                    deleteOriginal = current.isLocal && LocalConfig.deleteBookOriginal,
                )
            } else {
                performDeleteBook(current, LocalConfig.deleteBookOriginal)
            }
        }
    }

    private fun confirmDeleteBook() {
        val current = viewModel.getBook() ?: return
        val deleteOriginal = current.isLocal && uiState.deleteOriginal
        if (current.isLocal) {
            LocalConfig.deleteBookOriginal = deleteOriginal
        }
        uiState = uiState.copy(deleteDialogVisible = false)
        performDeleteBook(current, deleteOriginal)
    }

    private fun performDeleteBook(book: Book, deleteOriginal: Boolean) {
        SourceCallBack.callBackBook(
            SourceCallBack.DEL_BOOK_SHELF,
            viewModel.bookSource,
            book,
        )
        viewModel.delBook(deleteOriginal) {
            finishDeletedBook()
        }
    }

    private fun openChapterList() {
        viewModel.getBook()?.let {
            tocActivityResult.launch(it.bookUrl)
        }
    }

    private fun showWebFileDownloadAlert(
        onClick: ((Book) -> Unit)? = null,
    ) {
        val webFiles = viewModel.webFiles
        if (webFiles.isEmpty()) {
            toastOnUi("Unexpected webFileData")
            return
        }
        pendingWebFileSuccess = onClick
        pendingArchiveUri = null
        pendingUnsupportedWebFile = null
        uiState = uiState.copy(
            fileDialog = BookInfoFileDialogState.WebFiles(webFiles.map { it.name }),
        )
    }

    private fun selectFileDialogItem(index: Int) {
        when (val dialog = uiState.fileDialog) {
            is BookInfoFileDialogState.WebFiles -> {
                val webFile = viewModel.webFiles.getOrNull(index) ?: return
                uiState = uiState.copy(fileDialog = null)
                handleSelectedWebFile(webFile)
            }
            is BookInfoFileDialogState.ArchiveFiles -> {
                val archiveUri = pendingArchiveUri ?: return
                val name = dialog.items.getOrNull(index) ?: return
                uiState = uiState.copy(fileDialog = null)
                viewModel.importArchiveBook(archiveUri, name, ::completeWebFileImport)
            }
            is BookInfoFileDialogState.UnsupportedFile, null -> Unit
        }
    }

    private fun handleSelectedWebFile(webFile: BookInfoViewModel.WebFile) {
        when {
            webFile.isSupported -> {
                viewModel.importOrDownloadWebFile<Book>(webFile, ::completeWebFileImport)
            }
            webFile.isSupportDecompress -> {
                viewModel.importOrDownloadWebFile<Uri>(webFile) { uri ->
                    viewModel.getArchiveFilesName(uri) { fileNames ->
                        when (fileNames.size) {
                            0 -> {
                                toastOnUi(R.string.unsupport_archivefile_entry)
                                clearPendingFileSelection()
                            }
                            1 -> viewModel.importArchiveBook(
                                uri,
                                fileNames[0],
                                ::completeWebFileImport,
                            )
                            else -> {
                                pendingArchiveUri = uri
                                uiState = uiState.copy(
                                    fileDialog = BookInfoFileDialogState.ArchiveFiles(fileNames),
                                )
                            }
                        }
                    }
                }
            }
            else -> {
                pendingUnsupportedWebFile = webFile
                uiState = uiState.copy(
                    fileDialog = BookInfoFileDialogState.UnsupportedFile(webFile.name),
                )
            }
        }
    }

    private fun completeWebFileImport(book: Book) {
        val callback = pendingWebFileSuccess
        clearPendingFileSelection()
        callback?.invoke(book)
    }

    private fun openUnsupportedWebFile() {
        val webFile = pendingUnsupportedWebFile ?: return
        clearPendingFileSelection()
        viewModel.importOrDownloadWebFile<Uri>(webFile) {
            openFileUri(it, "*/*")
        }
    }

    private fun dismissFileDialog() {
        uiState = uiState.copy(fileDialog = null)
        clearPendingFileSelection()
    }

    private fun clearPendingFileSelection() {
        uiState = uiState.copy(fileDialog = null)
        pendingWebFileSuccess = null
        pendingArchiveUri = null
        pendingUnsupportedWebFile = null
    }

    private fun readBook(book: Book) {
        if (!viewModel.inBookshelf) {
            book.addType(BookType.notShelf)
            viewModel.saveBook(book) {
                viewModel.saveChapterList {
                    viewModel.getBook(false)?.let { startReadActivity(it) }
                }
            }
        } else {
            viewModel.saveBook(book) { saved -> startReadActivity(saved) }
        }
    }

    private fun readAloudBook(book: Book) {
        if (!viewModel.inBookshelf) {
            book.addType(BookType.notShelf)
            viewModel.saveBook(book) {
                viewModel.saveChapterList {
                    viewModel.getBook(false)?.takeIf { it.supportsReadAloud }?.let(::startReadAloudPlayer)
                }
            }
        } else {
            viewModel.saveBook(book) { saved ->
                if (saved.supportsReadAloud) startReadAloudPlayer(saved)
            }
        }
    }

    private fun startReadAloudPlayer(book: Book) {
        lifecycleScope.launch {
            val prepared = ReadAloudLauncher.prepareState(
                book = book,
                inBookshelf = viewModel.inBookshelf,
                chapterChanged = chapterChanged
            )
            if (prepared) {
                ReadAloudLauncher.openPlayer(this@BookInfoActivity, autoStart = true)
            } else {
                toastOnUi(ReadBook.msg ?: "初始化听书失败")
            }
        }
    }

    private fun startReadActivity(book: Book, bookmarkTime: Long = -1L) {
        when {
            book.isAudio -> readBookResult.launch(
                Intent(this, AudioPlayActivity::class.java)
                    .putExtra("bookUrl", book.bookUrl)
                    .putExtra("inBookshelf", viewModel.inBookshelf)
                    .also(AudioPlayActivity::applyAutoStart)
            )
            book.isVideo -> readBookResult.launch(
                Intent(this, VideoPlayerActivity::class.java)
                    .putExtra("bookUrl", book.bookUrl)
                    .putExtra("inBookshelf", viewModel.inBookshelf)
            )

            else -> readBookResult.launch(
                Intent(
                    this,
                    if (!book.isLocal && book.isImage && AppConfig.showMangaUi) ReadMangaActivity::class.java
                    else ReadBookActivity::class.java
                )
                    .putExtra("bookUrl", book.bookUrl)
                    .putExtra("inBookshelf", viewModel.inBookshelf)
                    .putExtra("chapterChanged", chapterChanged)
                    .apply { if (bookmarkTime >= 0) putExtra("bookmarkTime", bookmarkTime) }
            )
        }
    }

    override val oldBook: Book?
        get() = viewModel.getBook(false)

    override fun changeTo(source: BookSource, book: Book, toc: List<BookChapter>) {
        viewModel.changeTo(source, book, toc)
    }

    override fun coverChangeTo(coverUrl: String) {
        viewModel.getBook(false)?.let { book ->
            book.customCoverUrl = coverUrl
            uiState = uiState.copy(
                book = book.copy(),
                coverRevision = uiState.coverRevision + 1,
            )
            if (viewModel.inBookshelf) {
                viewModel.saveBook(book)
            }
        }
    }

    private fun upWaitDialogStatus(isShow: Boolean) {
        val showText = "Loading....."
        if (isShow) {
            waitDialog.run {
                setText(showText)
                show()
            }
        } else {
            waitDialog.dismiss()
        }
    }

     override fun onStart() {
         super.onStart()
         if (initGetter) {
             glideImageGetter.start()
         }
     }

     override fun onStop() {
         super.onStop()
         if (initGetter) {
             glideImageGetter.stop()
         }
     }

    override fun onDestroy() {
        cacheProgressJob?.cancel()
        destroyWeb()
        super.onDestroy()
        if (initGetter) {
            glideImageGetter.clear()
        }
    }

    private fun destroyWeb() {
        webIntroLoadGeneration += 1
        pooledWebView?.let {
            it.realWebView.setBackgroundColor(Color.WHITE)
            WebViewPool.release(it)
        }
        pooledWebView = null
        webIntroSourceUrl = null
    }

    private companion object {
        const val STATE_VISITS = "bookInfoVisits"
    }
}
