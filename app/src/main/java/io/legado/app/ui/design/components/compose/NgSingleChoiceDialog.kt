package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.ui.design.theme.NgColorMath
import io.legado.app.ui.design.theme.NgDockSelectionColors
import io.legado.app.ui.design.theme.NgDockSelectionPalette
import io.legado.app.ui.design.theme.NgTheme

internal data class NgSingleChoiceOption<T : Any>(
    val label: String,
    val value: T,
    val summary: String? = null,
)

/** 点选即生效的单选设置。选项的值同时作为稳定的列表键。保存、刷新和关闭由调用方负责。 */
@Composable
internal fun <T : Any> NgSingleChoiceDialogContent(
    title: String,
    options: List<NgSingleChoiceOption<T>>,
    selectedValue: T,
    onSelected: (T) -> Unit,
    style: NgGlassStyle = ngActionDialogStyle(),
    maxListHeight: Dp = 420.dp,
) {
    NgActionDialogSurface(style = style) {
        NgActionDialogTitle(title)
        Spacer(Modifier.height(16.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (options.size in 2..3 && options.all { it.summary.isNullOrEmpty() }) {
                val labels = options.map { it.label }
                if (ngSegmentedLabelsFit(labels, constraints.maxWidth)) {
                    NgChoiceDialogDock(
                        labels = labels,
                        selectedIndex = options.indexOfFirst { it.value == selectedValue },
                        onSelected = { onSelected(options[it].value) },
                    )
                    return@BoxWithConstraints
                }
            }
            // 单行长列表首尾都落在行间，避免初始位置只露出半个字。换行时依然由内容撑高。
            val listHeight = with(LocalDensity.current) {
                val limit = minOf(constraints.maxHeight, maxListHeight.roundToPx())
                val gap = choiceRowGap.roundToPx()
                val step = choiceRowHeight.roundToPx() + gap
                val rows = (limit + gap) / step
                if (rows in 1 until options.size) (rows * step - gap).toDp() else limit.toDp()
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = listHeight).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(choiceRowGap),
            ) {
                items(options, key = { it.value }) { option ->
                    NgChoiceDialogRow(
                        label = option.label,
                        summary = option.summary,
                        selected = option.value == selectedValue,
                        multiSelect = false,
                        style = style,
                        onClick = { onSelected(option.value) },
                    )
                }
            }
        }
    }
}

/** 单选弹窗和搜索范围使用同一套分段样式，点击后的操作由调用方决定。 */
@Composable
internal fun NgChoiceDialogDock(
    labels: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
) {
    val theme = NgTheme.snapshot
    val colors = theme.colors
    // 自定义主题的 onPrimary 可能是普通正文色。日间复用外观页的白字配色。
    val selection = remember(theme) {
        if (theme.isDark || theme.isEInk) {
            NgDockSelectionColors(colors.primary, NgColorMath.contentColorFor(colors.primary))
        } else {
            NgDockSelectionPalette.resolve(colors.primary, colors.selectedContainer, isDark = false)
        }
    }
    NgSegmentedChoiceRow(
        labels = labels,
        selectedIndex = selectedIndex,
        containerColor = Color(colors.inputContainer),
        contentColor = Color(NgColorMath.readableContentColor(colors.inputContainer, colors.onSurface)),
        selectedContainerColor = Color(selection.container),
        selectedContentColor = Color(selection.content),
        onSelected = onSelected,
    )
}
