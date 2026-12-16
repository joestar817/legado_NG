package io.legado.app.ui.book.toc.rule

import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import io.legado.app.base.BaseComposeDialogFragment
import io.legado.app.ui.association.RuleOnlineImportDialogContent
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.widget.dialog.applyNgDialogWindow
import io.legado.app.utils.ACache
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.splitNotBlank

class TxtTocRuleOnlineImportDialog : BaseComposeDialogFragment() {

    private val callback get() = (parentFragment as? Callback) ?: activity as? Callback
    private val cacheUrls = mutableStateListOf<String>()
    private lateinit var cache: ACache

    override fun onStart() {
        super.onStart()
        applyNgDialogWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP)
        dialog?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        cache = ACache.get(cacheDir = false)
        cacheUrls.addAll(
            cache.getAsString(CACHE_KEY)
                ?.splitNotBlank(",")
                .orEmpty()
        )
        (view as ComposeView).apply {
            setBackgroundColor(AndroidColor.TRANSPARENT)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NgAppTheme(updateSystemBars = false) {
                    RuleOnlineImportDialogContent(
                        history = cacheUrls,
                        onDeleteHistory = ::deleteHistory,
                        onCancel = ::dismissAllowingStateLoss,
                        onConfirm = ::confirm,
                    )
                }
            }
        }
    }

    private fun deleteHistory(url: String) {
        cacheUrls.remove(url)
        saveHistory()
    }

    private fun confirm(text: String) {
        if (text.isAbsUrl() && text !in cacheUrls) {
            cacheUrls.add(0, text)
            saveHistory()
        }
        dismissAllowingStateLoss()
        callback?.onTxtTocRuleOnlineImportConfirmed(text)
    }

    private fun saveHistory() {
        cache.put(CACHE_KEY, cacheUrls.joinToString(","))
    }

    interface Callback {
        fun onTxtTocRuleOnlineImportConfirmed(text: String)
    }

    companion object {
        private const val CACHE_KEY = "tocRuleUrl"
    }
}
