package io.legado.app.ui.book.character

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.res.painterResource
import io.legado.app.ui.config.NgThemeSheetActionButton
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntRect
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import io.legado.app.R
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.*
import io.legado.app.ui.design.theme.NgTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class AlbumPage { GRID, NAME, IMPORT, GENERATE }

@OptIn(ExperimentalFoundationApi::class, ExperimentalGlideComposeApi::class)
@Composable
internal fun CharacterAlbumWorkspace(
    workKey: String,
    album: CharacterPortraitAlbum,
    selectedId: String?,
    basePrompt: String,
    characterGender: String,
    initialTitle: String?,
    initialDescription: String?,
    suggestedStyleId: String?,
    startGeneration: Boolean,
    saved: Boolean,
    accentHeaderActions: Boolean,
    onChange: suspend (CharacterPortraitAlbum) -> Unit,
    onView: (String) -> Unit,
    onClose: () -> Unit,
    onLock: (Boolean) -> Unit = {},
    allowGeneration: Boolean = true,
    onExtract: (suspend (String?) -> ChapterPortraitAppearance)? = null,
    onDraftPromptChange: ((String) -> Unit)? = null,
    adoptOnBack: Boolean = false,
    onCreate: (() -> Unit)? = null,
    canCreate: Boolean = true,
    onSelectAvatar: ((CharacterPortrait) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val generationState = rememberSaveableStateHolder()
    var page by rememberSaveable { mutableStateOf(if (startGeneration) AlbumPage.GENERATE else AlbumPage.GRID) }
    var targetId by rememberSaveable { mutableStateOf(selectedId ?: album.cover?.id) }
    val target = album.images.firstOrNull { it.id == targetId }
    var text by rememberSaveable { mutableStateOf("") }
    var pickedUri by rememberSaveable { mutableStateOf<String?>(null) }
    var replacing by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val untitled = stringResource(R.string.album_untitled)
    fun commit(next: CharacterPortraitAlbum, onFailure: () -> Unit = {}, complete: () -> Unit) {
        if (busy) return
        busy = true
        onLock(true)
        scope.launch {
            try {
                onChange(next)
                error = null
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                onFailure()
                error = context.getString(R.string.ai_image_save_failed)
                return@launch
            } finally {
                busy = false
                onLock(false)
            }
            complete()
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            if (replacing && target != null) {
                commit(album.replace(target.copy(uri = uri.toString(), description = "", prompt = ""))) { page = AlbumPage.GRID }
            } else {
                pickedUri = uri.toString()
                text = ""
                page = AlbumPage.IMPORT
            }
        }
    }
    fun pick(replace: Boolean) {
        replacing = replace
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    fun goBack() {
        if (busy) return
        error = null
        when (page) {
            AlbumPage.GRID -> onClose()
            AlbumPage.GENERATE -> {
                generationState.removeState(AlbumPage.GENERATE.name)
                if (startGeneration) onClose() else page = AlbumPage.GRID
            }
            AlbumPage.IMPORT -> page = if (startGeneration) AlbumPage.GENERATE else AlbumPage.GRID
            AlbumPage.NAME -> page = AlbumPage.GRID
        }
    }

    if (page == AlbumPage.GENERATE) {
        var adopted by remember { mutableStateOf(false) }
        val canImport = startGeneration && !saved && album.images.isEmpty()
        generationState.SaveableStateProvider(AlbumPage.GENERATE.name) {
            BookCharacterPortraitGenerationContent(
                workKey = workKey,
                imagePrompt = basePrompt, initialTitle = if (album.images.isEmpty()) initialTitle.orEmpty() else "",
                characterGender = characterGender,
                initialDescription = if (album.images.isEmpty()) initialDescription.orEmpty() else "",
                suggestedStyleId = suggestedStyleId,
                currentImage = target, album = album, onExtract = onExtract,
                accentHeaderActions = accentHeaderActions,
                onDraftPromptChange = onDraftPromptChange,
                onImport = if (canImport) ({ pick(false) }) else null,
                onAdopt = { image ->
                    onChange(album.add(image))
                    adopted = true
                    onView(image.id)
                },
                onClose = { if (adopted) onClose() else goBack() }, saveImmediately = saved, onSavingChanged = onLock,
                adoptOnBack = adoptOnBack,
                onCreate = onCreate,
                canCreate = canCreate,
            )
        }
        return
    }
    BackHandler { goBack() }
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val isGrid = page == AlbumPage.GRID
    val isEmptyGrid = isGrid && album.images.isEmpty()
    val gridMinHeight = screenHeight * 0.60f
    val header: @Composable () -> Unit = {
        NgLongDrawerHeader(
            title = when(page) {
                AlbumPage.NAME -> stringResource(R.string.album_rename)
                AlbumPage.IMPORT -> stringResource(R.string.import_str)
                else -> stringResource(if (onSelectAvatar == null) R.string.portrait_album else R.string.character_avatar_choose_portrait)
            },
            centerTitle = true, variant = NgLongDrawerHeaderVariant.ROUND_ACTIONS,
            navigationContent = {
                NgThemeSheetActionButton(::goBack, stringResource(R.string.back), enabled = !busy) {
                    Icon(
                        painterResource(R.drawable.ic_chevron_left_20), null, Modifier.size(20.dp),
                        tint = if (accentHeaderActions && !busy) readerCharacterHeaderAccentColor()
                            else Color(NgTheme.colors.onSurface),
                    )
                }
            },
        )
    }
    Column(
        Modifier.fillMaxWidth().heightIn(
            min = if (isGrid) gridMinHeight else 0.dp,
            max = when {
                isEmptyGrid -> gridMinHeight
                isGrid -> screenHeight * 0.80f
                else -> screenHeight * 0.88f
            },
        ).navigationBarsPadding().imePadding().padding(14.dp),
        verticalArrangement = if (isGrid) Arrangement.SpaceBetween else Arrangement.spacedBy(8.dp),
    ) {
        if (!isGrid) header()
        when (page) {
            AlbumPage.GRID -> {
                Column(Modifier.fillMaxWidth().weight(1f, fill = isEmptyGrid), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    header()
                    if (isEmptyGrid) {
                        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.album_empty), Modifier.padding(12.dp), textAlign = TextAlign.Center)
                        }
                    } else {
                        val grid = rememberLazyGridState()
                        var ordered by remember(album) { mutableStateOf(album) }
                        var menuId by remember { mutableStateOf<String?>(null) }
                        val reorder = rememberReorderableLazyGridState(grid) { from, to ->
                            val start = ordered.images.indexOfFirst { it.id == from.key }
                            val end = ordered.images.indexOfFirst { it.id == to.key }
                            if (!busy && start >= 0 && end >= 0) {
                                ordered = ordered.move(ordered.images[start].id, end - start)
                            }
                        }
                        val finishDrag by rememberUpdatedState {
                            onLock(false)
                            if (ordered != album) commit(ordered, onFailure = { ordered = album }) {}
                        }
                        LazyVerticalGrid(
                            state = grid, columns = GridCells.Fixed(2),
                            modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(ordered.images, key = { it.id }) { image ->
                                val title = image.title.ifBlank { untitled }
                                ReorderableItem(reorder, key = image.id, enabled = !busy && onSelectAvatar == null) { dragging ->
                                    Box(Modifier.fillMaxWidth().height(132.dp).clip(RoundedCornerShape(12.dp))) {
                                        val drag = if (!busy && onSelectAvatar == null && album.images.size > 1) Modifier.longPressDraggableHandle(
                                            onDragStarted = { menuId = null; onLock(true) },
                                            onDragStopped = { finishDrag() },
                                        ) else Modifier
                                        GlideImage(model = BookCharacterPortraits.localUri(image.uri), contentDescription = title,
                                            modifier = Modifier.matchParentSize().then(drag).clickable(enabled = !busy) {
                                                if (onSelectAvatar != null) {
                                                    onSelectAvatar(image)
                                                } else {
                                                    onView(image.id)
                                                    onClose()
                                                }
                                            }, contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                                        if (dragging) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.12f)))
                                        if (image.id == album.cover?.id) Text(stringResource(R.string.album_cover),
                                            Modifier.padding(5.dp).background(Color.Black.copy(alpha = 0.58f), RoundedCornerShape(6.dp))
                                                .padding(horizontal = 5.dp, vertical = 1.dp),
                                            color = Color.White, fontSize = 11.sp, lineHeight = 14.sp)
                                        if (onSelectAvatar == null) Box(Modifier.align(Alignment.BottomEnd)) {
                                            var anchor by remember { mutableStateOf<IntRect?>(null) }
                                            IconButton(onClick = { targetId = image.id; menuId = image.id }, enabled = !busy) {
                                                Box(
                                                    Modifier.size(width = 23.dp, height = 17.dp)
                                                        .background(Color.Black.copy(alpha = 0.42f), RoundedCornerShape(6.dp))
                                                        .onGloballyPositioned { coordinates ->
                                                            val position = coordinates.positionInRoot()
                                                            val left = position.x.roundToInt()
                                                            val top = position.y.roundToInt()
                                                            anchor = IntRect(left, top, left + coordinates.size.width, top + coordinates.size.height)
                                                        },
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Icon(painterResource(R.drawable.ic_more_horiz),
                                                        stringResource(R.string.album_manage_image, title), Modifier.size(16.dp), tint = Color.White)
                                                }
                                            }
                                            if (menuId == image.id && anchor != null) {
                                                PortraitActionsMenu(
                                                    anchor = checkNotNull(anchor),
                                                    isCover = image.id == album.cover?.id,
                                                    onDismiss = { menuId = null },
                                                    onAction = { action ->
                                                        menuId = null
                                                        when (action) {
                                                            R.string.album_set_cover -> commit(album.copy(coverId = image.id)) {}
                                                            R.string.album_rename -> { text = image.title; page = AlbumPage.NAME }
                                                            R.string.character_portrait_replace -> pick(true)
                                                            R.string.album_remove -> commit(album.remove(image.id)) {}
                                                        }
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (onSelectAvatar == null) Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NgFormActionButton(stringResource(R.string.import_str), { pick(false) }, Modifier.weight(1f), enabled = !busy,
                            appearance = NgFormActionButtonAppearance.OUTLINE_WHITE_CONTAINER)
                        if (allowGeneration) {
                            NgFormActionButton(stringResource(R.string.ai_image_generate), { page = AlbumPage.GENERATE }, Modifier.weight(1f),
                                enabled = !busy, variant = NgButtonVariant.PRIMARY)
                        }
                    }
                    error?.let { Text(it, color = Color(NgTheme.colors.error)) }
                }
            }
            AlbumPage.NAME, AlbumPage.IMPORT -> {
                if (page == AlbumPage.IMPORT) GlideImage(model = BookCharacterPortraits.localUri(pickedUri), contentDescription = null,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp), contentScale = ContentScale.Fit)
                NgFormPanel { NgFormInlineTextRow(title = stringResource(R.string.album_title), value = text, onValueChange = { text = it }) }
                NgFormActionButton(stringResource(if (page == AlbumPage.IMPORT) R.string.album_add else R.string.save), {
                    val imported = pickedUri
                    if (page == AlbumPage.NAME && target != null) {
                        commit(album.replace(target.copy(title = text.trim()))) { page = AlbumPage.GRID }
                    } else if (imported != null) {
                        val entry = CharacterPortrait(imported, text.trim().ifEmpty { untitled })
                        commit(album.add(entry)) { onView(entry.id); onClose() }
                    }
                }, Modifier.fillMaxWidth(), enabled = !busy && (page == AlbumPage.IMPORT || text.isNotBlank()), variant = NgButtonVariant.PRIMARY)
            }
            else -> Unit
        }
        if (!isGrid) error?.let { Text(it, color = Color(NgTheme.colors.error)) }
    }
}

@Composable
private fun PortraitActionsMenu(anchor: IntRect, isCover: Boolean, onDismiss: () -> Unit, onAction: (Int) -> Unit) {
    val actions = listOf(R.string.album_set_cover, R.string.album_rename, R.string.character_portrait_replace, R.string.album_remove)
    val labels = actions.map { stringResource(it) }
    val style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val padding = 12.dp
    val width = remember(labels, style, measurer, density) {
        with(density) { labels.maxOf { measurer.measure(it, style, maxLines = 1).size.width }.toDp() } + padding * 2
    }
    NgPaneAwareDropdownMenu(
        expanded = true, onDismissRequest = onDismiss, modifier = Modifier.width(width),
        offset = DpOffset(0.dp, 4.dp), endAnchored = true, anchorBoundsInRoot = anchor,
        shape = RoundedCornerShape(NgTheme.shapes.mediumDp.dp), containerColor = ngDrawerContentCardColor(),
        tonalElevation = 0.dp, shadowElevation = 4.dp, properties = PopupProperties(focusable = true),
    ) {
        actions.forEachIndexed { index, action ->
            val enabled = action != R.string.album_set_cover || !isCover
            val color = Color(if (action == R.string.album_remove) NgTheme.colors.error else NgTheme.colors.onSurface)
            DropdownMenuItem(
                enabled = enabled, modifier = Modifier.height(44.dp),
                contentPadding = PaddingValues(horizontal = padding),
                text = { Text(labels[index], style = style, maxLines = 1, color = color.copy(alpha = if (enabled) 1f else 0.45f)) },
                onClick = { onAction(action) },
            )
        }
    }
}
