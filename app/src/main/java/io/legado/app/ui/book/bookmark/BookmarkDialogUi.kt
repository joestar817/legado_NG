package io.legado.app.ui.book.bookmark

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.book.read.ReadDrawerStyle
import io.legado.app.ui.book.read.readFloatingGlassStyle
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.theme.NgTheme

@Composable
internal fun BookmarkDialogContent(
    chapterName: String,
    initialBookmarkText: String,
    initialNote: String,
    showDelete: Boolean,
    useReadPreset: Boolean,
    onCancel: () -> Unit,
    onConfirm: (bookText: String, content: String) -> Unit,
    onDelete: () -> Unit,
) {
    var bookmarkText by rememberSaveable { mutableStateOf(initialBookmarkText) }
    var note by rememberSaveable { mutableStateOf(initialNote) }
    NgDialogPanel(
        title = stringResource(R.string.bookmark),
        style = if (useReadPreset) readFloatingGlassStyle() else null,
        actions = buildList {
            if (showDelete) {
                add(NgPanelAction(stringResource(R.string.delete), onDelete, variant = NgButtonVariant.DANGER))
            }
            add(NgPanelAction(stringResource(R.string.cancel), onCancel))
            add(NgPanelAction(
                stringResource(R.string.ok), { onConfirm(bookmarkText, note) },
                variant = NgButtonVariant.PRIMARY,
            ))
        },
    ) {
        Text(
            text = chapterName,
            modifier = Modifier.fillMaxWidth(),
            color = Color(NgTheme.colors.onSurfaceVariant),
            fontSize = 13.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        BookmarkFlatTextField(
            value = bookmarkText,
            onValueChange = { bookmarkText = it },
            label = stringResource(R.string.bookmark_content),
            fieldHeight = 160.dp,
            maxLines = 7,
            modifier = Modifier.padding(top = 8.dp),
        )
        BookmarkFlatTextField(
            value = note,
            onValueChange = { note = it },
            label = stringResource(R.string.bookmark_note_optional),
            placeholder = stringResource(R.string.bookmark_note_hint),
            fieldHeight = 52.dp,
            maxLines = 2,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@Composable
private fun BookmarkFlatTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    fieldHeight: Dp,
    maxLines: Int,
    modifier: Modifier = Modifier,
    placeholder: String = "",
) {
    val colors = NgTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val dividerColor = if (focused) {
        Color(colors.primary)
    } else {
        Color(colors.outline).copy(alpha = 0.34f)
    }
    val fieldColor = if (NgTheme.snapshot.isEInk) {
        Color(colors.inputContainer)
    } else {
        ReadDrawerStyle.dockSurfaceColor(alpha = 0.16f)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(start = 6.dp),
            color = Color(colors.primary),
            fontSize = 13.sp,
            lineHeight = 16.sp,
            maxLines = 1,
        )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                .height(fieldHeight),
            textStyle = TextStyle(
                fontFamily = NgTheme.fontFamily,
                color = Color(colors.onSurface),
                fontSize = 15.sp,
                lineHeight = 23.sp,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
            cursorBrush = SolidColor(Color(colors.primary)),
            interactionSource = interactionSource,
            singleLine = false,
            maxLines = maxLines,
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(fieldHeight)
                        .background(fieldColor)
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    contentAlignment = Alignment.TopStart,
                ) {
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        Text(
                            text = placeholder,
                            color = Color(colors.onSurfaceVariant).copy(alpha = 0.72f),
                            fontSize = 15.sp,
                            lineHeight = 23.sp,
                        )
                    }
                    innerTextField()
                }
            },
        )
        HorizontalDivider(
            thickness = if (focused) 1.25.dp else 0.8.dp,
            color = dividerColor,
        )
    }
}
