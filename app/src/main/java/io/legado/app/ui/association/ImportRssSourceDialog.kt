package io.legado.app.ui.association

import android.content.DialogInterface
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.RssSource
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.design.components.NgStatusTagStyle
import io.legado.app.ui.design.components.NgStatusTagVariant
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgActionDialogButtons
import io.legado.app.ui.design.components.compose.NgActionDialogSurface
import io.legado.app.ui.design.components.compose.NgActionDialogWindow
import io.legado.app.ui.design.components.compose.NgChoiceDialogHeader
import io.legado.app.ui.design.components.compose.NgChoiceDialogItem
import io.legado.app.ui.design.components.compose.NgChoiceDialogList
import io.legado.app.ui.design.components.compose.NgDialogSelectAllRow
import io.legado.app.ui.design.components.compose.NgFormSwitchRow
import io.legado.app.ui.design.components.compose.NgFormSwitchRowVariant
import io.legado.app.ui.design.components.compose.NgGlassStyle
import io.legado.app.ui.design.components.compose.NgInputDialogContent
import io.legado.app.ui.design.components.compose.NgStatusTag
import io.legado.app.ui.design.components.compose.ngActionDialogStyle
import io.legado.app.ui.design.components.compose.ngChoiceSelectedBackground
import io.legado.app.ui.design.components.compose.ngChoiceSelectedColor
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.rss.RssEmptyState
import io.legado.app.ui.widget.dialog.CodeDialog
import io.legado.app.ui.widget.dialog.applyNgDialogWindow
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.showDialogFragment

/** 导入 RSS 源。解析和覆盖策略沿用原 ViewModel，预览与选项改为 Compose。 */
class ImportRssSourceDialog() : DialogFragment(), CodeDialog.Callback {

    constructor(source: String, finishOnDismiss: Boolean = false) : this() {
        arguments = Bundle().apply {
            putString("source", source)
            putBoolean("finishOnDismiss", finishOnDismiss)
        }
    }

    private val viewModel by viewModels<ImportRssSourceViewModel>()
    private var sources by mutableStateOf<List<RssSource>>(
        emptyList(),
        referentialEqualityPolicy()
    )
    private var selectedIndices by mutableStateOf<Set<Int>>(emptySet())
    private var loading by mutableStateOf(true)
    private var importing by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private var groupDialog by mutableStateOf(false)
    private var keepName by mutableStateOf(AppConfig.importKeepName)
    private var keepGroup by mutableStateOf(AppConfig.importKeepGroup)
    private var keepEnable by mutableStateOf(AppConfig.importKeepEnable)
    private var showComment by mutableStateOf(AppConfig.importShowComment)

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
                ImportRssSourcePanel(
                    sources = sources,
                    localSources = viewModel.checkSources,
                    selectedIndices = selectedIndices,
                    loading = loading,
                    importing = importing,
                    error = error,
                    keepName = keepName,
                    keepGroup = keepGroup,
                    keepEnable = keepEnable,
                    showComment = showComment,
                    onKeepNameChange = {
                        keepName = it
                        putPrefBoolean(PreferKey.importKeepName, it)
                    },
                    onKeepGroupChange = {
                        keepGroup = it
                        putPrefBoolean(PreferKey.importKeepGroup, it)
                    },
                    onKeepEnableChange = {
                        keepEnable = it
                        AppConfig.importKeepEnable = it
                    },
                    onShowCommentChange = {
                        showComment = it
                        AppConfig.importShowComment = it
                    },
                    onToggle = ::toggleSelection,
                    onToggleAll = ::toggleAll,
                    onEdit = ::editSource,
                    onGroup = { groupDialog = true },
                    onDismiss = { dismissAllowingStateLoss() },
                    onImport = ::importSelected
                )
                if (groupDialog) {
                    ImportRssGroupDialog(
                        initialName = viewModel.groupName.orEmpty(),
                        initialAdd = viewModel.isAddGroup,
                        suggestions = appDb.rssSourceDao.allGroups().toList(),
                        onDismiss = { groupDialog = false },
                        onConfirm = { name, add ->
                            viewModel.groupName = name.takeIf(String::isNotBlank)
                            viewModel.isAddGroup = add
                            groupDialog = false
                        }
                    )
                }
            }
        }
        viewModel.errorLiveData.observe(viewLifecycleOwner) {
            loading = false
            error = it
        }
        viewModel.successLiveData.observe(viewLifecycleOwner) {
            loading = false
            if (it > 0) {
                sources = viewModel.allSources.toList()
                selectedIndices = viewModel.selectStatus.indices
                    .filterTo(linkedSetOf()) { index -> viewModel.selectStatus[index] }
            } else {
                error = getString(R.string.wrong_format)
            }
        }
        val source = arguments?.getString("source")
        if (source.isNullOrEmpty()) {
            dismiss()
        } else {
            viewModel.importSource(source)
        }
    }

    override fun onStart() {
        super.onStart()
        applyNgDialogWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP)
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        if (arguments?.getBoolean("finishOnDismiss") == true) activity?.finish()
    }

    private fun toggleSelection(index: Int) {
        if (index !in sources.indices) return
        selectedIndices = selectedIndices.toMutableSet().apply {
            if (!add(index)) remove(index)
        }
        viewModel.selectStatus[index] = index in selectedIndices
    }

    private fun toggleAll() {
        selectedIndices = if (selectedIndices.size == sources.size) {
            emptySet()
        } else {
            sources.indices.toSet()
        }
        viewModel.selectStatus.indices.forEach {
            viewModel.selectStatus[it] = it in selectedIndices
        }
    }

    private fun editSource(index: Int) {
        val source = sources.getOrNull(index) ?: return
        showDialogFragment(
            CodeDialog(
                GSON.toJson(source),
                disableEdit = false,
                requestId = index.toString()
            )
        )
    }

    private fun importSelected() {
        if (importing) return
        importing = true
        viewModel.importSelect {
            importing = false
            dismissAllowingStateLoss()
        }
    }

    override fun onCodeSave(code: String, requestId: String?) {
        val index = requestId?.toIntOrNull() ?: return
        GSON.fromJsonObject<RssSource>(code).getOrNull()?.let { edited ->
            viewModel.allSources[index] = edited
            sources = sources.toMutableList().apply { set(index, edited) }
        }
    }
}

