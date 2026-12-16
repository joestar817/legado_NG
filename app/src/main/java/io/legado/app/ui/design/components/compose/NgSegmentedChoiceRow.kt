package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val dockHeight = 42.dp
private val dockInset = 4.dp
private val dockLabelSize = 13.sp

/** 纯文字选项按实际字体量两种字重，切换选中项时不改变布局。 */
@Composable
internal fun ngSegmentedLabelsFit(labels: List<String>, widthPx: Int): Boolean {
    if (labels.isEmpty()) return false
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.copy(fontSize = dockLabelSize)
    val inset = with(density) { dockInset.roundToPx() }
    val width = (widthPx - 2 * inset) / labels.size - 2 * inset
    val height = with(density) { dockHeight.roundToPx() } - 2 * inset
    val weights = listOf(FontWeight.Normal, FontWeight.Medium)
    return labels.all { label ->
        weights.all { weight ->
            val layout = measurer.measure(label, style.copy(fontWeight = weight), maxLines = 1)
            !layout.hasVisualOverflow && layout.size.width <= width && layout.size.height <= height
        }
    }
}

/** 阅读设置和单选弹窗共用的等宽 Dock。未匹配当前值时保留未选状态。 */
@Composable
internal fun NgSegmentedChoiceRow(
    labels: List<String>,
    selectedIndex: Int,
    containerColor: Color,
    contentColor: Color,
    selectedContainerColor: Color,
    selectedContentColor: Color,
    enabled: Boolean = true,
    icons: List<Int> = emptyList(),
    onSelected: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(dockHeight)
            .clip(RoundedCornerShape(12.dp)).background(containerColor).padding(dockInset)
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(9.dp))
                    .background(if (selected) selectedContainerColor else Color.Transparent)
                    .selectable(selected = selected, enabled = enabled, role = Role.RadioButton) { onSelected(index) },
                contentAlignment = Alignment.Center,
            ) {
                val labelColor = if (selected) selectedContentColor else contentColor
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    icons.getOrNull(index)?.let { icon ->
                        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = labelColor)
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = label,
                        color = labelColor,
                        fontSize = dockLabelSize,
                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
