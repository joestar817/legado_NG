package io.legado.app.ui.design.components.compose

import android.content.Context
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged
import io.legado.app.lib.theme.view.ThemeEditText
import io.legado.app.ui.design.theme.NgColorMath
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.widget.code.CodeView
import kotlin.math.ceil

@Composable
internal fun NgCompactEditorLabel(label: String, hint: String? = null) {
    val colors = NgTheme.colors
    val accent = NgColorMath.blend(colors.primary, colors.onSurface, 0.28f)
    Text(
        text = buildAnnotatedString {
            append(label)
            if (hint != null) {
                val muted = NgColorMath.blend(colors.onSurfaceVariant, colors.surface, 0.25f)
                val hintColor = NgColorMath.readableContentColor(colors.surface, muted)
                withStyle(SpanStyle(color = Color(hintColor), fontSize = 12.sp)) {
                    append("  ")
                    append(hint)
                }
            }
        },
        color = Color(NgColorMath.readableContentColor(colors.surface, accent)),
        fontSize = 13.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.sp,
        fontWeight = FontWeight.Normal,
        style = TextStyle(
            fontFamily = NgTheme.fontFamily,
            platformStyle = PlatformTextStyle(includeFontPadding = false),
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center,
                trim = LineHeightStyle.Trim.None,
            ),
        ),
    )
}

@Composable
private fun EditorField(
    label: String,
    focused: Boolean,
    minLines: Int,
    hint: String? = null,
    content: @Composable (Modifier) -> Unit,
) {
    val colors = NgTheme.colors
    val stroke = Color(if (focused) colors.primary else colors.outline)
    val inputHeight = with(LocalDensity.current) { 20.sp.toDp() * minLines }
    // 标签的实际行高因字体而异，按整个字段留白，不截断换行标签或放大的文字。
    val fieldHeight = with(LocalDensity.current) { 16.sp.toDp() + inputHeight + 12.dp }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = fieldHeight)
            .drawBehind {
                val thickness = (if (focused) 1.5.dp else 1.dp).toPx()
                val y = size.height - thickness / 2
                drawLine(stroke, Offset(0f, y), Offset(size.width, y), thickness)
            },
    ) {
        NgCompactEditorLabel(label, hint)
        content(
            Modifier.fillMaxWidth()
                .padding(start = 2.dp, top = 3.dp, end = 2.dp, bottom = 4.dp)
                .heightIn(min = inputHeight),
        )
    }
}

@Composable
internal fun NgCompactEditorTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    minLines: Int = 1,
    maxLines: Int = 1,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val density = LocalDensity.current
    var visibleHeight by remember(maxLines, density) { mutableIntStateOf(0) }
    EditorField(label, focused, minLines) { inputModifier ->
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = inputModifier.heightIn(min = with(density) { visibleHeight.toDp() }),
            singleLine = maxLines == 1,
            minLines = minLines,
            maxLines = maxLines,
            // 默认行数按示例字形估高。中英文混排时还要容纳最后一行的真实下沿。
            onTextLayout = { layout ->
                visibleHeight = if (maxLines > 1 && layout.lineCount >= maxLines) {
                    ceil(layout.getLineBottom(maxLines - 1)).toInt()
                } else {
                    0
                }
            },
            keyboardOptions = keyboardOptions,
            interactionSource = interaction,
            textStyle = TextStyle(
                fontFamily = NgTheme.fontFamily,
                color = Color(NgTheme.colors.onSurface),
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Normal,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
            cursorBrush = SolidColor(Color(NgTheme.colors.primary)),
        )
    }
}

/** 保留规则编辑器原有的原生选区、数字过滤、语法高亮和全屏编辑目标。 */
@Composable
internal fun NgRuleEditorField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    onFocused: (EditText) -> Unit = {},
    minLines: Int = 1,
    maxLines: Int = 1,
    numberOnly: Boolean = false,
    hint: String? = null,
    editorTitle: String = label,
    createInput: (Context) -> EditText = { ThemeEditText(it) },
) {
    val colors = NgTheme.colors
    val changed by rememberUpdatedState(onValueChange)
    val onFocus by rememberUpdatedState(onFocused)
    var focused by remember { mutableStateOf(false) }
    EditorField(label, focused, minLines, hint) { inputModifier ->
        AndroidView(
            modifier = inputModifier,
            factory = { context ->
                createInput(context).apply {
                    // 限制可见行数，输入内容仍然完整保留。空值不占满最大行数。
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    background = null
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        textCursorDrawable?.mutate()?.setTint(colors.primary)
                    }
                    gravity = Gravity.TOP or Gravity.START
                    includeFontPadding = false
                    setPadding(0, 0, 0, 0)
                    textSize = 15f
                    isSingleLine = maxLines == 1
                    this.minLines = minLines
                    this.maxLines = maxLines
                    setHorizontallyScrolling(false)
                    if (numberOnly) inputType = InputType.TYPE_CLASS_NUMBER
                    onFocusChangeListener = android.view.View.OnFocusChangeListener { _, hasFocus ->
                        focused = hasFocus
                        if (hasFocus) onFocus(this)
                    }
                    doAfterTextChanged { changed(it?.toString().orEmpty()) }
                }
            },
            update = { input ->
                input.tag = editorTitle
                input.setTextColor(colors.onSurface)
                input.setHintTextColor(colors.onSurfaceVariant)
                if (input.text?.toString() != value) {
                    val selection = input.selectionStart.coerceAtLeast(0)
                    if (input is CodeView && value.isNotEmpty()) {
                        input.setTextHighlighted(value)
                    } else {
                        input.setText(value)
                    }
                    input.setSelection(selection.coerceAtMost(input.length()))
                }
            },
        )
    }
}
