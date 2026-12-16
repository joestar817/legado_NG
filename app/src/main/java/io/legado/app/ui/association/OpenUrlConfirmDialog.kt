package io.legado.app.ui.association

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.fragment.app.viewModels
import io.legado.app.R
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.constant.AppLog
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgChoiceDialogHeader
import io.legado.app.ui.design.components.compose.NgDialogBody
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgExpandableActionMenu
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuItem
import io.legado.app.ui.design.components.compose.NgExpandableActionMenuWidthVariant
import io.legado.app.ui.design.components.compose.NgFloatingToolbarActionButton
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.components.compose.NgPopupToggleState
import io.legado.app.ui.design.components.compose.ngDeleteMessage
import io.legado.app.ui.design.components.compose.showNgConfirmationDialog
import io.legado.app.ui.widget.dialog.applyNgDialogWindow
import io.legado.app.ui.widget.dialog.setNgPanelContent
import io.legado.app.utils.toastOnUi
import splitties.init.appCtx

class OpenUrlConfirmDialog() : BaseComposeDialogFragment() {

    constructor(
        uri: String,
        mimeType: String?,
        sourceOrigin: String? = null,
        sourceName: String? = null,
        sourceType: Int
    ) : this() {
        arguments = Bundle().apply {
            putString("uri", uri)
            putString("mimeType", mimeType)
            putString("sourceOrigin", sourceOrigin)
            putString("sourceName", sourceName)
            putInt("sourceType", sourceType)
        }
    }

    val viewModel by viewModels<OpenUrlConfirmViewModel>()

    override fun onStart() {
        super.onStart()
        applyNgDialogWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        val arguments = arguments ?: return
        viewModel.initData(arguments)
        if (viewModel.uri.isBlank()) {
            dismiss()
            return
        }
        (view as ComposeView).setNgPanelContent {
            NgDialogPanel(
                title = null,
                actions = listOf(
                    NgPanelAction(stringResource(R.string.cancel), ::dismiss),
                    NgPanelAction(
                        stringResource(R.string.ok), { openUrl(); dismiss() },
                        variant = NgButtonVariant.PRIMARY,
                    ),
                ),
            ) {
                SourceActionDialogHeader("跳转确认", viewModel.sourceName, ::onSourceAction)
                NgDialogBody("是否打开链接或跳转至其他应用？", Modifier.padding(top = 12.dp))
            }
        }
    }

    private fun openUrl() {
        try {
            val uri = viewModel.uri.toUri()
            val mimeType = viewModel.mimeType
            // 创建目标 Intent 并设置类型
            val targetIntent = Intent(Intent.ACTION_VIEW).apply {
                // 同时设置 Data 和 Type
                if (!mimeType.isNullOrBlank()) {
                    setDataAndType(uri, mimeType)
                } else {
                    data = uri
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            // 验证是否有应用可以处理
            if (targetIntent.resolveActivity(appCtx.packageManager) != null) {
                startActivity(targetIntent)
            } else {
                toastOnUi(R.string.can_not_open)
            }
        } catch (e: Exception) {
            AppLog.put("打开链接失败", e, true)
        }
    }

    private fun onSourceAction(itemId: Int) {
        when (itemId) {
            R.id.menu_disable_source -> {
                viewModel.disableSource {
                    dismiss()
                }
            }

            R.id.menu_delete_source -> {
                requireContext().showNgConfirmationDialog(
                    title = getString(R.string.ng_delete_source),
                    message = requireContext().ngDeleteMessage(viewModel.sourceName),
                    confirmText = getString(R.string.delete),
                ) { viewModel.deleteSource { dismiss() } }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        activity?.finish()
    }

}


/** 书源请求的两类弹窗共享来源信息与管理菜单，不代替各自的确认逻辑。 */
@Composable
internal fun SourceActionDialogHeader(title: String, sourceName: String?, onAction: (Int) -> Unit) {
    val menu = remember { NgPopupToggleState() }
    NgChoiceDialogHeader(title) {
        Box {
            NgFloatingToolbarActionButton(
                iconRes = R.drawable.ic_grid_menu,
                contentDescription = stringResource(R.string.menu),
                onClick = menu::onAnchorClick,
            )
            NgExpandableActionMenu(
                expanded = menu.expanded,
                onDismissRequest = menu::onDismissRequest,
                items = listOf(
                    NgExpandableActionMenuItem(
                        R.id.menu_disable_source, R.string.disable_source, R.drawable.ic_menu_tabler_ban,
                    ),
                    NgExpandableActionMenuItem(
                        R.id.menu_delete_source, R.string.delete_source, R.drawable.ic_book_info_delete,
                        danger = true,
                    ),
                ),
                widthVariant = NgExpandableActionMenuWidthVariant.VISIBLE_CONTENT,
                onItemClick = {
                    menu.close()
                    onAction(it.itemId)
                },
            )
        }
    }
    if (!sourceName.isNullOrBlank()) NgDialogBody(sourceName, Modifier.padding(top = 6.dp))
}
