package io.legado.app.ui.code.config

import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.rosemoe.sora.widget.CodeEditor.FLAG_DRAW_LINE_SEPARATOR
import io.github.rosemoe.sora.widget.CodeEditor.FLAG_DRAW_WHITESPACE_FOR_EMPTY_LINE
import io.github.rosemoe.sora.widget.CodeEditor.FLAG_DRAW_WHITESPACE_INNER
import io.github.rosemoe.sora.widget.CodeEditor.FLAG_DRAW_WHITESPACE_IN_SELECTION
import io.github.rosemoe.sora.widget.CodeEditor.FLAG_DRAW_WHITESPACE_LEADING
import io.github.rosemoe.sora.widget.CodeEditor.FLAG_DRAW_WHITESPACE_TRAILING
import io.legado.app.R
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgChoiceDialogRow
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgFormNavigationRow
import io.legado.app.ui.design.components.compose.ngActionDialogStyle
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.widget.dialog.applyNgDialogWindow
import io.legado.app.ui.widget.dialog.setNgPanelContent
import io.legado.app.ui.widget.number.NumberPickerDialog
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefInt

class SettingsDialog(private val context: Context, private val callBack: CallBack) :
    BaseComposeDialogFragment() {
    private val editNonPrintable = AppConfig.editNonPrintable
    private val whitespaceOptions = listOf(
        FLAG_DRAW_WHITESPACE_LEADING to R.string.whitespace_leading,
        FLAG_DRAW_WHITESPACE_INNER to R.string.whitespace_inner,
        FLAG_DRAW_WHITESPACE_TRAILING to R.string.whitespace_trailing,
        FLAG_DRAW_WHITESPACE_FOR_EMPTY_LINE to R.string.whitespace_empty,
        FLAG_DRAW_LINE_SEPARATOR to R.string.line_separator,
        FLAG_DRAW_WHITESPACE_IN_SELECTION to R.string.whitespace_selection,
    )

    private var flags by mutableIntStateOf(
        whitespaceOptions.fold(0) { value, (flag, _) -> value or (editNonPrintable and flag) },
    )
    private var fontSize by mutableIntStateOf(AppConfig.editFontScale)
    private var autoComplete by mutableStateOf(AppConfig.editAutoComplete)

    override fun onStart() {
        super.onStart()
        applyNgDialogWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        (view as ComposeView).setNgPanelContent {
            val style = ngActionDialogStyle()
            NgDialogPanel(title = stringResource(R.string.config_settings), style = style) {
                NgFormNavigationRow(
                    title = fontSize.toFontSizeStr(),
                    value = "",
                    onClick = ::chooseFontSize,
                    arrowIcon = painterResource(R.drawable.ic_chevron_right_20),
                )
                NgChoiceDialogRow(
                    label = stringResource(R.string.auto_complete),
                    summary = null,
                    selected = autoComplete,
                    multiSelect = true,
                    style = style,
                ) {
                    autoComplete = !autoComplete
                    putPrefBoolean(PreferKey.editAutoComplete, autoComplete)
                    callBack.upEdit(autoComplete = autoComplete)
                }
                Text(
                    text = stringResource(R.string.non_printable_set),
                    modifier = Modifier.padding(start = 12.dp, top = 14.dp, bottom = 8.dp),
                    color = Color(NgTheme.colors.primary),
                    fontSize = 14.sp,
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    whitespaceOptions.forEach { (flag, label) ->
                        NgChoiceDialogRow(
                            label = stringResource(label),
                            summary = null,
                            selected = flags and flag != 0,
                            multiSelect = true,
                            style = style,
                            onClick = { flags = flags xor flag },
                        )
                    }
                }
            }
        }
    }

    private fun chooseFontSize() {
        fun applySize(value: Int) {
            putPrefInt(PreferKey.editFontScale, value)
            callBack.upEdit(fontSize = value)
            fontSize = value
        }
        NumberPickerDialog(requireContext())
            .setTitle(getString(R.string.font_scale))
            .setMaxValue(36)
            .setMinValue(9)
            .setValue(AppConfig.editFontScale)
            .setCustomButton(R.string.btn_default_s) { applySize(16) }
            .show(::applySize)
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        if (flags != editNonPrintable) {
            putPrefInt(PreferKey.editNonPrintable, flags)
            callBack.upEdit(editNonPrintable = flags)
        }
    }

    private fun Int.toFontSizeStr(): String {
        return context.getString(R.string.font_size, this)
    }
    interface CallBack {
        fun upEdit(fontSize: Int? = null, autoComplete: Boolean? = null, autoWarp: Boolean? = null, editNonPrintable: Int? = null)
    }

}