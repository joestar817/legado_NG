package io.legado.app.ui.book.toc.rule

import android.app.Application
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.fragment.app.viewModels
import io.legado.app.R
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.TxtTocRule
import io.legado.app.exception.NoStackTraceException
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgCompactEditorDialog
import io.legado.app.ui.design.components.compose.NgCompactEditorTextField
import io.legado.app.ui.design.components.compose.NgDiscardChangesDialog
import io.legado.app.ui.design.components.compose.NgEditorClipboardTools
import io.legado.app.ui.design.components.compose.NgEditorSaveActions
import io.legado.app.ui.design.components.compose.NgRuleEditorField
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.widget.code.CodeView
import io.legado.app.ui.widget.code.addJsPattern
import io.legado.app.ui.widget.code.addJsonPattern
import io.legado.app.ui.widget.dialog.applyNgDialogWindow
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getClipText
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.sendToClip
import io.legado.app.utils.toastOnUi
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException
import kotlinx.coroutines.Dispatchers

class TxtTocRuleEditDialog() : BaseComposeDialogFragment() {

    constructor(id: Long?) : this() {
        id ?: return
        arguments = Bundle().apply { putLong(ARG_ID, id) }
    }

    private val viewModel by viewModels<ViewModel>()
    private val callback get() = (parentFragment as? Callback) ?: activity as? Callback
    private var rule by mutableStateOf(TxtTocRule(), referentialEqualityPolicy())
    private var originalFields = RuleFields()
    private var loaded by mutableStateOf(false)
    private var showDiscardConfirmation by mutableStateOf(false)

    override fun onStart() {
        super.onStart()
        applyNgDialogWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP)
        dialog?.setCanceledOnTouchOutside(false)
        dialog?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        isCancelable = false
        val isEditing = arguments?.containsKey(ARG_ID) == true
        (view as ComposeView).apply {
            setBackgroundColor(AndroidColor.TRANSPARENT)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NgAppTheme(updateSystemBars = false) {
                    BackHandler { requestDismiss() }
                    TxtTocRuleEditorDialogContent(
                        rule = rule,
                        loading = !loaded,
                        isEditing = isEditing,
                        onRuleChange = { rule = it },
                        onCancel = ::requestDismiss,
                        onCopy = { requireContext().sendToClip(GSON.toJson(rule)) },
                        onPaste = {
                            viewModel.pasteRule { pasted ->
                                rule = rule.copy(
                                    name = pasted.name,
                                    rule = pasted.rule,
                                    replacement = pasted.replacement,
                                    example = pasted.example,
                                )
                            }
                        },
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
        viewModel.initData(arguments?.takeIf { it.containsKey(ARG_ID) }?.getLong(ARG_ID)) {
            val initialRule = it?.copy() ?: TxtTocRule()
            originalFields = initialRule.fields()
            rule = initialRule
            loaded = true
        }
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
        if (!checkValid(rule)) return
        callback?.saveTxtTocRule(rule)
        dismissDirectly()
    }

    private fun checkValid(rule: TxtTocRule): Boolean {
        if (rule.name.isEmpty()) {
            toastOnUi("名称不能为空")
            return false
        }
        try {
            Pattern.compile(rule.rule, Pattern.MULTILINE)
        } catch (ex: PatternSyntaxException) {
            AppLog.put("正则语法错误或不支持(txt)：${ex.localizedMessage}", ex, true)
            return false
        }
        return true
    }

    class ViewModel(application: Application) : BaseViewModel(application) {

        private var tocRule: TxtTocRule? = null

        fun initData(id: Long?, finally: (TxtTocRule?) -> Unit) {
            tocRule?.let {
                finally(it)
                return
            }
            execute {
                if (id != null) tocRule = appDb.txtTocRuleDao.get(id)
            }.onFinally {
                finally(tocRule)
            }
        }

        fun pasteRule(success: (TxtTocRule) -> Unit) {
            execute(context = Dispatchers.Main) {
                val text = context.getClipText()
                if (text.isNullOrBlank()) {
                    throw NoStackTraceException("剪贴板为空")
                }
                GSON.fromJsonObject<TxtTocRule>(text).getOrNull()
                    ?: throw NoStackTraceException("格式不对")
            }.onSuccess {
                success(it)
            }.onError {
                context.toastOnUi(it.localizedMessage ?: "Error")
                it.printOnDebug()
            }
        }
    }

    interface Callback {
        fun saveTxtTocRule(txtTocRule: TxtTocRule)
    }

    companion object {
        private const val ARG_ID = "id"
    }
}

private data class RuleFields(
    val name: String = "",
    val rule: String = "",
    val replacement: String = "",
    val example: String? = null,
)

private fun TxtTocRule.fields() = RuleFields(name, rule, replacement, example)

@Composable
private fun TxtTocRuleEditorDialogContent(
    rule: TxtTocRule,
    loading: Boolean,
    isEditing: Boolean,
    onRuleChange: (TxtTocRule) -> Unit,
    onCancel: () -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onSave: () -> Unit,
) {
    NgCompactEditorDialog(
        title = stringResource(if (isEditing) R.string.edit_rule else R.string.new_rule),
        loading = loading,
        trailingTools = { NgEditorClipboardTools(onCopy, onPaste, enabled = !loading) },
        actions = { NgEditorSaveActions(onCancel, onSave, saveEnabled = !loading) },
    ) {
        NgCompactEditorTextField(
            label = stringResource(R.string.name),
            value = rule.name,
            onValueChange = { onRuleChange(rule.copy(name = it)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        )
        NgCompactEditorTextField(
            label = stringResource(R.string.regex),
            value = rule.rule,
            onValueChange = { onRuleChange(rule.copy(rule = it)) },
            minLines = 3,
            maxLines = 4,
        )
        NgRuleEditorField(
            label = stringResource(R.string.replace_to_js),
            value = rule.replacement,
            onValueChange = { onRuleChange(rule.copy(replacement = it)) },
            minLines = 2,
            maxLines = 3,
        ) { context ->
            CodeView(context).apply {
                addJsonPattern()
                addJsPattern()
            }
        }
        NgCompactEditorTextField(
            label = stringResource(R.string.example),
            value = rule.example.orEmpty(),
            onValueChange = { onRuleChange(rule.copy(example = it)) },
            maxLines = 2,
        )
    }
}
