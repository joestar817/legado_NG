package io.legado.app.ui.book.import

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.design.components.NgButtonShapeVariant
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NgButton
import io.legado.app.ui.design.components.compose.NgFlatActionRailItem
import io.legado.app.ui.design.components.compose.NgSelectionActionRow
import io.legado.app.ui.design.theme.NgTheme

@Composable
internal fun ImportBrowserPathRow(
    pathText: String,
    showGoUp: Boolean,
    onGoUp: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = pathText,
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            color = Color(NgTheme.colors.onSurfaceVariant),
            fontSize = 13.sp,
            lineHeight = 17.sp,
            maxLines = 1,
        )
        if (showGoUp) {
            TextButton(
                onClick = onGoUp,
                modifier = Modifier.height(36.dp),
                contentPadding = PaddingValues(horizontal = 10.dp),
                colors = ButtonDefaults.textButtonColors(
                    contentColor = Color(NgTheme.colors.primary),
                ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_drop_up),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(3.dp))
                Text(stringResource(R.string.go_back), fontSize = 13.sp)
            }
        }
    }
}

@Composable
internal fun ImportSelectionDock(
    selectedCount: Int,
    itemCount: Int,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    onAddSelected: () -> Unit,
    @StringRes actionLabelRes: Int = R.string.nb_file_add_shelf,
    selectionTextOverride: String? = null,
    selectedCountText: String? = null,
    enabled: Boolean = true,
) {
    // 大字号时给数量和单位留出空间。按钮文字过长时只在按钮内换行。
    val compact = with(LocalDensity.current) { 13.sp.toDp() > 22.dp }
    val buttonLabel = stringResource(actionLabelRes)
    val inset = if (compact) 6.dp else 12.dp
    val buttonStyle = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp)
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val labelWidth = remember(buttonLabel, buttonStyle, measurer) {
        measurer.measure(buttonLabel, buttonStyle, maxLines = 1, softWrap = false).size.width
    }
    NgSelectionActionRow(
        status = selectionTextOverride
            ?: selectedCountText
            ?: stringResource(R.string.bookshelf_manage_selected_count, selectedCount),
        contentPadding = if (compact) PaddingValues(horizontal = 6.dp) else PaddingValues(start = 12.dp, end = 10.dp),
        statusWeight = FontWeight.Medium,
        items = listOf(
            NgFlatActionRailItem(
                iconRes = R.drawable.ic_select_all,
                label = stringResource(R.string.select_all),
                enabled = enabled && itemCount > 0,
            ),
            NgFlatActionRailItem(
                iconRes = R.drawable.ic_refresh_black_24dp,
                label = stringResource(R.string.revert_selection),
                enabled = enabled && itemCount > 0,
            ),
        ),
        onItemClick = { index ->
            if (index == 0) onSelectAll() else onInvertSelection()
        },
        primaryAction = {
            val wrap = constraints.maxWidth < labelWidth + with(LocalDensity.current) { inset.roundToPx() * 2 }
            NgButton(
                onClick = onAddSelected,
                enabled = enabled && selectedCount > 0 && selectionTextOverride == null,
                variant = NgButtonVariant.PRIMARY_LIGHT_CONTENT,
                modifier = Modifier
                    .widthIn(min = 92.dp)
                    .then(if (compact || wrap) Modifier.heightIn(min = 44.dp) else Modifier.height(38.dp)),
                shapeVariant = NgButtonShapeVariant.ROUNDED,
                contentPadding = PaddingValues(horizontal = inset),
            ) {
                Text(
                    text = buttonLabel,
                    modifier = if (wrap) Modifier.fillMaxWidth() else Modifier,
                    fontSize = 13.sp,
                    maxLines = if (wrap) 2 else 1,
                    textAlign = if (wrap) TextAlign.Center else null,
                )
            }
        },
    )
}
