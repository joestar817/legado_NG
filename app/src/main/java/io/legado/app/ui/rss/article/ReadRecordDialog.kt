package io.legado.app.ui.rss.article

import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.data.entities.RssReadRecord
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgConfirmationDialog
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.components.compose.ngThemedCardColor
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.rss.RssEmptyState
import io.legado.app.ui.rss.read.ReadRss
import io.legado.app.ui.widget.dialog.applyNgDialogWindow
import io.legado.app.ui.widget.dialog.ngDialogMaxHeight
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReadRecordDialog(private val origin: String? = null) : DialogFragment() {

    private val viewModel by viewModels<RssSortViewModel>()
    private var records by mutableStateOf<List<RssReadRecord>>(emptyList())

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = ComposeView(requireContext()).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        setBackgroundColor(AndroidColor.TRANSPARENT)
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        (view as ComposeView).setContent {
            NgAppTheme(updateSystemBars = false) {
                ReadRecordPanel(
                    records = records,
                    onOpen = { record ->
                        ReadRss.readRss(requireActivity() as AppCompatActivity, record)
                        dismiss()
                    },
                    onClear = {
                        viewModel.deleteAllRecord(origin)
                        records = emptyList()
                    }
                )
            }
        }
        lifecycleScope.launch {
            records = withContext(IO) { viewModel.getRecords(origin) }
        }
    }

    override fun onStart() {
        super.onStart()
        applyNgDialogWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP, height = ngDialogMaxHeight(0.82f))
    }
}

@Composable
private fun ReadRecordPanel(
    records: List<RssReadRecord>,
    onOpen: (RssReadRecord) -> Unit,
    onClear: () -> Unit
) {
    var confirmClear by remember { mutableStateOf(false) }
    NgDialogPanel(
        title = stringResource(R.string.read_record),
        modifier = Modifier.fillMaxSize(),
        actions = listOf(
            NgPanelAction(
                stringResource(R.string.clear), { confirmClear = true },
                enabled = records.isNotEmpty(), variant = NgButtonVariant.DANGER,
            ),
        ),
        scrollBody = false,
    ) {
        if (records.isEmpty()) {
            RssEmptyState(
                stringResource(R.string.empty),
                Modifier.weight(1f)
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(records, key = { it.origin + '\u0000' + it.record }) { record ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpen(record) },
                        shape = RoundedCornerShape(12.dp),
                        color = ngThemedCardColor(Color(NgTheme.colors.surfaceContainerLow))
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                text = record.title.orEmpty().ifBlank { record.record },
                                color = Color(NgTheme.colors.onSurface),
                                fontSize = 15.sp,
                                fontWeight = FontWeight(NgTheme.typography.contentNameWeight),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = record.record,
                                modifier = Modifier.padding(top = 4.dp),
                                color = Color(NgTheme.colors.onSurfaceVariant),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
    if (confirmClear) {
        NgConfirmationDialog(
            title = stringResource(R.string.read_record),
            message = stringResource(R.string.ng_clear_read_records, records.size),
            confirmText = stringResource(R.string.clear),
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                onClear()
            },
        )
    }
}
