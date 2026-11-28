package io.legado.app.ui.book.character

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BookCharacter
import io.legado.app.help.ai.AiImageGenerationClient
import io.legado.app.help.ai.AiImageGenerationHttpException
import io.legado.app.help.ai.AiImageGenerationTarget
import io.legado.app.help.ai.AiImageOutputSize
import io.legado.app.help.ai.PortraitStyle
import io.legado.app.help.ai.PortraitStyleStore
import io.legado.app.help.ai.defaultPortraitStyleId
import io.legado.app.ui.book.read.CharacterCardHeaderElapsedTime
import io.legado.app.ui.book.read.ReaderCharacterCardTiming
import io.legado.app.ui.config.AiConfigFragment
import io.legado.app.ui.config.ConfigActivity
import io.legado.app.ui.config.ConfigTag
import io.legado.app.ui.config.NgThemeSheetActionButton
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NgDrawerContentCardStyle
import io.legado.app.ui.design.components.compose.NgFormActionButton
import io.legado.app.ui.design.components.compose.NgFormActionButtonAppearance
import io.legado.app.ui.design.components.compose.NgFormGroupDivider
import io.legado.app.ui.design.components.compose.NgFormInlineTextRow
import io.legado.app.ui.design.components.compose.NgFormInlineTextRowVariant
import io.legado.app.ui.design.components.compose.NgFormMultilineField
import io.legado.app.ui.design.components.compose.NgFormMultilineFieldVariant
import io.legado.app.ui.design.components.compose.NgFormPanel
import io.legado.app.ui.design.components.compose.NgFormSelectMenuVariant
import io.legado.app.ui.design.components.compose.NgFormSelectOption
import io.legado.app.ui.design.components.compose.NgFormSelectRow
import io.legado.app.ui.design.components.compose.NgLongDrawerHeader
import io.legado.app.ui.design.components.compose.NgLongDrawerHeaderVariant
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.widget.dialog.createNgBottomDrawerComposeHost
import io.legado.app.utils.showWithAppNavigationBarVisibility
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

private enum class PortraitGenerationPage(@param:StringRes val title: Int) {
    CONFIGURE(R.string.ai_character_portrait_generate_title),
    PREVIEW(R.string.ai_character_portrait_preview),
}

@Composable
internal fun CharacterAlbumSheet(
    initialCharacter: BookCharacter,
    selectedId: String?,
    startGeneration: Boolean,
    onExtract: (suspend (String?) -> ChapterPortraitAppearance)?,
    onDismiss: (String?) -> Unit,
) {
    val context = LocalContext.current
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val registry = checkNotNull(androidx.activity.compose.LocalActivityResultRegistryOwner.current)
    DisposableEffect(context, registry, initialCharacter.id) {
        var viewAfterDismiss: String? = null
        val dialog = object : BottomSheetDialog(context), ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()

            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                window?.decorView?.setViewTreeViewModelStoreOwner(this)
            }

            override fun onStop() {
                super.onStop()
                viewModelStore.clear()
            }
        }
        dialog.setContentView(
            context.createNgBottomDrawerComposeHost(
                fillMaxHeight = false,
                contentCardStyle = NgDrawerContentCardStyle.ADAPTIVE,
            ) {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.activity.compose.LocalActivityResultRegistryOwner provides registry,
                ) {
                    var workingCharacter by remember { mutableStateOf(initialCharacter) }
                    val album = remember(workingCharacter) { workingCharacter.portraitAlbum() }
                    CharacterAlbumWorkspace(
                        workKey = workingCharacter.workKey,
                        album = album, selectedId = selectedId, basePrompt = workingCharacter.imagePrompt.orEmpty(),
                        characterGender = workingCharacter.gender,
                        initialTitle = workingCharacter.initialPortraitTitle,
                        initialDescription = workingCharacter.initialPortraitDescription,
                        suggestedStyleId = workingCharacter.suggestedPortraitStyleId,
                        startGeneration = startGeneration, saved = true,
                        accentHeaderActions = false,
                        onChange = { next ->
                            val previous = workingCharacter
                            workingCharacter = withContext(Dispatchers.IO) {
                                BookCharacterEditor.saveAlbum(context.applicationContext, previous, next)
                            }
                        },
                        onView = { viewAfterDismiss = it },
                        onClose = dialog::dismiss,
                        onLock = { busy ->
                            dialog.setCancelable(!busy)
                            dialog.behavior.isDraggable = !busy
                        },
                        onExtract = onExtract,
                    )
                }
            }
        )
        dialog.setOnDismissListener { latestOnDismiss(viewAfterDismiss) }
        dialog.setOnShowListener {
            dialog.window?.apply {
                setBackgroundDrawableResource(R.color.transparent)
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                attributes = attributes.apply { dimAmount = 0.22f }
                decorView.setPadding(0, 0, 0, 0)
                @Suppress("DEPRECATION")
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
            dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                updateLayoutParams { height = ViewGroup.LayoutParams.WRAP_CONTENT }
            }
            dialog.behavior.apply {
                isFitToContents = true
                skipCollapsed = true
                state = BottomSheetBehavior.STATE_EXPANDED
            }
        }
        dialog.showWithAppNavigationBarVisibility()
        onDispose {
            dialog.setOnDismissListener(null)
            dialog.dismiss()
        }
    }
}

