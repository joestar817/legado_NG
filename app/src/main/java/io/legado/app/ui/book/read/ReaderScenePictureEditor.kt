package io.legado.app.ui.book.read

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.help.ai.AiImageOutputSize
import io.legado.app.help.ai.AiImageStyle
import io.legado.app.help.ai.PreparedScenePicture
import io.legado.app.help.ai.ScenePictureOptions
import io.legado.app.help.ai.ScenePictureStyleStore
import io.legado.app.ui.book.read.config.AiPurifyCaption
import io.legado.app.ui.book.read.config.AiPurifyDrawer
import io.legado.app.ui.book.read.config.AppearanceSettingIcon
import io.legado.app.ui.config.AiImageSizeSelectRow
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NgFormActionButton
import io.legado.app.ui.design.components.compose.NgFormGroupDivider
import io.legado.app.ui.design.components.compose.NgFormMultilineField
import io.legado.app.ui.design.components.compose.NgFormMultilineFieldVariant
import io.legado.app.ui.design.components.compose.NgFormPanel
import io.legado.app.ui.design.components.compose.NgFormSelectMenuVariant
import io.legado.app.ui.design.components.compose.NgFormSelectOption
import io.legado.app.ui.design.components.compose.NgFormSelectRow
import io.legado.app.ui.design.theme.NgTheme
import java.io.File

internal data class ReaderSceneExcerpt(
    val selected: List<String>,
    val chapterTitle: String,
    val paragraphIndex: Int,
    val insertAfter: String,
)

@Composable
internal fun ReaderScenePictureEditor(
    subject: String,
    picture: PreparedScenePicture,
    initial: ScenePictureOptions,
    excerpt: ReaderSceneExcerpt,
    redraw: Boolean,
    onBack: () -> Unit,
    versions: List<File> = emptyList(),
    selectedVersion: Int = 0,
    onVersion: (Int) -> Unit = {},
    onGenerate: (ScenePictureOptions) -> Unit,
) {
    var options by remember(initial, selectedVersion) { mutableStateOf(initial) }
    var showSource by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val close = { if (showSource) showSource = false else onBack() }
    BackHandler(onBack = close)
    if (showSource) {
        ReaderSceneExcerptDrawer(excerpt, onBack = close)
        return
    }
    val title = if (redraw) R.string.reader_scene_redraw_title else R.string.reader_scene_prepare_title
    AiPurifyDrawer(stringResource(title), onNavigate = close, back = true) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ReaderSceneSourceBar(subject) {
                    focus.clearFocus()
                    showSource = true
                }
                if (versions.size > 1) SceneCandidateVersions(versions, selectedVersion) {
                    focus.clearFocus()
                    onVersion(it)
                }
                NgFormPanel {
                    NgFormMultilineField(
                        value = options.prompt,
                        onValueChange = { options = options.copy(prompt = it) },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        label = stringResource(R.string.reader_scene_prompt),
                        minHeight = 0.dp,
                        minLines = 4,
                        maxLines = 8,
                        variant = NgFormMultilineFieldVariant.PANEL,
                    )
                }
                NgFormPanel {
                    val reference = when {
                        !picture.avatarReferenceEnabled -> stringResource(R.string.reader_scene_avatar_off)
                        !picture.output.target.supportsReference -> stringResource(R.string.reader_scene_reference_unavailable)
                        else -> picture.avatarSheet?.names?.joinToString("、")
                            ?: stringResource(R.string.reader_scene_avatar_empty)
                    }
                    SceneParameterRow(R.drawable.ic_read_menu_characters,
                        stringResource(R.string.read_scene_avatar_reference), reference)
                    NgFormGroupDivider(horizontalPadding = 14.dp)
                    ReaderSceneStyleSelectRow(picture.styles, options.style, picture.suggestedStyleId) {
                        focus.clearFocus()
                        options = options.copy(style = it)
                    }
                }
                NgFormPanel {
                    val output = picture.output
                    SceneParameterRow(
                        R.drawable.ic_ai_model_image, stringResource(R.string.reader_scene_image_model),
                        output.target.modelName, summaryMaxLines = 1,
                    )
                    NgFormGroupDivider(horizontalPadding = 14.dp)
                    ReaderSceneSizeSelectRow(output.target.sizes, options.size) {
                        focus.clearFocus()
                        options = options.copy(size = it)
                    }
                }
            }
            NgFormActionButton(
                stringResource(R.string.reader_scene_generate_picture),
                onClick = { focus.clearFocus(); onGenerate(options) },
                modifier = Modifier.fillMaxWidth(),
                enabled = options.prompt.isNotBlank(),
                variant = NgButtonVariant.PRIMARY,
                buttonHeight = 46.dp,
                leadingIcon = { Icon(painterResource(R.drawable.ic_ai_model_image), null, Modifier.size(18.dp)) },
            )
        }
    }
}

