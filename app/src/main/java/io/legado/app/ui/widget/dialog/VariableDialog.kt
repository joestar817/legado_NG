package io.legado.app.ui.widget.dialog

import android.os.Bundle
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgCompactEditorDialog
import io.legado.app.ui.design.components.compose.NgCompactEditorLabel
import io.legado.app.ui.design.components.compose.NgCompactEditorTextField
import io.legado.app.ui.design.components.compose.NgEditorTool
import io.legado.app.ui.design.components.compose.NgFormMultilineField
import io.legado.app.ui.design.components.compose.NgFormMultilineFieldVariant
import io.legado.app.ui.design.components.compose.NgInfoTooltipButton
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgTheme

/** 源变量／书籍变量等共享输入弹窗。 */
class VariableDialog() : BaseComposeDialogFragment() {

    constructor(title: String, key: String, variable: String?, comment: String) : this() {
        arguments = Bundle().apply {
            putString(ARG_TITLE, title)
            putString(ARG_KEY, key)
            putString(ARG_VARIABLE, variable)
            putString(ARG_COMMENT, comment)
        }
    }

    private var key = ""
    private var title = ""
    private var variable by mutableStateOf("")
    private var comment = ""

    override fun onStart() {
        super.onStart()
        applyNgCompactEditorWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        val args = arguments ?: run {
            dismissAllowingStateLoss()
            return
        }
        title = args.getString(ARG_TITLE).orEmpty()
        key = args.getString(ARG_KEY).orEmpty()
        variable = args.getString(ARG_VARIABLE).orEmpty()
        comment = args.getString(ARG_COMMENT).orEmpty()
        (view as ComposeView).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NgAppTheme(updateSystemBars = false) {
                    VariableDialogContent(
                        title = title,
                        variable = variable,
                        comment = comment,
                        onVariableChange = { variable = it },
                        onSave = ::save,
                        onOutsideTap = { cancelNgCompactEditorOnOutsideTap() },
                    )
                }
            }
        }
    }

    private fun save() {
        callback?.setVariable(key, variable)
        dismissAllowingStateLoss()
    }

    private val callback: Callback?
        get() = (parentFragment as? Callback) ?: (activity as? Callback)

    interface Callback {
        fun setVariable(key: String, variable: String?)
    }

    private companion object {
        const val ARG_TITLE = "title"
        const val ARG_KEY = "key"
        const val ARG_VARIABLE = "variable"
        const val ARG_COMMENT = "comment"
    }
}

@Composable
private fun VariableDialogContent(
    title: String,
    variable: String,
    comment: String,
    onVariableChange: (String) -> Unit,
    onSave: () -> Unit,
    onOutsideTap: () -> Unit,
) {
    NgCompactEditorDialog(
        title = title,
        actions = null,
        onOutsideTap = onOutsideTap,
        trailingTools = {
            NgEditorTool(
                icon = R.drawable.ic_save,
                description = R.string.action_save,
                size = 22.dp,
                tint = Color(NgTheme.colors.primary),
                onClick = onSave,
            )
        },
    ) {
        VariableEditorContent(variable, comment, onVariableChange)
    }
}

internal enum class VariableEditorContentVariant {
    DIALOG,
    DRAWER,
}

/** 弹窗和抽屉共用多行变量输入，说明仍由各自的容器展示。 */
@Composable
internal fun VariableEditorContent(
    variable: String,
    comment: String,
    onVariableChange: (String) -> Unit,
    variant: VariableEditorContentVariant = VariableEditorContentVariant.DIALOG,
) {
    if (variant == VariableEditorContentVariant.DIALOG) {
        NgCompactEditorTextField(
            label = stringResource(R.string.variable_value),
            value = variable,
            onValueChange = onVariableChange,
            maxLines = 6,
        )
        Column(Modifier.fillMaxWidth()) {
            NgCompactEditorLabel(stringResource(R.string.variable_comment))
            SelectionContainer {
                Text(
                    text = comment,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                        .heightIn(max = 56.dp)
                        .verticalScroll(rememberScrollState()),
                    color = Color(NgTheme.colors.onSurfaceVariant),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
        }
        return
    }
    Text(
        text = stringResource(R.string.variable_value),
        modifier = Modifier.fillMaxWidth(),
        color = Color(NgTheme.colors.primary),
        fontSize = 13.sp,
        lineHeight = 17.sp,
    )
    NgFormMultilineField(
        value = variable,
        onValueChange = onVariableChange,
        minHeight = 72.dp,
        maxHeight = 72.dp,
        minLines = 1,
        maxLines = 6,
        variant = NgFormMultilineFieldVariant.COMPACT_UNDERLINE,
        trailingContent = {
            Box(
                modifier = Modifier.fillMaxHeight().padding(bottom = 2.dp),
                contentAlignment = Alignment.BottomEnd,
            ) {
                NgInfoTooltipButton(
                    text = comment,
                    contentDescription = stringResource(R.string.variable_comment),
                )
            }
        },
    )
}
