package io.legado.app.ui.replace.edit

import android.app.Activity.RESULT_OK
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.viewModels
import io.legado.app.R
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.read.ReadDrawerStyle
import io.legado.app.ui.book.read.readFloatingGlassStyle
import io.legado.app.ui.code.CodeEditActivity
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgCheckbox
import io.legado.app.ui.design.components.compose.NgCompactEditorDialog
import io.legado.app.ui.design.components.compose.NgDiscardChangesDialog
import io.legado.app.ui.design.components.compose.NgEditorClipboardTools
import io.legado.app.ui.design.components.compose.NgEditorSaveActions
import io.legado.app.ui.design.components.compose.NgEditorTool
import io.legado.app.ui.design.components.compose.NgGlassStyle
import io.legado.app.ui.design.components.compose.NgRuleEditorField
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.widget.dialog.applyNgDialogWindow
import io.legado.app.utils.GSON
import io.legado.app.utils.sendToClip
import io.legado.app.utils.showHelp
import io.legado.app.utils.toastOnUi

class ReplaceRuleEditDialog() : BaseComposeDialogFragment() {

    constructor(id: Long) : this() {
        arguments = Bundle().apply { putLong(ARG_ID, id) }
    }

    private val viewModel by viewModels<ReplaceEditViewModel>()
    private var baseRule by mutableStateOf(ReplaceRule(), referentialEqualityPolicy())
    private var draft by mutableStateOf(ReplaceRuleDraft())
    private var originalDraft = ReplaceRuleDraft()
    private var loaded by mutableStateOf(false)
    private var showDiscardConfirmation by mutableStateOf(false)
    private var focusedEditText: EditText? = null

    private val textEditLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val view = focusedEditText
        if (view == null) {
            toastOnUi(R.string.focus_lost_on_textbox)
            return@registerForActivityResult
        }
        view.requestFocus()
        result.data?.getStringExtra("text")?.let(view::setText)
        result.data?.getIntExtra("cursorPosition", -1)
            ?.takeIf { it in 0..view.text.length }
            ?.let(view::setSelection)
    }

    override fun onStart() {
        super.onStart()
        applyNgDialogWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP)
        dialog?.setCanceledOnTouchOutside(false)
        dialog?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        isCancelable = false
        val isEditing = arguments?.containsKey(ARG_ID) == true
        val readingTheme = if (activity is ReadBookActivity) ReadDrawerStyle.themeSnapshot(requireContext()) else null
        (view as ComposeView).apply {
            setBackgroundColor(AndroidColor.TRANSPARENT)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NgAppTheme(snapshot = readingTheme, updateSystemBars = false) {
                    BackHandler { requestDismiss() }
                    ReplaceRuleEditorDialogContent(
                        style = if (readingTheme != null) readFloatingGlassStyle() else null,
                        draft = draft,
                        loading = !loaded,
                        isEditing = isEditing,
                        onDraftChange = { draft = it },
                        onFocused = { focusedEditText = it },
                        onFullEdit = ::openFullEdit,
                        onCopy = {
                            requireContext().sendToClip(GSON.toJson(draft.toRule(baseRule)))
                        },
                        onPaste = {
                            viewModel.pasteRule { pasted -> draft = pasted.toDraft() }
                        },
                        onRegexHelp = { showHelp("regexHelp") },
                        onCancel = ::requestDismiss,
                        onSave = ::save,
                    )
                    if (showDiscardConfirmation) {
                        NgDiscardChangesDialog(
                            onDismiss = { showDiscardConfirmation = false },
                            onConfirm = ::dismissDirectly,
                        )
                    }
                }
            }
        }
        viewModel.initData(
            id = arguments?.getLong(ARG_ID, -1L) ?: -1L,
            pattern = arguments?.getString(ARG_PATTERN),
            isRegex = arguments?.getBoolean(ARG_IS_REGEX, false) ?: false,
            scope = arguments?.getString(ARG_SCOPE),
        ) { initial ->
            baseRule = initial.copy()
            originalDraft = initial.toDraft()
            draft = originalDraft
            loaded = true
        }
    }

    private fun openFullEdit() {
        val view = focusedEditText
        if (view == null) {
            toastOnUi(R.string.please_focus_cursor_on_textbox)
            return
        }
        textEditLauncher.launch(
            android.content.Intent(requireActivity(), CodeEditActivity::class.java).apply {
                putExtra("text", view.text.toString())
                putExtra("title", view.tag?.toString().orEmpty())
                putExtra("cursorPosition", view.selectionStart)
            }
        )
    }

    private fun requestDismiss() {
        if (!loaded || draft == originalDraft) {
            dismissDirectly()
        } else {
            showDiscardConfirmation = true
        }
    }

    private fun dismissDirectly() {
        super.dismissAllowingStateLoss()
    }

    private fun save() {
        viewModel.save(draft.toRule(baseRule)) {
            (parentFragment as? Callback)?.onReplaceRuleSaved()
                ?: (activity as? Callback)?.onReplaceRuleSaved()
            dismissDirectly()
        }
    }

    interface Callback {
        fun onReplaceRuleSaved()
    }

    companion object {
        private const val ARG_ID = "id"
        private const val ARG_PATTERN = "pattern"
        private const val ARG_IS_REGEX = "isRegex"
        private const val ARG_SCOPE = "scope"

        fun newRule(
            pattern: String? = null,
            isRegex: Boolean = false,
            scope: String? = null,
        ): ReplaceRuleEditDialog {
            return ReplaceRuleEditDialog().apply {
                arguments = Bundle().apply {
                    putString(ARG_PATTERN, pattern)
                    putBoolean(ARG_IS_REGEX, isRegex)
                    putString(ARG_SCOPE, scope)
                }
            }
        }
    }
}

