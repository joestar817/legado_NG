package io.legado.app.ui.book.character

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun BookCharacterAvatarImage(
    avatarUri: String?,
    modifier: Modifier = Modifier,
    fallback: @Composable () -> Unit = {},
) {
    val uri = remember(avatarUri) { BookCharacterPortraits.localUri(avatarUri) }
    if (uri == null) {
        fallback()
    } else {
        GlideImage(
            model = uri,
            contentDescription = null,
            modifier = modifier.clip(CircleShape),
            contentScale = ContentScale.Crop,
            loading = placeholder(fallback),
            failure = placeholder(fallback),
        )
    }
}
