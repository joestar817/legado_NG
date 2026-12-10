package io.legado.app.ui.book.read

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import io.legado.app.R
import io.legado.app.ui.book.character.BookCharacterDetailAction
import io.legado.app.ui.book.character.BookCharacterDetailBack
import io.legado.app.ui.config.rememberAiImageDownload
import io.legado.app.ui.config.rememberAiImageShare
import java.io.File

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun ReaderSceneImagePreview(file: File, onBack: () -> Unit, onDelete: (() -> Unit)? = null) {
    val download = rememberAiImageDownload(file)
    val share = rememberAiImageShare(file)
    val background = Color.Black.copy(alpha = 0.57f)
    var fillScreen by rememberSaveable(file.absolutePath) { mutableStateOf(false) }
    val toggleLabel = stringResource(
        if (fillScreen) R.string.reader_scene_show_full_image else R.string.reader_scene_fill_screen,
    )
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        GlideImage(
            model = file,
            contentDescription = stringResource(R.string.ai_image_preview),
            modifier = Modifier.matchParentSize().clipToBounds()
                .pointerInput(file) { detectTapGestures(onDoubleTap = { fillScreen = !fillScreen }) }
                .semantics {
                    onClick(label = toggleLabel) {
                        fillScreen = !fillScreen
                        true
                    }
                },
            contentScale = if (fillScreen) ContentScale.Crop else ContentScale.Fit,
        ) { it.error(R.drawable.image_loading_error) }
        Box(
            Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars)
                .background(Color.Black.copy(alpha = 0.30f)),
        )
        Row(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(start = 9.dp, top = 2.dp, end = 13.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BookCharacterDetailBack(background, onBack)
            Row(
                modifier = Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BookCharacterDetailAction(stringResource(R.string.action_download), background, download) { tint ->
                    Icon(Icons.Rounded.FileDownload, null, Modifier.size(18.dp), tint = tint)
                }
                BookCharacterDetailAction(stringResource(R.string.share), background, share) { tint ->
                    Icon(Icons.Rounded.Share, null, Modifier.size(18.dp), tint = tint)
                }
                if (onDelete != null) {
                    BookCharacterDetailAction(stringResource(R.string.delete), background, onDelete) { tint ->
                        Icon(Icons.Rounded.Delete, null, Modifier.size(18.dp), tint = tint)
                    }
                }
            }
        }
    }
}
