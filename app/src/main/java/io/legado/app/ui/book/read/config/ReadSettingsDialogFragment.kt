package io.legado.app.ui.book.read.config

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.legado.app.ui.book.read.ReadDrawerContentTheme
import io.legado.app.ui.book.read.ReadDrawerStyle
import io.legado.app.ui.design.theme.NgThemeSnapshot
import io.legado.app.ui.widget.dialog.NgBottomDrawerDialogFragment

/** Gives reader settings the same transparent window and local reading palette. */
abstract class ReadSettingsDialogFragment : NgBottomDrawerDialogFragment() {
    private var readerThemeSnapshot by mutableStateOf<NgThemeSnapshot?>(null)

    protected fun refreshReaderSettingsTheme(context: Context = requireContext()) {
        readerThemeSnapshot = ReadDrawerStyle.themeSnapshot(context)
    }

    final override fun createDrawerContent(): @Composable () -> Unit {
        refreshReaderSettingsTheme()
        val content = createReaderSettingsContent()
        return {
            readerThemeSnapshot?.let { snapshot ->
                ReadDrawerContentTheme(snapshot = snapshot, content = content)
            }
        }
    }

    protected abstract fun createReaderSettingsContent(): @Composable () -> Unit
}
