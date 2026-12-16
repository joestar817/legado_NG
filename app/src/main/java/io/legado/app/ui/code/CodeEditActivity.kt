package io.legado.app.ui.code

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.activity.viewModels
import androidx.annotation.RequiresApi
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.lifecycleScope
import com.google.android.material.textfield.TextInputEditText
import io.github.rosemoe.sora.event.PublishSearchResultEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.util.regex.RegexBackrefGrammar
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import io.github.rosemoe.sora.widget.EditorSearcher.SearchOptions
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.constant.PreferKey
import io.legado.app.databinding.ActivityCodeEditBinding
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.NgThemeRuntimeAssets
import io.legado.app.help.config.ThemeConfig
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.ui.about.NetworkLogDialog
import io.legado.app.ui.code.config.ChangeThemeDialog
import io.legado.app.ui.code.config.SettingsDialog
import io.legado.app.ui.design.components.compose.showNgConfirmationDialog
import io.legado.app.ui.widget.keyboard.KeyboardToolPop
import io.legado.app.utils.imeHeight
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.showHelp
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CodeEditActivity :
    VMBaseActivity<ActivityCodeEditBinding, CodeEditViewModel>(),
    KeyboardToolPop.CallBack, ChangeThemeDialog.CallBack, SettingsDialog.CallBack,
    CodeEditSaveExitDialog.Callback {
    companion object {
        const val EXTRA_SHOW_DEBUG_SOURCE = "showDebugSource"
        const val EXTRA_SHOW_LOGIN_SOURCE = "showLoginSource"
        const val EXTRA_CONFIRM_SAVE_ON_EXIT = "confirmSaveOnExit"
        const val EXTRA_TEXT_SESSION_ID = "textSessionId"
        internal const val EXTRA_SOURCE_FIELD_SESSION = "sourceFieldSession"
        const val EXTRA_RESULT_ACTION = "resultAction"
        const val EXTRA_RESULT_TEXT_CHANGED = "resultTextChanged"
        const val RESULT_ACTION_DEBUG_SOURCE = "debugSource"
        const val RESULT_ACTION_LOGIN_SOURCE = "loginSource"

        private var isInitialized = false
        private var findText = ""
        private var replaceText = ""
        private var isRegex = true
        private const val STATE_SESSION_CURSOR_POSITION = "sessionCursorPosition"
        private const val STATE_SOURCE_FIELD_CURSOR = "sourceFieldCursor"
    }
    override val binding by viewBinding(ActivityCodeEditBinding::inflate)
    override val viewModel by viewModels<CodeEditViewModel>()
    private val softKeyboardTool by lazy {
        KeyboardToolPop(this, lifecycleScope, binding.root, this)
    }
    private val editor: CodeEditor by lazy { binding.editText }
    private val editorSearcher: EditorSearcher by lazy { editor.searcher }
    private var searchOptions: SearchOptions? = null
    private var menuSaveBtn: MenuItem? = null
    private var isReturningResult = false
    private var fieldSessionLoaded = false
    private val isSourceFieldSession get() = intent.getBooleanExtra(EXTRA_SOURCE_FIELD_SESSION, false)

    private val isDark
        get() = AppConfig.editTemeAuto && ThemeConfig.isDarkTheme(this)
    private var themeIndex = -1

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        NgThemeRuntimeAssets.appTypeface(this)?.let { typeface ->
            editor.typefaceText = typeface
            editor.typefaceLineNumber = typeface
        }
        softKeyboardTool.attachToWindow(window)
        editor.colorScheme = TextMateColorScheme2.create(ThemeRegistry.getInstance()) //先设置颜色,避免一开始的白屏
        if (isSourceFieldSession) {
            editor.isSaveEnabled = false
            editor.editable = false
        }
        val restoredFieldCursor = savedInstanceState?.takeIf { it.containsKey(STATE_SOURCE_FIELD_CURSOR) }
            ?.getInt(STATE_SOURCE_FIELD_CURSOR)
        viewModel.initData(intent, restoredFieldCursor, {
            if (isSourceFieldSession) finishWithoutPrompt()
        }) {
            if (isFinishing || isDestroyed) return@initData
            editor.apply {
                viewModel.title?.let {
                    binding.titleBar.title = it
                }
                nonPrintablePaintingFlags = AppConfig.editNonPrintable
                setEditorLanguage(viewModel.language)
                upEdit(AppConfig.editFontScale, null, AppConfig.editAutoWrap)
                setText(viewModel.sourceFieldText ?: viewModel.initialText)
                editable = viewModel.writable
                fieldSessionLoaded = true
                if (viewModel.textSessionId != null) {
                    isSaveEnabled = false
                }
                menuSaveBtn?.isVisible = viewModel.writable
                requestFocus()
                postDelayed({
                    val cursorPosition = if (isSourceFieldSession) {
                        viewModel.cursorPosition
                    } else {
                        savedInstanceState?.getInt(STATE_SESSION_CURSOR_POSITION) ?: viewModel.cursorPosition
                    }
                    val pos = cursor.indexer.getCharPosition(cursorPosition.coerceIn(0, text.length))
                    setSelection(pos.line, pos.column, true)
                }, 360) // 进行延时,确保加载渲染完成,从而确保光标能显示跳转到长文本最后
            }
        }
        initView()
    }

    private fun initView() {
        binding.root.setOnApplyWindowInsetsListenerCompat { _, windowInsets ->
            softKeyboardTool.initialPadding = windowInsets.imeHeight
            windowInsets
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        editorSearcher.stopSearch()
        editor.release()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        viewModel.textSessionId?.let { sessionId ->
            val cursor = editor.cursor?.left ?: 0
            if (isSourceFieldSession) {
                if (fieldSessionLoaded && !isFinishing && !isReturningResult) {
                    viewModel.checkpointSourceField(sessionId, editor.text.toString(), cursor)
                    outState.putInt(STATE_SOURCE_FIELD_CURSOR, cursor)
                }
            } else {
                runCatching {
                    CodeEditSessionStore.app.write(sessionId, editor.text.toString())
                }.onFailure { it.printOnDebug() }
                outState.putInt(STATE_SESSION_CURSOR_POSITION, cursor)
            }
        }
        super.onSaveInstanceState(outState)
    }

    /**
     * 使用super.finish(),防止循环回调
     * */
    private fun save(check: Boolean) {
        if (isSourceFieldSession && !fieldSessionLoaded) {
            if (check) finishWithoutPrompt()
            return
        }
        if (!viewModel.writable) return super.finish()
        if (check && intent.getBooleanExtra(EXTRA_CONFIRM_SAVE_ON_EXIT, false)) {
            showDialogFragment<CodeEditSaveExitDialog>()
            return
        }
        val text = editor.text.toString()
        val cursorPos = editor.cursor?.left ?: 0
        when {
            text == viewModel.initialText -> {
                if (isSourceFieldSession || cursorPos > 0 || intent.getBooleanExtra("returnUnchangedText", false)) {
                    returnResultAndFinish(
                        text = text.takeIf {
                            intent.getBooleanExtra("returnUnchangedText", false)
                        },
                        cursorPosition = cursorPos,
                        textChanged = false,
                    )
                } else {
                    finishWithoutPrompt()
                }
            }
            check -> {
                showNgConfirmationDialog(
                    title = getString(R.string.ng_exit_editing),
                    message = getString(R.string.ng_unsaved_changes),
                    cancelText = getString(R.string.continue_editing),
                    confirmText = getString(R.string.ng_discard_and_exit),
                ) {
                    if (!isSourceFieldSession && cursorPos > 0) {
                        val result = Intent().apply {
                            putExtra("cursorPosition", cursorPos)
                        }
                        setResult(RESULT_OK, result)
                    }
                    finishWithoutPrompt()
                }
            }
            else -> {
                returnResultAndFinish(text, cursorPos)
            }
        }
    }

    override fun upEdit(fontSize: Int?, autoComplete: Boolean?, autoWarp: Boolean?, editNonPrintable: Int?) {
        if (fontSize != null) {
            editor.setTextSize(fontSize.toFloat())
        }
        if (autoComplete != null) {
            viewModel.language?.isAutoCompleteEnabled = autoComplete
            editor.setEditorLanguage(viewModel.language)
        }
        if (autoWarp != null) {
            editor.isWordwrap = autoWarp
        }
        if (editNonPrintable != null) {
            editor.nonPrintablePaintingFlags = editNonPrintable
        }
    }

    override fun initTheme() {
        super.initTheme()
        if (!isInitialized) {
            viewModel.initSora()
            isInitialized = true
        }
        val index = if (isDark) {
            AppConfig.editThemeDark
        } else {
            AppConfig.editTheme
        }
        upTheme(index)
        themeIndex = index
    }

    override fun upTheme(index: Int) {
        if (themeIndex != index) {
            viewModel.loadTextMateThemes(index)
            editor.setEditorLanguage(viewModel.language) //每次更改颜色后需要再执行一次语言设置,防止切换主题后高亮颜色不正确
            themeIndex = index
        }
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.code_edit_activity, menu)
        menuSaveBtn = menu.findItem(R.id.menu_save).apply {
            isVisible = viewModel.writable
        }
        menu.findItem(R.id.menu_debug_source)?.isVisible =
            intent.getBooleanExtra(EXTRA_SHOW_DEBUG_SOURCE, false)
        menu.findItem(R.id.menu_login)?.isVisible =
            intent.getBooleanExtra(EXTRA_SHOW_LOGIN_SOURCE, false)
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(R.id.menu_auto_wrap)?.isChecked = AppConfig.editAutoWrap
        return super.onPrepareOptionsMenu(menu)
    }

    private fun setSearchOptions() {
        searchOptions =  SearchOptions(
            if (isRegex) SearchOptions.TYPE_REGULAR_EXPRESSION else SearchOptions.TYPE_NORMAL,
            !isRegex,
            RegexBackrefGrammar.DEFAULT
        )
    }

    private fun search() {
        if (binding.searchGroup.isVisible) return
        binding.switchRegex.run {
            isChecked = isRegex
            setSearchOptions()
            setOnCheckedChangeListener { _, isChecked ->
                isRegex = isChecked
                setSearchOptions()
                searchTxt(binding.etFind.text.toString())
            }
        }
        val receiptSearch =
            editor.subscribeEvent(PublishSearchResultEvent::class.java) { event, _ ->
                if (event.editor == editor) {
                    updateSearchResults()
                }
            }
        val receiptChange = editor.subscribeEvent(SelectionChangeEvent::class.java) { event, _ ->
            if (event.cause == SelectionChangeEvent.CAUSE_SEARCH) {
                updateSearchResults()
            }
        }
        binding.searchGroup.visibility = View.VISIBLE
        binding.btnCloseFind.setOnClickListener {
            binding.searchGroup.visibility = View.GONE
            editorSearcher.stopSearch()
            receiptSearch.unsubscribe()
            receiptChange.unsubscribe()
            editor.requestFocus()
            editor.invalidate()
        }
        searchTxt(findText)
        binding.etFind.run {
            requestFocus()
            setText(findText)
            addTextChangedListener { text ->
                if (!text.isNullOrEmpty()) {
                    findText = text.toString()
                    searchTxt(findText)
                } else {
                    editorSearcher.stopSearch()
                    editor.invalidate()
                }
            }

        }
        binding.etReplace.run {
            setText(replaceText)
            addTextChangedListener { text ->
                if (!text.isNullOrEmpty()) {
                    replaceText = text.toString()
                }
            }
        }
        binding.btnPrevious.setOnClickListener {
            if (editorSearcher.hasQuery()) {
                editorSearcher.gotoPrevious()
            }
        }
        binding.btnNext.setOnClickListener {
            if (editorSearcher.hasQuery()) {
                editorSearcher.gotoNext()
            }
        }
        binding.btnReplace.setOnClickListener {
            if (binding.replaceGroup.isGone) {
                binding.replaceGroup.visibility = View.VISIBLE
                binding.btnReplaceAll.isEnabled = true
                binding.etReplace.requestFocus()
            } else {
                if (editorSearcher.hasQuery()) {
                    editorSearcher.replaceCurrentMatch(binding.etReplace.text.toString())
                }
            }
        }
        binding.btnCloseReplace.setOnClickListener {
            binding.replaceGroup.visibility = View.GONE
            binding.btnReplaceAll.isEnabled = false
            binding.etFind.requestFocus()
        }
        binding.btnReplaceAll.setOnClickListener {
            if (editorSearcher.hasQuery()) {
                editorSearcher.replaceAll(binding.etReplace.text.toString())
            }
        }
    }

    private fun searchTxt(txt: String) {
        if (txt.isNotEmpty()) {
            try {
                searchOptions?.let {
                    editorSearcher.search(txt, it)
                }
            } catch (_: java.util.regex.PatternSyntaxException) {
                // 忽略正则表达式语法错误
                editorSearcher.stopSearch()
                editor.invalidate()
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun updateSearchResults() {
        if (editorSearcher.hasQuery()) {
            val totalResults = editorSearcher.matchedPositionCount
            val currentPosition = editorSearcher.currentMatchedPositionIndex + 1
            binding.tvSearchResult.text =
                "${if (currentPosition > 0) "$currentPosition/" else ""}$totalResults"
        }
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_search -> search()
            R.id.menu_save -> save(false)
            R.id.menu_debug_source -> returnText(RESULT_ACTION_DEBUG_SOURCE)
            R.id.menu_login -> returnText(RESULT_ACTION_LOGIN_SOURCE)
            R.id.menu_format_code -> viewModel.formatCode(editor)
            R.id.menu_change_theme -> showDialogFragment(ChangeThemeDialog())
            R.id.menu_config_settings -> showDialogFragment(SettingsDialog(this, this))
            R.id.menu_auto_wrap -> {
                item.isChecked = !AppConfig.editAutoWrap
                upEdit(autoWarp = !AppConfig.editAutoWrap)
                putPrefBoolean(PreferKey.editAutoWrap, !AppConfig.editAutoWrap)
            }
            R.id.menu_log -> showDialogFragment<AppLogDialog>()
            R.id.menu_network_log -> showDialogFragment<NetworkLogDialog>()
        }
        return super.onCompatOptionsItemSelected(item)
    }

    private fun returnText(action: String) {
        returnResultAndFinish(
            text = editor.text.toString(),
            cursorPosition = editor.cursor?.left ?: 0,
            action = action,
        )
    }

    private fun returnResultAndFinish(
        text: String?,
        cursorPosition: Int,
        action: String? = null,
        textChanged: Boolean = true,
    ) {
        if (isReturningResult) return
        val sessionId = viewModel.textSessionId
        if (sessionId == null || text == null) {
            setResult(
                RESULT_OK,
                Intent().apply {
                    text?.let { putExtra("text", it) }
                    if (isSourceFieldSession) putExtra(EXTRA_TEXT_SESSION_ID, sessionId)
                    putExtra("cursorPosition", cursorPosition)
                    putExtra(EXTRA_RESULT_TEXT_CHANGED, textChanged)
                    action?.let { putExtra(EXTRA_RESULT_ACTION, it) }
                }
            )
            finishWithoutPrompt()
            return
        }

        isReturningResult = true
        lifecycleScope.launch {
            try {
                if (isSourceFieldSession) {
                    viewModel.finishSourceField(sessionId, text)
                } else {
                    withContext(Dispatchers.IO) { CodeEditSessionStore.app.write(sessionId, text) }
                }
                setResult(
                    RESULT_OK,
                    Intent().apply {
                        putExtra(EXTRA_TEXT_SESSION_ID, sessionId)
                        putExtra("cursorPosition", cursorPosition)
                        putExtra(EXTRA_RESULT_TEXT_CHANGED, textChanged)
                        action?.let { putExtra(EXTRA_RESULT_ACTION, it) }
                    }
                )
                finishWithoutPrompt()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                isReturningResult = false
                toastOnUi(error.localizedMessage)
            }
        }
    }

    private fun finishWithoutPrompt() {
        super.finish()
    }

    override fun finish() {
        save(true)
    }

    override fun onCodeEditSaveAndExit() {
        save(false)
    }

    override fun onCodeEditDiscardAndExit() {
        finishWithoutPrompt()
    }

    override fun helpActions(): List<SelectItem<String>> {
        return arrayListOf(
            SelectItem("书源教程", "ruleHelp"),
            SelectItem("订阅源教程", "rssRuleHelp"),
            SelectItem("js教程", "jsHelp"),
            SelectItem("正则教程", "regexHelp")
        )
    }

    override fun onHelpActionSelect(action: String) {
        when (action) {
            "ruleHelp" -> showHelp("ruleHelp")
            "rssRuleHelp" -> showHelp("rssRuleHelp")
            "jsHelp" -> showHelp("jsHelp")
            "regexHelp" -> showHelp("regexHelp")
        }
    }

    override fun sendText(text: String) {
        val view = window.decorView.findFocus()
        if (view is TextInputEditText) {
            var start = view.selectionStart
            var end = view.selectionEnd
            if (start > end) {
                val temp = start
                start = end
                end = temp
            }
            if (text.isNotEmpty()) {
                val edit = view.editableText//获取EditText的文字
                if (start < 0 || start >= edit.length) {
                    edit.append(text)
                } else {
                    edit.replace(start, end, text)//光标所在位置插入文字
                }
            }
        }
        else {
            editor.insertText(text, text.length)
        }
    }

    @RequiresApi(Build.VERSION_CODES.M)
    override fun onUndoClicked() {
        editor.undo()
    }

    @RequiresApi(Build.VERSION_CODES.M)
    override fun onRedoClicked() {
        editor.redo()
    }
}