@Composable
internal fun ReaderSceneSizeSelectRow(
    sizes: List<AiImageOutputSize>,
    selected: AiImageOutputSize?,
    title: String = stringResource(R.string.ai_character_portrait_size),
    @DrawableRes leadingIconRes: Int = R.drawable.ic_image,
    onSizeChange: (AiImageOutputSize) -> Unit,
) {
    Box {
        AiImageSizeSelectRow(sizes, selected, onSizeChange, title, contentStartPadding = 40.dp)
        Row(Modifier.align(Alignment.CenterStart).padding(start = 14.dp)) {
            AppearanceSettingIcon(leadingIconRes)
        }
    }
}

@Composable
internal fun ReaderSceneStyleSelectRow(
    styles: List<AiImageStyle>,
    selectedStyle: AiImageStyle?,
    suggestedStyleId: String? = null,
    onSelect: (AiImageStyle?) -> Unit,
) {
    val unspecified = stringResource(R.string.ai_character_portrait_style_from_prompt)
    val suggestedLabel = styles.firstOrNull { it.id == suggestedStyleId }?.let {
        stringResource(R.string.ai_character_portrait_style_suggested, it.name)
    }
    val options = remember(styles, unspecified, suggestedStyleId, suggestedLabel) {
        styles.map { style ->
            val label = if (style.id == suggestedStyleId) suggestedLabel ?: style.name else style.name
            NgFormSelectOption(label, style.id)
        } + NgFormSelectOption(unspecified, "")
    }
    Box {
        NgFormSelectRow(
            title = stringResource(R.string.reader_scene_style),
            selectedValue = selectedStyle?.id.orEmpty(),
            options = options,
            onValueChange = { onSelect(ScenePictureStyleStore.resolve(styles, it)) },
            arrowIcon = painterResource(R.drawable.ic_ng_spinner_arrow_down),
            menuVariant = NgFormSelectMenuVariant.END_ANCHORED_CONTENT,
            contentStartPadding = 40.dp,
            useVisibleWindowBounds = true,
        )
        Row(Modifier.align(Alignment.CenterStart).padding(start = 14.dp)) {
            AppearanceSettingIcon(R.drawable.ic_ai_portrait_style)
        }
    }
}

@Composable
internal fun ReaderSceneSourceBar(subject: String, onShowSource: () -> Unit) {
    val accent = Color(NgTheme.colors.primary)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(accent.copy(alpha = 0.10f))
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.reader_scene_source), onClick = onShowSource)
            .heightIn(min = 46.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(R.drawable.ic_ai_model_image), null, Modifier.size(18.dp), tint = accent)
        Text(subject, Modifier.weight(1f), color = Color(NgTheme.colors.onSurface), fontSize = 15.sp,
            fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(stringResource(R.string.reader_scene_source), color = accent, fontSize = 13.sp)
    }
}

@Composable
internal fun ReaderSceneExcerptDrawer(excerpt: ReaderSceneExcerpt, onBack: () -> Unit) {
    AiPurifyDrawer(stringResource(R.string.reader_scene_source), onNavigate = onBack, back = true) {
        NgFormPanel {
            LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                item("placement") {
                    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(stringResource(R.string.reader_scene_placement), fontWeight = FontWeight.Medium,
                            color = Color(NgTheme.colors.onSurface))
                        AiPurifyCaption(stringResource(R.string.reader_scene_after_paragraph,
                            excerpt.chapterTitle, excerpt.paragraphIndex + 1))
                        Text(excerpt.insertAfter, color = Color(NgTheme.colors.onSurface),
                            fontSize = 14.sp, lineHeight = 21.sp)
                    }
                    NgFormGroupDivider(horizontalPadding = 0.dp)
                }
                item("selection-heading") {
                    Text(stringResource(R.string.reader_scene_selected_source), Modifier.padding(top = 13.dp, bottom = 8.dp),
                        fontWeight = FontWeight.Medium, color = Color(NgTheme.colors.onSurface))
                }
                itemsIndexed(excerpt.selected) { _, paragraph ->
                    Text(paragraph, Modifier.padding(bottom = 12.dp), color = Color(NgTheme.colors.onSurface),
                        fontSize = 14.sp, lineHeight = 21.sp)
                }
            }
        }
    }
}

@Composable
private fun SceneParameterRow(
    @DrawableRes icon: Int, title: String, summary: String,
    summaryMaxLines: Int = Int.MAX_VALUE,
) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppearanceSettingIcon(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Color(NgTheme.colors.onSurface), fontSize = 15.sp)
            Text(
                summary, color = Color(NgTheme.colors.onSurfaceVariant), fontSize = 13.sp, lineHeight = 18.sp,
                maxLines = summaryMaxLines, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
