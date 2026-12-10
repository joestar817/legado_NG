package io.legado.app.ui.book.read.config

import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import io.legado.app.R
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.ui.book.read.ReadDrawerContentTheme
import io.legado.app.ui.book.read.ReadDrawerStyle
import io.legado.app.ui.design.components.compose.NgDismissibleDrawer
import io.legado.app.ui.design.theme.NgThemeSnapshot

/** Gives reader settings the same transparent window and local reading palette. */
abstract class ReadSettingsDialogFragment : BaseComposeDialogFragment() {
    private var readerThemeSnapshot by mutableStateOf<NgThemeSnapshot?>(null)

    override fun onStart() {
        super.onStart()
        dialog?.window?.run {
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setBackgroundDrawableResource(R.color.transparent)
            decorView.setPadding(0, 0, 0, 0)
            attributes = attributes.apply {
                dimAmount = 0f
                gravity = Gravity.BOTTOM
            }
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    protected fun refreshReaderSettingsTheme(context: Context = requireContext()) {
        readerThemeSnapshot = ReadDrawerStyle.themeSnapshot(context)
    }

    final override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        refreshReaderSettingsTheme()
        val content = createReaderSettingsContent()
        (view as ComposeView).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                readerThemeSnapshot?.let { snapshot ->
                    ReadDrawerContentTheme(snapshot = snapshot) {
                        NgDismissibleDrawer(
                            onDismiss = { dismissAllowingStateLoss() },
                            content = content,
                        )
                    }
                }
            }
        }
    }

    protected abstract fun createReaderSettingsContent(): @Composable () -> Unit
}
