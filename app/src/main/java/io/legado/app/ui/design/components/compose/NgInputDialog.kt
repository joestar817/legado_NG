package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.design.theme.NgTheme

/**
 * 单行输入。Compose 页面放在 [NgActionDialogWindow] 内，已有窗口直接承载本内容。
 * 草稿、校验、输入法动作和关闭时机都归调用方；附加说明与候选项跟随输入区滚动。
 */
@Composable
internal fun NgInputDialogContent(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    confirmText: String = stringResource(R.string.ok),
    cancelText: String = stringResource(R.string.cancel),
    confirmEnabled: Boolean = true,
    cancelEnabled: Boolean = true,
    placeholder: String? = null,
    message: String? = null,
    isError: Boolean = false,
    supportingText: String? = null,
    fieldEnabled: Boolean = true,
    fieldModifier: Modifier = Modifier,
    autoFocus: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    style: NgGlassStyle? = null,
    afterField: (@Composable () -> Unit)? = null,
) {
    NgActionDialogContent(
        title = title,
        cancelText = cancelText,
        confirmText = confirmText,
        onCancel = onCancel,
        onConfirm = onConfirm,
        cancelEnabled = cancelEnabled,
        confirmEnabled = confirmEnabled,
        style = style,
    ) {
        Column(Modifier.fillMaxWidth()) {
            if (!message.isNullOrBlank()) {
                Text(
                    text = message,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    color = Color(NgTheme.colors.onSurfaceVariant),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Normal,
                    textAlign = TextAlign.Center,
                )
            }
            NgFormField(
                label = title,
                value = value,
                onValueChange = onValueChange,
                modifier = fieldModifier,
                placeholder = placeholder,
                enabled = fieldEnabled,
                isError = isError,
                supportingText = supportingText,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                visualTransformation = visualTransformation,
                variant = NgFormFieldVariant.DIALOG_UNDERLINE,
                autoFocus = autoFocus,
            )
            afterField?.invoke()
        }
    }
}