@Composable
private fun ImportRssSourcePanel(
    sources: List<RssSource>,
    localSources: List<RssSource?>,
    selectedIndices: Set<Int>,
    loading: Boolean,
    importing: Boolean,
    error: String?,
    keepName: Boolean,
    keepGroup: Boolean,
    keepEnable: Boolean,
    showComment: Boolean,
    onKeepNameChange: (Boolean) -> Unit,
    onKeepGroupChange: (Boolean) -> Unit,
    onKeepEnableChange: (Boolean) -> Unit,
    onShowCommentChange: (Boolean) -> Unit,
    onToggle: (Int) -> Unit,
    onToggleAll: () -> Unit,
    onEdit: (Int) -> Unit,
    onGroup: () -> Unit,
    onDismiss: () -> Unit,
    onImport: () -> Unit
) {
    val style = ngActionDialogStyle()
    val switches: @Composable () -> Unit = {
        Column(Modifier.padding(start = 12.dp, end = 4.dp)) {
            ImportOption(R.string.keep_original_name, keepName, onKeepNameChange)
            ImportOption(R.string.keep_group, keepGroup, onKeepGroupChange)
            ImportOption(R.string.keep_enable, keepEnable, onKeepEnableChange)
            ImportOption(R.string.show_source_comment, showComment, onShowCommentChange)
        }
        HorizontalDivider(
            modifier = Modifier.padding(top = 5.dp, bottom = 10.dp),
            color = style.contentColor.copy(alpha = 0.15f),
            thickness = 0.6.dp,
        )
    }
    NgActionDialogSurface(modifier = Modifier.heightIn(max = 760.dp), style = style) {
        NgChoiceDialogHeader(stringResource(R.string.import_rss_source)) {
            val background = ngChoiceSelectedBackground()
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(background)
                    .clickable(onClick = onGroup)
                    .sizeIn(minWidth = 48.dp, minHeight = 28.dp)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.group),
                    fontSize = 13.sp,
                    color = ngChoiceSelectedColor(style, background),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        BoxWithConstraints(Modifier.weight(1f, fill = false)) {
            // 可用高度不足以容纳四个开关和至少一行时，让开关随列表滚动。
            val pinOptions = maxHeight >= 42.dp * 4 + 16.dp + 64.dp
            Column {
                if (pinOptions) switches()
                NgChoiceDialogList(maxRows = 5) {
                    if (!pinOptions) item { switches() }
                    when {
                        loading -> item {
                            Box(Modifier.fillMaxWidth().height(112.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    color = Color(NgTheme.colors.primary),
                                )
                            }
                        }
                        error != null -> item {
                            RssEmptyState(error, Modifier.heightIn(min = 112.dp))
                        }
                        else -> itemsIndexed(sources, key = { index, _ -> index }) { index, source ->
                            ImportRssSourceRow(
                                source = source,
                                local = localSources.getOrNull(index),
                                selected = index in selectedIndices,
                                showComment = showComment,
                                style = style,
                                onToggle = { onToggle(index) },
                                onEdit = { onEdit(index) },
                            )
                        }
                    }
                }
            }
        }
        if (!loading && error == null) {
            NgDialogSelectAllRow(
                style = style,
                selectedCount = selectedIndices.size,
                allSelected = selectedIndices.size == sources.size,
                countText = stringResource(R.string.rss_import_selected_count, selectedIndices.size, sources.size),
                onToggleAll = onToggleAll,
                countClickable = true,
            )
        }
        NgActionDialogButtons(
            modifier = Modifier.padding(top = 14.dp),
            onCancel = onDismiss,
            onConfirm = onImport,
            confirmEnabled = selectedIndices.isNotEmpty() && !importing,
            confirmText = stringResource(if (importing) R.string.importing else R.string.import_str),
        )
    }
}

