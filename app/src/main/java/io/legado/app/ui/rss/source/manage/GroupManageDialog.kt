package io.legado.app.ui.rss.source.manage

import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgDialogBody
import io.legado.app.ui.design.components.compose.NgManagedListDialogContent
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.widget.dialog.applyNgDialogWindow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

class GroupManageDialog : DialogFragment() {

    private val viewModel: RssSourceViewModel by activityViewModels()
    private var groups by mutableStateOf<List<String>>(emptyList())
    private var editingGroup by mutableStateOf<String?>(null)
    private var addingGroup by mutableStateOf(false)

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = ComposeView(requireContext()).apply {
        setBackgroundColor(AndroidColor.TRANSPARENT)
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (view as ComposeView).setContent {
            NgAppTheme(updateSystemBars = false) {
                GroupManagePanel(
                    groups = groups,
                    onAdd = { addingGroup = true },
                    onEdit = { editingGroup = it },
                    onDelete = viewModel::delGroup,
                    onDismiss = { dismissAllowingStateLoss() }
                )
                if (addingGroup) {
                    RssSourceTextDialog(
                        title = stringResource(R.string.add_group),
                        onDismiss = { addingGroup = false },
                        onConfirm = {
                            if (it.isNotBlank()) viewModel.addGroup(it.trim())
                            addingGroup = false
                        }
                    )
                }
                editingGroup?.let { oldGroup ->
                    RssSourceTextDialog(
                        title = stringResource(R.string.group_edit),
                        initialValue = oldGroup,
                        onDismiss = { editingGroup = null },
                        onConfirm = {
                            viewModel.upGroup(oldGroup, it.trim().ifBlank { null })
                            editingGroup = null
                        }
                    )
                }
            }
        }
        lifecycleScope.launch {
            appDb.rssSourceDao.flowGroups().conflate().collect { groups = it }
        }
    }

    override fun onStart() {
        super.onStart()
        applyNgDialogWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP)
    }
}

@Composable
private fun GroupManagePanel(
    groups: List<String>,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit
) {
    NgManagedListDialogContent(
        title = stringResource(R.string.group_manage),
        entries = groups,
        key = { it },
        emptyText = stringResource(R.string.ng_no_groups),
        addDescription = stringResource(R.string.add_group),
        onAdd = onAdd,
        onEdit = onEdit,
        onDelete = onDelete,
        actions = listOf(
            NgPanelAction(stringResource(R.string.close), onDismiss, variant = NgButtonVariant.PRIMARY),
        ),
    ) { group ->
        NgDialogBody(group, modifier = Modifier.padding(horizontal = 12.dp), centered = false)
    }
}
