package io.legado.app.ui.book.read

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.net.Uri
import android.provider.Settings
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
import android.view.animation.Animation
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.allViews
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.databinding.ViewReadMenuBinding
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadPageEffect
import io.legado.app.help.config.ReadBottomTool
import io.legado.app.help.config.ReadBottomToolbarSettings
import io.legado.app.help.config.ReadFloatingTool
import io.legado.app.help.config.ReadFloatingToolSettings
import io.legado.app.help.source.getSourceType
import io.legado.app.model.ReadBook
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.SourceCallBack
import io.legado.app.ui.book.read.config.showReadConfirmDialog
import io.legado.app.ui.book.read.config.applyReadChineseConverter
import io.legado.app.ui.browser.WebViewActivity
import io.legado.app.ui.design.components.compose.NgGlassSurface
import io.legado.app.ui.design.components.compose.NgGlassStyle
import io.legado.app.ui.design.components.compose.NgMaterialRole
import io.legado.app.ui.design.components.compose.resolveNgFloatingGlassStyle
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgThemeSnapshot
import io.legado.app.ui.widget.NgActionPopup
import io.legado.app.ui.widget.NgActionPopupItem
import io.legado.app.ui.widget.NgIconActionPopup
import io.legado.app.ui.widget.seekbar.SeekBarChangeListener
import io.legado.app.utils.activity
import io.legado.app.utils.applyNavigationBarPadding
import io.legado.app.utils.applyTint
import io.legado.app.utils.dpToPx
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.gone
import io.legado.app.utils.invisible
import io.legado.app.utils.loadAnimation
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.startActivity
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import io.legado.app.utils.statusBarHeight
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.visible
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import splitties.views.onClick
import io.legado.app.constant.BookType
import io.legado.app.utils.buildMainHandler

/**
 * 阅读界面菜单
 */
class ReadMenu @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {
    var canShowMenu: Boolean = false
    private val callBack: CallBack get() = activity as CallBack
    private val scrollPreview get() = (activity as? ReadBookActivity)?.pageFactory?.scrollPreview
    private val binding = ViewReadMenuBinding.inflate(LayoutInflater.from(context), this, true)
    private var bottomToolRows = emptyList<List<ReadBottomTool>>()
    private var confirmSkipToChapter: Boolean = false
    private var isMenuOutAnimating = false
    private var floatingMenuTopInset: Int? = null
    private var floatingToolExpansion by mutableStateOf<ReadFloatingToolExpansion?>(null)
    private var floatingTools by mutableStateOf(ReadFloatingToolSettings.visibleTools())
    private var floatingToolMaxCapacity by mutableIntStateOf(1)
    private var floatingAutoPage by mutableStateOf(false)
    private var floatingPageAnim by mutableIntStateOf(0)
    private var floatingPageEffect by mutableStateOf(ReadPageEffect.CURL)
    private var floatingChineseMode by mutableIntStateOf(0)
    private var floatingBrightness by mutableIntStateOf(AppConfig.readBrightness)
    private var floatingBrightnessAutomatic by mutableStateOf(true)
    private var floatingThemeMode by mutableStateOf(ReadBookConfig.currentThemeMode())
    private var floatingToolDock by mutableStateOf(
        ReadFloatingToolDock.fromStoredRight(AppConfig.brightnessVwPos)
    )
    private val menuTopIn: Animation by lazy {
        loadAnimation(context, R.anim.anim_readbook_top_in)
    }
    private val menuTopOut: Animation by lazy {
        loadAnimation(context, R.anim.anim_readbook_top_out)
    }
    private val menuBottomIn: Animation by lazy {
        loadAnimation(context, R.anim.anim_readbook_bottom_in)
    }
    private val menuBottomOut: Animation by lazy {
        loadAnimation(context, R.anim.anim_readbook_bottom_out)
    }
    private var readMenuThemeSnapshot: NgThemeSnapshot = resolveReadMenuThemeSnapshot()

    private fun resolveReadMenuThemeSnapshot(): NgThemeSnapshot =
        ReadDrawerStyle.themeSnapshot(context)

    internal fun currentThemeSnapshot(): NgThemeSnapshot = readMenuThemeSnapshot

    internal fun currentFloatingGlassStyle(): NgGlassStyle = resolveNgFloatingGlassStyle(
        snapshot = readMenuThemeSnapshot,
        transparencyPercent = ReadFloatingAppearanceState.transparencyPercent,
        primaryStrengthPercent = ReadFloatingAppearanceState.primaryStrengthPercent,
        colorStyle = ReadFloatingAppearanceState.colorStyle,
    )

    private val textColor: Int get() = readMenuThemeSnapshot.colors.onSurface

