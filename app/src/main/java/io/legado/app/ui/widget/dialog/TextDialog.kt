package io.legado.app.ui.widget.dialog

import android.os.Build
import android.os.Bundle
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.View
import android.view.textclassifier.TextClassifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import io.legado.app.R
import io.legado.app.base.BaseDialogFragment
import io.legado.app.databinding.DialogTextViewBinding
import io.legado.app.help.CacheManager
import io.legado.app.help.IntentData
import io.legado.app.help.config.NgThemeRuntimeAssets
import io.legado.app.ui.code.CodeEditActivity
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.design.components.compose.NG_ACTION_DIALOG_MARGIN_DP
import io.legado.app.ui.design.components.compose.NgDialogDocument
import io.legado.app.ui.design.components.compose.NgDialogPanel
import io.legado.app.ui.design.components.compose.NgPanelAction
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgInterfaceFontMarkwonPlugin
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.widget.text.ScrollTextView
import io.legado.app.utils.setHtml
import io.legado.app.utils.setMarkdown
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.startActivity
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.html.HtmlPlugin
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.core.spans.EmphasisSpan
import io.noties.markwon.image.glide.GlideImagesPlugin
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


class TextDialog() : BaseDialogFragment(R.layout.dialog_text_view) {

    enum class Mode {
        MD, HTML, TEXT
    }

    constructor(
        title: String,
        content: String?,
        mode: Mode = Mode.TEXT,
        time: Long = 0,
        autoClose: Boolean = false
    ) : this() {
        arguments = Bundle().apply {
            putString("title", title)
            putString("content", IntentData.put(content))
            putString("mode", mode.name)
            putLong("time", time)
        }
        isCancelable = false
        this.autoClose = autoClose
    }

    private val binding by viewBinding(DialogTextViewBinding::bind)
    private var time = 0L
    private var autoClose: Boolean = false

    override fun onStart() {
        super.onStart()
        applyNgDialogWindow(marginDp = NG_ACTION_DIALOG_MARGIN_DP, height = ngDialogMaxHeight())
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        val textView = ScrollTextView(requireContext(), null).apply {
            NgThemeRuntimeAssets.applyAppTypeface(context, this)
            setTextIsSelectable(true)
            isVerticalScrollBarEnabled = true
            includeFontPadding = false
            textSize = 15f
            setLineSpacing(0f, 1.15f)
        }
        arguments?.let {
            val title = it.getString("title")
            val content = IntentData.get(it.getString("content")) ?: ""
            val mode = it.getString("mode")
            binding.panel.apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setContent {
                    NgAppTheme(updateSystemBars = false) {
                        NgDialogPanel(
                            title = title,
                            modifier = Modifier.fillMaxSize(),
                            actions = listOf(
                                NgPanelAction(stringResource(R.string.edit_content), { edit(title, content, mode) }),
                                NgPanelAction(
                                    stringResource(R.string.close), ::dismissAllowingStateLoss,
                                    variant = NgButtonVariant.PRIMARY,
                                ),
                            ),
                            scrollBody = false,
                        ) {
                            val foreground = NgTheme.colors.onSurface
                            NgDialogDocument {
                                AndroidView(
                                    modifier = Modifier.fillMaxSize(),
                                    factory = { textView },
                                    update = { it.setTextColor(foreground) },
                                )
                            }
                        }
                    }
                }
            }
            when (mode) {
                Mode.MD.name -> viewLifecycleOwner.lifecycleScope.launch {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        textView.setTextClassifier(TextClassifier.NO_OP)
                    }
                    val headingFont = textView.typeface ?: Typeface.DEFAULT
                    val markwon: Markwon
                    val markdown = withContext(IO) {
                        markwon = Markwon.builder(requireContext())
                            .usePlugin(NgInterfaceFontMarkwonPlugin(requireContext()))
                            .usePlugin(object : AbstractMarkwonPlugin() {
                                override fun configureTheme(builder: MarkwonTheme.Builder) {
                                    // 帮助文档的标题低于弹窗标题，保留原文中的显式加粗。
                                    builder.headingTypeface(headingFont)
                                        .headingTextSizeMultipliers(floatArrayOf(17f / 15f, 16f / 15f, 1f, 1f, 1f, 1f))
                                }
                            })
                            .usePlugin(GlideImagesPlugin.create(Glide.with(requireContext())))
                            .usePlugin(HtmlPlugin.create())
                            .usePlugin(TablePlugin.create(requireContext()))
                            .build()
                        markwon.toMarkdown(content).withoutItalic()
                    }
                    textView.setMarkdown(
                        markwon,
                        markdown,
                        imgOnLongClickListener = { source  ->
                            showDialogFragment(PhotoDialog(source))
                        }
                    )
                }

                Mode.HTML.name -> textView.setHtml(content)
                else -> {
                    if (content.length >= 32 * 1024) {
                        val truncatedContent =
                            content.take(32 * 1024) + "\n\n数据太大，无法全部显示…"
                        textView.text = truncatedContent
                    } else {
                        textView.text = content
                    }
                }
            }
            time = it.getLong("time", 0L)
        }
        if (time > 0) {
            binding.badgeView.setBadgeCount((time / 1000).toInt())
            lifecycleScope.launch {
                while (time > 0) {
                    delay(1000)
                    time -= 1000
                    binding.badgeView.setBadgeCount((time / 1000).toInt())
                    if (time <= 0) {
                        view.post {
                            dialog?.setCancelable(true)
                            if (autoClose) dialog?.cancel()
                        }
                    }
                }
            }
        } else {
            view.post {
                dialog?.setCancelable(true)
            }
        }
    }

    private fun edit(title: String?, content: String, mode: String?) {
        val cacheKey = "code_text_${System.currentTimeMillis()}"
        CacheManager.putMemory(cacheKey, content)
        startActivity<CodeEditActivity> {
            putExtra("cacheKey", cacheKey)
            putExtra("title", title)
            putExtra("languageName", if (mode == Mode.MD.name) "text.html.markdown" else "text.html.basic")
        }
    }

    private fun Spanned.withoutItalic(): Spanned {
        val spannable = SpannableString(this)
        getSpans(0, length, EmphasisSpan::class.java).forEach { span ->
            spannable.removeSpan(span)
        }
        getSpans(0, length, StyleSpan::class.java).forEach { span ->
            when (span.style) {
                Typeface.ITALIC -> spannable.removeSpan(span)
                Typeface.BOLD_ITALIC -> {
                    val start = getSpanStart(span)
                    val end = getSpanEnd(span)
                    val flags = getSpanFlags(span)
                    spannable.removeSpan(span)
                    if (start >= 0 && end >= 0) {
                        spannable.setSpan(StyleSpan(Typeface.BOLD), start, end, flags)
                    }
                }
            }
        }
        return spannable
    }

}
