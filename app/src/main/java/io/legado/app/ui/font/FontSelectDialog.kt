package io.legado.app.ui.font

import android.content.DialogInterface
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import java.io.File
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.bundleOf
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.NgDrawerAppearanceConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.font.FontLibraryStore
import io.legado.app.help.font.FontDirectoryCatalog
import io.legado.app.help.font.FontFileEntry
import io.legado.app.help.font.FontUsageInspector
import io.legado.app.help.font.FontUsageReference
import io.legado.app.help.font.SYSTEM_DEFAULT_FONT
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.read.ReadDrawerStyle
import io.legado.app.ui.book.read.readFloatingGlassStyle
import io.legado.app.ui.book.read.config.ReadSettingsBackButton
import io.legado.app.ui.book.read.config.ReadSettingsDialogFragment
import io.legado.app.ui.book.read.config.returnToReadStyleAdjustOnDismiss
import io.legado.app.ui.book.read.config.ReadConfigDock
import io.legado.app.ui.config.NgThemeSheetActionButton
import io.legado.app.ui.design.components.compose.NgDialogBody
import io.legado.app.ui.design.components.compose.NgDialogColorMode
import io.legado.app.ui.design.components.compose.NgGlassSurface
import io.legado.app.ui.design.components.compose.NgLongDrawerHeader
import io.legado.app.ui.design.components.compose.NgLongDrawerHeaderTitleStyle
import io.legado.app.ui.design.components.compose.NgLongDrawerHeaderVariant
import io.legado.app.ui.design.components.compose.NgMaterialRole
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.utils.FileDoc
import io.legado.app.utils.RealPathUtil
import io.legado.app.utils.SelectDirectoryContract
import io.legado.app.utils.getPrefString
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.postEvent
import io.legado.app.utils.putPrefString
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ReaderFontFile(val entry: FontFileEntry?, val document: FileDoc)

internal fun readerFontFiles(
    entries: List<FontFileEntry>,
    selected: String,
    preferred: String?,
): List<ReaderFontFile> {
    val selectedIdentity = FontUsageInspector.normalizePath(selected)
    val listed = FontDirectoryCatalog.prioritize(entries, preferred).map { entry ->
        val reference = if (entry.id == selectedIdentity) selected else entry.uri
        val document = FileDoc(entry.name, false, entry.size, 0L, readerFontUri(reference))
        ReaderFontFile(entry, document)
    }
    if (selectedIdentity == null || entries.any { it.id == selectedIdentity }) return listed

    // Imported presets can use a font directly from their package, outside the library.
    val uri = readerFontUri(selected)
    if (uri.scheme != "file") return listed
    val file = File(selectedIdentity)
    if (!file.isFile || !file.canRead()) return listed
    val current = ReaderFontFile(
        entry = null,
        document = FileDoc(file.nameWithoutExtension, false, file.length(), file.lastModified(), uri),
    )
    return if (preferred == null) listOf(current) + listed else listed + current
}

private fun readerFontUri(reference: String): Uri =
    if (reference.startsWith('/')) Uri.fromFile(File(reference)) else Uri.parse(reference)

/** 正文和标题共用阅读设置子抽屉，选择后立即预览。 */
class FontSelectDialog : ReadSettingsDialogFragment() {

    companion object {
        private const val MODE_SYSTEM = 0
        private const val MODE_CUSTOM = 1
        private const val ARG_TITLE_FONT = "titleFont"
        private const val ARG_READER_BODY_FONT = "readerBodyFont"
        private const val ARG_READER_TITLE_FONT = "readerTitleFont"
        private const val ARG_PREFERRED_FONT_PATH = "preferredFontPath"
        private const val ARG_PARENT_HEIGHT = "parentHeightFraction"

        fun forTitle(): FontSelectDialog = FontSelectDialog().apply {
            arguments = bundleOf(ARG_TITLE_FONT to true)
        }

        fun forReaderBody(
            preferredFontPath: String? = null, parentHeightFraction: Float = 0f,
        ): FontSelectDialog = FontSelectDialog().apply {
            arguments = bundleOf(
                ARG_READER_BODY_FONT to true,
                ARG_PREFERRED_FONT_PATH to preferredFontPath,
                ARG_PARENT_HEIGHT to parentHeightFraction,
            )
        }

        fun forReaderTitle(
            preferredFontPath: String? = null, parentHeightFraction: Float = 0f,
        ): FontSelectDialog = FontSelectDialog().apply {
            arguments = bundleOf(
                ARG_TITLE_FONT to true,
                ARG_READER_TITLE_FONT to true,
                ARG_PREFERRED_FONT_PATH to preferredFontPath,
                ARG_PARENT_HEIGHT to parentHeightFraction,
            )
        }
    }

