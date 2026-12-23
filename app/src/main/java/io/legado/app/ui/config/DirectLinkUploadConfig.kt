package io.legado.app.ui.config

import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.View
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.help.DirectLinkUpload
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgActionDialogWindow
import io.legado.app.ui.design.components.compose.NgActionListDialog
import io.legado.app.ui.design.components.compose.NgActionListRow
import io.legado.app.ui.design.components.compose.NgCompactEditorDialog
import io.legado.app.ui.design.components.compose.NgCompactEditorTextField
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgEditorClipboardTools
import io.legado.app.ui.design.components.compose.NgEditorSaveActions
import io.legado.app.ui.design.components.compose.NgEditorTool
import io.legado.app.ui.design.components.compose.NgFormSwitchSettingRow
import io.legado.app.ui.design.components.compose.NgFormSwitchSettingRowVariant
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.widget.dialog.applyNgCompactEditorWindow
import io.legado.app.ui.widget.dialog.cancelNgCompactEditorOnOutsideTap
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getClipText
import io.legado.app.utils.sendToClip
import io.legado.app.utils.toastOnUi

/** 直链上传规则编辑器；规则存储、测试请求和默认规则来源保持原实现。 */
class DirectLinkUploadConfig : BaseComposeDialogFragment() {

    private var rule by mutableStateOf(DirectLinkUpload.getRule())
    private var showDefaultRules by mutableStateOf(false)
    private var testResult by mutableStateOf<String?>(null)
    private var testing by mutableStateOf(false)

    override fun onStart() {
        super.onStart()
        applyNgCompactEditorWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        (view as ComposeView).apply {
            setBackgroundColor(AndroidColor.TRANSPARENT)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NgAppTheme(updateSystemBars = false) {
                    DirectLinkUploadEditorDialogContent(
                        rule = rule,
                        testing = testing,
                        onRuleChange = { rule = it },
                        onCopy = ::copyRule,
                        onPaste = ::pasteRule,
                        onImportDefault = { showDefaultRules = true },
                        onTest = ::testRule,
                        onCancel = { dismissAllowingStateLoss() },
                        onSave = ::saveRule,
                        onOutsideTap = { cancelNgCompactEditorOnOutsideTap() },
                    )
                    if (showDefaultRules) {
                        DirectLinkDefaultRuleDialog(
                            rules = DirectLinkUpload.defaultRules,
                            onDismiss = { showDefaultRules = false },
                            onSelect = {
                                rule = it.copy()
                                showDefaultRules = false
                            },
                        )
                    }
                    testResult?.let { result ->
                        DirectLinkTestResultDialog(
                            result = result,
                            onDismiss = { testResult = null },
                            onCopy = { requireContext().sendToClip(result) },
                        )
                    }
                }
            }
        }
    }

    private fun copyRule() {
        validatedRule()?.let { requireContext().sendToClip(GSON.toJson(it)) }
    }

    private fun pasteRule() {
        runCatching {
            val text = requireContext().getClipText()?.toString()
                ?.takeIf(String::isNotBlank)
                ?: error("剪贴板为空")
            GSON.fromJsonObject<DirectLinkUpload.Rule>(text).getOrThrow()
        }.onSuccess {
            rule = it
        }.onFailure {
            toastOnUi("剪贴板为空或格式不对")
        }
    }

    private fun saveRule() {
        validatedRule()?.let {
            DirectLinkUpload.putConfig(it)
            dismissAllowingStateLoss()
        }
    }

    private fun testRule() {
        if (testing) return
        val testingRule = validatedRule() ?: return
        testing = true
        execute {
            DirectLinkUpload.upLoad("test.json", "{}", "application/json", testingRule)
        }.onError {
            testResult = it.localizedMessage ?: "ERROR"
        }.onSuccess {
            testResult = it
        }.onFinally {
            testing = false
        }
    }

    private fun validatedRule(): DirectLinkUpload.Rule? {
        if (rule.uploadUrl.isBlank()) {
            toastOnUi("上传Url不能为空")
            return null
        }
        if (rule.downloadUrlRule.isBlank()) {
            toastOnUi("下载Url规则不能为空")
            return null
        }
        if (rule.summary.isBlank()) {
            toastOnUi("注释不能为空")
            return null
        }
        return rule.copy()
    }
}