internal fun buildCharacterPortraitPrompt(
    context: Context,
    characterGender: String,
    description: String,
    stylePrompt: String?,
    hasReference: Boolean,
): String {
    val genderDirection = when (characterGender) {
        BookCharacter.Gender.FEMALE -> context.getString(R.string.ai_character_portrait_gender_female)
        BookCharacter.Gender.MALE -> context.getString(R.string.ai_character_portrait_gender_male)
        else -> null
    }
    return listOfNotNull(
        genderDirection,
        description,
        stylePrompt,
        context.getString(R.string.ai_character_portrait_direction_composition),
        if (hasReference) context.getString(R.string.album_reference_direction) else null,
    ).joinToString("\n\n")
}

internal fun prefillCharacterPortraitPrompt(
    currentDescription: String?,
    initialDescription: String,
    imagePrompt: String,
): String = currentDescription.orEmpty().trim()
    .ifBlank { initialDescription.trim() }
    .ifBlank { imagePrompt.trim() }

@Composable
internal fun BookCharacterPortraitGenerationContent(
    workKey: String,
    imagePrompt: String,
    characterGender: String,
    initialTitle: String,
    initialDescription: String,
    suggestedStyleId: String? = null,
    currentImage: CharacterPortrait?,
    album: CharacterPortraitAlbum,
    onExtract: (suspend (String?) -> ChapterPortraitAppearance)?,
    onAdopt: suspend (CharacterPortrait) -> Unit,
    onClose: () -> Unit,
    accentHeaderActions: Boolean,
    modifier: Modifier = Modifier,
    saveImmediately: Boolean = false,
    onSavingChanged: (Boolean) -> Unit = {},
    adoptOnBack: Boolean = false,
    onCreate: (() -> Unit)? = null,
    canCreate: Boolean = true,
    onDraftPromptChange: ((String) -> Unit)? = null,
    onImport: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var page by remember { mutableStateOf(PortraitGenerationPage.CONFIGURE) }
    var target by remember { mutableStateOf<AiImageGenerationTarget?>(null) }
    var loadingTarget by remember { mutableStateOf(true) }
    var enabledStyles by remember { mutableStateOf(emptyList<PortraitStyle>()) }
    var styleId by rememberSaveable(workKey) { mutableStateOf<String?>(null) }
    val selectedStyle = remember(enabledStyles, styleId) { enabledStyles.firstOrNull { it.id == styleId } }
    var selectedSizeKey by rememberSaveable { mutableStateOf<String?>(null) }
    val sizes = target?.sizes.orEmpty()
    val selectedSize = sizes.firstOrNull { it.selectionKey == selectedSizeKey }
        ?: sizes.firstOrNull { it.ratio == "2:3" }
        ?: sizes.firstOrNull { it.width < it.height }
        ?: sizes.firstOrNull()
    var referenceId by rememberSaveable { mutableStateOf(album.cover?.id) }
    val supportsReference = target?.supportsReference == true
    val selectedReference = if (supportsReference) album.images.firstOrNull { it.id == referenceId } else null
    var description by rememberSaveable {
        mutableStateOf(prefillCharacterPortraitPrompt(currentImage?.description, initialDescription, imagePrompt))
    }
    var suggestedTitle by rememberSaveable { mutableStateOf(initialTitle.trim()) }
    var editedTitle by remember { mutableStateOf<String?>(null) }
    var extracting by remember { mutableStateOf(false) }
    var candidateMetadata by remember { mutableStateOf<CharacterPortrait?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<BookCharacterPortraitCandidate?>(null) }
    var generationJob by remember { mutableStateOf<Job?>(null) }
    var generationStartedAtMs by remember { mutableLongStateOf(0L) }
    var saveJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(workKey) {
        val (styles, lastUsed, resolved) = withContext(Dispatchers.IO) {
            val styles = try {
                PortraitStyleStore.list(appContext).filter { it.enabled }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppLog.put("读取角色立绘画风失败", error)
                emptyList()
            }
            val lastUsed = runCatching { PortraitStyleStore.lastUsedStyleId(appContext, workKey) }
                .onFailure { AppLog.put("读取本书上次立绘画风失败", it) }
                .getOrNull()
            val target = try {
                AiImageGenerationClient.defaultTarget()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            Triple(styles, lastUsed, target)
        }
        enabledStyles = styles
        if (styleId != "" && styles.none { it.id == styleId }) {
            styleId = defaultPortraitStyleId(styles, lastUsed, suggestedStyleId)
        }
        target = resolved
        loadingTarget = false
    }

    DisposableEffect(Unit) {
        onDispose {
            generationJob?.cancel()
            val candidate = preview
            val pendingSave = saveJob
            if (pendingSave == null) {
                BookCharacterPortraitDraftFiles.discard(appContext, candidate?.uri)
            } else {
                // The save may still be reading this file after the window is detached.
                pendingSave.invokeOnCompletion {
                    if (preview === candidate) {
                        BookCharacterPortraitDraftFiles.discard(appContext, candidate?.uri)
                    }
                }
            }
        }
    }

    fun cancelGeneration() {
        val running = generationJob
        generationJob = null
        running?.cancel()
        page = if (preview == null) PortraitGenerationPage.CONFIGURE else PortraitGenerationPage.PREVIEW
    }

    fun startGeneration() {
        if (generationJob != null || saveJob != null) return
        val requestTarget = target ?: return
        val requestSize = selectedSize ?: return
        if (description.isBlank()) {
            errorText = context.getString(R.string.ai_character_portrait_prompt_required)
            page = PortraitGenerationPage.CONFIGURE
            return
        }
        val submittedDescription = description.trim()
        val submittedTitle = suggestedTitle
        val submittedReference = selectedReference
        val submittedStyleId = selectedStyle?.id.orEmpty()
        val requestPrompt = buildCharacterPortraitPrompt(
            context = context,
            characterGender = characterGender,
            description = submittedDescription,
            stylePrompt = selectedStyle?.prompt,
            hasReference = submittedReference != null,
        )
        focus.clearFocus()
        errorText = null
        page = PortraitGenerationPage.PREVIEW
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val requestJob = currentCoroutineContext()[Job]
            var staged: BookCharacterPortraitCandidate? = null
            try {
                val reference = submittedReference?.let { image ->
                    try {
                        runInterruptible(Dispatchers.IO) { BookCharacterPortraits.loadReference(appContext, image.uri) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        if (generationJob === requestJob) {
                            errorText = context.getString(R.string.album_reference_unreadable)
                            page = PortraitGenerationPage.CONFIGURE
                        }
                        return@launch
                    }
                }
                val bytes = AiImageGenerationClient.generate(requestTarget, requestPrompt, requestSize, reference) {
                    runCatching { PortraitStyleStore.recordUsedStyle(appContext, workKey, submittedStyleId) }
                        .onFailure { AppLog.put("记忆角色立绘画风失败", it) }
                }
                withContext(Dispatchers.IO) {
                    // Save ownership before returning across a cancellation boundary.
                    staged = BookCharacterPortraitDraftFiles.stage(appContext, bytes)
                }
                currentCoroutineContext().ensureActive()
                if (generationJob === requestJob) {
                    val previous = preview
                    candidateMetadata = CharacterPortrait(checkNotNull(staged).uri, submittedTitle, submittedDescription, requestPrompt)
                    preview = staged
                    staged = null
                    BookCharacterPortraitDraftFiles.discard(appContext, previous?.uri)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (generationJob === requestJob) {
                    errorText = if (failure is AiImageGenerationHttpException) {
                        context.getString(R.string.ai_character_portrait_http_error, failure.statusCode)
                    } else {
                        context.getString(R.string.ai_character_portrait_generation_error)
                    }
                    if (preview == null) page = PortraitGenerationPage.CONFIGURE
                }
            } finally {
                BookCharacterPortraitDraftFiles.discard(appContext, staged?.uri)
                if (generationJob === requestJob) generationJob = null
            }
        }
        generationStartedAtMs = SystemClock.elapsedRealtime()
        generationJob = job
        job.start()
    }

    fun adopt(displayed: BookCharacterPortraitCandidate, create: Boolean = false) {
        if (preview !== displayed || generationJob != null || saveJob != null) return
        if (create && (onCreate == null || !canCreate)) return
        val portrait = checkNotNull(candidateMetadata)
        val namedPortrait = portrait.copy(
            title = (editedTitle ?: portrait.title).trim().ifBlank { context.getString(R.string.album_untitled) },
        )
        focus.clearFocus()
        errorText = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                onAdopt(namedPortrait)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                errorText = context.getString(R.string.ai_image_save_failed)
                return@launch
            } finally {
                saveJob = null
                onSavingChanged(false)
            }
            preview = null
            if (saveImmediately) BookCharacterPortraitDraftFiles.discard(appContext, displayed.uri)
            onClose()
            if (create) onCreate?.invoke()
        }
        saveJob = job
        onSavingChanged(true)
        job.start()
    }

    fun goBack() {
        if (saveJob != null) return
        focus.clearFocus()
        val displayed = preview
        when {
            generationJob != null -> cancelGeneration()
            page == PortraitGenerationPage.CONFIGURE -> onClose()
            adoptOnBack && displayed != null -> adopt(displayed)
            else -> page = PortraitGenerationPage.CONFIGURE
        }
    }

    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.88f).dp
    BackHandler(onBack = ::goBack)
    Column(modifier.fillMaxWidth().heightIn(max = maxHeight).navigationBarsPadding().imePadding()) {
        NgLongDrawerHeader(
            title = stringResource(page.title),
            modifier = Modifier.padding(horizontal = 14.dp),
            centerTitle = true,
            variant = NgLongDrawerHeaderVariant.ROUND_ACTIONS,
            navigationContent = {
                val enabled = saveJob == null
                NgThemeSheetActionButton(::goBack, stringResource(R.string.back), enabled = enabled) {
                    Icon(
                        painterResource(R.drawable.ic_chevron_left_20), null, Modifier.size(20.dp),
                        tint = if (accentHeaderActions && enabled) readerCharacterHeaderAccentColor()
                            else Color(NgTheme.colors.onSurface),
                    )
                }
            },
            centeredTrailingContent = when {
                page == PortraitGenerationPage.PREVIEW && generationJob != null -> {
                    {
                        CharacterCardHeaderElapsedTime(ReaderCharacterCardTiming(generationStartedAtMs))
                    }
                }
                page == PortraitGenerationPage.CONFIGURE && onImport != null -> {
                    {
                        val enabled = !extracting && saveJob == null
                        TextButton(
                            enabled = enabled,
                            onClick = {
                                focus.clearFocus()
                                onImport()
                            },
                        ) {
                            Text(
                                text = stringResource(R.string.import_str),
                                fontSize = 14.sp,
                                color = when {
                                    !enabled -> Color(NgTheme.colors.onSurfaceVariant)
                                    accentHeaderActions -> readerCharacterHeaderAccentColor()
                                    else -> Color(NgTheme.colors.primary)
                                },
                            )
                        }
                    }
                }
                else -> null
            },
        )
        when (page) {
            PortraitGenerationPage.CONFIGURE -> {
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PortraitGenerationSettings(
                        target = target,
                        loadingTarget = loadingTarget,
                        enabledStyles = enabledStyles,
                        selectedStyleId = selectedStyle?.id.orEmpty(),
                        suggestedStyleId = suggestedStyleId,
                        size = selectedSize,
                        onStyleChange = { styleId = it },
                        onSizeChange = { selectedSizeKey = it.selectionKey },
                        referenceContent = {
                            if (supportsReference) {
                                CharacterPortraitReferencePicker(album, selectedReference?.id, enabled = !extracting) { id ->
                                    referenceId = id
                                    errorText = null
                                }
                            }
                        },
                    )
                    NgFormPanel {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp).heightIn(min = 40.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(R.string.character_image_prompt), Modifier.weight(1f),
                                fontSize = 14.sp, color = Color(NgTheme.colors.onSurface))
                            if (onExtract != null) {
                                TextButton(enabled = !extracting && !loadingTarget, onClick = {
                                    focus.clearFocus()
                                    extracting = true
                                    errorText = null
                                    val descriptionToEdit = description.takeIf { selectedReference == null }
                                    scope.launch {
                                        try {
                                            val appearance = onExtract(descriptionToEdit)
                                            description = appearance.description
                                            onDraftPromptChange?.invoke(appearance.description)
                                            suggestedTitle = appearance.suggestedTitle ?: initialTitle.trim()
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (failure: Exception) {
                                            errorText = failure.localizedMessage ?: context.getString(R.string.album_extract_failed)
                                        } finally {
                                            extracting = false
                                        }
                                    }
                                }) {
                                    Text(stringResource(if (extracting) R.string.album_extract_busy else R.string.album_extract),
                                        fontSize = 13.sp, color = Color(NgTheme.colors.primary))
                                }
                            }
                        }
                        NgFormMultilineField(
                            value = description,
                            onValueChange = {
                                description = it
                                onDraftPromptChange?.invoke(it)
                                errorText = null
                            },
                            enabled = !extracting,
                            placeholder = stringResource(R.string.album_depiction_hint),
                            modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                            minHeight = 44.dp, maxHeight = 154.dp, minLines = 2, maxLines = 7,
                            variant = NgFormMultilineFieldVariant.PANEL,
                        )
                    }
                    PortraitGenerationError(errorText)
                }
                PortraitGenerationFooter {
                    if (!loadingTarget && target == null) {
                        PortraitAction(R.string.ai_character_portrait_open_image_settings, {
                            onClose()
                            context.startActivity(Intent(context, ConfigActivity::class.java).apply {
                                putExtra("configTag", ConfigTag.AI_CONFIG)
                                putExtra(AiConfigFragment.EXTRA_INITIAL_PAGE, AiConfigFragment.PAGE_CHARACTER_CARD)
                            })
                        })
                    } else {
                        PortraitAction(
                            R.string.ai_character_portrait_start_generation,
                            ::startGeneration,
                            enabled = selectedSize != null && description.isNotBlank() && !extracting,
                        )
                    }
                }
            }

            PortraitGenerationPage.PREVIEW -> {
                if (generationJob != null) {
                    Column(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 168.dp).padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    ) {
                        CircularProgressIndicator(Modifier.size(32.dp), color = Color(NgTheme.colors.primary))
                        Text(
                            text = stringResource(R.string.ai_character_portrait_generating),
                            color = Color(NgTheme.colors.onSurfaceVariant),
                            fontSize = 14.sp,
                        )
                    }
                    PortraitGenerationFooter {
                        PortraitAction(R.string.cancel, ::cancelGeneration, primary = false)
                    }
                } else {
                    preview?.let { displayed ->
                        PortraitGenerationPreview(
                            candidate = displayed,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        NgFormPanel(modifier = Modifier.padding(horizontal = 16.dp)) {
                            NgFormInlineTextRow(
                                title = stringResource(R.string.album_title),
                                value = editedTitle ?: candidateMetadata?.title.orEmpty(),
                                onValueChange = { editedTitle = it },
                                placeholder = stringResource(R.string.album_title_hint),
                                enabled = saveJob == null,
                            )
                        }
                        errorText?.let { PortraitGenerationError(it, Modifier.padding(horizontal = 16.dp)) }
                        PortraitGenerationFooter(topPadding = 16.dp) {
                            val saving = saveJob != null
                            val buttonModifier = Modifier.weight(1f)
                            NgFormActionButton(
                                text = stringResource(R.string.ai_character_portrait_regenerate),
                                onClick = ::startGeneration,
                                modifier = buttonModifier,
                                enabled = !saving,
                                appearance = NgFormActionButtonAppearance.WHITE_CONTAINER_BORDERLESS,
                                buttonHeight = 42.dp,
                            )
                            NgFormActionButton(
                                text = stringResource(when {
                                    saveImmediately && saving -> R.string.ai_character_portrait_saving
                                    saveImmediately -> R.string.album_add
                                    onCreate != null -> R.string.album_adopt_and_create
                                    else -> R.string.ai_character_portrait_adopt
                                }),
                                onClick = { adopt(displayed, create = onCreate != null) },
                                modifier = buttonModifier,
                                enabled = !saving && (onCreate == null || canCreate),
                                variant = NgButtonVariant.PRIMARY,
                                buttonHeight = 42.dp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PortraitGenerationSettings(
    target: AiImageGenerationTarget?,
    loadingTarget: Boolean,
    enabledStyles: List<PortraitStyle>,
    selectedStyleId: String,
    suggestedStyleId: String?,
    size: AiImageOutputSize?,
    onStyleChange: (String) -> Unit,
    onSizeChange: (AiImageOutputSize) -> Unit,
    referenceContent: @Composable () -> Unit,
) {
    val arrow = painterResource(R.drawable.ic_ng_spinner_arrow_down)
    val unspecifiedStyleLabel = stringResource(R.string.ai_character_portrait_style_from_prompt)
    val suggestedLabel = enabledStyles.firstOrNull { it.id == suggestedStyleId }?.let {
        stringResource(R.string.ai_character_portrait_style_suggested, it.name)
    }
    val styleOptions = remember(enabledStyles, unspecifiedStyleLabel, suggestedStyleId, suggestedLabel) {
        enabledStyles.map { style ->
            val label = if (style.id == suggestedStyleId) suggestedLabel ?: style.name else style.name
            NgFormSelectOption(label, style.id)
        } + NgFormSelectOption(unspecifiedStyleLabel, "")
    }
    NgFormPanel {
        NgFormInlineTextRow(
            title = stringResource(R.string.ai_model),
            value = when {
                target != null -> stringResource(R.string.ai_purify_model_selected_summary, target.modelName, target.providerName)
                loadingTarget -> stringResource(R.string.ai_character_portrait_loading_model)
                else -> stringResource(R.string.ai_purify_model_unavailable)
            },
            onValueChange = {},
            readOnly = true,
            variant = NgFormInlineTextRowVariant.WRAPPING_VALUE,
        )
        NgFormGroupDivider(horizontalPadding = 14.dp)
        NgFormSelectRow(
            title = stringResource(R.string.ai_character_portrait_style),
            selectedValue = selectedStyleId,
            options = styleOptions,
            onValueChange = onStyleChange,
            arrowIcon = arrow,
            enabled = !loadingTarget,
            menuVariant = NgFormSelectMenuVariant.END_ANCHORED_CONTENT,
            useVisibleWindowBounds = true,
        )
        NgFormGroupDivider(horizontalPadding = 14.dp)
        val sizes = remember(target) {
            target?.sizes.orEmpty().sortedBy { it.width.compareTo(it.height) }.associateBy { it.selectionKey }
        }
        NgFormSelectRow(
            title = stringResource(R.string.ai_character_portrait_size),
            selectedValue = size?.selectionKey.orEmpty(),
            options = sizes.map { (key, entry) ->
                val label = when {
                    entry.width < entry.height -> R.string.ai_character_portrait_size_vertical
                    entry.width > entry.height -> R.string.ai_character_portrait_size_horizontal
                    else -> R.string.ai_character_portrait_size_square
                }
                NgFormSelectOption(stringResource(label, entry.width, entry.height), key)
            },
            onValueChange = { key -> onSizeChange(sizes.getValue(key)) },
            arrowIcon = arrow,
            enabled = size != null,
            menuVariant = NgFormSelectMenuVariant.END_ANCHORED_CONTENT,
            useVisibleWindowBounds = true,
        )
        referenceContent()
    }
}

private val AiImageOutputSize.selectionKey: String get() = "$ratio/$size"

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun PortraitGenerationPreview(candidate: BookCharacterPortraitCandidate, modifier: Modifier = Modifier) {
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.65f).dp
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier.weight(1f, fill = false).heightIn(max = maxHeight)
                .aspectRatio(candidate.width.toFloat() / candidate.height, matchHeightConstraintsFirst = true)
                .clip(RoundedCornerShape(NgTheme.shapes.mediumDp.dp)),
            contentAlignment = Alignment.Center,
        ) {
            GlideImage(
                model = candidate.file,
                contentDescription = stringResource(R.string.ai_character_portrait_preview),
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Fit,
            ) { it.error(R.drawable.image_loading_error) }
        }
        Text(
            text = "${candidate.width} × ${candidate.height}",
            color = Color(NgTheme.colors.onSurfaceVariant),
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun PortraitGenerationError(text: String?, modifier: Modifier = Modifier) {
    if (text != null) Text(text, modifier = modifier, color = Color(NgTheme.colors.error), fontSize = 13.sp)
}

@Composable
private fun PortraitGenerationFooter(topPadding: Dp = 8.dp, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = topPadding, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun RowScope.PortraitAction(
    @StringRes text: Int,
    action: () -> Unit,
    primary: Boolean = true,
    enabled: Boolean = true,
) {
    NgFormActionButton(
        text = stringResource(text),
        onClick = action,
        modifier = Modifier.weight(if (primary) 1.25f else 1f),
        enabled = enabled,
        variant = if (primary) NgButtonVariant.PRIMARY else NgButtonVariant.OUTLINE,
        appearance = if (primary) NgFormActionButtonAppearance.DEFAULT
            else NgFormActionButtonAppearance.OUTLINE_WHITE_CONTAINER,
        buttonHeight = 46.dp,
        contentPadding = PaddingValues(horizontal = 4.dp),
    )
}
