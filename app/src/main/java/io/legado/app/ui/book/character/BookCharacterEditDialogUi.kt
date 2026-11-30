package io.legado.app.ui.book.character

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.data.entities.BookCharacter
import io.legado.app.ui.design.components.compose.NgBottomDrawerSurface
import io.legado.app.ui.design.components.compose.NgDrawerContentCardStyle
import io.legado.app.ui.design.components.compose.NgFormExpandableRow
import io.legado.app.ui.design.components.compose.NgFormGroupDivider
import io.legado.app.ui.design.components.compose.NgFormInlineTextRow
import io.legado.app.ui.design.components.compose.NgFormInlineTextRowVariant
import io.legado.app.ui.design.components.compose.NgFormMultilineField
import io.legado.app.ui.design.components.compose.NgFormMultilineFieldVariant
import io.legado.app.ui.design.components.compose.NgFormNavigationRow
import io.legado.app.ui.design.components.compose.NgFormPanel
import io.legado.app.ui.design.components.compose.NgFormSelectMenuVariant
import io.legado.app.ui.design.components.compose.NgFormSelectOption
import io.legado.app.ui.design.components.compose.NgFormSelectRow
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.utils.sendToClip

@Composable
internal fun BookCharacterEditDialogContent(
    workKey: String,
    title: String,
    confirmText: String,
    initialValue: BookCharacterFormValue,
    saving: Boolean,
    showPortraitOptions: Boolean,
    allowPortraitGeneration: Boolean,
    automaticSilhouetteStyle: BookCharacterSilhouetteStyle,
    onConfirm: (BookCharacterFormValue, BookCharacterSilhouetteStyle?) -> Unit,
    onPortraitDraft: (String?) -> Unit,
    onPortraitGenerationChanged: ((Boolean) -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    onEditsChanged: ((Boolean) -> Unit)? = null,
    drawerVariant: BookCharacterDrawerVariant = BookCharacterDrawerVariant.STANDARD,
    extraContent: (@Composable () -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    initialSilhouetteStyle: BookCharacterSilhouetteStyle? = null,
    portraitChapter: CharacterPortraitChapter? = null,
    confirmCreatesCharacter: Boolean = true,
) {
    val context = LocalContext.current
    val continuous = drawerVariant == BookCharacterDrawerVariant.READER_AI
    val compactPortraitForm = showPortraitOptions && allowPortraitGeneration
    val initialAliases = remember(initialValue.aliases) { initialValue.aliases.joinToString(", ") }
    var name by rememberSaveable { mutableStateOf(initialValue.name) }
    var aliases by rememberSaveable { mutableStateOf(initialAliases) }
    var gender by rememberSaveable { mutableStateOf(initialValue.gender) }
    var roleTag by rememberSaveable { mutableStateOf(initialValue.roleTag) }
    var intro by rememberSaveable { mutableStateOf(initialValue.intro.orEmpty()) }
    var imagePrompt by rememberSaveable { mutableStateOf(initialValue.imagePrompt.orEmpty()) }
    val originalAlbum = remember(initialValue) {
        initialValue.album ?: initialValue.portraitUri?.let {
            CharacterPortraitAlbum().add(CharacterPortrait(it, initialValue.initialTitle.orEmpty(), id = it))
        } ?: CharacterPortraitAlbum()
    }
    var album by rememberSaveable { mutableStateOf(originalAlbum) }
    val initialTitle = initialValue.initialTitle.orEmpty()
    var initialDescription by rememberSaveable { mutableStateOf(initialValue.initialDescription.orEmpty()) }
    val editFirstPrompt = showPortraitOptions && album.images.isEmpty() && !initialValue.initialDescription.isNullOrBlank()
    val editablePrompt = if (editFirstPrompt) initialDescription else imagePrompt
    fun updatePrompt(prompt: String) {
        if (editFirstPrompt) initialDescription = prompt else imagePrompt = prompt
    }

    var activeId by rememberSaveable { mutableStateOf(album.cover?.id) }
    val activeImage = album.images.firstOrNull { it.id == activeId } ?: album.cover
    val portraitUri = activeImage?.uri
    var showPortraitGeneration by remember { mutableStateOf(false) }
    var showAlbum by remember { mutableStateOf(false) }
    var avatarUri by rememberSaveable { mutableStateOf(initialValue.avatarUri) }
    var showAvatarAlbum by rememberSaveable { mutableStateOf(false) }
    var avatarSourceId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        album.images.forEach { onPortraitDraft(it.uri) }
        avatarUri?.let(onPortraitDraft)
        if (showAvatarAlbum) onPortraitGenerationChanged?.invoke(true)
    }
    val genderOptions = remember(context) {
        BookCharacterLabels.genderValues.map { value ->
            NgFormSelectOption(label = BookCharacterLabels.genderLabel(context, value), value = value)
        }
    }
    val roleOptions = remember(context) {
        BookCharacter.RoleTag.values.map { value ->
            NgFormSelectOption(label = BookCharacterLabels.roleLabel(context, value), value = value)
        }
    }

    val styleDraft = if (showPortraitOptions) {
        rememberSaveable(workKey) { mutableStateOf(initialSilhouetteStyle?.key) }
    } else null
    val storedStyle = if (showPortraitOptions) {
        rememberBookCharacterSilhouetteStyle(workKey)
    } else BookCharacterSilhouetteStyle.AUTO
    val selectedStyle = styleDraft?.value?.let(BookCharacterSilhouetteStyle::fromKey) ?: storedStyle
    val silhouetteRow: @Composable () -> Unit = {
        CharacterSilhouetteRow(selected = selectedStyle, enabled = !saving) { style ->
            styleDraft?.value = style.takeUnless { it == storedStyle }?.key
        }
    }
    if (onEditsChanged != null) {
        val edited = name != initialValue.name || aliases != initialAliases || gender != initialValue.gender ||
            roleTag != initialValue.roleTag || intro != initialValue.intro.orEmpty() ||
            imagePrompt != initialValue.imagePrompt.orEmpty() || album != originalAlbum ||
            avatarUri != initialValue.avatarUri ||
            initialDescription != initialValue.initialDescription.orEmpty() ||
            styleDraft?.value != initialSilhouetteStyle?.key
        SideEffect { onEditsChanged(edited) }
    }

    fun submit() {
        onConfirm(
            BookCharacterFormValue(
                name = name.trim(),
                aliases = parseCharacterAliases(aliases),
                gender = gender,
                roleTag = roleTag,
                intro = intro.trim().ifBlank { null },
                imagePrompt = imagePrompt.trim().ifBlank { null },
                portraitUri = album.cover?.uri,
                album = album,
                initialTitle = initialTitle.trim().ifEmpty { null },
                initialDescription = initialDescription.trim().ifEmpty { null },
                suggestedPortraitStyleId = initialValue.suggestedPortraitStyleId,
                avatarUri = avatarUri,
            ),
            styleDraft?.value?.let(BookCharacterSilhouetteStyle::fromKey),
        )
    }

    val focusManager = LocalFocusManager.current
    fun openPortraitWorkspace(startGeneration: Boolean) {
        focusManager.clearFocus()
        showPortraitGeneration = startGeneration
        showAlbum = !startGeneration
        onPortraitGenerationChanged?.invoke(true)
    }

    val formUiState = rememberSaveableStateHolder()
    fun closeAvatarAlbum() {
        showAvatarAlbum = false
        avatarSourceId = null
        formUiState.removeState("character-avatar-album")
        onPortraitGenerationChanged?.invoke(false)
    }

    val avatarSource = avatarSourceId?.takeIf { showAvatarAlbum }?.let { id ->
        album.images.firstOrNull { it.id == id }
    }
    if (avatarSource != null) {
        NgBottomDrawerSurface(Modifier.fillMaxWidth(), contentCardStyle = NgDrawerContentCardStyle.ADAPTIVE) {
            BookCharacterAvatarCropScreen(
                portrait = avatarSource,
                onBack = { avatarSourceId = null },
                onCropped = { draft ->
                    onPortraitDraft(draft)
                    avatarUri?.takeIf { it != initialValue.avatarUri }?.let {
                        BookCharacterPortraitDraftFiles.discard(context, it)
                    }
                    avatarUri = draft
                    closeAvatarAlbum()
                },
            )
        }
        return
    }
    if (showPortraitGeneration || showAlbum || showAvatarAlbum) {
        val workspace: @Composable () -> Unit = {
            CharacterAlbumWorkspace(
                workKey = workKey,
                album = album, selectedId = activeImage?.id, basePrompt = imagePrompt,
                characterGender = gender,
                initialTitle = initialTitle, initialDescription = initialDescription,
                suggestedStyleId = initialValue.suggestedPortraitStyleId,
                startGeneration = showPortraitGeneration, saved = false, allowGeneration = allowPortraitGeneration,
                accentHeaderActions = continuous,
                onExtract = portraitChapter?.extractor(name, parseCharacterAliases(aliases)),
                onDraftPromptChange = (::updatePrompt).takeIf { compactPortraitForm && album.images.isEmpty() },
                adoptOnBack = compactPortraitForm,
                onCreate = (::submit).takeIf { compactPortraitForm && confirmCreatesCharacter },
                canCreate = !saving && name.isNotBlank(),
                onChange = { next ->
                    next.images.forEach { onPortraitDraft(it.uri) }
                    album = next
                },
                onView = { activeId = it },
                onClose = {
                    if (showAvatarAlbum) {
                        closeAvatarAlbum()
                    } else {
                        showPortraitGeneration = false
                        showAlbum = false
                        onPortraitGenerationChanged?.invoke(false)
                    }
                },
                onSelectAvatar = if (showAvatarAlbum) { image -> avatarSourceId = image.id } else null,
            )
        }
        NgBottomDrawerSurface(Modifier.fillMaxWidth(), contentCardStyle = NgDrawerContentCardStyle.ADAPTIVE) {
            if (showAvatarAlbum) formUiState.SaveableStateProvider("character-avatar-album", workspace)
            else workspace()
        }
        return
    }

    val avatarRow: @Composable () -> Unit = {
        val avatar = avatarUri
        NgFormNavigationRow(
            title = stringResource(R.string.character_avatar),
            value = when {
                avatar != null -> ""
                album.images.isEmpty() -> stringResource(R.string.album_empty)
                else -> stringResource(R.string.character_avatar_unset)
            },
            arrowIcon = painterResource(R.drawable.ic_chevron_right_20),
            onClick = {
                focusManager.clearFocus()
                showAvatarAlbum = true
                onPortraitGenerationChanged?.invoke(true)
            },
            enabled = !saving && album.images.isNotEmpty(),
            valueContent = if (avatar == null) null else {
                { BookCharacterAvatarImage(avatar, Modifier.size(28.dp)) }
            },
        )
    }
    val appearanceRows: @Composable ColumnScope.() -> Unit = {
        if (compactPortraitForm) {
            CharacterAppearanceSection(continuous) {
                avatarRow()
                NgFormGroupDivider(horizontalPadding = 14.dp)
                val isEmpty = album.images.isEmpty()
                NgFormNavigationRow(
                    title = stringResource(R.string.character_portrait),
                    value = if (isEmpty) stringResource(R.string.album_go_generate)
                        else stringResource(R.string.album_count, album.images.size),
                    arrowIcon = painterResource(R.drawable.ic_chevron_right_20),
                    onClick = { openPortraitWorkspace(startGeneration = isEmpty) },
                    enabled = !saving,
                    valueColorOverride = when {
                        !isEmpty -> null
                        continuous -> readerCharacterHeaderAccentColor()
                        else -> Color(NgTheme.colors.primary)
                    },
                )
                NgFormGroupDivider(horizontalPadding = 14.dp)
                silhouetteRow()
            }
        } else if (styleDraft != null) {
            CharacterAppearanceSection(continuous) {
                avatarRow()
                NgFormGroupDivider(horizontalPadding = 14.dp)
                NgFormNavigationRow(
                    title = stringResource(R.string.portrait_album),
                    value = stringResource(R.string.album_count, album.images.size),
                    arrowIcon = painterResource(R.drawable.ic_chevron_right_20),
                    enabled = !saving,
                    onClick = { openPortraitWorkspace(startGeneration = false) },
                )
                if (portraitUri != null) {
                    Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BookCharacterPortraitImage(BookCharacterPortraits.localUri(portraitUri),
                            selectedStyle.resolve(automaticSilhouetteStyle).forRole(roleTag, gender, hasPortrait = true), null,
                            Modifier.size(32.dp, 42.dp).clip(RoundedCornerShape(6.dp)))
                        Text(activeImage?.title.orEmpty().ifBlank { stringResource(R.string.album_untitled) })
                    }
                }
                CharacterImagePromptRow(editablePrompt, !saving, ::updatePrompt)
            }
            CharacterAppearanceSection(continuous) {
                silhouetteRow()
            }
        } else {
            CharacterAppearanceSection(continuous) {
                CharacterImagePromptRow(editablePrompt, !saving, ::updatePrompt)
            }
        }
    }

    val formContent: @Composable ColumnScope.() -> Unit = {
        NgFormPanel {
            NgFormInlineTextRow(
                title = stringResource(R.string.character_name),
                value = name,
                onValueChange = { name = it },
                placeholder = stringResource(R.string.character_name_hint),
                enabled = !saving,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
            NgFormGroupDivider(horizontalPadding = 14.dp)
            NgFormInlineTextRow(
                title = stringResource(R.string.character_aliases_label),
                value = aliases,
                onValueChange = { aliases = it },
                placeholder = stringResource(R.string.character_aliases_hint),
                variant = NgFormInlineTextRowVariant.WRAPPING_VALUE,
                enabled = !saving,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
            NgFormGroupDivider(horizontalPadding = 14.dp)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val arrow = painterResource(R.drawable.ic_ng_spinner_arrow_down)
                val genderTitle = stringResource(R.string.character_gender)
                val roleTitle = stringResource(R.string.character_role)
                val font = NgTheme.fontFamily
                val density = LocalDensity.current
                val measurer = rememberTextMeasurer()
                val minChoiceWidth = remember(measurer, density, font, genderTitle, roleTitle, genderOptions, roleOptions) {
                    fun width(title: String, options: List<NgFormSelectOption>): Dp = with(density) {
                        val titleWidth = measurer.measure(title, TextStyle(fontFamily = font, fontSize = 14.sp)).size.width
                        val valueWidth = options.maxOf {
                            measurer.measure(it.label, TextStyle(fontFamily = font, fontSize = 13.sp)).size.width
                        }
                        (titleWidth + valueWidth).toDp() + 48.dp
                    }
                    maxOf(width(genderTitle, genderOptions), width(roleTitle, roleOptions))
                }
                val genderField: @Composable (Modifier) -> Unit = { fieldModifier ->
                    NgFormSelectRow(
                        title = genderTitle,
                        selectedValue = gender,
                        options = genderOptions,
                        onValueChange = { gender = it },
                        arrowIcon = arrow,
                        modifier = fieldModifier,
                        enabled = !saving,
                        menuVariant = NgFormSelectMenuVariant.END_ANCHORED_CONTENT,
                        useVisibleWindowBounds = true,
                    )
                }
                val roleField: @Composable (Modifier) -> Unit = { fieldModifier ->
                    NgFormSelectRow(
                        title = roleTitle,
                        selectedValue = BookCharacter.RoleTag.assigned(roleTag).orEmpty(),
                        options = roleOptions,
                        onValueChange = { roleTag = if (it == roleTag) BookCharacter.RoleTag.UNKNOWN else it },
                        arrowIcon = arrow,
                        modifier = fieldModifier,
                        enabled = !saving,
                        menuVariant = NgFormSelectMenuVariant.END_ANCHORED_CONTENT,
                        useVisibleWindowBounds = true,
                    )
                }
                if (maxWidth >= minChoiceWidth * 2 + 1.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        genderField(Modifier.weight(1f))
                        VerticalDivider(
                            modifier = Modifier.height(22.dp),
                            thickness = 0.6.dp,
                            color = Color(NgTheme.colors.outlineVariant).copy(alpha = 0.22f),
                        )
                        roleField(Modifier.weight(1f))
                    }
                } else {
                    Column {
                        genderField(Modifier)
                        NgFormGroupDivider(horizontalPadding = 14.dp)
                        roleField(Modifier)
                    }
                }
            }
            NgFormGroupDivider(horizontalPadding = 14.dp)
            NgFormMultilineField(
                value = intro,
                onValueChange = { intro = it },
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                label = stringResource(R.string.character_intro),
                placeholder = stringResource(R.string.character_intro_hint),
                enabled = !saving,
                minHeight = 63.dp,
                maxHeight = 106.dp,
                minLines = 3,
                maxLines = 5,
                variant = NgFormMultilineFieldVariant.PANEL,
            )
            if (continuous) {
                appearanceRows()
                if (extraContent != null) {
                    NgFormGroupDivider(horizontalPadding = 14.dp)
                    extraContent()
                }
            }
        }
        if (!continuous) {
            appearanceRows()
            extraContent?.invoke()
        }
    }
    formUiState.SaveableStateProvider("character-form") {
        BookCharacterDrawer(
            title = title,
            confirmText = confirmText,
            saveEnabled = !saving && (!continuous || name.isNotBlank()),
            onSave = ::submit,
            onClose = onClose.takeUnless { saving && !continuous },
            onBack = onBack,
            saving = saving,
            variant = drawerVariant,
            navigationAccented = continuous,
            content = formContent,
        )
    }
}

