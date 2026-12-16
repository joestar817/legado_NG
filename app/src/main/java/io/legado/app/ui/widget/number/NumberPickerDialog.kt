package io.legado.app.ui.widget.number

import android.content.Context
import android.view.LayoutInflater
import android.widget.NumberPicker
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.R
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.components.compose.showNgActionDialog
import io.legado.app.utils.hideSoftInput

class NumberPickerDialog(private val context: Context, private val isDecimalMode: Boolean = false) {
    private var title: String? = null
    private var defaultLabel: String? = null
    private var onDefault: (() -> Unit)? = null
    private var maxValue: Int? = null
    private var minValue: Int? = null
    private var value: Int? = null

    fun setTitle(title: String): NumberPickerDialog {
        this.title = title
        return this
    }

    fun setMaxValue(value: Int): NumberPickerDialog {
        maxValue = value
        return this
    }

    fun setMinValue(value: Int): NumberPickerDialog {
        minValue = value
        return this
    }

    fun setValue(value: Int): NumberPickerDialog {
        this.value = value
        return this
    }

    fun setCustomButton(textId: Int, listener: (() -> Unit)?): NumberPickerDialog {
        defaultLabel = context.getString(textId)
        onDefault = listener
        return this
    }

    fun show(callBack: ((value: Int) -> Unit)?) {
        val root = LayoutInflater.from(context).inflate(R.layout.dialog_number_picker, null)
        val picker = root.findViewById<NumberPicker>(R.id.number_picker)
        minValue?.let { picker.minValue = it }
        maxValue?.let { picker.maxValue = it }
        value?.let { picker.value = it }
        if (isDecimalMode) {
            picker.displayedValues = Array(picker.maxValue - picker.minValue + 1) { i ->
                ((picker.minValue + i) / 10.0).toString()
            }
        }
        context.showNgActionDialog { close ->
            fun finish(action: () -> Unit) {
                picker.clearFocus()
                picker.hideSoftInput()
                action()
                close()
            }
            NgDialogPanel(
                title = title,
                actions = buildList {
                    defaultLabel?.let { label ->
                        add(NgPanelAction(label, { finish { onDefault?.invoke() } }))
                    }
                    add(NgPanelAction(stringResource(R.string.cancel), close))
                    add(NgPanelAction(
                        stringResource(R.string.ok), { finish { callBack?.invoke(picker.value) } },
                        variant = NgButtonVariant.PRIMARY,
                    ))
                },
            ) {
                AndroidView(factory = { root }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}