package io.legado.app.ui.config

import android.graphics.Typeface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.NgInterfaceFontStore
import io.legado.app.help.font.FontDirectoryCatalog
import io.legado.app.help.font.FontFileEntry
import io.legado.app.help.font.FontLibraryStore
import io.legado.app.help.font.FontUsageInspector
import io.legado.app.help.font.FontUsageReference
import io.legado.app.ui.design.components.compose.*
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.font.FontDeletionConfirmDialog
import io.legado.app.ui.font.FontDeletionRequest
import io.legado.app.ui.font.FontSearchBar
import io.legado.app.ui.font.filterFonts
import io.legado.app.ui.font.fontListMessage
import io.legado.app.ui.font.rememberDeletionTarget
import io.legado.app.utils.SelectDirectoryContract
import io.legado.app.utils.getPrefString
import io.legado.app.utils.postEvent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

private data class InterfaceFontEntry(val uri: String, val name: String, val source: FontFileEntry? = null)
private data class InterfaceFontSelectionRequest(val entry: InterfaceFontEntry, val id: Long)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ThemeInterfaceFontEditorSheet(
    onDismissRequest: () -> Unit,
    preferredFontPath: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val names = stringArrayResource(R.array.system_typefaces)
    val fontRevision by NgInterfaceFontStore.revision.collectAsState()
    val openedAtRevision = rememberSaveable { fontRevision }
    val choice = remember(fontRevision) { NgInterfaceFontStore.choice(context) }
    val chosenName = remember(fontRevision) { NgInterfaceFontStore.name(context) }
    var customTab by rememberSaveable { mutableStateOf(preferredFontPath != null || choice !in NgInterfaceFontStore.systemChoices) }
    var directory by rememberSaveable {
        mutableStateOf(context.getPrefString(NgInterfaceFontStore.DIRECTORY)
            ?: context.getPrefString(PreferKey.fontFolder).orEmpty())
    }
    var query by rememberSaveable { mutableStateOf("") }
    val selectionGate = remember { InterfaceFontSelectionGate() }
    var selection by remember { mutableStateOf<InterfaceFontSelectionRequest?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingDeletion by remember { mutableStateOf<FontDeletionRequest?>(null) }
    var deletionBusy by remember { mutableStateOf(false) }
    val libraryRevision by FontLibraryStore.revision.collectAsState()
    LaunchedEffect(libraryRevision) {
        directory = context.getPrefString(NgInterfaceFontStore.DIRECTORY)
            ?: context.getPrefString(PreferKey.fontFolder).orEmpty()
    }
    DisposableEffect(selectionGate) {
        onDispose { selectionGate.invalidate() }
    }
    val dismissSheet: () -> Unit = {
        selectionGate.invalidate()
        selection = null
        onDismissRequest()
        // Compose updates live; recreate old View hosts only after this sheet has closed.
        if (NgInterfaceFontStore.revision.value != openedAtRevision) postEvent(EventBus.RECREATE, "")
    }
    LaunchedEffect(selection) {
        val request = selection ?: return@LaunchedEffect
        error = null
        try {
            val prepared = NgInterfaceFontStore.load(
                context,
                request.entry.uri,
                reloadFromSource = request.entry.uri !in NgInterfaceFontStore.systemChoices,
            )
            currentCoroutineContext().ensureActive()
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val subfolder = request.entry.source?.relativeFolder
                    ?: NgInterfaceFontStore.choiceSubfolder(context).takeIf { request.entry.uri == choice }
                NgInterfaceFontStore.saveIfCurrent(context, request.entry.uri, request.entry.name, prepared, subfolder) { apply ->
                    selectionGate.commitIfCurrent(request.id, apply)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (selectionGate.isCurrent(request.id)) error = "字体无法应用：${failure.localizedMessage}"
        }
    }
    val directoryPicker = rememberLauncherForActivityResult(SelectDirectoryContract()) { result ->
        result.uri?.let { uri ->
            selectionGate.invalidate()
            selection = null
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { FontDirectoryCatalog.registerDirectory(uri) }
                    directory = uri.toString()
                    query = ""
                    error = null
                    customTab = true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    context.toastOnUi("字体目录无法读取：${error.localizedMessage}")
                }
            }
        }
    }
    val base = NgTheme.snapshot
    ModalBottomSheet(
        onDismissRequest = { if (!deletionBusy) dismissSheet() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.Transparent, contentColor = Color(base.colors.onSurface),
        shape = RectangleShape, dragHandle = null,
    ) {
        // Start discovery with the sheet's own composition. A fast scan can finish before
        // the dialog's first frame if it is launched by the outer activity composition.
        var entries by remember { mutableStateOf(emptyList<InterfaceFontEntry>()) }
        var loadingList by remember { mutableStateOf(true) }
        var loadFailed by remember { mutableStateOf(false) }
        val listState = rememberLazyListState()
        LaunchedEffect(query, customTab) { listState.scrollToItem(0) }
        LaunchedEffect(libraryRevision, fontRevision, customTab, preferredFontPath) {
            if (!customTab) return@LaunchedEffect
            loadingList = true
            try {
                val snapshot = FontDirectoryCatalog.scanForPicker()
                entries = withContext(Dispatchers.IO) {
                    val selectedIdentity = choice.takeUnless { it in NgInterfaceFontStore.systemChoices }
                        ?.let(FontDirectoryCatalog::identity)
                    FontDirectoryCatalog.prioritize(snapshot.entries, preferredFontPath).map { font ->
                        InterfaceFontEntry(if (font.id == selectedIdentity) choice else font.uri, font.name, font)
                    }
                }
                loadFailed = snapshot.errors.isNotEmpty()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                entries = emptyList()
                loadFailed = true
            }
            loadingList = false
        }
        NgBottomDrawerSurface(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.60f),
            contentCardStyle = NgDrawerContentCardStyle.ADAPTIVE,
        ) {
            val color = Color(NgTheme.colors.onSurface)
            Column(Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 14.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    NgThemeSheetActionButton(
                        onClick = { directoryPicker.launch(SelectDirectoryContract.Request(initialUri = directory.takeIf { it.startsWith("content:") }?.let(Uri::parse))) },
                        contentDescription = stringResource(R.string.add_font_directory),
                        enabled = customTab,
                    ) {
                        Icon(painterResource(R.drawable.ic_create_folder_outline), null, Modifier.size(20.dp),
                            tint = Color(NgTheme.colors.primary).copy(alpha = if (customTab) 1f else .38f))
                    }
                    Text(stringResource(R.string.interface_font), Modifier.weight(1f), color = color,
                        fontSize = 21.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                    Spacer(Modifier.width(44.dp))
                }
                Spacer(Modifier.height(10.dp))
                TabRow(
                    selectedTabIndex = if (customTab) 1 else 0,
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = Color.Transparent,
                    contentColor = Color(NgTheme.colors.primary),
                ) {
                    listOf(R.string.font_mode_system, R.string.font_mode_custom).forEachIndexed { index, label ->
                        val selected = index == (if (customTab) 1 else 0)
                        Tab(
                            selected = selected,
                            onClick = { customTab = index == 1 },
                            text = {
                                Text(
                                    text = stringResource(label),
                                    color = Color(if (selected) NgTheme.colors.primary else NgTheme.colors.onSurface),
                                    fontSize = 14.sp,
                                )
                            },
                        )
                    }
                }
                Spacer(Modifier.height(if (customTab) 8.dp else 16.dp))
                error?.let { Text(it, color = Color(NgTheme.colors.error), fontSize = 12.sp) }
                val available = remember(entries, choice, chosenName) {
                    if (choice !in NgInterfaceFontStore.systemChoices && entries.none { it.uri == choice }) {
                        listOf(InterfaceFontEntry(choice, chosenName.ifBlank { Uri.parse(choice).lastPathSegment.orEmpty() })) + entries
                    } else entries
                }
                if (customTab) {
                    FontSearchBar(
                        query = query,
                        onQueryChange = { query = it },
                        partial = !loadingList && loadFailed && available.isNotEmpty(),
                        containerColor = ngContentCardColor(),
                    )
                    Spacer(Modifier.height(8.dp))
                }
                val rows = when {
                    !customTab -> NgInterfaceFontStore.systemChoices.mapIndexed { i, value -> InterfaceFontEntry(value, names[i]) }
                    loadingList -> emptyList()
                    else -> remember(available, query) { available.filterFonts(query) { it.name } }
                }
                if (customTab && rows.isEmpty()) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text(
                            stringResource(fontListMessage(loadingList, loadFailed, available.isNotEmpty())),
                            color = Color(NgTheme.colors.onSurfaceVariant),
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(rows, key = { it.uri }) { font ->
                        val selected = choice == font.uri
                        var unreadable by remember(font.uri, libraryRevision, selected) { mutableStateOf(false) }
                        val displayedFontFamily = if (customTab && selected) {
                            // 已选字体已随主题生效。同一文件重新加载时，名称和示例直接跟随当前界面字体。
                            NgTheme.fontFamily
                        } else {
                            val fontTypeface by produceState<Typeface?>(
                                font.uri.takeIf { it in NgInterfaceFontStore.systemChoices }
                                    ?.let(NgInterfaceFontStore::systemTypeface),
                                font.uri,
                                loadingList,
                            ) {
                                if (!customTab) return@produceState
                                value = runCatching { NgInterfaceFontStore.load(context, font.uri).typeface }
                                    .onFailure { if (it is CancellationException) throw it }.getOrNull()
                                unreadable = value == null
                            }
                            val preview = fontTypeface
                            remember(preview) { preview?.let(::FontFamily) }
                        }
                        val file = font.source
                        val target = rememberDeletionTarget(file)
                        val deleteAction: (@Composable () -> Unit)? = if (file != null && customTab) {
                            {
                                val enabled = target != null && !loadingList && !deletionBusy
                                Box(
                                    modifier = Modifier.fillMaxSize().clickable(
                                        enabled = enabled,
                                        role = Role.Button,
                                        onClick = {
                                            val pinned = target ?: return@clickable
                                            selectionGate.invalidate()
                                            selection = null
                                            error = null
                                            deletionBusy = true
                                            scope.launch {
                                                try {
                                                    val usages = withContext(Dispatchers.IO) {
                                                        FontUsageInspector.deletionUsageReferences(listOf(pinned.uri))
                                                    }
                                                    pendingDeletion = FontDeletionRequest(pinned, usages)
                                                } catch (cancelled: CancellationException) {
                                                    throw cancelled
                                                } catch (failure: Exception) {
                                                    context.toastOnUi(failure.localizedMessage ?: "无法检查字体使用情况")
                                                } finally {
                                                    deletionBusy = false
                                                }
                                            }
                                        },
                                    ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_bgm_menu_delete),
                                        contentDescription = "${stringResource(R.string.delete)} ${font.name}",
                                        modifier = Modifier.size(20.dp),
                                        tint = Color(NgTheme.colors.error).copy(alpha = if (enabled) 1f else .38f),
                                    )
                                }
                            }
                        } else null
                        val summary = if (unreadable) stringResource(R.string.font_preview_failed) else file?.sourceLabel
                        NgManagementListCard(
                            title = font.name,
                            summary = summary,
                            trailingContent = deleteAction,
                            selected = selected,
                            containerColor = ngContentCardColor(),
                            titleColor = Color(NgTheme.colors.onSurface),
                            titleFontFamily = displayedFontFamily,
                            size = if (summary == null) NgManagementListCardSize.COMPACT_SINGLE_LINE
                                else NgManagementListCardSize.STANDARD,
                            onClick = {
                                if (!deletionBusy && (!customTab || !loadingList)) {
                                    error = null
                                    selection = InterfaceFontSelectionRequest(font, selectionGate.nextRequest())
                                }
                            },
                        ) {
                            Text("Aa", color = Color(NgTheme.colors.onSurface), fontSize = 20.sp,
                                fontFamily = displayedFontFamily)
                        }
                    }
                }
            }
        }
    }
    pendingDeletion?.let { deletion ->
        FontDeletionConfirmDialog(
            fileName = deletion.file.name,
            usages = deletion.usages,
            busy = deletionBusy,
            onDismissRequest = { pendingDeletion = null },
            onConfirm = {
                deletionBusy = true
                scope.launch {
                    try {
                        FontDirectoryCatalog.delete(
                            deletion.file,
                            confirmedUsages = deletion.usages.map(FontUsageReference::location),
                        )
                        if (choice !in NgInterfaceFontStore.systemChoices &&
                            NgInterfaceFontStore.choice(context) == NgInterfaceFontStore.systemChoices.first()
                        ) {
                            customTab = false
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        context.toastOnUi(failure.localizedMessage ?: "字体删除失败")
                    } finally {
                        deletionBusy = false
                        pendingDeletion = null
                    }
                }
            },
        )
    }
}