@Composable
private fun CharacterSilhouetteRow(
    selected: BookCharacterSilhouetteStyle,
    enabled: Boolean,
    onSelect: (BookCharacterSilhouetteStyle) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    NgFormExpandableRow(
        title = stringResource(R.string.character_silhouette_style),
        value = stringResource(selected.labelRes),
        expanded = expanded,
        arrowIcon = if (expanded) rememberVectorPainter(Icons.Rounded.KeyboardArrowDown)
            else painterResource(R.drawable.ic_chevron_right_20),
        onExpandedChange = {
            focus.clearFocus()
            expanded = it
        },
        enabled = enabled,
    ) {
        NgFormGroupDivider(modifier = Modifier.padding(bottom = 6.dp), horizontalPadding = 0.dp)
        BookCharacterSilhouetteOptions(selected = selected, enabled = enabled, onSelect = onSelect)
    }
}

@Composable
private fun ColumnScope.CharacterAppearanceSection(
    continuous: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (continuous) {
        NgFormGroupDivider(horizontalPadding = 14.dp)
        content()
    } else {
        NgFormPanel(content = content)
    }
}

@Composable
private fun CharacterImagePromptRow(
    imagePrompt: String,
    enabled: Boolean,
    onPromptChange: (String) -> Unit,
) {
    var promptExpanded by rememberSaveable { mutableStateOf(false) }
    NgFormExpandableRow(
        title = stringResource(R.string.character_image_prompt),
        value = stringResource(
            if (imagePrompt.isBlank()) R.string.character_portrait_prompt_empty
            else R.string.character_portrait_prompt_filled,
        ),
        expanded = promptExpanded,
        onExpandedChange = { promptExpanded = it },
        enabled = enabled,
    ) {
        NgFormMultilineField(
            value = imagePrompt,
            onValueChange = onPromptChange,
            placeholder = stringResource(R.string.character_image_prompt_hint),
            enabled = enabled,
            minHeight = 58.dp,
            maxHeight = 106.dp,
            minLines = 2,
            maxLines = 5,
            variant = NgFormMultilineFieldVariant.PANEL,
        )
        if (imagePrompt.isNotBlank()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ImagePromptCopyAction(imagePrompt)
            }
        }
    }
}

@Composable
private fun ImagePromptCopyAction(text: String) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { context.sendToClip(text) }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_copy),
            contentDescription = stringResource(android.R.string.copy),
            modifier = Modifier.size(14.dp),
            tint = Color(NgTheme.colors.primary),
        )
        Text(
            text = stringResource(android.R.string.copy),
            color = Color(NgTheme.colors.primary),
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}
