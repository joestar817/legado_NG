package io.legado.app.ui.book.import.remote

import android.os.Bundle
import android.text.InputType
import android.view.View
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.viewModels
import io.legado.app.R
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.data.entities.Server
import io.legado.app.databinding.DialogWebdavServerBinding
import io.legado.app.databinding.ItemSourceEditBinding
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgFormSelectMenuVariant
import io.legado.app.ui.design.components.compose.NgFormSelectOption
import io.legado.app.ui.design.components.compose.NgFormSelectRow
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.widget.dialog.applyNgDialogWindow
import io.legado.app.ui.widget.dialog.setNgPanelContent
import io.legado.app.utils.GSON

class ServerConfigDialog() : BaseComposeDialogFragment() {

    constructor(id: Long) : this() {
        arguments = Bundle().apply {
            putLong("id", id)
        }
    }

    private val viewModel by viewModels<ServerConfigViewModel>()

    private val webDavServerUi = listOf(
        "url" to R.string.ng_server_address,
        "username" to R.string.ng_server_account,
        "password" to R.string.ng_server_password,
    )

    override fun onStart() {
        super.onStart()
        applyNgDialogWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        val name = DialogWebdavServerBinding.inflate(layoutInflater)
        val typeLabels = resources.getStringArray(R.array.server_type)
        val types = Server.TYPE.entries.mapIndexed { index, type ->
            NgFormSelectOption(typeLabels[index], type.name)
        }
        // 保留原输入控件、配置键与密码遮盖。类型下拉与规则订阅使用同一行。
        val fields = webDavServerUi.mapIndexed { index, (key, label) ->
            val field = ItemSourceEditBinding.inflate(layoutInflater)
            field.root.id = index + 1000
            field.textInputLayout.hint = getString(label)
            field.editText.textSize = 15f
            if (key == "password") {
                field.editText.inputType = InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_CLASS_TEXT
            }
            key to field
        }
        fun populate() {
            val server = viewModel.mServer
            name.etName.setText(server?.name)
            val config = server?.getConfigJsonObject()
            fields.forEach { (key, field) -> field.editText.setText(config?.getString(key)) }
        }
        if (viewModel.mServer != null) populate()
        else viewModel.init(arguments?.getLong("id")) { populate() }

        fun save(type: Server.TYPE) {
            val server = viewModel.mServer?.copy() ?: Server()
            server.name = name.etName.text.toString()
            server.type = type
            val data = hashMapOf<String, String>()
            fields.forEach { (key, field) ->
                field.editText.text?.let { data[key] = it.toString() }
            }
            server.config = GSON.toJson(data)
            viewModel.save(server) { dismissAllowingStateLoss() }
        }

        (view as ComposeView).setNgPanelContent {
            var type by rememberSaveable { mutableStateOf(viewModel.mServer?.type ?: Server.TYPE.WEBDAV) }
            NgDialogPanel(
                title = stringResource(R.string.server_config),
                actions = listOf(
                    NgPanelAction(
                        stringResource(R.string.action_save),
                        { save(type) },
                        variant = NgButtonVariant.PRIMARY,
                    ),
                ),
            ) {
                AndroidView(factory = { name.root }, modifier = Modifier.fillMaxWidth())
                NgFormSelectRow(
                    title = stringResource(R.string.ng_server_type),
                    contentStartPadding = 2.dp,
                    menuVariant = NgFormSelectMenuVariant.END_ANCHORED_CONTENT,
                    selectedValue = type.name,
                    options = types,
                    onValueChange = { type = Server.TYPE.valueOf(it) },
                    arrowIcon = painterResource(R.drawable.ic_arrow_drop_down),
                )
                fields.forEach { (_, field) ->
                    AndroidView(factory = { field.root }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}
