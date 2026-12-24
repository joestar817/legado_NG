package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.theme.NgTheme
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/** 时间选择共用组件：24小时制，滚轮只修改临时选值，确认时才由入口写入。 */
@Composable
internal fun NgTimePickerDialog(
    title: String,
    initialMinuteOfDay: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    val minuteOfDay = initialMinuteOfDay.coerceIn(0, 1439)
    val hours = rememberLazyListState(
        initialFirstVisibleItemIndex = NgTimeWheelMath.firstVisible(24, minuteOfDay / 60),
    )
    val minutes = rememberLazyListState(
        initialFirstVisibleItemIndex = NgTimeWheelMath.firstVisible(60, minuteOfDay % 60),
    )
    val rowHeight = with(LocalDensity.current) { maxOf(44.dp, 32.sp.toDp()) }
    val hourLabel = stringResource(R.string.ng_time_picker_hour)
    val minuteLabel = stringResource(R.string.ng_time_picker_minute)
    NgActionDialogWindow(onDismiss = onDismiss) {
        NgDialogPanel(
            title = title,
            actions = listOf(
                NgPanelAction(stringResource(R.string.cancel), onDismiss),
                NgPanelAction(
                    stringResource(R.string.ok),
                    onClick = {
                        val hour = NgTimeWheelMath.value(hours.centeredIndex(), 24)
                        val minute = NgTimeWheelMath.value(minutes.centeredIndex(), 60)
                        onConfirm(hour * 60 + minute)
                    },
                    enabled = !hours.isScrollInProgress && !minutes.isScrollInProgress,
                    variant = NgButtonVariant.PRIMARY,
                ),
            ),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                NgCyclicTimeWheel(hours, 24, hourLabel, rowHeight, Modifier.weight(1f))
                Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                    Text(":", color = Color(NgTheme.colors.primary), fontSize = 27.sp,
                        fontWeight = FontWeight.Normal)
                }
                NgCyclicTimeWheel(minutes, 60, minuteLabel, rowHeight, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun NgCyclicTimeWheel(
    state: LazyListState,
    count: Int,
    label: String,
    rowHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val fling = rememberSnapFlingBehavior(state)
    val centerIndex by remember(state) { derivedStateOf { state.centeredIndex() } }
    val selectedText = twoDigits(NgTimeWheelMath.value(centerIndex, count))
    // 周期首尾回到同值的中间位置，保持 23↔00 / 59↔00 循环，避免真正滑到尽头。
    LaunchedEffect(state.isScrollInProgress) {
        if (!state.isScrollInProgress && NgTimeWheelMath.needsRecenter(state.centeredIndex(), count)) {
            state.scrollToItem(NgTimeWheelMath.firstVisible(count, NgTimeWheelMath.value(state.centeredIndex(), count)))
        }
    }
    LazyColumn(
        state = state,
        flingBehavior = fling,
        modifier = modifier.height(rowHeight * NgTimeWheelMath.VISIBLE_ROWS)
            .semantics {
                contentDescription = label
                stateDescription = selectedText
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items(count = NgTimeWheelMath.itemCount(count), key = { index -> index }) { index ->
            val distance = abs(index - centerIndex)
            val selected = distance == 0
            val color = if (selected) Color(NgTheme.colors.primary) else
                Color(NgTheme.colors.onSurfaceVariant).copy(alpha = if (distance == 1) 0.78f else 0.42f)
            Box(
                modifier = Modifier.fillMaxWidth().height(rowHeight)
                    .clickable {
                        if (!selected) scope.launch {
                            state.animateScrollToItem((index - NgTimeWheelMath.HALF_ROWS).coerceAtLeast(0))
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = twoDigits(NgTimeWheelMath.value(index, count)),
                    color = color,
                    fontSize = when (distance) { 0 -> 26.sp; 1 -> 20.sp; else -> 18.sp },
                    lineHeight = 30.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

private fun twoDigits(value: Int) = String.format(Locale.ROOT, "%02d", value)

/** 从实际视口中心取值，确认时与高亮使用完全相同的计算。 */
private fun LazyListState.centeredIndex(): Int {
    val layout = layoutInfo
    val viewportCenter = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
    return layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - viewportCenter) }?.index
        ?: firstVisibleItemIndex + NgTimeWheelMath.HALF_ROWS
}
