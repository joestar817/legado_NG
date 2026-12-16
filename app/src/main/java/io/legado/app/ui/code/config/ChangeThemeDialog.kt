package io.legado.app.ui.code.config

import android.content.Context
import android.os.Bundle
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgChoiceDialogRow
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgFormDensity
import io.legado.app.ui.design.components.compose.NgFormSwitchRow
import io.legado.app.ui.design.components.compose.ngActionDialogStyle
import io.legado.app.ui.widget.dialog.applyNgDialogWindow
import io.legado.app.ui.widget.dialog.setNgPanelContent
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefInt


class ChangeThemeDialog() : BaseComposeDialogFragment() {
    private var callBack: CallBack? = null
    private var editTemeAuto by mutableStateOf(AppConfig.editTemeAuto)
    private val isDark
        get() = editTemeAuto && ThemeConfig.isDarkTheme(requireContext())
    private var themeIndex by mutableIntStateOf(-1)

    override fun onAttach(context: Context) {
        super.onAttach(context)
        if (context is CallBack) {
            callBack = context
        }
    }

    override fun onStart() {
        super.onStart()
        applyNgDialogWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        loadTheme()
        (view as ComposeView).setNgPanelContent {
            val style = ngActionDialogStyle()
            NgDialogPanel(title = stringResource(R.string.change_theme), style = style) {
                NgFormSwitchRow(
                    density = NgFormDensity.COMPACT,
                    modifier = Modifier.heightIn(min = 44.dp),
                    title = stringResource(R.string.system_auto),
                    checked = editTemeAuto,
                    onCheckedChange = {
                        putPrefBoolean(PreferKey.editTemeAuto, it)
                        editTemeAuto = it
                        loadTheme()
                    },
                )
                Spacer(Modifier.height(8.dp))
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    // 偏好按行交替保存原先左右两列的索引。
                    listOf(
                        R.string.edit_theme_monokai_dimmed, R.string.edit_theme_monokai,
                        R.string.edit_theme_modern_dark, R.string.edit_theme_modern_light,
                        R.string.edit_theme_solarized_dark, R.string.edit_theme_solarized_light,
                        R.string.edit_theme_abyss, R.string.edit_theme_quiet_light,
                    ).chunked(2).forEachIndexed { row, pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            pair.forEachIndexed { column, label ->
                                val index = row * 2 + column
                                Box(Modifier.weight(1f)) {
                                    NgChoiceDialogRow(
                                        label = stringResource(label),
                                        summary = null,
                                        selected = index == themeIndex,
                                        multiSelect = false,
                                        style = style,
                                        onClick = { selectTheme(index) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun loadTheme() {
        themeIndex = if (isDark) AppConfig.editThemeDark else AppConfig.editTheme
        callBack?.upTheme(themeIndex)
    }

    private fun selectTheme(index: Int) {
        if (themeIndex == index) return
        themeIndex = index
        putPrefInt(if (isDark) PreferKey.editThemeDark else PreferKey.editTheme, index)
        callBack?.upTheme(index)
    }

    interface CallBack {
        fun upTheme(index: Int)
    }

}