    private var onMenuOutEnd: (() -> Unit)? = null
    private val showFloatingTools
        get() = context.getPrefBoolean(
            PreferKey.showBrightnessView,
            true
        )
    private val menuInListener = object : Animation.AnimationListener {
        override fun onAnimationStart(animation: Animation) {
            binding.tvCustomBtn.isGone = ReadBook.isLocalBook ||
                    ReadBook.bookSource?.customButton != true
            callBack.upSystemUiVisibility()
            upFloatingToolVisibility()
        }

        @SuppressLint("RtlHardcoded")
        override fun onAnimationEnd(animation: Animation) {
            binding.vwMenuBg.setOnClickListener { runMenuOut() }
            callBack.upSystemUiVisibility()
        }

        override fun onAnimationRepeat(animation: Animation) = Unit
    }
    private val menuOutListener = object : Animation.AnimationListener {
        override fun onAnimationStart(animation: Animation) {
            isMenuOutAnimating = true
            binding.vwMenuBg.setOnClickListener(null)
        }

        override fun onAnimationEnd(animation: Animation) {
            this@ReadMenu.invisible()
            binding.titleBarContainer.invisible()
            binding.bottomMenu.invisible()
            canShowMenu = false
            isMenuOutAnimating = false
            onMenuOutEnd?.invoke()
            callBack.upSystemUiVisibility()
        }

        override fun onAnimationRepeat(animation: Animation) = Unit
    }

    init {
        initGlassSurfaces()
        initFloatingToolRail()
        initFloatingMenuInsets()
        initTopBarLayout()
        initFloatingToolCapacityTracking()
        initView()
        upBrightnessState()
        bindEvent()
    }

