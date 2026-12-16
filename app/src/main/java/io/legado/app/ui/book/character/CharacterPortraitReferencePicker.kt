package io.legado.app.ui.book.character

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgContentTypography
import io.legado.app.ui.design.components.compose.NgFormGroupDivider
import io.legado.app.ui.design.components.compose.NgFormNavigationRow
import io.legado.app.ui.design.theme.NgTheme

@Composable
internal fun CharacterPortraitReferencePicker(
    album: CharacterPortraitAlbum,
    selectedId: String?,
    enabled: Boolean,
    onSelect: (String?) -> Unit,
) {
    if (album.images.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val showChoices = expanded && enabled
    val colors = NgTheme.colors
    val alpha = if (enabled) 1f else 0.45f
    val selectedIndex = remember(album.images, selectedId) { album.images.indexOfFirst { it.id == selectedId } }
    val selected = album.images.getOrNull(selectedIndex)
    val untitled = stringResource(R.string.album_untitled)
    val none = stringResource(R.string.album_reference_none)
    val value = selected?.title?.ifBlank { untitled } ?: none
    val expansionState = stringResource(if (showChoices) R.string.ng_form_row_expanded else R.string.ng_form_row_collapsed)
    BackHandler(enabled = showChoices) { expanded = false }
    NgFormGroupDivider(horizontalPadding = 14.dp)
    NgFormNavigationRow(
        title = stringResource(R.string.album_reference),
        value = "",
        onClick = { expanded = !expanded },
        arrowIcon = rememberVectorPainter(if (showChoices) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown),
        enabled = enabled,
        modifier = Modifier.semantics { stateDescription = "$value, $expansionState" },
        valueContent = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selected != null) {
                    PortraitReferenceThumbnail(
                        selected, Modifier.size(width = 21.dp, height = 28.dp).clip(RoundedCornerShape(4.dp)),
                    )
                }
                Text(
                    text = value,
                    modifier = Modifier.widthIn(max = 135.dp),
                    color = Color(colors.onSurfaceVariant).copy(alpha = alpha),
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )
    if (showChoices) {
        val coverId = album.cover?.id
        val coverLabel = stringResource(R.string.album_cover)
        fun select(id: String?) {
            expanded = false
            onSelect(id)
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                .selectableGroup(),
            // The first card is the no-reference option.
            state = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex + 1),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                PortraitReferenceTile(
                    portrait = null,
                    title = none,
                    cover = null,
                    selected = selected == null,
                    onSelect = { select(null) },
                )
            }
            items(album.images, key = { it.id }) { image ->
                PortraitReferenceTile(
                    portrait = image,
                    title = image.title.ifBlank { untitled },
                    cover = coverLabel.takeIf { image.id == coverId },
                    selected = image.id == selectedId,
                    onSelect = { select(image.id) },
                )
            }
        }
    }
}

@Composable
private fun PortraitReferenceTile(
    portrait: CharacterPortrait?,
    title: String,
    cover: String?,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val colors = NgTheme.colors
    val accent = Color(colors.primary)
    Surface(
        modifier = Modifier.width(82.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
        shape = RoundedCornerShape(NgTheme.shapes.smallDp.dp),
        border = BorderStroke(1.dp, if (selected) accent else Color(colors.outlineVariant).copy(alpha = 0.55f)),
        color = Color(if (selected) colors.selectedContainer else colors.cardContainer),
    ) {
        Column {
            Box(Modifier.fillMaxWidth().height(96.dp).background(Color(colors.surfaceVariant))) {
                if (portrait == null) {
                    Icon(
                        Icons.Outlined.HideImage,
                        contentDescription = null,
                        modifier = Modifier.align(Alignment.Center).size(26.dp),
                        tint = Color(colors.onSurfaceVariant),
                    )
                } else {
                    PortraitReferenceThumbnail(portrait, Modifier.matchParentSize())
                }
                if (cover != null) {
                    Text(
                        text = cover,
                        modifier = Modifier.padding(4.dp)
                            .background(Color.Black.copy(alpha = 0.58f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                        color = Color.White,
                        style = NgContentTypography.compactLabel,
                        maxLines = 1,
                    )
                }
                if (selected) {
                    Box(
                        modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp).background(accent, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(13.dp), tint = Color.White)
                    }
                }
            }
            Text(
                text = title,
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 5.dp),
                color = Color(colors.onSurface),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun PortraitReferenceThumbnail(portrait: CharacterPortrait, modifier: Modifier) {
    val uri = remember(portrait.uri) { BookCharacterPortraits.localUri(portrait.uri) }
    GlideImage(
        model = uri,
        contentDescription = null,
        modifier = modifier.background(Color(NgTheme.colors.surfaceVariant)),
        contentScale = ContentScale.Crop,
        alignment = Alignment.TopCenter,
    )
}
