package io.legado.app.ui.font

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.help.font.FontDirectoryCatalog
import io.legado.app.help.font.FontFileEntry
import io.legado.app.ui.design.components.compose.NgSearchBar
import io.legado.app.ui.design.components.compose.NgSearchBarColorMode
import io.legado.app.ui.design.theme.NgTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val fontPreviewDispatcher = Dispatchers.IO.limitedParallelism(2)

internal inline fun <T> List<T>.filterFonts(query: String, name: (T) -> String): List<T> {
    val needle = query.trim()
    return if (needle.isEmpty()) this else filter { name(it).contains(needle, ignoreCase = true) }
}

@Composable
internal fun FontSearchBar(
    query: String?,
    onQueryChange: (String) -> Unit,
    partial: Boolean,
    containerColor: Color,
    autoFocus: Boolean = false,
) {
    if (query != null) {
        val focusManager = LocalFocusManager.current
        val requester = remember { FocusRequester() }
        NgSearchBar(
            query = query,
            onQueryChange = onQueryChange,
            modifier = Modifier.focusRequester(requester),
            hint = stringResource(R.string.font_search_hint),
            hideHintOnFocus = !autoFocus,
            colorMode = NgSearchBarColorMode.PANEL,
            containerColor = containerColor,
            allowLiquidGlass = false,
            onSearch = { focusManager.clearFocus() },
        )
        LaunchedEffect(autoFocus) {
            if (autoFocus) requester.requestFocus()
        }
    }
    if (partial) {
        Text(
            stringResource(R.string.font_list_partial),
            Modifier.fillMaxWidth().padding(top = 4.dp),
            color = Color(NgTheme.colors.error),
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
    }
}

internal fun fontListMessage(loading: Boolean, failed: Boolean, hasFonts: Boolean, deleting: Boolean = false) =
    when {
        loading -> R.string.loading
        hasFonts -> R.string.font_search_empty
        failed -> R.string.font_list_failed
        deleting -> R.string.font_delete_mode_empty
        else -> R.string.font_folder_empty
    }

/** Only visible delete controls need a pinned file. An unreadable target stays disabled. */
@Composable
internal fun rememberDeletionTarget(entry: FontFileEntry?): FontFileEntry? {
    if (entry == null || (!entry.canDelete && !entry.needsWriteCheck)) return null
    if (entry.canDelete && entry.sha256 != null) return entry
    var target by remember(entry) { mutableStateOf<FontFileEntry?>(null) }
    LaunchedEffect(entry) {
        target = try {
            withContext(fontPreviewDispatcher) { FontDirectoryCatalog.deletionTarget(entry) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    return target
}
