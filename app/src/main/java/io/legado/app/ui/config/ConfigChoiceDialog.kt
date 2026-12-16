package io.legado.app.ui.config

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.NgDialogVariant
import io.legado.app.ui.design.components.compose.NgActionDialogWindow
import io.legado.app.ui.design.components.compose.NgActionListDialog
import io.legado.app.ui.design.components.compose.NgActionListRow
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgEditorDialog
import io.legado.app.ui.design.components.compose.NgFormMultilineField
import io.legado.app.ui.design.components.compose.NgFormMultilineFieldVariant
import io.legado.app.ui.design.components.compose.NgCodeHighlightMode
import io.legado.app.ui.design.components.compose.NgInputDialogContent
import io.legado.app.ui.design.components.compose.NgMessageContent
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.components.compose.NgSingleChoiceDialogContent
import io.legado.app.ui.design.components.compose.NgSingleChoiceOption
import io.legado.app.ui.design.components.compose.rememberNgCodeVisualTransformation
import io.legado.app.ui.design.theme.NgTheme
import kotlinx.coroutines.launch
import kotlin.math.abs

internal typealias ConfigChoiceOption = NgSingleChoiceOption<String>

/** 有当前值的设置项直接回传选择，保持原入口的关闭与提交顺序。 */
@Composable
internal fun ConfigChoiceDialog(
    title: String,
    options: List<ConfigChoiceOption>,
    selectedValue: String,
    onDismissRequest: () -> Unit,
    onSelected: (String) -> Unit,
) {
    NgActionDialogWindow(onDismiss = onDismissRequest) {
        NgSingleChoiceDialogContent(
            title = title,
            options = options,
            selectedValue = selectedValue,
            onSelected = onSelected,
        )
    }
}

/** 地址操作、封面操作和恢复文件没有当前值，沿用动作列表。 */
@Composable
internal fun ConfigChoiceDialog(
    title: String?,
    options: List<ConfigChoiceOption>,
    onDismissRequest: () -> Unit,
    onSelected: (String) -> Unit,
) {
    NgActionListDialog(title = title, onDismiss = onDismissRequest) {
        items(options, key = { it.value }) { option ->
            NgActionListRow(label = option.label) { onSelected(option.value) }
        }
    }
}

@Composable
internal fun ConfigNumberPickerDialog(
    title: String,
    minValue: Int,
    maxValue: Int,
    initialValue: Int,
    decimalMode: Boolean = false,
    defaultValue: Int? = null,
    defaultText: String? = null,
    cancelText: String,
    confirmText: String,
    onDismissRequest: () -> Unit,
    onValueSelected: (Int) -> Unit,
) {
    var selectedValue by remember(minValue, maxValue, initialValue) {
        mutableIntStateOf(initialValue.coerceIn(minValue, maxValue))
    }
    NgActionDialogWindow(onDismiss = onDismissRequest) {
        NgDialogPanel(
            title = title,
            actions = buildList {
                if (defaultValue != null && defaultText != null) {
                    add(NgPanelAction(defaultText, { onValueSelected(defaultValue.coerceIn(minValue, maxValue)) }))
                }
                add(NgPanelAction(cancelText, onDismissRequest))
                add(NgPanelAction(confirmText, { onValueSelected(selectedValue) }, variant = NgButtonVariant.PRIMARY))
            },
        ) {
            ConfigNumberWheel(
                minValue = minValue,
                maxValue = maxValue,
                selectedValue = selectedValue,
                decimalMode = decimalMode,
                onSelectedValueChange = { selectedValue = it },
            )
        }
    }
}

