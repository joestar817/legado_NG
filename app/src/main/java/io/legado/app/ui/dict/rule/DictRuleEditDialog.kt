package io.legado.app.ui.dict.rule

import android.app.Activity.RESULT_OK
import android.app.Application
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.viewModels
import io.legado.app.R
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.base.BaseViewModel
import io.legado.app.data.appDb
import io.legado.app.data.entities.DictRule
import io.legado.app.ui.code.CodeEditActivity
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgCompactEditorDialog
import io.legado.app.ui.design.components.compose.NgDiscardChangesDialog
import io.legado.app.ui.design.components.compose.NgEditorClipboardTools
import io.legado.app.ui.design.components.compose.NgEditorSaveActions
import io.legado.app.ui.design.components.compose.NgEditorTool
import io.legado.app.ui.design.components.compose.NgRuleEditorField
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.widget.code.CodeView
import io.legado.app.ui.widget.code.addJsPattern
import io.legado.app.ui.widget.code.addJsonPattern
import io.legado.app.ui.widget.code.addLegadoPattern
import io.legado.app.ui.widget.dialog.applyNgDialogWindow
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getClipText
import io.legado.app.utils.sendToClip
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers

class DictRuleEditDialog() : BaseComposeDialogFragment() {

    constructor(name: String) : this() {
        arguments = Bundle().apply { putString(ARG_NAME, name) }
    }

    private val viewModel by viewModels<DictRuleEditViewModel>()
    private var rule by mutableStateOf(DictRule(), referentialEqualityPolicy())
    private var originalFields = DictRuleFields()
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
        val isEditing = arguments?.containsKey(ARG_NAME) == true
        (view as ComposeView).apply {
            setBackgroundColor(AndroidColor.TRANSPARENT)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NgAppTheme(updateSystemBars = false) {
                    BackHandler { requestDismiss() }
                    DictRuleEditorDialogContent(
                        rule = rule,
                        loading = !loaded,
                        isEditing = isEditing,
                        onRuleChange = { rule = it },
                        onFocused = { focusedEditText = it },
                        onFullEdit = ::openFullEdit,
                        onCopy = { requireContext().sendToClip(GSON.toJson(rule)) },
                        onPaste = {
                            viewModel.pasteRule { pasted ->
                                rule = rule.copy(
                                    name = pasted.name,
                                    urlRule = pasted.urlRule,
                                    showRule = pasted.showRule,
                                )
                            }
                        },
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
        viewModel.initData(arguments?.getString(ARG_NAME)) {
            val initialRule = it?.copy() ?: DictRule()
            originalFields = initialRule.fields()
            rule = initialRule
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
            Intent(requireActivity(), CodeEditActivity::class.java).apply {
                putExtra("text", view.text.toString())
                putExtra("title", view.tag?.toString().orEmpty())
                putExtra("cursorPosition", view.selectionStart)
            }
        )
    }

    private fun requestDismiss() {
        if (!loaded || rule.fields() == originalFields) {
            dismissDirectly()
        } else {
            showDiscardConfirmation = true
        }
    }

    private fun dismissDirectly() {
        super.dismissAllowingStateLoss()
    }

    private fun save() {
        viewModel.save(rule) { dismissDirectly() }
    }

    class DictRuleEditViewModel(application: Application) : BaseViewModel(application) {

        private var dictRule: DictRule? = null

        fun initData(name: String?, onFinally: (DictRule?) -> Unit) {
            dictRule?.let {
                onFinally(it)
                return
            }
            execute {
                if (name != null) dictRule = appDb.dictRuleDao.getByName(name)
            }.onFinally { onFinally(dictRule) }
        }

        fun save(newDictRule: DictRule, onFinally: () -> Unit) {
            execute {
                dictRule?.let { appDb.dictRuleDao.delete(it) }
                appDb.dictRuleDao.insert(newDictRule)
                dictRule = newDictRule
            }.onFinally { onFinally() }
        }

        fun pasteRule(success: (DictRule) -> Unit) {
            val text = context.getClipText()
            if (text.isNullOrBlank()) {
                context.toastOnUi("剪贴板没有内容")
                return
            }
            execute(context = Dispatchers.Main) {
                GSON.fromJsonObject<DictRule>(text).getOrThrow()
            }.onSuccess { success(it) }.onError {
                context.toastOnUi("格式不对")
            }
        }
    }

    companion object {
        private const val ARG_NAME = "name"
    }
}

private data class DictRuleFields(
    val name: String = "",
    val urlRule: String = "",
    val showRule: String = "",
)

private fun DictRule.fields() = DictRuleFields(name, urlRule, showRule)

@Composable
private fun DictRuleEditorDialogContent(
    rule: DictRule,
    loading: Boolean,
    isEditing: Boolean,
    onRuleChange: (DictRule) -> Unit,
    onFocused: (EditText) -> Unit,
    onFullEdit: () -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    NgCompactEditorDialog(
        title = stringResource(if (isEditing) R.string.edit_rule else R.string.new_rule),
        loading = loading,
        leadingTool = {
            NgEditorTool(R.drawable.ic_code, R.string.edit_content, enabled = !loading, onClick = onFullEdit)
        },
        trailingTools = { NgEditorClipboardTools(onCopy, onPaste, enabled = !loading) },
        actions = { NgEditorSaveActions(onCancel, onSave, saveEnabled = !loading) },
    ) {
        NgRuleEditorField(
            label = stringResource(R.string.name),
            value = rule.name,
            onValueChange = { onRuleChange(rule.copy(name = it)) },
            onFocused = onFocused,
        )
        NgRuleEditorField(
            label = stringResource(R.string.url_rule),
            value = rule.urlRule,
            onValueChange = { onRuleChange(rule.copy(urlRule = it)) },
            onFocused = onFocused,
            minLines = 3,
            maxLines = 4,
        )
        NgRuleEditorField(
            label = stringResource(R.string.show_rule),
            value = rule.showRule,
            onValueChange = { onRuleChange(rule.copy(showRule = it)) },
            onFocused = onFocused,
            minLines = 4,
            maxLines = 6,
        ) { context ->
            CodeView(context).apply {
                addLegadoPattern()
                addJsonPattern()
                addJsPattern()
            }
        }
    }
}