    private val isTitleFont: Boolean
        get() = arguments?.getBoolean(ARG_TITLE_FONT) == true

    private val isReaderBodyFont: Boolean
        get() = arguments?.getBoolean(ARG_READER_BODY_FONT) == true

    private val isReaderTitleFont: Boolean
        get() = arguments?.getBoolean(ARG_READER_TITLE_FONT) == true

    private val preferredFontPath: String?
        get() = arguments?.getString(ARG_PREFERRED_FONT_PATH)

    private var fontMode by mutableIntStateOf(MODE_SYSTEM)
    private var selectedFontPath by mutableStateOf("")
    private var selectedSystemFont by mutableIntStateOf(0)
    private var readerPreviewHost: ReadBookActivity? = null
    // null 表示搜索已收起，空字符串表示刚展开、尚未输入。
    private var fontQuery by mutableStateOf<String?>(null)

    private val selectFontDir = registerForActivityResult(SelectDirectoryContract()) { result ->
        result.uri?.let {
            putPrefString(PreferKey.fontFolder, it.toString())
            fontMode = MODE_CUSTOM
            fontQuery = null
            if (it.isContentScheme()) {
                kotlin.runCatching {
                    requireContext().contentResolver.takePersistableUriPermission(
                        it,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }.onFailure { error ->
                    AppLog.put("保存字体目录读取权限失败\n${error.localizedMessage}", error)
                }
            }
            FontLibraryStore.notifyChanged()
        }
    }

    override fun createReaderSettingsContent(): @Composable () -> Unit {
        if ((isReaderBodyFont || isReaderTitleFont) && readerPreviewHost == null) {
            (activity as? ReadBookActivity)?.let {
                it.beginReadConfigPreview()
                readerPreviewHost = it
            }
        }
        selectedFontPath = currentFontPath()
        selectedSystemFont = AppConfig.systemTypefaces
        fontMode = if (preferredFontPath == null &&
            (selectedFontPath.isEmpty() || selectedFontPath == SYSTEM_DEFAULT_FONT)
        ) MODE_SYSTEM else MODE_CUSTOM
        return { FontSelectContent() }
    }

    override fun onDismiss(dialog: DialogInterface) {
        if (isReaderBodyFont || isReaderTitleFont) ReadBookConfig.save()
        endReaderPreview()
        super.onDismiss(dialog)
        returnToReadStyleAdjustOnDismiss()
    }

    override fun onDestroyView() {
        endReaderPreview()
        super.onDestroyView()
    }

    private fun endReaderPreview() {
        readerPreviewHost?.let {
            readerPreviewHost = null
            it.endReadConfigPreview()
        }
    }

    @Composable
    private fun FontSelectContent() {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val libraryRevision by FontLibraryStore.revision.collectAsState()
        var fontManager by rememberSaveable { mutableStateOf(false) }
        var returnToFontMode by rememberSaveable { mutableStateOf<Int?>(null) }
        val deletionMode = returnToFontMode != null
        val customTab = deletionMode || fontMode == MODE_CUSTOM
        var refresh by remember { mutableIntStateOf(0) }
        var customFonts by remember { mutableStateOf(emptyList<ReaderFontFile>()) }
        var loadingFontFiles by remember { mutableStateOf(true) }
        var loadFailed by remember { mutableStateOf(false) }
        val availableFonts = remember(customFonts, deletionMode) {
            if (deletionMode) customFonts.filter { it.entry != null } else customFonts
        }
        val query = fontQuery.orEmpty()
        val visibleFonts = remember(availableFonts, query) {
            availableFonts.filterFonts(query) { it.document.name }
        }
        val listState = rememberLazyListState()
        LaunchedEffect(query) { listState.scrollToItem(0) }
        var pendingDeletion by remember { mutableStateOf<FontDeletionRequest?>(null) }
        var deletionBusy by remember { mutableStateOf(false) }
        val goBack: () -> Unit = {
            if (!deletionBusy && pendingDeletion == null) {
                when {
                    fontQuery != null -> fontQuery = null
                    deletionMode -> {
                        returnToFontMode?.let { fontMode = it }
                        returnToFontMode = null
                    }
                    else -> dismissAllowingStateLoss()
                }
            }
        }
        BackHandler(enabled = deletionMode || fontQuery != null, onBack = goBack)

        fun requestDeletion(file: FontFileEntry) {
            if (returnToFontMode == null || !file.canDelete || loadingFontFiles ||
                deletionBusy || pendingDeletion != null
            ) return
            deletionBusy = true
            scope.launch {
                try {
                    val usages = withContext(Dispatchers.IO) {
                        FontUsageInspector.deletionUsageReferences(listOf(file.uri))
                    }
                    pendingDeletion = FontDeletionRequest(file, usages)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    context.toastOnUi(failure.localizedMessage ?: "无法检查字体使用情况")
                } finally {
                    deletionBusy = false
                }
            }
        }

        // A successful listing belongs to this drawer only. Switching tabs can reuse it.
        var listed by remember(libraryRevision, fontManager, refresh) { mutableStateOf(false) }
        LaunchedEffect(libraryRevision, fontManager, customTab, refresh) {
            if (!customTab || fontManager || listed) return@LaunchedEffect
            loadingFontFiles = true
            customFonts = emptyList()
            val preferred = preferredFontPath
            try {
                FontDirectoryCatalog.pickerSnapshots().collect { snapshot ->
                    // A choice made during a slow scan may use a different grant for the same file.
                    val selected = selectedFontPath
                    customFonts = withContext(Dispatchers.IO) {
                        readerFontFiles(snapshot.entries, selected, preferred)
                    }
                    loadFailed = snapshot.errors.isNotEmpty()
                    loadingFontFiles = !snapshot.complete
                    listed = snapshot.complete && !loadFailed
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                customFonts = emptyList()
                loadFailed = true
                loadingFontFiles = false
                AppLog.put("加载字体文件失败\n${failure.localizedMessage}", failure)
            }
        }
        val systemFonts = resources.getStringArray(R.array.system_typefaces)
        val systemNames = if (isTitleFont) {
            listOf(getString(R.string.read_title_follow_body_font), systemFonts.first())
        } else {
            systemFonts.toList()
        }
        val fontTitle = getString(if (isTitleFont) R.string.read_title_font else R.string.body_font)
        val screenHeight = LocalConfiguration.current.screenHeightDp.dp
        val maxHeight = screenHeight * ReadDrawerStyle.SETTINGS_MAX_HEIGHT_FRACTION
        val parentHeight = arguments?.getFloat(ARG_PARENT_HEIGHT)?.takeIf { it > 0f } ?: .58f
        val corner = NgDrawerAppearanceConfig.DEFAULT_CORNER_RADIUS_DP.dp
        NgGlassSurface(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                .heightIn(min = (screenHeight * parentHeight).coerceAtMost(maxHeight), max = maxHeight),
            shape = RoundedCornerShape(topStart = corner, topEnd = corner),
            style = readFloatingGlassStyle(),
            role = NgMaterialRole.OVERLAY,
            liquidCornerRadius = corner,
            contentPadding = PaddingValues(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 12.dp),
        ) {
            NgLongDrawerHeader(
                title = if (deletionMode) stringResource(R.string.font_delete_mode_title) else fontTitle,
                titleFontWeight = FontWeight.Normal,
                titleStyle = NgLongDrawerHeaderTitleStyle.READER_COMPACT,
                centerTitle = true,
                variant = NgLongDrawerHeaderVariant.ROUND_ACTIONS_TRAILING_GROUP,
                navigationContent = { ReadSettingsBackButton(onClick = goBack, enabled = !deletionBusy) },
                centeredTrailingContent = {
                    Row {
                        if (customTab) {
                            FontHeaderAction(
                                iconRes = R.drawable.ic_search,
                                description = stringResource(if (fontQuery == null) R.string.search else R.string.font_search_collapse),
                                active = fontQuery != null,
                                enabled = !deletionBusy,
                                onClick = { fontQuery = if (fontQuery == null) "" else null },
                            )
                        }
                        if (!deletionMode) {
                            FontHeaderAction(
                                iconRes = R.drawable.ic_reader_font_folder_add,
                                description = stringResource(R.string.add_font_directory),
                                enabled = customTab,
                                onClick = ::openFolder,
                            )
                            FontHeaderAction(
                                iconRes = R.drawable.ic_settings,
                                description = "字体管理",
                                onClick = {
                                    if (isReaderBodyFont || isTitleFont) {
                                        returnToFontMode = fontMode
                                    } else {
                                        fontManager = true
                                    }
                                },
                            )
                        }
                    }
                },
            )
            if (!deletionMode) {
                Spacer(Modifier.height(8.dp))
                ReadConfigDock(
                    labels = listOf(
                        getString(R.string.font_mode_system),
                        getString(R.string.font_mode_custom),
                    ),
                    selectedIndex = fontMode,
                    onSelected = {
                        if (it == MODE_SYSTEM) fontQuery = null
                        fontMode = it
                    },
                    accessibilityLabel = fontTitle,
                )
            }
            Spacer(Modifier.height(if (deletionMode) 12.dp else 8.dp))
            val partial = !loadingFontFiles && loadFailed && availableFonts.isNotEmpty()
            if (customTab && (fontQuery != null || partial)) {
                FontSearchBar(
                    query = fontQuery,
                    onQueryChange = { fontQuery = it },
                    partial = partial,
                    autoFocus = true,
                    containerColor = ReadDrawerStyle.dockSurfaceColor(alpha = .56f),
                )
                Spacer(Modifier.height(6.dp))
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(min = 112.dp),
            ) {
                if (!customTab) {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().selectableGroup(),
                        contentPadding = PaddingValues(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(systemNames) { index, name ->
                            val typeface = when {
                                isTitleFont -> Typeface.DEFAULT
                                index == 1 -> Typeface.SERIF
                                index == 2 -> Typeface.MONOSPACE
                                else -> Typeface.SANS_SERIF
                            }
                            val selected = when (selectedFontPath) {
                                SYSTEM_DEFAULT_FONT -> index == if (isTitleFont) 1 else 0
                                "" -> index == if (isTitleFont) 0 else selectedSystemFont
                                else -> false
                            }
                            FontRow(
                                name = name,
                                typeface = typeface,
                                selected = selected,
                                onClick = { selectSystemFont(index) },
                            )
                        }
                    }
                } else if (visibleFonts.isEmpty()) {
                    NgDialogBody(
                        text = stringResource(fontListMessage(
                            loadingFontFiles, loadFailed, availableFonts.isNotEmpty(), deletionMode,
                        )),
                        modifier = Modifier.align(Alignment.Center).padding(20.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = if (deletionMode) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().selectableGroup(),
                        state = listState,
                        contentPadding = PaddingValues(vertical = if (deletionMode) 0.dp else 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(
                            items = visibleFonts,
                            key = { _, item -> item.entry?.id ?: item.document.uri.toString() },
                        ) { _, item ->
                            val document = item.document
                            var unreadable by remember(document, libraryRevision) { mutableStateOf(false) }
                            val typeface by produceState<Typeface?>(
                                null, document.uri, libraryRevision, fontManager,
                            ) {
                                if (fontManager) return@produceState
                                value = loadTypeface(document)
                                unreadable = value == null
                            }
                            val target = rememberDeletionTarget(item.entry.takeIf { deletionMode && !fontManager && !loadingFontFiles })
                            val onDelete: (() -> Unit)? = if (deletionMode) {
                                { target?.let(::requestDeletion) }
                            } else null
                            FontRow(
                                name = document.name,
                                source = item.entry?.sourceLabel,
                                unreadable = unreadable,
                                typeface = typeface,
                                selected = document.toString() == selectedFontPath || document.uri.toString() == selectedFontPath,
                                onClick = { selectCustomFont(document) },
                                enabled = !fontManager && if (deletionMode) target != null && !deletionBusy
                                    else typeface != null,
                                onDelete = onDelete,
                            )
                        }
                    }
                    if (loadingFontFiles) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Color(NgTheme.colors.primary))
                    }
                }
            }
        }
        pendingDeletion?.let { deletion ->
            FontDeletionConfirmDialog(
                fileName = deletion.file.name,
                usages = deletion.usages,
                busy = deletionBusy,
                style = FontDeletionConfirmStyle.READER,
                onDismissRequest = { pendingDeletion = null },
                onConfirm = {
                    if (!deletionBusy && pendingDeletion === deletion) {
                        deletionBusy = true
                        scope.launch {
                            try {
                                FontDirectoryCatalog.delete(
                                    deletion.file,
                                    confirmedUsages = deletion.usages.map(FontUsageReference::location),
                                )
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                context.toastOnUi(failure.localizedMessage ?: "字体删除失败")
                                refresh++
                            } finally {
                                deletionBusy = false
                                pendingDeletion = null
                            }
                            val currentPath = currentFontPath()
                            if (currentPath != selectedFontPath && currentPath == SYSTEM_DEFAULT_FONT) {
                                returnToFontMode = MODE_SYSTEM
                            }
                            selectedFontPath = currentPath
                        }
                    }
                },
            )
        }
        if (fontManager) {
            FontManagerDialog(
                colorMode = NgDialogColorMode.INHERIT_HOST,
                containerColor = readFloatingGlassStyle().containerTop.copy(alpha = 1f),
                onDismissRequest = { fontManager = false },
            )
        }
    }

    @Composable
    private fun FontHeaderAction(
        @DrawableRes iconRes: Int,
        description: String,
        enabled: Boolean = true,
        active: Boolean = false,
        onClick: () -> Unit,
    ) {
        NgThemeSheetActionButton(
            onClick = onClick,
            contentDescription = description,
            enabled = enabled,
            touchSize = 40.dp,
            containerColor = if (active) Color(NgTheme.colors.primary) else ReadDrawerStyle.dockSurfaceColor(alpha = .53f),
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = Color(if (active) NgTheme.colors.onPrimary else NgTheme.colors.secondary)
                    .copy(alpha = if (enabled) 1f else .38f),
                modifier = Modifier.size(20.dp),
            )
        }
    }

    @Composable
    private fun FontRow(
        name: String,
        typeface: Typeface?,
        selected: Boolean,
        onClick: () -> Unit,
        enabled: Boolean = true,
        onDelete: (() -> Unit)? = null,
        source: String? = null,
        unreadable: Boolean = false,
    ) {
        val colors = NgTheme.colors
        val accent = Color(colors.primary)
        val contentColor = Color(colors.onSurface)
        val surface = ReadDrawerStyle.dockSurfaceColor(alpha = .56f)
        val shape = RoundedCornerShape(12.dp)
        val fontFamily = typeface?.let(::FontFamily)
        val cardColor = if (selected) accent.copy(alpha = .10f).compositeOver(surface) else surface
        val outline = if (selected) Modifier.border(1.dp, accent.copy(alpha = .28f), shape) else Modifier
        val selection = if (onDelete == null) {
            Modifier.selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
        } else Modifier
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(shape)
                .background(cardColor)
                .then(outline)
                .then(selection)
                .padding(start = 10.dp, top = 4.dp, end = if (onDelete == null) 12.dp else 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val sampleBackground = if (selected) accent.copy(alpha = .12f) else contentColor.copy(alpha = .06f)
            Box(
                modifier = Modifier
                    .sizeIn(minWidth = 36.dp, minHeight = 36.dp)
                    .background(sampleBackground, RoundedCornerShape(8.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Aa",
                    color = if (selected) accent else Color(colors.onSurfaceVariant),
                    fontFamily = fontFamily,
                    fontSize = 18.sp,
                    maxLines = 1,
                )
            }
            Column(Modifier.weight(1f).padding(start = 10.dp, end = 8.dp)) {
                Text(
                    text = name,
                    color = contentColor,
                    fontSize = 16.sp,
                    fontFamily = fontFamily,
                )
                if (source != null) {
                    Text(text = source, color = Color(colors.onSurfaceVariant), fontSize = 12.sp, lineHeight = 16.sp)
                }
                if (unreadable) {
                    Text(stringResource(R.string.font_preview_failed), color = Color(colors.error), fontSize = 12.sp)
                }
                if (onDelete != null && selected) {
                    Text(
                        text = stringResource(R.string.ng_theme_in_use),
                        color = Color(colors.secondary),
                        fontSize = 12.sp,
                    )
                }
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete, enabled = enabled, modifier = Modifier.size(48.dp)) {
                    Icon(
                        painter = painterResource(R.drawable.ic_bgm_menu_delete),
                        contentDescription = "${stringResource(R.string.delete)} $name",
                        tint = Color(colors.secondary).copy(alpha = if (enabled) 1f else .38f),
                        modifier = Modifier.size(22.dp),
                    )
                }
            } else if (selected) {
                Icon(
                    painter = painterResource(R.drawable.ng_ic_popup_selected),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Spacer(Modifier.size(20.dp))
            }
        }
    }

    private fun openFolder() {
        if (fontMode != MODE_CUSTOM) return
        val initialUri = getPrefString(PreferKey.fontFolder)
            ?.takeIf { it.isContentScheme() }
            ?.let(Uri::parse)
        selectFontDir.launch(SelectDirectoryContract.Request(initialUri = initialUri))
    }

    private suspend fun loadTypeface(item: FileDoc): Typeface? = withContext(fontPreviewDispatcher) {
        try {
            currentCoroutineContext().ensureActive()
            val typeface = if (item.isContentScheme) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    requireContext().contentResolver.openFileDescriptor(item.uri, "r")?.use {
                        Typeface.Builder(it.fileDescriptor).build()
                    }
                } else {
                    Typeface.createFromFile(RealPathUtil.getPath(requireContext(), item.uri))
                }
            } else {
                Typeface.createFromFile(item.uri.path!!)
            }
            currentCoroutineContext().ensureActive()
            typeface
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            // A passive preview may lose its source during deletion; keep diagnostics out of toasts.
            AppLog.put("读取字体 ${item.name} 出错\n${error.localizedMessage}", error)
            null
        }
    }