@Composable
private fun ConfigNumberWheel(
    minValue: Int,
    maxValue: Int,
    selectedValue: Int,
    decimalMode: Boolean,
    onSelectedValueChange: (Int) -> Unit,
) {
    val itemCount = maxValue - minValue + 1
    val initialIndex = (selectedValue - minValue).coerceIn(0, itemCount - 1)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val flingBehavior = rememberSnapFlingBehavior(listState)
    val scope = rememberCoroutineScope()
    val centeredValue by remember(listState, minValue, itemCount) {
        derivedStateOf {
            val layout = listState.layoutInfo
            val viewportCenter = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
            layout.visibleItemsInfo
                .asSequence()
                .filter { it.index in WHEEL_SPACER_ROWS until itemCount + WHEEL_SPACER_ROWS }
                .minByOrNull { item ->
                    abs(item.offset + item.size / 2 - viewportCenter)
                }
                ?.index
                ?.minus(WHEEL_SPACER_ROWS)
                ?.plus(minValue)
        }
    }
    LaunchedEffect(centeredValue) {
        centeredValue?.let(onSelectedValueChange)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(WHEEL_ROW_HEIGHT * WHEEL_VISIBLE_ROWS),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(WHEEL_ROW_HEIGHT)
                .padding(horizontal = 8.dp)
                .background(
                    Color(NgTheme.colors.primary).copy(alpha = 0.09f),
                    RoundedCornerShape(12.dp),
                ),
        )
        LazyColumn(
            state = listState,
            flingBehavior = flingBehavior,
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(
                count = itemCount + WHEEL_SPACER_ROWS * 2,
                key = { virtualIndex -> "number-wheel-$virtualIndex" },
            ) { virtualIndex ->
                if (
                    virtualIndex < WHEEL_SPACER_ROWS ||
                    virtualIndex >= itemCount + WHEEL_SPACER_ROWS
                ) {
                    Spacer(Modifier.height(WHEEL_ROW_HEIGHT))
                } else {
                    val value = minValue + virtualIndex - WHEEL_SPACER_ROWS
                    val selected = value == selectedValue
                    Text(
                        text = if (decimalMode) (value / 10.0).toString() else value.toString(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(WHEEL_ROW_HEIGHT)
                            .clickable {
                                scope.launch {
                                    listState.animateScrollToItem(value - minValue)
                                }
                            }
                            .padding(vertical = 10.dp),
                        color = Color(
                            if (selected) NgTheme.colors.primary
                            else NgTheme.colors.onSurfaceVariant
                        ),
                        fontSize = if (selected) 19.sp else 16.sp,
                        lineHeight = 23.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ConfigConfirmationDialog(
    title: String,
    message: String,
    cancelText: String,
    confirmText: String,
    danger: Boolean = false,
    onDismissRequest: () -> Unit,
    onConfirm: () -> Unit,
) {
    NgActionDialogWindow(onDismiss = onDismissRequest) {
        NgMessageContent(
            title = title,
            message = message,
            confirmText = confirmText,
            onConfirm = onConfirm,
            cancelText = cancelText,
            onCancel = onDismissRequest,
            danger = danger,
        )
    }
}

@Composable
internal fun ConfigTextEditorDialog(
    title: String,
    initialValue: String,
    cancelText: String,
    confirmText: String,
    onDismissRequest: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    NgActionDialogWindow(onDismissRequest) {
        NgInputDialogContent(
            title = title,
            value = value,
            onValueChange = { value = it },
            cancelText = cancelText,
            confirmText = confirmText,
            onCancel = onDismissRequest,
            onConfirm = { onConfirm(value) },
            autoFocus = true,
        )
    }
}

@Composable
internal fun ConfigJsonEditorDialog(
    title: String,
    label: String,
    initialValue: String,
    cancelText: String,
    confirmText: String,
    onDismissRequest: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        NgEditorDialog(
            title = title,
            modifier = Modifier
                .padding(horizontal = 18.dp)
                .widthIn(max = 560.dp),
            variant = NgDialogVariant.EDITOR,
            cancelText = cancelText,
            confirmText = confirmText,
            onCancel = onDismissRequest,
            onConfirm = { onConfirm(value) },
        ) {
            NgFormMultilineField(
                value = value,
                onValueChange = { value = it },
                label = label,
                minHeight = 160.dp,
                maxHeight = 300.dp,
                minLines = 7,
                maxLines = 14,
                visualTransformation = rememberNgCodeVisualTransformation(
                    mode = NgCodeHighlightMode.DEFAULT,
                ),
                variant = NgFormMultilineFieldVariant.DIALOG_UNDERLINE,
            )
        }
    }
}

private val WHEEL_ROW_HEIGHT = 44.dp
private const val WHEEL_VISIBLE_ROWS = 5
private const val WHEEL_SPACER_ROWS = 2
