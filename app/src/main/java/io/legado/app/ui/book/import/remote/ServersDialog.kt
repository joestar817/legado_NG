package io.legado.app.ui.book.import.remote

import android.content.DialogInterface
import android.os.Bundle
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.constant.AppConst.DEFAULT_WEBDAV_ID
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Server
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgChoiceDialogRow
import io.legado.app.ui.design.components.compose.NgManagedListDialogContent
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.components.compose.ngActionDialogStyle
import io.legado.app.ui.design.components.compose.showNgConfirmationDialog
import io.legado.app.ui.widget.dialog.applyNgDialogWindow
import io.legado.app.ui.widget.dialog.setNgPanelContent
import io.legado.app.utils.showDialogFragment
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

/**
 * 服务器配置
 */
class ServersDialog : BaseComposeDialogFragment() {
    private val viewModel by viewModels<ServersViewModel>()
    private val callback get() = activity as? Callback
    // Server 的相等性只比较 ID。改名后也要渲染数据库发出的新列表。
    private var servers by mutableStateOf<List<Server>>(emptyList(), referentialEqualityPolicy())
    private var selectedId by mutableLongStateOf(AppConfig.remoteServerId)

    override fun onStart() {
        super.onStart()
        applyNgDialogWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        (view as ComposeView).setNgPanelContent {
            val style = ngActionDialogStyle()
            NgManagedListDialogContent(
                title = stringResource(R.string.server_config),
                entries = servers,
                key = { it.id },
                emptyText = stringResource(R.string.ng_no_custom_servers),
                addDescription = stringResource(R.string.create),
                onAdd = { showDialogFragment(ServerConfigDialog()) },
                onEdit = { server -> showDialogFragment(ServerConfigDialog(server.id)) },
                onDelete = { server -> confirmDelete(server.id) },
                actions = listOf(
                    NgPanelAction(stringResource(R.string.text_default), { applyServer(DEFAULT_WEBDAV_ID) }),
                    NgPanelAction(stringResource(R.string.cancel), ::dismissAllowingStateLoss),
                    NgPanelAction(
                        stringResource(R.string.ok), { applyServer(selectedId) },
                        variant = NgButtonVariant.PRIMARY,
                    ),
                ),
            ) { server ->
                NgChoiceDialogRow(
                    label = server.name,
                    summary = null,
                    selected = server.id == selectedId,
                    multiSelect = false,
                    style = style,
                    onClick = { selectedId = server.id },
                )
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            appDb.serverDao.observeAll().catch {
                AppLog.put("服务器配置界面获取数据失败\n${it.localizedMessage}", it)
            }.flowOn(IO).collect { servers = it }
        }
    }

    private fun applyServer(id: Long) {
        AppConfig.remoteServerId = id
        dismissAllowingStateLoss()
    }

    private fun confirmDelete(id: Long) {
        requireContext().showNgConfirmationDialog(
            title = getString(R.string.ng_delete_server),
            message = getString(R.string.ng_delete_webdav),
            confirmText = getString(R.string.delete),
        ) {
            servers.firstOrNull { it.id == id }?.let { viewModel.delete(it) }
        }
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        callback?.onDialogDismiss("serversDialog")
    }

    interface Callback {

        fun onDialogDismiss(tag: String)

    }

}
