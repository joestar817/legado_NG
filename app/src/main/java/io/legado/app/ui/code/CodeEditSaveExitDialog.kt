package io.legado.app.ui.code

import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.View
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgDialogBody
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.widget.dialog.applyNgDialogWindow

class CodeEditSaveExitDialog : BaseComposeDialogFragment() {

    private val callback get() = activity as? Callback

    override fun onStart() {
        super.onStart()
        applyNgDialogWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        (view as ComposeView).apply {
            setBackgroundColor(AndroidColor.TRANSPARENT)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NgAppTheme(updateSystemBars = false) {
                    NgDialogPanel(
                        title = stringResource(R.string.exit),
                        actions = listOf(
                            NgPanelAction(stringResource(R.string.cancel), ::dismissAllowingStateLoss),
                            NgPanelAction(stringResource(R.string.dont_save), ::discardAndExit, variant = NgButtonVariant.DANGER),
                            NgPanelAction(stringResource(R.string.save), ::saveAndExit, variant = NgButtonVariant.PRIMARY),
                        ),
                    ) {
                        NgDialogBody(stringResource(R.string.save_before_exit))
                    }
                }
            }
        }
    }

    private fun saveAndExit() {
        dismissAllowingStateLoss()
        callback?.onCodeEditSaveAndExit()
    }

    private fun discardAndExit() {
        dismissAllowingStateLoss()
        callback?.onCodeEditDiscardAndExit()
    }

    interface Callback {
        fun onCodeEditSaveAndExit()
        fun onCodeEditDiscardAndExit()
    }
}