private data class ReplaceRuleDraft(
    val name: String = "",
    val group: String = "",
    val pattern: String = "",
    val isRegex: Boolean = false,
    val replacement: String = "",
    val scopeTitle: Boolean = false,
    val scopeContent: Boolean = true,
    val scope: String = "",
    val excludeScope: String = "",
    val timeout: String = "3000",
)

private fun ReplaceRule.toDraft() = ReplaceRuleDraft(
    name = name,
    group = group.orEmpty(),
    pattern = pattern,
    isRegex = isRegex,
    replacement = replacement,
    scopeTitle = scopeTitle,
    scopeContent = scopeContent,
    scope = scope.orEmpty(),
    excludeScope = excludeScope.orEmpty(),
    timeout = timeoutMillisecond.toString(),
)

private fun ReplaceRuleDraft.toRule(base: ReplaceRule) = base.copy(
    name = name,
    group = group,
    pattern = pattern,
    isRegex = isRegex,
    replacement = replacement,
    scopeTitle = scopeTitle,
    scopeContent = scopeContent,
    scope = scope,
    excludeScope = excludeScope,
    timeoutMillisecond = timeout.ifBlank { "3000" }.toLongOrNull() ?: 3000L,
)

@Composable
private fun ReplaceRuleEditorDialogContent(
    style: NgGlassStyle?,
    draft: ReplaceRuleDraft,
    loading: Boolean,
    isEditing: Boolean,
    onDraftChange: (ReplaceRuleDraft) -> Unit,
    onFocused: (EditText) -> Unit,
    onFullEdit: () -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onRegexHelp: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    NgCompactEditorDialog(
        title = stringResource(if (isEditing) R.string.edit_rule else R.string.new_rule),
        style = style,
        loading = loading,
        leadingTool = {
            NgEditorTool(R.drawable.ic_code, R.string.edit_content, enabled = !loading, onClick = onFullEdit)
        },
        trailingTools = { NgEditorClipboardTools(onCopy, onPaste, enabled = !loading) },
        actions = { NgEditorSaveActions(onCancel, onSave, saveEnabled = !loading) },
    ) {
        NgRuleEditorField(
            label = stringResource(R.string.replace_rule_summary),
            value = draft.name,
            onValueChange = { onDraftChange(draft.copy(name = it)) },
            onFocused = onFocused,
        )
        NgRuleEditorField(
            label = stringResource(R.string.group),
            value = draft.group,
            onValueChange = { onDraftChange(draft.copy(group = it)) },
            onFocused = onFocused,
        )
        NgRuleEditorField(
            label = stringResource(R.string.replace_rule),
            value = draft.pattern,
            onValueChange = { onDraftChange(draft.copy(pattern = it)) },
            onFocused = onFocused,
            minLines = 2,
            maxLines = 3,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReplaceRuleCheckOption(
                checked = draft.isRegex,
                label = stringResource(R.string.use_regex),
                onCheckedChange = { onDraftChange(draft.copy(isRegex = it)) },
                modifier = Modifier.weight(1f),
            )
            NgEditorTool(R.drawable.ic_help, R.string.help, onClick = onRegexHelp)
        }
        NgRuleEditorField(
            label = stringResource(R.string.replace_to),
            value = draft.replacement,
            onValueChange = { onDraftChange(draft.copy(replacement = it)) },
            onFocused = onFocused,
            maxLines = 2,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ReplaceRuleCheckOption(
                checked = draft.scopeTitle,
                label = stringResource(R.string.scope_title),
                onCheckedChange = { onDraftChange(draft.copy(scopeTitle = it)) },
                modifier = Modifier.weight(1f),
            )
            ReplaceRuleCheckOption(
                checked = draft.scopeContent,
                label = stringResource(R.string.scope_content),
                onCheckedChange = { onDraftChange(draft.copy(scopeContent = it)) },
                modifier = Modifier.weight(1f),
            )
        }
        NgRuleEditorField(
            label = stringResource(R.string.replace_scope_label),
            hint = stringResource(R.string.replace_scope_hint),
            editorTitle = stringResource(R.string.replace_scope),
            value = draft.scope,
            onValueChange = { onDraftChange(draft.copy(scope = it)) },
            onFocused = onFocused,
            maxLines = 2,
        )
        NgRuleEditorField(
            label = stringResource(R.string.replace_exclude_scope_label),
            hint = stringResource(R.string.replace_scope_hint),
            editorTitle = stringResource(R.string.replace_exclude_scope),
            value = draft.excludeScope,
            onValueChange = { onDraftChange(draft.copy(excludeScope = it)) },
            onFocused = onFocused,
            maxLines = 2,
        )
        NgRuleEditorField(
            label = stringResource(R.string.timeout_millisecond),
            value = draft.timeout,
            onValueChange = { onDraftChange(draft.copy(timeout = it)) },
            onFocused = onFocused,
            numberOnly = true,
        )
    }
}

@Composable
private fun ReplaceRuleCheckOption(
    checked: Boolean,
    label: String,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .heightIn(min = (38.dp * LocalDensity.current.fontScale).coerceIn(38.dp, 48.dp))
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NgCheckbox(checked = checked, onCheckedChange = null, modifier = Modifier.size(20.dp))
        Text(
            text = label,
            modifier = Modifier.padding(start = 8.dp, end = 2.dp),
            color = Color(NgTheme.colors.onSurface),
            fontSize = 13.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.sp,
            fontWeight = FontWeight.Normal,
        )
    }
}