@Composable
private fun ImportOption(@StringRes title: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    NgFormSwitchRow(
        title = stringResource(title),
        checked = checked,
        onCheckedChange = onChange,
        modifier = Modifier.heightIn(min = 42.dp),
        variant = NgFormSwitchRowVariant.GROUPED,
    )
}

@Composable
private fun ImportRssSourceRow(
    source: RssSource,
    local: RssSource?,
    selected: Boolean,
    showComment: Boolean,
    style: NgGlassStyle,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
) {
    var commentExpanded by remember(source.sourceUrl) { mutableStateOf(false) }
    val comment = source.sourceComment?.takeIf { showComment && it.isNotBlank() }
    NgChoiceDialogItem(
        selected = selected,
        style = style,
        onClick = onToggle,
        hasSummary = comment != null,
        verticalAlignment = if (comment == null) Alignment.CenterVertically else Alignment.Top,
    ) { labelColor ->
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = source.sourceName,
                    modifier = Modifier.weight(1f),
                    color = labelColor,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val (status, variant) = when {
                    local == null -> R.string.rss_import_new to NgStatusTagVariant.SUCCESS
                    source.lastUpdateTime > local.lastUpdateTime -> R.string.rss_import_update to NgStatusTagVariant.INFO
                    else -> R.string.rss_import_existing to NgStatusTagVariant.NEUTRAL
                }
                NgStatusTag(
                    text = stringResource(status),
                    variant = variant,
                    style = NgStatusTagStyle.COMPACT,
                    highContrastText = true,
                )
                IconButton(onClick = onEdit, modifier = Modifier.size(24.dp)) {
                    Icon(
                        painter = painterResource(R.drawable.ic_edit),
                        contentDescription = stringResource(R.string.rss_source_edit) + " " + source.sourceName,
                        tint = ngChoiceSelectedColor(style, ngChoiceSelectedBackground()),
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
            if (comment != null) {
                Text(
                    text = comment,
                    modifier = Modifier.clickable { commentExpanded = !commentExpanded },
                    color = style.contentColor.copy(alpha = 0.76f),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = if (commentExpanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ImportRssGroupDialog(
    initialName: String,
    initialAdd: Boolean,
    suggestions: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String, Boolean) -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    var add by remember(initialAdd) { mutableStateOf(initialAdd) }
    NgActionDialogWindow(onDismiss) {
        NgInputDialogContent(
            title = stringResource(R.string.diy_source_group),
            value = name,
            onValueChange = { name = it },
            placeholder = stringResource(R.string.group_name),
            onCancel = onDismiss,
            onConfirm = { onConfirm(name.trim(), add) },
        ) {
            Column(
                modifier = Modifier.padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (suggestions.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(suggestions, key = { it }) { suggestion ->
                            Surface(
                                onClick = { name = suggestion },
                                shape = RoundedCornerShape(14.dp),
                                color = Color(NgTheme.colors.surfaceContainerLow)
                            ) {
                                Text(
                                    text = suggestion,
                                    modifier = Modifier.padding(
                                        horizontal = 12.dp,
                                        vertical = 7.dp
                                    ),
                                    color = Color(NgTheme.colors.onSurface),
                                    fontSize = 13.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                NgFormSwitchRow(
                    title = stringResource(R.string.add_group),
                    checked = add,
                    onCheckedChange = { add = it }
                )
            }
        }
    }
}