    private fun selectCustomFont(item: FileDoc) {
        selectedFontPath = item.toString()
        selectFont(selectedFontPath)
    }

    private fun selectSystemFont(index: Int) {
        selectedSystemFont = index
        selectedFontPath = if (isTitleFont && index == 1) SYSTEM_DEFAULT_FONT else ""
        if (!isTitleFont) AppConfig.systemTypefaces = index
        selectFont(selectedFontPath)
    }

    private fun selectFont(path: String) {
        if (isReaderBodyFont) {
            if (path != ReadBookConfig.textFont || path.isEmpty()) {
                ReadBookConfig.textFont = path
                postEvent(EventBus.UP_CONFIG, arrayListOf(2, 5))
            }
        } else if (isReaderTitleFont) {
            if (path != ReadBookConfig.titleFont) {
                ReadBookConfig.titleFont = path
                ReadBookConfig.save()
                postEvent(EventBus.UP_CONFIG, arrayListOf(2, 5))
            }
        } else {
            callBack?.selectFont(path)
        }
    }

    private fun currentFontPath(): String = when {
        isReaderBodyFont -> ReadBookConfig.textFont
        isReaderTitleFont -> ReadBookConfig.titleFont
        else -> callBack?.curFontPath.orEmpty()
    }

    private val callBack: CallBack?
        get() = (parentFragment as? CallBack) ?: (activity as? CallBack)

    interface CallBack {
        fun selectFont(path: String)
        val curFontPath: String
    }
}