@Composable
private fun DirectLinkUploadEditorDialogContent(
    rule: DirectLinkUpload.Rule,
    testing: Boolean,
    onRuleChange: (DirectLinkUpload.Rule) -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onImportDefault: () -> Unit,
    onTest: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    onOutsideTap: () -> Unit,
) {
    NgCompactEditorDialog(
        title = stringResource(R.string.direct_link_upload_config),
        onOutsideTap = onOutsideTap,
        leadingTool = {
            NgEditorTool(R.drawable.ic_import, R.string.import_default_rule, 19.dp, onClick = onImportDefault)
        },
        trailingTools = { NgEditorClipboardTools(onCopy, onPaste) },
        actions = {
            NgEditorSaveActions(onCancel, onSave, onTest = onTest, testEnabled = !testing)
        },
    ) {
        NgCompactEditorTextField(
            label = stringResource(R.string.upload_url),
            value = rule.uploadUrl,
            onValueChange = { onRuleChange(rule.copy(uploadUrl = it)) },
            minLines = 3,
            maxLines = 5,
        )
        NgCompactEditorTextField(
            label = stringResource(R.string.download_url_rule),
            value = rule.downloadUrlRule,
            onValueChange = { onRuleChange(rule.copy(downloadUrlRule = it)) },
            minLines = 4,
            maxLines = 6,
        )
        NgCompactEditorTextField(
            label = stringResource(R.string.summary),
            value = rule.summary,
            onValueChange = { onRuleChange(rule.copy(summary = it)) },
        )
        NgFormSwitchSettingRow(
            title = stringResource(R.string.is_compress),
            checked = rule.compress,
            variant = NgFormSwitchSettingRowVariant.COMPACT_EDITOR,
            onCheckedChange = { onRuleChange(rule.copy(compress = it)) },
        )
    }
}

@Composable
private fun DirectLinkDefaultRuleDialog(
    rules: List<DirectLinkUpload.Rule>,
    onDismiss: () -> Unit,
    onSelect: (DirectLinkUpload.Rule) -> Unit,
) {
    NgActionListDialog(
        title = stringResource(R.string.import_default_rule),
        onDismiss = onDismiss,
        showCancel = true,
    ) {
        itemsIndexed(rules, key = { index, rule -> "$index:${rule.summary}" }) { _, rule ->
            val (name, detail) = defaultUploadRuleLabel(rule.summary)
            NgActionListRow(name, detail) { onSelect(rule) }
        }
    }
}

// 只对内置规则提供分行展示，传回编辑器的仍是原始规则和摘要。
internal fun defaultUploadRuleLabel(summary: String): Pair<String, String?> = when (summary) {
    "喵公子网盘①(有效期30天·香港G口)" -> "喵公子网盘①" to "有效期 30 天 · 香港 G 口"
    "喵公子网盘②(有效期7天)" -> "喵公子网盘②" to "有效期 7 天"
    "橘涂书源网盘2.0 Beta(永久有效)" -> "橘涂书源网盘 2.0 Beta" to "永久有效"
    else -> summary to null
}

@Composable
private fun DirectLinkTestResultDialog(
    result: String,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
) {
    NgActionDialogWindow(onDismiss = onDismiss) {
        NgDialogPanel(
            title = stringResource(R.string.direct_link_upload_test_result),
            actions = listOf(
                NgPanelAction(stringResource(R.string.copy_text), onCopy),
                NgPanelAction(stringResource(R.string.ok), onDismiss, variant = NgButtonVariant.PRIMARY),
            ),
            scrollBody = false,
        ) {
            SelectionContainer {
                Text(
                    text = result,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                    color = Color(NgTheme.colors.onSurface),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }
        }
    }
}