    private fun initTopBarLayout() = binding.titleBar.run {
        val toolbarView = toolbar
        removeView(toolbarView)
        binding.topActionToolbarHost.addView(
            toolbarView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        toolbarView.navigationIcon = null
        toolbarView.background = null
        toolbarView.backgroundTintList = null
        toolbarView.minimumHeight = 0
        toolbarView.setContentInsetsRelative(0, 0)
        toolbarView.setPadding(0, 0, 0, 0)
    }

    private fun initView() = binding.run {
        upChapterProgressVisibility()
        refreshBottomToolbar()
        initAnimation()
        seekReadPage.applyTint(
            color = readMenuThemeSnapshot.colors.primary,
            isDark = readMenuThemeSnapshot.isDark
        )
        tvCustomBtn.setColorFilter(readMenuThemeSnapshot.colors.primary)
        titleBar.setTextColor(textColor)
        titleBar.setColorFilter(textColor)
        tvChapterName.setTextColor(readMenuThemeSnapshot.colors.onSurfaceVariant)
        tvChapterUrl.setTextColor(readMenuThemeSnapshot.colors.onSurfaceVariant)
        tvBookTitle.setTextColor(textColor)
        updateSourceStateStyle()
        ivHeaderBack.setColorFilter(textColor)
        ivHeaderRefresh.setColorFilter(textColor)
        ivHeaderChangeSource.setColorFilter(textColor)
        ivHeaderDownload.setColorFilter(textColor)
        updateHeaderActionMode()
        if (AppConfig.isEInkMode) {
            readTopGlass.gone()
            readBottomGlass.gone()
            titleBar.setBackgroundResource(R.drawable.bg_eink_border_bottom)
            llBottomBg.setBackgroundResource(R.drawable.bg_eink_border_top)
        } else {
            readTopGlass.visible()
            readBottomGlass.visible()
            // TitleBar/AppBarLayout 默认会安装主题背景。这里必须移除 Drawable 与 tint，
            // 仅设置透明颜色仍可能让顶栏比底栏多叠一层主题表面色。
            titleBar.background = null
            titleBar.backgroundTintList = null
            bookHeaderContent.background = null
            titleBar.elevation = 0f
            titleBar.translationZ = 0f
            titleBar.stateListAnimator = null
            titleBar.outlineProvider = null
            llBottomBg.setBackgroundColor(Color.TRANSPARENT)
        }
        tvPre.setTextColor(textColor)
        tvNext.setTextColor(textColor)
        applyBottomToolForeground(textColor)
        if (AppConfig.showReadTitleBarAddition) {
            titleBarAddition.visible()
        } else {
            titleBarAddition.gone()
        }
        floatingToolDock = ReadFloatingToolDock.fromStoredRight(AppConfig.brightnessVwPos)
        upFloatingToolPos()
        /**
         * 确保视图不被导航栏遮挡
         */
        applyNavigationBarPadding()
    }

    fun reset() {
        ReadFloatingAppearanceState.refreshFromConfig()
        floatingThemeMode = ReadBookConfig.currentThemeMode()
        readMenuThemeSnapshot = resolveReadMenuThemeSnapshot()
        initGlassSurfaces()
        initFloatingToolRail()
        initView()
    }

    fun refreshMenuColorFilter() {
        binding.tvBookTitle.setTextColor(textColor)
        binding.ivHeaderBack.setColorFilter(textColor)
        binding.ivHeaderRefresh.setColorFilter(textColor)
        binding.ivHeaderChangeSource.setColorFilter(textColor)
        binding.ivHeaderDownload.setColorFilter(textColor)
        updateSourceStateStyle()
        binding.titleBar.setColorFilter(textColor)
        binding.titleBar.toolbar.post {
            // overflow 图标由 Toolbar 在菜单创建后的布局阶段补建，立即着色时可能仍为空。
            // 下一帧再次应用阅读局部颜色，避免从主界面直接进入夜间阅读时沿用黑色图标。
            binding.titleBar.setColorFilter(textColor)
        }
    }

    private fun updateHeaderActionMode() = binding.run {
        val online = !ReadBook.isLocalBook
        tvSourceName.isVisible = online
        ivHeaderRefresh.isVisible = online
        ivHeaderChangeSource.isVisible = online
        ivHeaderDownload.isVisible = online
        topActionToolbarHost.updateLayoutParams<ConstraintLayout.LayoutParams> {
            width = if (online) 48.dpToPx() else 0
            startToEnd = if (online) {
                ConstraintLayout.LayoutParams.UNSET
            } else {
                R.id.iv_header_back
            }
            startToStart = ConstraintLayout.LayoutParams.UNSET
            marginStart = 0
        }
    }

    private fun initGlassSurfaces() = binding.run {
        val snapshot = readMenuThemeSnapshot
        readTopGlass.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnDetachedFromWindow
        )
        readTopGlass.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                NgGlassSurface(
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(12.dp),
                    style = readFloatingGlassStyle(),
                    role = NgMaterialRole.TOP_NAVIGATION,
                    liquidCornerRadius = 12.dp,
                ) {}
            }
        }
        readBottomGlass.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnDetachedFromWindow
        )
        readBottomGlass.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                NgGlassSurface(
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(12.dp),
                    style = readFloatingGlassStyle(),
                    role = NgMaterialRole.BOTTOM_NAVIGATION,
                    liquidCornerRadius = 12.dp,
                ) {}
            }
        }
    }

    private fun initFloatingToolRail() = binding.run {
        val snapshot = readMenuThemeSnapshot
        readFloatingTools.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnDetachedFromWindow
        )
        readFloatingTools.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                ReadFloatingToolRail(
                    dockSide = floatingToolDock,
                    tools = floatingTools,
                    expansion = floatingToolExpansion,
                    brightness = floatingBrightness,
                    brightnessAutomatic = floatingBrightnessAutomatic,
                    nightMode = ReadBookConfig.isNightTheme,
                    themeMode = floatingThemeMode,
                    autoPage = floatingAutoPage,
                    pageAnim = floatingPageAnim,
                    pageEffect = floatingPageEffect,
                    onOpenEffectSettings = {
                        floatingToolExpansion = null
                        runMenuOut { callBack.showPageTurningSettings() }
                    },
                    chineseMode = floatingChineseMode,
                    onExpansionChange = { floatingToolExpansion = it },
                    onBrightnessChange = { value ->
                        floatingBrightness = value.coerceIn(0, 255)
                        if (!floatingBrightnessAutomatic) {
                            setScreenBrightness(floatingBrightness.toFloat())
                        }
                    },
                    onBrightnessChangeFinished = {
                        AppConfig.readBrightness = floatingBrightness
                    },
                    onToggleBrightnessAutomatic = {
                        context.putPrefBoolean("brightnessAuto", !brightnessAuto())
                        upBrightnessState()
                    },
                    onSearch = {
                        floatingToolExpansion = null
                        runMenuOut { callBack.openSearchDrawer(null) }
                    },
                    onReplace = {
                        floatingToolExpansion = null
                        callBack.openReplaceRule()
                    },
                    onThemeModeSelected = { mode ->
                        if (mode != floatingThemeMode) {
                            floatingThemeMode = mode
                            if (ReadBookConfig.selectThemeMode(mode)) {
                                callBack.onReadThemeChanged()
                            }
                        }
                    },
                    onAiPurify = {
                        floatingToolExpansion = null
                        runMenuOut { callBack.onClickAiPurifyChapter() }
                    },
                    onAiCharacterCards = {
                        floatingToolExpansion = null
                        runMenuOut { callBack.onClickAiCharacterCards() }
                    },
                    onAiSettings = {
                        floatingToolExpansion = null
                        runMenuOut { callBack.showAiFeatureSettings() }
                    },
                    onReadAloud = {
                        floatingToolExpansion = null
                        runMenuOut { callBack.onClickReadAloud() }
                    },
                    onAutoPage = {
                        floatingToolExpansion = null
                        runMenuOut { callBack.autoPage() }
                    },
                    onPageAnimSelected = { pageAnim ->
                        if (pageAnim != floatingPageAnim) {
                            floatingPageAnim = pageAnim
                            callBack.onSidePageAnimSelected(pageAnim)
                        }
                    },
                    onChineseModeSelected = { mode ->
                        if (mode != floatingChineseMode) {
                            floatingChineseMode = mode
                            applyReadChineseConverter(mode)
                        }
                    },
                    onToggleDockSide = {
                        floatingToolExpansion = null
                        floatingToolDock = floatingToolDock.toggled()
                        AppConfig.brightnessVwPos = floatingToolDock.isRight
                        upFloatingToolPos()
                    }
                )
            }
        }
    }

    private fun initFloatingMenuInsets() = binding.run {
        updateFloatingMenuTopMargin()
        titleBarContainer.setOnApplyWindowInsetsListenerCompat { _, windowInsets ->
            floatingMenuTopInset = windowInsets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            ).top
            updateFloatingMenuTopMargin()
            windowInsets
        }
    }

    private fun updateFloatingMenuTopMargin(
        statusBarInset: Int = floatingMenuTopInset
            ?: if (ReadBookConfig.hideStatusBar) 0 else context.statusBarHeight
    ) {
        binding.titleBarContainer.updateLayoutParams<ConstraintLayout.LayoutParams> {
            topMargin = statusBarInset + 4.dpToPx()
        }
    }

    fun upBrightnessState() {
        floatingBrightnessAutomatic = brightnessAuto()
        floatingBrightness = AppConfig.readBrightness
        setScreenBrightness(AppConfig.readBrightness.toFloat())
    }

    fun upChapterProgressVisibility() {
        binding.setChapterProgressVisible(AppConfig.readMenuShowChapterProgress)
    }

    private fun refreshBottomToolbar() {
        val rows = ReadBottomToolbarSettings.visibleRows(
            hidden = ReadBottomToolbarSettings.hiddenTools(context),
            order = ReadBottomToolbarSettings.order(context),
        )
        if (rows == bottomToolRows) return
        bottomToolRows = rows
        binding.applyBottomToolRows(rows)
    }

    internal fun floatingToolMaxCapacity(): Int = floatingToolMaxCapacity

    private fun initFloatingToolCapacityTracking() = binding.run {
        val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (titleBarContainer.isLaidOut && bottomMenu.isLaidOut) {
                val margins = readFloatingTools.layoutParams as ConstraintLayout.LayoutParams
                val availableHeight = bottomMenu.top - titleBarContainer.bottom - margins.topMargin - margins.bottomMargin
                floatingToolMaxCapacity = floatingToolCapacity(
                    availableHeightPx = availableHeight,
                    screenHeightDp = context.resources.configuration.screenHeightDp,
                    density = context.resources.displayMetrics.density,
                )
            }
        }
        titleBarContainer.addOnLayoutChangeListener(listener)
        bottomMenu.addOnLayoutChangeListener(listener)
        vwMenuRoot.addOnLayoutChangeListener(listener)
    }

    fun upFloatingToolSettings() {
        val visible = ReadFloatingToolSettings.visibleTools()
        val expandedTool = when (floatingToolExpansion) {
            ReadFloatingToolExpansion.BRIGHTNESS -> ReadFloatingTool.BRIGHTNESS
            ReadFloatingToolExpansion.THEME -> ReadFloatingTool.THEME
            ReadFloatingToolExpansion.AI -> ReadFloatingTool.AI
            ReadFloatingToolExpansion.PAGE_ANIM -> ReadFloatingTool.PAGE_ANIM
            ReadFloatingToolExpansion.CHINESE -> ReadFloatingTool.CHINESE
            null -> null
        }
        if (expandedTool != null && expandedTool !in visible) floatingToolExpansion = null
        floatingTools = visible
    }

    fun upFloatingToolVisibility() {
        if (!showFloatingTools) {
            floatingToolExpansion = null
        }
        binding.readFloatingTools.isVisible = showFloatingTools && isVisible
    }

    /**
     * 系统亮度监听，在高阳光亮度时启用
     */
    private var contentObserver: ContentObserver? = null
    /**
     * 设置屏幕亮度
     */
    fun setScreenBrightness(value: Float) {
        activity?.run {
            fun setBrightness(value: Float) {
                val params = window.attributes
                params.screenBrightness = value
                window.attributes = params
            }
            val autoBrightness = BRIGHTNESS_OVERRIDE_NONE
            if (brightnessAuto() || value == autoBrightness) {
                setBrightness(autoBrightness)
                return
            }
            val brightness = if (value < 1f) 0.004f else value / 255f
            var isSunMax = false
            if (brightness == 1f) {
                val sysBrightness = getCurrentBrightness(context)
                if (sysBrightness == 255) {
                    isSunMax = true
                }
            }
            if (isSunMax) {
                contentObserver = object : ContentObserver(buildMainHandler()) {
                    override fun onChange(selfChange: Boolean, uri: Uri?) {
                        super.onChange(selfChange, uri)
                        if (contentObserver == null) return
                        if (uri == Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS)) {
                            val sysBrightness = getCurrentBrightness(context)
                            if (sysBrightness < 200) {
                                setBrightness(brightness)
                                contentObserver?.let {
                                    context.contentResolver.unregisterContentObserver(it)
                                }
                                contentObserver = null
                            } else if (sysBrightness < 255) {
                                setBrightness(brightness)
                            } else {
                                setBrightness(autoBrightness)
                            }
                        }
                    }
                }
                val brightnessUri = Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS)
                context.contentResolver.registerContentObserver(
                    brightnessUri,
                    false,
                    contentObserver!!
                )
                setBrightness(autoBrightness)
            } else {
                setBrightness(brightness)
            }
        }
    }

    /**
     * 获取系统亮度值
     */
    private fun getCurrentBrightness(context: Context): Int {
        return try {
            Settings.System.getInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS
            )
        } catch (_: Settings.SettingNotFoundException) {
            -1
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        contentObserver?.let {
            context.contentResolver.unregisterContentObserver(it)
            contentObserver = null
        }
    }

    fun runMenuIn(anim: Boolean = !AppConfig.isEInkMode) {
        if (scrollPreview != null) upBookView()
        upFloatingToolSettings()
        floatingPageAnim = ReadBook.pageAnim()
        floatingPageEffect = ReadBookConfig.pageEffect
        floatingChineseMode = AppConfig.chineseConverterType
        upChapterProgressVisibility()
        refreshBottomToolbar()
        updateFloatingMenuTopMargin()
        callBack.onMenuShow()
        this.visible()
        binding.titleBarContainer.visible()
        binding.bottomMenu.visible()
        if (anim) {
            binding.titleBarContainer.startAnimation(menuTopIn)
            binding.bottomMenu.startAnimation(menuBottomIn)
        } else {
            menuInListener.onAnimationStart(menuBottomIn)
            menuInListener.onAnimationEnd(menuBottomIn)
        }
    }

    fun runMenuOut(anim: Boolean = !AppConfig.isEInkMode, onMenuOutEnd: (() -> Unit)? = null) {
        if (isMenuOutAnimating) {
            return
        }
        floatingToolExpansion = null
        callBack.onMenuHide()
        this.onMenuOutEnd = onMenuOutEnd
        if (this.isVisible) {
            if (anim) {
                binding.titleBarContainer.startAnimation(menuTopOut)
                binding.bottomMenu.startAnimation(menuBottomOut)
            } else {
                menuOutListener.onAnimationStart(menuBottomOut)
                menuOutListener.onAnimationEnd(menuBottomOut)
            }
        }
    }

    private fun brightnessAuto(): Boolean {
        return context.getPrefBoolean("brightnessAuto", true)
    }

    private fun openChapterInExternalBrowser(chapterUrl: String) {
        val options = AnalyzeUrl.paramPattern.matcher(chapterUrl)
        val url = (if (options.find()) chapterUrl.take(options.start()) else chapterUrl).trim()
        val uri = Uri.parse(url).normalizeScheme()
        if (uri.host.isNullOrBlank() || url.toHttpUrlOrNull() == null) {
            context.toastOnUi(R.string.read_chapter_external_unsupported)
            return
        }

        val intent = Intent(Intent.ACTION_VIEW, uri)
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            context.toastOnUi(R.string.read_chapter_external_unsupported)
        } catch (_: SecurityException) {
            context.toastOnUi(R.string.read_chapter_external_unsupported)
        }
    }

    private fun bindEvent() = binding.run {
        vwMenuBg.setOnClickListener { runMenuOut() }
        tvBookTitle.setOnClickListener {
            callBack.openBookInfoActivity()
        }
        ivHeaderBack.setOnClickListener {
            (activity as? ReadBookActivity)?.onHomeNavigationSelected()
        }
        fun currentChapterUrl(): String? {
            if (ReadBook.isLocalBook) return null
            val url = tvChapterUrl.tag as? String ?: tvChapterUrl.text.toString()
            return url.takeIf { it.isNotBlank() }
        }
        val chapterViewClickListener = OnClickListener {
            val chapterUrl = currentChapterUrl() ?: return@OnClickListener
            val bookSource = ReadBook.bookSource
            context.startActivity<WebViewActivity> {
                putExtra("title", tvChapterName.text)
                putExtra("url", chapterUrl)
                putExtra("sourceOrigin", bookSource?.bookSourceUrl)
                putExtra("sourceName", bookSource?.bookSourceName)
                putExtra("sourceType", bookSource?.getSourceType())
            }
        }
        val chapterViewLongClickListener = OnLongClickListener {
            val chapterUrl = currentChapterUrl() ?: return@OnLongClickListener true
            showReadConfirmDialog(
                context = context,
                title = context.getString(R.string.open_fun),
                message = context.getString(R.string.use_browser_open),
                confirmLabel = context.getString(R.string.yes),
                cancelLabel = context.getString(R.string.no),
                onConfirm = { openChapterInExternalBrowser(chapterUrl) },
            )
            true
        }
        tvChapterName.setOnClickListener(chapterViewClickListener)
        tvChapterName.setOnLongClickListener(chapterViewLongClickListener)
        tvChapterUrl.setOnClickListener(chapterViewClickListener)
        tvChapterUrl.setOnLongClickListener(chapterViewLongClickListener)
        ivHeaderRefresh.setOnClickListener {
            callBack.onHeaderRefresh()
        }
        ivHeaderRefresh.setOnLongClickListener {
            callBack.showReadRefreshMenu(it)
            true
        }
        ivHeaderChangeSource.setOnClickListener {
            callBack.onHeaderChangeSource()
        }
        ivHeaderChangeSource.setOnLongClickListener {
            callBack.showReadChangeSourceMenu(it)
            true
        }
        ivHeaderDownload.setOnClickListener {
            callBack.onHeaderDownload()
        }
        tvSourceName.setOnClickListener {
            showSourceActionPopup(it)
        }
        tvCustomBtn.setOnClickListener {
            val book = ReadBook.book ?: return@setOnClickListener
            val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
            activity?.let { activity ->
                SourceCallBack.callBackBtn(
                    activity,
                    SourceCallBack.CLICK_CUSTOM_BUTTON,
                    ReadBook.bookSource,
                    book,
                    chapter,
                    BookType.text
                )
            }
        }
        tvCustomBtn.setOnLongClickListener {
            val book = ReadBook.book ?: return@setOnLongClickListener true
            val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
            activity?.let { activity ->
                SourceCallBack.callBackBtn(
                    activity,
                    SourceCallBack.LONG_CLICK_CUSTOM_BUTTON,
                    ReadBook.bookSource,
                    book,
                    chapter,
                    BookType.text
                )
            }
            true
        }
        //阅读进度
        seekReadPage.setOnSeekBarChangeListener(object : SeekBarChangeListener {

            override fun onStartTrackingTouch(seekBar: SeekBar) {
                binding.vwMenuBg.setOnClickListener(null)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                binding.vwMenuBg.setOnClickListener { runMenuOut() }
                when (AppConfig.progressBarBehavior) {
                    "page" -> {
                        val chapter = scrollPreview?.currentChapter
                        if (chapter != null && chapter.position != ReadBook.durChapterIndex) {
                            ReadBook.openChapter(chapter.position, chapter.getReadLength(seekBar.progress))
                        } else ReadBook.skipToPage(seekBar.progress)
                    }
                    "chapter" -> {
                        if (confirmSkipToChapter) {
                            callBack.skipToChapter(seekBar.progress)
                        } else {
                            showReadConfirmDialog(
                                context = context,
                                title = "章节跳转确认",
                                message = "确定要跳转章节吗？",
                                confirmLabel = context.getString(R.string.yes),
                                cancelLabel = context.getString(R.string.no),
                                onConfirm = {
                                    confirmSkipToChapter = true
                                    callBack.skipToChapter(seekBar.progress)
                                },
                                onCancel = {
                                    upSeekBar()
                                },
                                onOutsideDismiss = {
                                    upSeekBar()
                                },
                            )
                        }
                    }
                }
            }

        })

        //上一章
        tvPre.setOnClickListener {
            scrollPreview?.openAdjacentChapter(-1) ?: ReadBook.moveToPrevChapter(upContent = true, toLast = false)
        }

        //下一章
        tvNext.setOnClickListener {
            scrollPreview?.openAdjacentChapter(1) ?: ReadBook.moveToNextChapter(true)
        }

        //目录
        llCatalog.setOnClickListener {
            runMenuOut {
                callBack.openChapterList()
            }
        }

        //朗读
        llReadAloud.setOnClickListener {
            runMenuOut {
                callBack.onClickReadAloud()
            }
        }
        //界面
        llFont.setOnClickListener {
            runMenuOut {
                callBack.showReadStyle()
            }
        }

        //设置
        llSetting.setOnClickListener {
            runMenuOut {
                callBack.showMoreSetting()
            }
        }

        //翻页
        llPageTurning.setOnClickListener {
            runMenuOut {
                callBack.showPageTurningSettings()
            }
        }
        llAutoPage.setOnClickListener {
            runMenuOut { callBack.autoPage() }
        }
        llReadCharacters.setOnClickListener {
            runMenuOut { callBack.showCharacterSettings() }
        }
        llReadAi.setOnClickListener {
            runMenuOut { callBack.showAiFeatureSettings() }
        }
        llContent.setOnClickListener {
            runMenuOut { callBack.showContentSettings() }
        }
        llFloating.setOnClickListener {
            runMenuOut { callBack.showFloatingSettings() }
        }
    }

    private fun initAnimation() {
        menuTopIn.setAnimationListener(menuInListener)
        menuTopOut.setAnimationListener(menuOutListener)
    }

    fun upBookView() {
        binding.titleBar.title = null
        updateHeaderActionMode()
        binding.tvBookTitle.text = ReadBook.book?.name.orEmpty()
        val sourceName = ReadBook.bookSource?.bookSourceName
            ?: ReadBook.book?.originName
            ?: context.getString(R.string.book_source)
        binding.tvSourceName.text = sourceName
        updateSourceStateStyle()
        val preview = scrollPreview
        (preview?.currentChapter ?: ReadBook.curTextChapter)?.let {
            binding.tvChapterName.text = it.title
            binding.tvChapterName.visible()
            if (!ReadBook.isLocalBook) {
                binding.tvChapterUrl.tag = it.chapter.getAbsoluteURL()
                binding.tvChapterUrl.text = null
                binding.tvChapterUrl.gone()
            } else {
                binding.tvChapterUrl.tag = null
                binding.tvChapterUrl.gone()
            }
            upSeekBar()
            val index = preview?.currentChapter?.position ?: ReadBook.durChapterIndex
            binding.tvPre.isEnabled = index != 0
            binding.tvNext.isEnabled = index != ReadBook.simulatedChapterSize - 1
        } ?: let {
            binding.tvChapterName.gone()
            binding.tvChapterUrl.tag = null
            binding.tvChapterUrl.gone()
        }
    }

    fun upSeekBar() {
        val preview = scrollPreview
        binding.seekReadPage.apply {
            when (AppConfig.progressBarBehavior) {
                "page" -> {
                    (preview?.currentChapter ?: ReadBook.curTextChapter)?.let {
                        max = it.pageSize.minus(1)
                        progress = preview?.pageIndex ?: ReadBook.durPageIndex
                    }
                }

                "chapter" -> {
                    max = ReadBook.simulatedChapterSize - 1
                    progress = preview?.currentChapter?.position ?: ReadBook.durChapterIndex
                }
            }
        }
    }

    fun setSeekPage(seek: Int) {
        binding.seekReadPage.progress = seek
    }

    fun setAutoPage(autoPage: Boolean) {
        floatingAutoPage = autoPage
        binding.ivAutoPage.setImageResource(
            if (autoPage) R.drawable.ic_auto_page_stop else R.drawable.ic_auto_page
        )
        val description = context.getString(
            if (autoPage) R.string.auto_next_page_stop else R.string.auto_next_page
        )
        binding.llAutoPage.contentDescription = description
        binding.ivAutoPage.contentDescription = description
    }

    private fun upFloatingToolPos() {
        binding.readFloatingTools.updateLayoutParams<ConstraintLayout.LayoutParams> {
            startToStart = ConstraintLayout.LayoutParams.UNSET
            startToEnd = ConstraintLayout.LayoutParams.UNSET
            endToStart = ConstraintLayout.LayoutParams.UNSET
            endToEnd = ConstraintLayout.LayoutParams.UNSET
            if (floatingToolDock.isRight) {
                leftToLeft = ConstraintLayout.LayoutParams.UNSET
                rightToRight = ConstraintLayout.LayoutParams.PARENT_ID
            } else {
                leftToLeft = ConstraintLayout.LayoutParams.PARENT_ID
                rightToRight = ConstraintLayout.LayoutParams.UNSET
            }
        }
    }

    private fun showSourceActionPopup(anchor: View) {
        val source = ReadBook.bookSource
        val visibility = resolveReadSourceActionVisibility(
            loginUrl = source?.loginUrl,
            loginUi = source?.loginUi,
            chapterIsVip = ReadBook.curTextChapter?.isVip == true,
            chapterIsPay = ReadBook.curTextChapter?.isPay == true,
        )
        showSourceActionPopup(visibility.showLogin, visibility.showChapterPay, anchor)
    }

    private fun showSourceActionPopup(
        showLogin: Boolean,
        showChapterPay: Boolean,
        anchor: View
    ) {
        val sourceEnabled = ReadBook.bookSource?.enabled != false
        val items = readSourceActionItems(showLogin, sourceEnabled, showChapterPay)
        NgIconActionPopup(context, items, readMenuThemeSnapshot) {
            when (it.itemId) {
                R.id.menu_login -> callBack.showLogin()
                R.id.menu_chapter_pay -> callBack.payAction()
                R.id.menu_edit_source -> callBack.openSourceEditActivity()
                R.id.menu_disable_source -> {
                    callBack.setSourceEnabled(false)
                    updateSourceStateStyle(false)
                }

                R.id.menu_enable -> {
                    callBack.setSourceEnabled(true)
                    updateSourceStateStyle(true)
                }
            }
        }.show(anchor)
    }

    private fun updateSourceStateStyle(
        enabled: Boolean = ReadBook.bookSource?.enabled != false
    ) = binding.tvSourceName.run {
        setTextColor(
            if (enabled) readMenuThemeSnapshot.colors.secondary
            else readMenuThemeSnapshot.colors.onSurfaceVariant
        )
        paintFlags = if (enabled) {
            paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
        } else {
            paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        }
        contentDescription = if (enabled) {
            text
        } else {
            "$text, ${context.getString(R.string.disabled)}"
        }
    }

    interface CallBack {
        fun autoPage()
        fun openReplaceRule()
        fun openChapterList()
        fun openSearchDrawer(searchWord: String?)
        fun openSourceEditActivity()
        fun openBookInfoActivity()
        fun showReadStyle()
        fun showMoreSetting()
        fun showPageTurningSettings()
        fun showContentSettings()
        fun showCharacterSettings()
        fun showFloatingSettings()
        fun upSystemUiVisibility()
        fun onReadThemeChanged()
        fun onClickReadAloud()
        fun onSidePageAnimSelected(pageAnim: Int)
        fun showLogin()
        fun payAction()
        fun setSourceEnabled(enabled: Boolean)
        fun onHeaderChangeSource()
        fun onHeaderRefresh()
        fun onHeaderDownload()
        fun showReadChangeSourceMenu(anchor: View)
        fun showReadRefreshMenu(anchor: View)
        fun skipToChapter(index: Int)
        fun onMenuShow()
        fun onMenuHide()
        fun onClickAiPurifyChapter()
        fun showAiFeatureSettings()
        fun onClickAiCharacterCards()
    }

}

