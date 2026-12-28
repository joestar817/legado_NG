package io.legado.app.ui.book.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.ui.design.components.compose.NgActionDialogButtons
import io.legado.app.ui.design.components.compose.NgActionDialogSurface
import io.legado.app.ui.design.components.compose.NgActionDialogWindow
import io.legado.app.ui.design.components.compose.NgChoiceDialogDock
import io.legado.app.ui.design.components.compose.NgChoiceDialogHeader
import io.legado.app.ui.design.components.compose.NgChoiceDialogList
import io.legado.app.ui.design.components.compose.NgChoiceDialogRow
import io.legado.app.ui.design.components.compose.NgDialogSecondaryButton
import io.legado.app.ui.design.components.compose.NgSearchBar
import io.legado.app.ui.design.components.compose.ngActionDialogStyle
import io.legado.app.ui.design.theme.NgTheme

@Composable
internal fun SearchScopeDialog(
    groups: List<String>,
    sources: List<BookSourcePart>,
    onSourceQueryChange: (String) -> Unit,
    onApply: (SearchScope) -> Unit,
    onDismiss: () -> Unit
) {
    var sourceMode by remember { mutableStateOf(false) }
    var selectedGroups by remember { mutableStateOf(emptySet<String>()) }
    var selectedSource by remember { mutableStateOf<BookSourcePart?>(null) }
    var sourceQuery by remember { mutableStateOf("") }
    var showSourceFilter by remember { mutableStateOf(false) }

    fun close() {
        onSourceQueryChange("")
        onDismiss()
    }

    fun clearFilter() {
        showSourceFilter = false
        sourceQuery = ""
        onSourceQueryChange("")
    }

    NgActionDialogWindow(onDismiss = ::close, stableCenter = true) {
        val style = ngActionDialogStyle()
        val listState = rememberLazyListState()
        NgActionDialogSurface(style = style) {
            NgChoiceDialogHeader(stringResource(R.string.search_scope)) {
                if (sourceMode) {
                    IconButton(
                        onClick = {
                            if (showSourceFilter) clearFilter() else showSourceFilter = true
                        },
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_search),
                            contentDescription = stringResource(R.string.search),
                            tint = if (showSourceFilter) Color(NgTheme.colors.primary) else style.contentColor,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            NgChoiceDialogDock(
                labels = listOf(stringResource(R.string.group), stringResource(R.string.book_source)),
                selectedIndex = if (sourceMode) 1 else 0,
                onSelected = { index ->
                    sourceMode = index == 1
                    if (!sourceMode) clearFilter()
                },
            )
            Spacer(Modifier.height(12.dp))
            if (sourceMode && showSourceFilter) {
                NgSearchBar(
                    query = sourceQuery,
                    onQueryChange = { value ->
                        sourceQuery = value
                        onSourceQueryChange(value)
                    },
                    hint = stringResource(R.string.screen),
                )
                Spacer(Modifier.height(8.dp))
            }
            NgChoiceDialogList(
                maxRows = if (showSourceFilter) 6 else 7,
                modifier = Modifier.weight(1f, fill = false)
                    .then(if (sourceMode) Modifier.selectableGroup() else Modifier),
                state = listState,
                fixedHeight = true,
            ) {
                if (sourceMode) {
                    if (sources.isEmpty() && sourceQuery.isNotBlank()) {
                        item {
                            Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                                Text(
                                    text = stringResource(R.string.search_scope_no_match),
                                    fontSize = 14.sp,
                                    color = style.contentColor.copy(alpha = 0.76f),
                                )
                            }
                        }
                    }
                    items(sources, key = { it.bookSourceUrl }) { source ->
                        NgChoiceDialogRow(
                            label = source.bookSourceName,
                            summary = null,
                            selected = selectedSource == source,
                            multiSelect = false,
                            style = style,
                            onClick = { selectedSource = source },
                        )
                    }
                } else {
                    items(groups, key = { it }) { group ->
                        NgChoiceDialogRow(
                            label = group,
                            summary = null,
                            selected = group in selectedGroups,
                            multiSelect = true,
                            style = style,
                            onClick = {
                                selectedGroups = if (group in selectedGroups) {
                                    selectedGroups - group
                                } else {
                                    selectedGroups + group
                                }
                            },
                        )
                    }
                }
            }
            SearchScopeActions(
                onAllSources = {
                    onApply(SearchScope(""))
                    close()
                },
                onCancel = ::close,
                onConfirm = {
                    val scope = if (sourceMode) {
                        selectedSource?.let(::SearchScope) ?: SearchScope("")
                    } else {
                        SearchScope(groups.filter { it in selectedGroups })
                    }
                    onApply(scope)
                    close()
                },
            )
        }
    }
}

@Composable
private fun SearchScopeActions(
    onAllSources: () -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val all = stringResource(R.string.all_source)
    val measurer = rememberTextMeasurer()
    val textStyle = LocalTextStyle.current.copy(fontSize = 14.sp, fontWeight = FontWeight.Normal)
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        val width = (maxWidth - 16.dp) / 3
        val labelWidth = with(density) { measurer.measure(all, textStyle, maxLines = 1).size.width.toDp() }
        if (width < 76.dp || width < labelWidth + 24.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NgDialogSecondaryButton(text = all, onClick = onAllSources, modifier = Modifier.fillMaxWidth())
                NgActionDialogButtons(onCancel = onCancel, onConfirm = onConfirm)
            }
        } else {
            NgActionDialogButtons(onCancel = onCancel, onConfirm = onConfirm) {
                NgDialogSecondaryButton(text = all, onClick = onAllSources, modifier = Modifier.weight(1f))
            }
        }
    }
}