internal fun ViewReadMenuBinding.setChapterProgressVisible(visible: Boolean) {
    llChapterProgress.isVisible = visible
    llBottomActionsPrimary.updateLayoutParams<LinearLayout.LayoutParams> {
        topMargin = if (visible) 0 else 8.dpToPx()
    }
}

private val ViewReadMenuBinding.bottomToolButtons
    get() = ReadBottomTool.entries.associateWith { tool ->
        when (tool) {
            ReadBottomTool.CATALOG -> llCatalog
            ReadBottomTool.READ_ALOUD -> llReadAloud
            ReadBottomTool.INTERFACE -> llFont
            ReadBottomTool.MORE -> llSetting
            ReadBottomTool.PAGE_TURNING -> llPageTurning
            ReadBottomTool.SCROLL -> llAutoPage
            ReadBottomTool.CONTENT -> llContent
            ReadBottomTool.FLOATING -> llFloating
            ReadBottomTool.CHARACTERS -> llReadCharacters
            ReadBottomTool.AI -> llReadAi
        }
    }

internal fun ViewReadMenuBinding.applyBottomToolForeground(color: Int) {
    // Include detached buttons so enabling or replacing a shortcut keeps the current reader color.
    bottomToolButtons.values.forEach { button ->
        button.allViews.forEach { view ->
            when (view) {
                is ImageView -> view.setColorFilter(color, PorterDuff.Mode.SRC_IN)
                is TextView -> view.setTextColor(color)
            }
        }
    }
}

internal fun ViewReadMenuBinding.applyBottomToolRows(toolRows: List<List<ReadBottomTool>>) {
    val buttons = bottomToolButtons
    val rows = listOf(llBottomActionsPrimary, llBottomActionsSecondary)
    buttons.values.forEach { button -> (button.parent as? ViewGroup)?.removeView(button) }
    rows.forEach { it.removeAllViews() }
    val columnCount = toolRows.firstOrNull()?.size ?: 0
    toolRows.forEachIndexed { index, tools ->
        val row = rows[index]
        row.weightSum = columnCount.toFloat()
        tools.forEach { tool ->
            val button = buttons.getValue(tool)
            button.isVisible = true
            val slot = FrameLayout(row.context)
            slot.addView(
                button,
                FrameLayout.LayoutParams(
                    button.layoutParams.width,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL,
                ),
            )
            row.addView(slot, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }
    llBottomActionsSecondary.isVisible = toolRows.size > 1
}
