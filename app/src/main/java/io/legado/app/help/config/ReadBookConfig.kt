package io.legado.app.help.config

import android.content.res.Resources
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import androidx.annotation.Keep
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toColorInt
import com.google.gson.annotations.SerializedName
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.PageAnim
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.help.DefaultData
import io.legado.app.help.background.ReadingBackgroundLibrary
import io.legado.app.help.book.isImage
import io.legado.app.help.globalExecutor
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.font.FontUsageInspector
import io.legado.app.help.font.resetDeletedFont
import io.legado.app.help.resource.ResourceFiles
import io.legado.app.help.resource.ResourceProtocol
import io.legado.app.utils.BitmapUtils
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.externalCache
import io.legado.app.utils.externalFiles
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getCompatColor
import io.legado.app.utils.getFile
import io.legado.app.utils.getMeanColor
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.getPrefString
import io.legado.app.utils.hexString
import io.legado.app.utils.isNightMode
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefInt
import io.legado.app.utils.putPrefString
import io.legado.app.utils.resizeAndRecycle
import splitties.init.appCtx
import java.io.File
import java.io.OutputStream
import java.util.UUID

/**
 * 阅读界面配置
 */
internal fun resolveBundledReadBackgroundName(backgroundName: String): String = when (backgroundName) {
    "暖色渐变.png" -> "暖色渐变.webp"
    "竹影之韵.png" -> "竹影之韵.webp"
    "灰色雾霭.png" -> "灰色雾霭.webp"
    "秋山书意-日间.png" -> "秋山书意-日间.webp"
    "秋山书意-夜间.png" -> "秋山书意-夜间.webp"
    else -> backgroundName
}

internal enum class FullLineUnderlineStyle { SOLID, DASHED, WAVY }

enum class ReadThemeMode(val storageValue: String) {
    FOLLOW_SYSTEM("follow"),
    DAY("day"),
    NIGHT("night");

    companion object {
        fun fromStorage(value: String?): ReadThemeMode? =
            entries.firstOrNull { it.storageValue == value }
    }
}

internal fun resolveReadThemeNightMode(
    mode: ReadThemeMode,
    systemNightMode: Boolean,
): Boolean = when (mode) {
    ReadThemeMode.FOLLOW_SYSTEM -> systemNightMode
    ReadThemeMode.DAY -> false
    ReadThemeMode.NIGHT -> true
}

internal fun resolveReadThemeMode(
    storedMode: String?,
    legacyNightTheme: Boolean,
): ReadThemeMode = ReadThemeMode.fromStorage(storedMode)
    ?: if (legacyNightTheme) ReadThemeMode.NIGHT else ReadThemeMode.DAY

@Suppress("ConstPropertyName")
@Keep
object ReadBookConfig {
    const val configFileName = "readConfig.json"
    const val shareConfigFileName = "shareReadConfig.json"
    const val defaultAutoReadSpeed = 40
    const val defaultAutoReadPageMode = PageAnim.scrollPageAnim
    val configFilePath = FileUtils.getPath(appCtx.filesDir, configFileName)
    val shareConfigFilePath = FileUtils.getPath(appCtx.filesDir, shareConfigFileName)
    val configList: ArrayList<Config> = arrayListOf()
    lateinit var shareConfig: Config
    private val pendingBookStyles = mutableMapOf<String, BookReadStyleSnapshot>()
    private val bookStyle = BookReadStyleSession { bookUrl, snapshot ->
        synchronized(this) {
            val alreadyScheduled = pendingBookStyles.containsKey(bookUrl)
            pendingBookStyles[bookUrl] = snapshot
            if (!alreadyScheduled) globalExecutor.execute {
                synchronized(this) {
                    pendingBookStyles.remove(bookUrl)?.let { latest ->
                        runCatching { appDb.bookDao.saveIndependentReadStyle(bookUrl, latest.active, latest.saved) }
                            .onFailure { AppLog.put("保存本书预设失败", it) }
                    }
                }
            }
        }
    }
    val onlyThisBook: Boolean get() = bookStyle.config != null
    val canUseBookStyle: Boolean get() = bookStyle.isBound
    val floatingColorManagedGlobally: Boolean get() = !onlyThisBook && readFloatingFollowAppGlobally

    fun bindBook(book: Book): Boolean = synchronized(this) {
        pendingBookStyles[book.bookUrl]?.let { pending ->
            book.config.independentReadStyle = pending.active
            book.config.savedIndependentReadStyle = pending.saved
        }
        bookStyle.bind(book)
    }

    fun saveBookStyle(book: Book) = bookStyle.saveFor(book)

    internal fun pendingBookStyleConfigs(): List<Config> {
        val pending = synchronized(this) { pendingBookStyles.values.toList() }
        return pending.flatMap { snapshot ->
            listOfNotNull(BookReadStyleSession.decode(snapshot.active), BookReadStyleSession.decode(snapshot.saved))
        } + listOfNotNull(bookStyle.savedConfig())
    }

    fun setOnlyThisBook(enabled: Boolean) {
        if (enabled == onlyThisBook || !canUseBookStyle) return
        if (enabled) {
            save()
            if (!bookStyle.restoreSaved()) {
                val copy = durConfig.copyForBook(config)
                bookStyle.use(copy)
            }
        } else {
            bookStyle.followGlobal()
        }
    }

    fun createStyle(style: Config): Int {
        if (onlyThisBook) {
            bookStyle.use(style)
            return -1
        }
        configList.add(style)
        return configList.lastIndex
    }

    var durConfig
        get() = bookStyle.config ?: getConfig(styleSelect)
        set(value) {
            if (onlyThisBook) {
                bookStyle.use(value)
                return
            }
            configList[styleSelect] = value
            if (shareLayout) {
                shareConfig = value
            }
        }

    var isComic: Boolean = false
    var bg: Drawable? = null
    var bgMeanColor: Int = 0
    val textColor: Int get() = durConfig.curTextColor()
    val textAccentColor: Int get() = durConfig.curTextAccentColor()
    val resolvedTitleColor: Int get() = config.curTitleColor()
    val textShadowColor: Int get() = config.curShadowColor()
    val tipHeaderColor: Int get() = config.curTipHeaderColor()
    val tipFooterColor: Int get() = config.curTipFooterColor()
    val resolvedUnderlineColor: Int get() = config.curUnderlineColor()
    var isNineBgImg = false

    init {
        val hasStoredReadConfig = File(configFilePath).isFile
        initConfigs()
        initShareConfig()
        val legacyRuleGroups = configList.map { it.highlightRules } +
            listOf(shareConfig.highlightRules)
        ReadHighlightRuleStore.initialize(
            legacyRuleGroups = legacyRuleGroups,
            preferredIndex = if (appCtx.getPrefBoolean(PreferKey.shareLayout, false)) {
                legacyRuleGroups.lastIndex
            } else {
                appCtx.getPrefInt(PreferKey.readStyleSelect)
            },
            defaultRules = DefaultData.readHighlightRules,
            useDefaultsWhenLegacyEmpty = !hasStoredReadConfig,
        )
        if (clearEmbeddedHighlightRules()) save()
    }

    @Synchronized
    fun getConfig(index: Int): Config {
        if (configList.isEmpty()) {
            resetAll()
        }
        return configList.getOrNull(index) ?: configList[0]
    }

    fun initConfigs() {
        val configFile = File(configFilePath)
        var configs: List<Config>? = null
        if (configFile.exists()) {
            try {
                val json = configFile.readText()
                configs = GSON.fromJsonArray<Config>(json).getOrThrow()
            } catch (e: Exception) {
                AppLog.put("读取排版配置文件出错", e)
            }
        }
        (configs ?: DefaultData.readConfigs).let { source ->
            configList.clear()
            source.mapTo(configList) { it.detachedCopy() }
        }
    }

    fun initShareConfig() {
        val configFile = File(shareConfigFilePath)
        var c: Config? = null
        if (configFile.exists()) {
            try {
                val json = configFile.readText()
                c = GSON.fromJsonObject<Config>(json).getOrThrow()
            } catch (e: Exception) {
                e.printOnDebug()
            }
        }
        shareConfig = c?.detachedCopy() ?: configList.lastOrNull()?.detachedCopy() ?: Config()
    }

    fun upBg(width: Int, height: Int) {
        val drawable = durConfig.curBgDrawable(width, height)
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            bgMeanColor = drawable.bitmap.getMeanColor()
        } else if (drawable is ColorDrawable) {
            bgMeanColor = drawable.color
        }
        val tmp = bg
        bg = drawable
        if (tmp is BitmapDrawable) { //太快执行，可能还正在被使用，延时防崩溃
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                tmp.bitmap?.recycle()
            }
        }
    }

    fun save() {
        if (onlyThisBook) {
            bookStyle.save()
            return
        }
        Coroutine.async {
            synchronized(this) {
                GSON.toJson(configList).let {
                    FileUtils.delete(configFilePath)
                    FileUtils.createFileIfNotExist(configFilePath).writeText(it)
                }
                GSON.toJson(shareConfig).let {
                    FileUtils.delete(shareConfigFilePath)
                    FileUtils.createFileIfNotExist(shareConfigFilePath).writeText(it)
                }
            }
        }
    }

    internal fun resetDeletedFont(matches: (String?) -> Boolean): Boolean = synchronized(this) {
        val presetsFile = File(configFilePath)
        val shareFile = File(shareConfigFilePath)
        if (presetsFile.isFile) {
            val presets = FontUsageInspector.decodePresets(presetsFile.readText())
            if (presets.count { it.resetDeletedFont(matches) } > 0) ResourceFiles.writeJson(presetsFile, presets)
        }
        if (shareFile.isFile) {
            val shared = FontUsageInspector.decodePreset(shareFile.readText())
            if (shared.resetDeletedFont(matches)) ResourceFiles.writeJson(shareFile, shared)
        }
        fun switchedStyle(serialized: String?): String? {
            val preset = BookReadStyleSession.decode(serialized) ?: return null
            return if (preset.resetDeletedFont(matches)) GSON.toJson(preset) else null
        }
        appDb.runInTransaction {
            appDb.bookDao.all.forEach { book ->
                val config = book.readConfig ?: return@forEach
                val active = switchedStyle(config.independentReadStyle)
                val saved = switchedStyle(config.savedIndependentReadStyle)
                if (active != null || saved != null) {
                    appDb.bookDao.saveIndependentReadStyle(
                        book.bookUrl, active ?: config.independentReadStyle, saved ?: config.savedIndependentReadStyle,
                    )
                }
            }
        }
        pendingBookStyles.replaceAll { _, snapshot ->
            snapshot.copy(
                active = switchedStyle(snapshot.active) ?: snapshot.active,
                saved = switchedStyle(snapshot.saved) ?: snapshot.saved,
            )
        }
        bookStyle.updateSaved { switchedStyle(it) }
        var activeChanged = (configList.toList() + shareConfig).count { it.resetDeletedFont(matches) } > 0
        if (bookStyle.config?.resetDeletedFont(matches) == true) {
            bookStyle.save()
            activeChanged = true
        }
        activeChanged
    }

    fun getAllPicBgStr(): ArrayList<String> {
        val list = arrayListOf<String>()
        (configList + listOfNotNull(bookStyle.config)).forEach {
            if (it.bgType == 2) {
                list.add(it.bgStr)
            }
            if (it.bgTypeNight == 2) {
                list.add(it.bgStrNight)
            }
            if (it.bgTypeEInk == 2) {
                list.add(it.bgStrEInk)
            }
        }
        return list
    }

    fun deleteDur(): Boolean = deleteStyle(styleSelect)

    fun deleteStyle(index: Int): Boolean {
        if (onlyThisBook) {
            if (index != -1) return false
            setOnlyThisBook(false)
            return true
        }
        if (configList.size <= 1 || index !in configList.indices) return false
        configList.removeAt(index)
        fun adjusted(selected: Int): Int = when {
            selected == index -> 0
            selected > index -> selected - 1
            else -> selected
        }.coerceIn(configList.indices)
        readStyleSelect = adjusted(readStyleSelect)
        comicStyleSelect = adjusted(comicStyleSelect)
        return true
    }

    fun clearBgAndCache() {
        // 图片库由用户管理，未被当前预设引用的背景也不是临时缓存。
        FileUtils.delete(appCtx.externalCache.getFile("readConfig"))
        val configZipPath = FileUtils.getPath(appCtx.externalCache, "readConfig.zip")
        FileUtils.delete(configZipPath)
    }

    fun hasDefaultForCurrent(): Boolean = hasDefaultForPreset(styleSelect)

    internal fun hasDefaultForPreset(index: Int): Boolean = when {
        onlyThisBook && index == -1 -> defaultConfig(durConfig.name) != null
        onlyThisBook -> false
        else -> configList.getOrNull(index)?.let { defaultConfig(it.name) != null } ?: false
    }

    fun restoreCurrentDefault(): Boolean = restorePresetDefault(styleSelect)

    internal fun restorePresetDefault(index: Int): Boolean {
        if (onlyThisBook) {
            if (index != -1) return false
            val default = defaultConfig(durConfig.name) ?: return false
            bookStyle.use(default)
            return true
        }
        if (index !in configList.indices) return false
        val default = defaultConfig(configList[index].name) ?: return false
        configList[index] = default.detachedCopy().apply { highlightRules.clear() }
        save()
        return true
    }

    fun restoreAllDefaults(): Boolean {
        if (onlyThisBook) return false
        val defaults = DefaultData.readConfigs.map {
            it.detachedCopy().apply { highlightRules.clear() }
        }
        if (defaults.isEmpty()) return false
        configList.clear()
        configList.addAll(defaults)
        readStyleSelect = 0
        comicStyleSelect = 0
        shareConfig = defaults.last().detachedCopy()
        save()
        return true
    }

    private fun defaultConfig(name: String): Config? {
        val defaultName = when (name) {
            "预设1" -> "经典纯白"
            "预设2" -> "暖纸书香"
            else -> name
        }
        return DefaultData.readConfigs.firstOrNull { it.name == defaultName }
    }

    private fun Config.detachedCopy(): Config = copy(
        bgStr = if (bgType == 1) resolveBundledReadBackgroundName(bgStr) else bgStr,
        bgStrNight = if (bgTypeNight == 1) {
            resolveBundledReadBackgroundName(bgStrNight)
        } else {
            bgStrNight
        },
        bgStrEInk = if (bgTypeEInk == 1) {
            resolveBundledReadBackgroundName(bgStrEInk)
        } else {
            bgStrEInk
        },
        highlightRules = ArrayList(highlightRules.map { it.copy() }),
        linkedHighlightRuleIds = linkedHighlightRuleIds?.toList(),
        ngUnknownFields = ngUnknownFields.toMap(),
    )

    private fun clearEmbeddedHighlightRules(): Boolean {
        var changed = false
        (configList + shareConfig).forEach { config ->
            if (config.highlightRules.isNotEmpty()) {
                config.highlightRules.clear()
                changed = true
            }
        }
        return changed
    }

    internal fun migrateRestoredEmbeddedHighlightRules() {
        val migrated = migrateLegacyReadHighlightRules(
            ruleGroups = configList.map { it.highlightRules } + listOf(shareConfig.highlightRules),
            preferredIndex = readStyleSelect,
        )
        ReadHighlightRuleStore.replace(migrated)
        if (clearEmbeddedHighlightRules()) save()
    }

    private fun resetAll() {
        restoreAllDefaults()
    }

    //配置写入读取
    var readBodyToLh = appCtx.getPrefBoolean(PreferKey.readBodyToLh, true)
    var autoReadSpeed = appCtx.getPrefInt(PreferKey.autoReadSpeed, defaultAutoReadSpeed)
        set(value) {
            field = value
            appCtx.putPrefInt(PreferKey.autoReadSpeed, value)
        }
    var autoReadPageMode = normalizeAutoReadPageMode(
        appCtx.getPrefInt(PreferKey.autoReadPageMode, defaultAutoReadPageMode)
    )
        set(value) {
            field = normalizeAutoReadPageMode(value)
            appCtx.putPrefInt(PreferKey.autoReadPageMode, field)
        }
    var styleSelect: Int
        get() = if (onlyThisBook) -1 else if (isComic) comicStyleSelect else readStyleSelect
        set(value) {
            if (onlyThisBook) {
                configList.getOrNull(value)?.let(bookStyle::use)
                return
            }
            if (isComic) {
                comicStyleSelect = value
            } else {
                readStyleSelect = value
            }
        }
    var readStyleSelect = appCtx.getPrefInt(PreferKey.readStyleSelect)
        set(value) {
            field = value
            if (appCtx.getPrefInt(PreferKey.readStyleSelect) != value) {
                appCtx.putPrefInt(PreferKey.readStyleSelect, value)
            }
        }
    var comicStyleSelect = appCtx.getPrefInt(PreferKey.comicStyleSelect, readStyleSelect)
        set(value) {
            field = value
            if (appCtx.getPrefInt(PreferKey.comicStyleSelect) != value) {
                appCtx.putPrefInt(PreferKey.comicStyleSelect, value)
            }
        }
    /** Kept only for older backup readers; every preset now owns its own layout. */
    var shareLayout: Boolean
        get() = false
        set(value) {
            // Do not restore the removed shared-layout behavior from an older backup.
        }

    var readFloatingFollowAppGlobally = appCtx.getPrefBoolean(
        PreferKey.readFloatingFollowAppGlobally,
        false,
    )
        set(value) {
            field = value
            if (appCtx.getPrefBoolean(PreferKey.readFloatingFollowAppGlobally, false) != value) {
                appCtx.putPrefBoolean(PreferKey.readFloatingFollowAppGlobally, value)
            }
        }

    var readFloatingGlobalColorStyle = ReadFloatingColorStyle.fromStorage(
        appCtx.getPrefString(PreferKey.readFloatingGlobalColorStyle)
    )
        set(value) {
            field = value
            if (appCtx.getPrefString(PreferKey.readFloatingGlobalColorStyle) != value.storageValue) {
                appCtx.putPrefString(PreferKey.readFloatingGlobalColorStyle, value.storageValue)
            }
        }

    var readFloatingLiquidGlassEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readFloatingLiquidGlass, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.readFloatingLiquidGlass, value)

    fun reloadGlobalReadFloatingColorPreferences() {
        readFloatingFollowAppGlobally = appCtx.getPrefBoolean(
            PreferKey.readFloatingFollowAppGlobally,
            false,
        )
        readFloatingGlobalColorStyle = ReadFloatingColorStyle.fromStorage(
            appCtx.getPrefString(PreferKey.readFloatingGlobalColorStyle)
        )
    }

    private fun normalizeAutoReadPageMode(value: Int): Int = when (value) {
        PageAnim.coverPageAnim -> PageAnim.coverPageAnim
        else -> PageAnim.scrollPageAnim
    }
    var isNightTheme = appCtx.getPrefBoolean(PreferKey.readNightTheme, false)
        set(value) {
            field = value
            if (appCtx.getPrefBoolean(PreferKey.readNightTheme, false) != value) {
                appCtx.putPrefBoolean(PreferKey.readNightTheme, value)
            }
        }

    fun currentThemeMode(): ReadThemeMode = resolveReadThemeMode(
        storedMode = appCtx.getPrefString(PreferKey.readThemeMode),
        legacyNightTheme = isNightTheme,
    )

    fun selectThemeMode(
        mode: ReadThemeMode,
        systemNightMode: Boolean = Resources.getSystem().configuration.isNightMode,
    ): Boolean {
        appCtx.putPrefString(PreferKey.readThemeMode, mode.storageValue)
        return updateEffectiveNightTheme(resolveReadThemeNightMode(mode, systemNightMode))
    }

    fun syncFollowSystemTheme(
        systemNightMode: Boolean = Resources.getSystem().configuration.isNightMode,
    ): Boolean {
        if (currentThemeMode() != ReadThemeMode.FOLLOW_SYSTEM) return false
        return updateEffectiveNightTheme(systemNightMode)
    }

    private fun updateEffectiveNightTheme(night: Boolean): Boolean {
        if (isNightTheme == night) return false
        isNightTheme = night
        return true
    }

    /**
     * 两端对齐
     */
    const val textFullJustify = true

    /**
     * 底部对齐
     */
    const val textBottomJustify = true

    var hideStatusBar = appCtx.getPrefBoolean(PreferKey.hideStatusBar)
    const val useZhLayout = false

    val config get() = bookStyle.config ?: if (shareLayout) shareConfig else durConfig

    internal fun effectiveReadFloatingColor(
        preset: Config = durConfig,
        mode: ReadAppearanceMode = ReadAppearanceMode.current(),
    ): EffectiveReadFloatingColor = resolveEffectiveReadFloatingColor(
        isEInk = mode == ReadAppearanceMode.EINK,
        globallyFollowsApplication = floatingColorManagedGlobally,
        globalColorStyle = readFloatingGlobalColorStyle,
        presetSeed = preset.readFloatingSeedForMode(mode),
        presetColorStyle = preset.curReadFloatingColorStyle(),
    )

    var bgAlpha: Int
        get() = config.bgAlpha
        set(value) {
            config.bgAlpha = value
        }

    var pageAnim: Int
        get() = config.curPageAnim()
        set(@PageAnim.Anim value) {
            config.setCurPageAnim(value)
        }

    /** 翻页特效序号，见 PageEffects.all */
    var pageEffect: Int
        get() = config.pageEffect
        set(value) {
            config.pageEffect = value
        }

    /** 翻页特效的着色（边界处的墨色/雾色）。 */
    var pageEffectColor: Int
        get() = config.pageEffectColor
        set(value) {
            config.pageEffectColor = value
        }

    /** 是否手动指定翻页特效时长 */
    var pageEffectCustomDuration: Boolean
        get() = config.pageEffectCustomDuration
        set(value) {
            config.pageEffectCustomDuration = value
        }

    /** 翻页特效时长倍率，1.0 为标准时长 */
    var pageEffectDuration: Float
        get() = config.pageEffectDuration
        set(value) {
            config.pageEffectDuration = value
        }

    var textFont: String
        get() = config.textFont
        set(value) {
            config.textFont = value
        }

    var titleFont: String
        get() = config.titleFont
        set(value) {
            config.titleFont = value
        }

    val headerFont: String get() = config.headerFont
    val footerFont: String get() = config.footerFont
    val headerFontSize: Int get() = config.headerFontSize
    val footerFontSize: Int get() = config.footerFontSize
    val applyHeaderStyle: Boolean get() = config.applyHeaderStyle

    var textBold: Int
        get() = config.textBold
        set(value) {
            config.textBold = value
        }

    var textSize: Int
        get() = config.textSize
        set(value) {
            config.textSize = value
        }

    val textItalic: Boolean get() = config.textItalic
    val textShadow: Boolean get() = config.textShadow
    val shadowRadius: Float get() = config.shadowRadius
    val shadowDx: Float get() = config.shadowDx
    val shadowDy: Float get() = config.shadowDy

    var letterSpacing: Float
        get() = config.letterSpacing
        set(value) {
            config.letterSpacing = value
        }

    var lineSpacingExtra: Int
        get() = config.lineSpacingExtra
        set(value) {
            config.lineSpacingExtra = value
        }

    var paragraphSpacing: Int
        get() = config.paragraphSpacing
        set(value) {
            config.paragraphSpacing = value
        }

    /**
     * 标题位置 0:居左 1:居中 2:隐藏
     */
    var titleMode: Int
        get() = config.titleMode
        set(value) {
            config.titleMode = value
        }
    var titleSize: Int
        get() = config.titleSize
        set(value) {
            config.titleSize = value
        }

    val titleBold: Int get() = config.titleBold
    val titleLineSpacingExtra: Int get() = config.titleLineSpacingExtra
    val titleLineSpacingSub: Int get() = config.titleLineSpacingSub
    val titleSegType: Int get() = config.titleSegType
    val titleSegScaling: Float get() = config.titleSegScaling
    val titleSegDistance: Int get() = config.titleSegDistance
    val titleSegFlag: String get() = config.titleSegFlag

    /**
     * 是否标题居中
     */
    val isMiddleTitle get() = titleMode == 1

    var titleTopSpacing: Int
        get() = config.titleTopSpacing
        set(value) {
            config.titleTopSpacing = value
        }

    var titleBottomSpacing: Int
        get() = config.titleBottomSpacing
        set(value) {
            config.titleBottomSpacing = value
        }

    var paragraphIndent: String
        get() = config.paragraphIndent
        set(value) {
            config.paragraphIndent = value
        }

    var fullLineUnderlineEnabled: Boolean
        get() = config.underline
        set(value) {
            config.underline = value
        }

    var underlinePadding: Int
        get() = config.underlinePadding
        set(value) {
            config.underlinePadding = value
        }

    var underlineHeight: Int
        get() = config.underlineHeight
        set(value) {
            config.underlineHeight = value
        }

    var underlineExtend: Boolean
        get() = config.underlineExtend
        set(value) {
            config.underlineExtend = value
        }

    internal var fullLineUnderlineStyle: FullLineUnderlineStyle
        get() = config.fullLineUnderlineStyle
        set(value) {
            config.fullLineUnderlineStyle = value
        }

    var dottedBase: Float
        get() = config.dottedBase
        set(value) {
            config.dottedBase = value
        }

    var dottedRatio: Float
        get() = config.dottedRatio
        set(value) {
            config.dottedRatio = value
        }
    val highlightRules: List<ReadHighlightRule>
        get() = resolvePresetHighlightRules(
            ReadHighlightRuleStore.allRules(),
            durConfig.linkedHighlightRuleIds,
            durConfig.useLinkedHighlightRules,
        )

    var paddingBottom: Int
        get() = config.paddingBottom
        set(value) {
            config.paddingBottom = value
        }

    var paddingLeft: Int
        get() = config.paddingLeft
        set(value) {
            config.paddingLeft = value
        }

    var paddingRight: Int
        get() = config.paddingRight
        set(value) {
            config.paddingRight = value
        }

    var paddingTop: Int
        get() = config.paddingTop
        set(value) {
            config.paddingTop = value
        }

    var headerPaddingBottom: Int
        get() = config.headerPaddingBottom
        set(value) {
            config.headerPaddingBottom = value
        }

    var headerPaddingLeft: Int
        get() = config.headerPaddingLeft
        set(value) {
            config.headerPaddingLeft = value
        }

    var headerPaddingRight: Int
        get() = config.headerPaddingRight
        set(value) {
            config.headerPaddingRight = value
        }

    var headerPaddingTop: Int
        get() = config.headerPaddingTop
        set(value) {
            config.headerPaddingTop = value
        }

    var footerPaddingBottom: Int
        get() = config.footerPaddingBottom
        set(value) {
            config.footerPaddingBottom = value
        }

    var footerPaddingLeft: Int
        get() = config.footerPaddingLeft
        set(value) {
            config.footerPaddingLeft = value
        }

    var footerPaddingRight: Int
        get() = config.footerPaddingRight
        set(value) {
            config.footerPaddingRight = value
        }

    var footerPaddingTop: Int
        get() = config.footerPaddingTop
        set(value) {
            config.footerPaddingTop = value
        }

    var showHeaderLine: Boolean
        get() = config.showHeaderLine
        set(value) {
            config.showHeaderLine = value
        }

    var showFooterLine: Boolean
        get() = config.showFooterLine
        set(value) {
            config.showFooterLine = value
        }

    fun getExportConfig(): Config = getExportConfig(
        durConfig,
        shareConfig.takeIf { shareLayout && !onlyThisBook },
    )

    internal fun getExportConfig(index: Int): Config? = when {
        index == -1 && onlyThisBook -> getExportConfig()
        index in configList.indices -> getExportConfig(configList[index], null)
        else -> null
    }

    /** Export another book's effective style without changing the active book or preset. */
    internal fun getExportConfig(book: Book): Config {
        val independent = bookStyle.configFor(book)
        val selected = independent ?: getConfig(if (book.isImage) comicStyleSelect else readStyleSelect)
        return getExportConfig(selected, shareConfig.takeIf { independent == null && shareLayout }, includeGlobalRules = true)
    }

    private fun getExportConfig(preset: Config, sharedLayout: Config?, includeGlobalRules: Boolean = false): Config {
        val linkedIds = preset.linkedHighlightRuleIds.orEmpty().toSet()
        val rules = ReadHighlightRuleStore.allRules()
        val exportConfig = preset.copy(
            highlightRules = ArrayList(if (includeGlobalRules && linkedIds.isEmpty()) rules else rules.filter { it.id in linkedIds }),
            linkedHighlightRuleIds = preset.linkedHighlightRuleIds?.toList(),
        )
        if (sharedLayout != null) {
            val shareConfig = sharedLayout
            exportConfig.textFont = shareConfig.textFont
            exportConfig.titleFont = shareConfig.titleFont
            exportConfig.headerFont = shareConfig.headerFont
            exportConfig.footerFont = shareConfig.footerFont
            exportConfig.headerFontSize = shareConfig.headerFontSize
            exportConfig.headerImage = shareConfig.headerImage
            exportConfig.headerImageEnabled = shareConfig.headerImageEnabled
            exportConfig.headerImageWidth = shareConfig.headerImageWidth
            exportConfig.headerImageHeight = shareConfig.headerImageHeight
            exportConfig.footerImage = shareConfig.footerImage
            exportConfig.footerImageEnabled = shareConfig.footerImageEnabled
            exportConfig.footerImageWidth = shareConfig.footerImageWidth
            exportConfig.footerImageHeight = shareConfig.footerImageHeight
            exportConfig.footerFontSize = shareConfig.footerFontSize
            exportConfig.applyHeaderStyle = shareConfig.applyHeaderStyle
            exportConfig.textBold = shareConfig.textBold
            exportConfig.textSize = shareConfig.textSize
            exportConfig.textItalic = shareConfig.textItalic
            exportConfig.textShadow = shareConfig.textShadow
            exportConfig.shadowRadius = shareConfig.shadowRadius
            exportConfig.shadowDx = shareConfig.shadowDx
            exportConfig.shadowDy = shareConfig.shadowDy
            exportConfig.letterSpacing = shareConfig.letterSpacing
            exportConfig.lineSpacingExtra = shareConfig.lineSpacingExtra
            exportConfig.paragraphSpacing = shareConfig.paragraphSpacing
            exportConfig.titleMode = shareConfig.titleMode
            exportConfig.titleSize = shareConfig.titleSize
            exportConfig.titleTopSpacing = shareConfig.titleTopSpacing
            exportConfig.titleBottomSpacing = shareConfig.titleBottomSpacing
            exportConfig.titleColor = shareConfig.titleColor
            exportConfig.titleColorNight = shareConfig.titleColorNight
            exportConfig.titleBold = shareConfig.titleBold
            exportConfig.titleLineSpacingExtra = shareConfig.titleLineSpacingExtra
            exportConfig.titleLineSpacingSub = shareConfig.titleLineSpacingSub
            exportConfig.titleSegType = shareConfig.titleSegType
            exportConfig.titleSegCustomType = shareConfig.titleSegCustomType
            exportConfig.titleSegScaling = shareConfig.titleSegScaling
            exportConfig.titleSegDistance = shareConfig.titleSegDistance
            exportConfig.titleSegFlag = shareConfig.titleSegFlag
            exportConfig.paragraphIndent = shareConfig.paragraphIndent
            exportConfig.underline = shareConfig.underline
            exportConfig.underlinePadding = shareConfig.underlinePadding
            exportConfig.underlineHeight = shareConfig.underlineHeight
            exportConfig.underlineExtend = shareConfig.underlineExtend
            exportConfig.copyUnderlineColorsFrom(shareConfig)
            exportConfig.fullLineUnderlineStyle = shareConfig.fullLineUnderlineStyle
            exportConfig.dottedBase = shareConfig.dottedBase
            exportConfig.dottedRatio = shareConfig.dottedRatio
            exportConfig.paddingBottom = shareConfig.paddingBottom
            exportConfig.paddingLeft = shareConfig.paddingLeft
            exportConfig.paddingRight = shareConfig.paddingRight
            exportConfig.paddingTop = shareConfig.paddingTop
            exportConfig.headerPaddingBottom = shareConfig.headerPaddingBottom
            exportConfig.headerPaddingLeft = shareConfig.headerPaddingLeft
            exportConfig.headerPaddingRight = shareConfig.headerPaddingRight
            exportConfig.headerPaddingTop = shareConfig.headerPaddingTop
            exportConfig.footerPaddingBottom = shareConfig.footerPaddingBottom
            exportConfig.footerPaddingLeft = shareConfig.footerPaddingLeft
            exportConfig.footerPaddingRight = shareConfig.footerPaddingRight
            exportConfig.footerPaddingTop = shareConfig.footerPaddingTop
            exportConfig.showHeaderLine = shareConfig.showHeaderLine
            exportConfig.showFooterLine = shareConfig.showFooterLine
            exportConfig.tipHeaderLeft = shareConfig.tipHeaderLeft
            exportConfig.tipHeaderMiddle = shareConfig.tipHeaderMiddle
            exportConfig.tipHeaderRight = shareConfig.tipHeaderRight
            exportConfig.tipFooterLeft = shareConfig.tipFooterLeft
            exportConfig.tipFooterMiddle = shareConfig.tipFooterMiddle
            exportConfig.tipFooterRight = shareConfig.tipFooterRight
            exportConfig.tipColor = shareConfig.tipColor
            exportConfig.tipHeaderColor = shareConfig.tipHeaderColor
            exportConfig.tipHeaderColorNight = shareConfig.tipHeaderColorNight
            exportConfig.tipFooterColor = shareConfig.tipFooterColor
            exportConfig.tipFooterColorNight = shareConfig.tipFooterColorNight
            exportConfig.tipDividerColor = shareConfig.tipDividerColor
            exportConfig.headerMode = shareConfig.headerMode
            exportConfig.showHeaderBackButton = shareConfig.showHeaderBackButton
            exportConfig.footerMode = shareConfig.footerMode
        }
        return exportConfig
    }

    fun import(byteArray: ByteArray): Config = importWithReport(byteArray).config

    internal fun importWithReport(byteArray: ByteArray): ReadStylePackageManager.ImportResult =
        finishImport(ReadStylePackageManager.import(byteArray))

    internal fun importResourceWithReport(file: File, sha256: String): ReadStylePackageManager.ImportResult =
        finishImport(file.inputStream().use {
            ReadStylePackageManager.import(it, sha256, File(appCtx.filesDir, ReadStylePackageManager.PACKAGE_DIR))
        })

    private fun finishImport(result: ReadStylePackageManager.ImportResult): ReadStylePackageManager.ImportResult {
        if (result.config.linkedHighlightRuleIds.orEmpty().isNotEmpty()) {
            val ids = result.config.highlightRules.map { it.id }.filter { it.isNotBlank() }
            require(ids.size == ids.toSet().size) { "预设包含重复的高亮规则编号" }
        }
        val error = runCatching { ReadingBackgroundLibrary.registerPresetPackage(result.installedRoot) }.exceptionOrNull()
        return if (error == null) result else result.copy(
            warnings = result.warnings + "预设背景未能加入图片列表：${error.localizedMessage}",
        )
    }

    internal fun exportWithReport(output: OutputStream): ReadStylePackageManager.ExportResult {
        return ReadStylePackageManager.export(getExportConfig(), output)
    }

    internal data class AppendImportedConfigResult(
        val index: Int,
        val highlightRuleMerge: ReadHighlightRuleMergeResult?,
        val warning: String? = null,
    )

    internal fun appendImportedConfig(config: Config): Int =
        appendImportedConfigWithReport(config).index

    internal fun appendImportedConfigWithReport(config: Config): AppendImportedConfigResult {
        val importedRules = config.highlightRules.toList()
        val linked = config.linkedHighlightRuleIds.orEmpty().isNotEmpty()
        val ruleMerge = importedRules.takeIf { it.isNotEmpty() && (linked || !onlyThisBook) }?.let { rules ->
            if (linked) {
                val result = ReadHighlightRuleStore.mergeForPreset(rules)
                config.linkedHighlightRuleIds = config.linkedHighlightRuleIds.orEmpty().map {
                    result.idMapping[it] ?: it
                }.distinct()
                result.merge
            } else {
                ReadHighlightRuleStore.merge(rules, replaceMatchingIds = true)
            }
        }
        config.highlightRules.clear()
        if (onlyThisBook) {
            bookStyle.use(config)
            val availableIds = ReadHighlightRuleStore.allRules().mapTo(hashSetOf()) { it.id }
            val missing = config.linkedHighlightRuleIds.orEmpty().any { it !in availableIds }
            return AppendImportedConfigResult(
                -1,
                ruleMerge,
                if (missing) "本书预设的部分高亮规则尚未在规则库中，未匹配时将跟随全局" else null,
            )
        }
        configList.add(config)
        val index = configList.lastIndex
        readStyleSelect = index
        save()
        return AppendImportedConfigResult(index, ruleMerge)
    }

    internal fun resourcePresetConflict(name: String, previousTarget: String?, sha256: String) = synchronized(this) {
        readPresetResourceConflict(configList, name.ifBlank { "阅读预设" }, previousTarget, sha256,
            setOf(readStyleSelect, comicStyleSelect))
    }

    /** 入库到全局预设列表，不改变当前选择或单书模式。 */
    internal fun appendResourcePreset(
        config: Config,
        target: String,
        sha256: String,
        replacement: ReadPresetResourceCandidate? = null,
    ) = synchronized(this) {
        require(target.isNotBlank() && sha256.matches(Regex("[a-f0-9]{64}")) &&
            configList.withIndex().none { it.index != replacement?.index && it.value.ngResourcePresetTarget == target }) {
            "预设安装身份不合法或重复"
        }
        if (replacement != null) {
            val previous = configList.getOrNull(replacement.index) ?: error("预设已发生变化，请重新选择")
            require(ResourceProtocol.hash(GSON.toJson(previous).toByteArray(Charsets.UTF_8)) == replacement.fingerprint) {
                "预设已发生变化，请重新选择"
            }
        }
        val importedRules = config.highlightRules.map { rule ->
            if (rule.id.isBlank()) rule.copy(id = UUID.randomUUID().toString()) else rule
        }
        if (importedRules.isNotEmpty()) {
            val merged = ReadHighlightRuleStore.mergeForPreset(importedRules, persistImmediately = true)
            val previousLinks = config.linkedHighlightRuleIds.orEmpty()
            val linked = if (previousLinks.isNotEmpty()) previousLinks else importedRules.filter { it.enabled }.map { it.id }
            config.linkedHighlightRuleIds = linked.map { merged.idMapping[it] ?: it }.distinct()
            if (previousLinks.isEmpty() && linked.isNotEmpty()) config.useLinkedHighlightRules = true
        }
        config.highlightRules.clear()
        val persist: (List<Config>) -> Unit = { presets ->
            // save() saves only the active book in single-book mode; this always saves the global list.
            ResourceFiles.writeJson(File(configFilePath), presets)
        }
        if (replacement == null) appendReadPresetResource(configList, config, target, sha256, persist)
        else replaceReadPresetResource(configList, config, replacement, target, sha256, persist)
    }

    internal fun resourcePresetFingerprint(target: String): String? = synchronized(this) {
        val sha256 = readPresetResourceHash(configList, target) ?: return@synchronized null
        sha256.takeIf { File(File(appCtx.filesDir, ReadStylePackageManager.PACKAGE_DIR), it).isDirectory }
    }

    @Keep
    data class Config(
        var name: String = "",
        var bgStr: String = "山水画.jpg",//白天背景
        var bgStrNight: String = "#000000",//夜间背景
        var bgStrEInk: String = "#FFFFFF",//EInk背景
        var bgAlpha: Int = 100,//背景透明度
        var bgType: Int = 1,//白天背景类型 0:颜色, 1:assets图片, 2其它图片
        var bgTypeNight: Int = 0,//夜间背景类型
        var bgTypeEInk: Int = 0,//EInk背景类型
        @SerializedName("readFloatingSeed") var readFloatingSeed: Int = 0,
        @SerializedName("readFloatingSeedNight") var readFloatingSeedNight: Int = 0,
        @SerializedName("readFloatingFollowAppNight")
        var readFloatingFollowAppNight: Boolean? = null,
        @SerializedName("readFloatingTransparency")
        var readFloatingTransparency: Int = ReadFloatingAppearanceConfig.DEFAULT_TRANSPARENCY_PERCENT,
        @SerializedName("readFloatingPrimaryStrength")
        var readFloatingPrimaryStrength: Int = ReadFloatingAppearanceConfig.DEFAULT_PRIMARY_STRENGTH_PERCENT,
        @SerializedName("readFloatingColorStyle")
        var readFloatingColorStyle: ReadFloatingColorStyle = ReadFloatingColorStyle.VIBRANT,
        private var darkStatusIcon: Boolean = true,//白天是否暗色状态栏
        private var darkStatusIconNight: Boolean = false,//晚上是否暗色状态栏
        private var darkStatusIconEInk: Boolean = true,
        private var textColor: String = "#3E3D3B",//白天文字颜色
        private var textColorNight: String = "#ADADAD",//夜间文字颜色
        private var textColorEInk: String = "#000000",
        private var textAccentColor: String = "#E53935",//白天强调文字颜色
        private var textAccentColorNight: String = "#FE4D55",//夜间强调文字颜色
        private var textAccentColorEInk: String = "#000000",
        private var pageAnim: Int = PageAnim.simulationPageAnim,//翻页动画
        private var pageAnimEInk: Int = 4,
        var pageEffect: Int = 4,//翻页特效序号
        var pageEffectColor: Int = 0xFFB4402C.toInt(),//翻页特效应色
        var pageEffectCustomDuration: Boolean = false,//翻页特效时长手动调节开关
        var pageEffectDuration: Float = 1.1f,//翻页特效时长倍率
        var textFont: String = "",//字体
        @SerializedName("titleFont") var titleFont: String = "",//标题字体
        @SerializedName("headerFont") var headerFont: String = "",//页眉字体
        @SerializedName("footerFont") var footerFont: String = "",//页脚字体
        @SerializedName("headerFontSize") var headerFontSize: Int = 12,
        @SerializedName("headerImage") var headerImage: String = "",
        @SerializedName("headerImageEnabled") var headerImageEnabled: Boolean = false,
        @SerializedName("headerImageWidth") var headerImageWidth: Int = 0,
        @SerializedName("headerImageHeight") var headerImageHeight: Int = 0,
        @SerializedName("footerImage") var footerImage: String = "",
        @SerializedName("footerImageEnabled") var footerImageEnabled: Boolean = false,
        @SerializedName("footerImageWidth") var footerImageWidth: Int = 0,
        @SerializedName("footerImageHeight") var footerImageHeight: Int = 0,
        @SerializedName("footerFontSize") var footerFontSize: Int = 12,
        @SerializedName("applyHeaderStyle") var applyHeaderStyle: Boolean = true,
        var textBold: Int = 0,//是否粗体字 0:正常, 1:粗体, 2:细体
        var textSize: Int = 18,//文字大小
        @SerializedName("textItalic") var textItalic: Boolean = false,
        @SerializedName("textShadow") var textShadow: Boolean = false,
        @SerializedName("shadowRadius") var shadowRadius: Float = 16f,
        @SerializedName("shadowDx") var shadowDx: Float = 1f,
        @SerializedName("shadowDy") var shadowDy: Float = 1f,
        @SerializedName("shadowColor") private var shadowColor: String = "#3E3D3B",
        @SerializedName("shadowColorN") private var shadowColorNight: String = "#3E3D3B",
        var letterSpacing: Float = 0.1f,//字间距
        var lineSpacingExtra: Int = 12,//行间距
        var paragraphSpacing: Int = 2,//段距
        var titleMode: Int = 0,//标题位置 0:居左 1:居中 2:隐藏
        var titleSize: Int = 4,
        var titleTopSpacing: Int = 0,
        var titleBottomSpacing: Int = 0,
        @SerializedName("titleColor") var titleColor: Int = 0,
        @SerializedName("titleColorNight") var titleColorNight: Int = 0,
        @SerializedName("titleBold") var titleBold: Int = 0,
        @SerializedName("titleLineSpacingExtra") var titleLineSpacingExtra: Int = 12,
        @SerializedName("titleLineSpacingSub") var titleLineSpacingSub: Int = 12,
        @SerializedName("titleSegType") var titleSegType: Int = 0,
        @SerializedName("titleSegCustomType") var titleSegCustomType: Int = 0,
        @SerializedName("titleSegScaling") var titleSegScaling: Float = 1f,
        @SerializedName("titleSegDistance") var titleSegDistance: Int = 4,
        @SerializedName("titleSegFlag") var titleSegFlag: String = "",
        var paragraphIndent: String = "　　",//段落缩进
        var underlineMode: Int = 0, //下划线
        @SerializedName("underline") var underline: Boolean = false,
        @SerializedName("underlinePadding") var underlinePadding: Int = 10,
        @SerializedName("underlineHeight") var underlineHeight: Int = 1,
        @SerializedName("underlineExtend") var underlineExtend: Boolean = false,
        @SerializedName("underlineColor") var underlineColor: String = "#3E3D3B",
        @SerializedName("underlineColorNight") var underlineColorNight: String = "#ADADAD",
        @SerializedName("dottedLine") var dottedLine: Boolean = false,
        @SerializedName("wavyLine") private var wavyLine: Boolean = false,
        @SerializedName("dottedBase") var dottedBase: Float = 6f,
        @SerializedName("dottedRatio") var dottedRatio: Float = 6f,
        var paddingBottom: Int = 6,
        var paddingLeft: Int = 16,
        var paddingRight: Int = 16,
        var paddingTop: Int = 6,
        var headerPaddingBottom: Int = 0,
        var headerPaddingLeft: Int = 16,
        var headerPaddingRight: Int = 16,
        var headerPaddingTop: Int = 0,
        var footerPaddingBottom: Int = 6,
        var footerPaddingLeft: Int = 16,
        var footerPaddingRight: Int = 16,
        var footerPaddingTop: Int = 6,
        var showHeaderLine: Boolean = false,
        var showFooterLine: Boolean = true,
        var tipHeaderLeft: Int = ReadTipConfig.time,
        var tipHeaderMiddle: Int = ReadTipConfig.none,
        var tipHeaderRight: Int = ReadTipConfig.battery,
        var tipFooterLeft: Int = ReadTipConfig.chapterTitle,
        var tipFooterMiddle: Int = ReadTipConfig.none,
        var tipFooterRight: Int = ReadTipConfig.pageAndTotal,
        var tipColor: Int = 0,
        @SerializedName("tipHeaderColor") var tipHeaderColor: Int = 0,
        @SerializedName("tipHeaderColorNight") var tipHeaderColorNight: Int = 0,
        @SerializedName("tipFooterColor") var tipFooterColor: Int = 0,
        @SerializedName("tipFooterColorNight") var tipFooterColorNight: Int = 0,
        var tipDividerColor: Int = -1,
        var headerMode: Int = 2,
        @SerializedName("showHeaderBackButton") var showHeaderBackButton: Boolean = false,
        var footerMode: Int = 0,
        /** 仅用于兼容旧配置和排版包传输；运行时规则由 [ReadHighlightRuleStore] 持有。 */
        @SerializedName("highlightRules") var highlightRules: ArrayList<ReadHighlightRule> = arrayListOf(),
        @SerializedName("linkedHighlightRuleIds") var linkedHighlightRuleIds: List<String>? = null,
        @SerializedName("useLinkedHighlightRules") var useLinkedHighlightRules: Boolean = false,
        @SerializedName("ngReadStyleSource") var ngReadStyleSource: String? = null,
        @SerializedName("ngUnknownFields") var ngUnknownFields: Map<String, String> = emptyMap(),
        @SerializedName("ngResourcePresetTarget") var ngResourcePresetTarget: String? = null,
        @SerializedName("ngResourcePresetSha256") var ngResourcePresetSha256: String? = null,
    ) {

        /** 复制当前实际布局及预设外观，不保留全局模板的可变对象引用。 */
        internal fun copyForBook(layout: Config = this): Config = layout.copy(
            name = name,
            bgStr = bgStr,
            bgStrNight = bgStrNight,
            bgStrEInk = bgStrEInk,
            bgType = bgType,
            bgTypeNight = bgTypeNight,
            bgTypeEInk = bgTypeEInk,
            darkStatusIcon = darkStatusIcon,
            darkStatusIconNight = darkStatusIconNight,
            darkStatusIconEInk = darkStatusIconEInk,
            textColor = textColor,
            textColorNight = textColorNight,
            textColorEInk = textColorEInk,
            textAccentColor = textAccentColor,
            textAccentColorNight = textAccentColorNight,
            textAccentColorEInk = textAccentColorEInk,
            readFloatingSeed = readFloatingSeed,
            readFloatingSeedNight = readFloatingSeedNight,
            readFloatingFollowAppNight = readFloatingFollowAppNight,
            readFloatingTransparency = readFloatingTransparency,
            readFloatingPrimaryStrength = readFloatingPrimaryStrength,
            readFloatingColorStyle = readFloatingColorStyle,
            highlightRules = arrayListOf(),
            linkedHighlightRuleIds = linkedHighlightRuleIds?.toList(),
            useLinkedHighlightRules = useLinkedHighlightRules,
            ngUnknownFields = ngUnknownFields.toMap(),
            ngResourcePresetTarget = null,
            ngResourcePresetSha256 = null,
        )

        @Transient
        private var textColorIntEInk = -1

        @Transient
        private var textColorIntNight = -1

        @Transient
        private var textColorInt = -1

        @Transient
        private var initColorInt = false

        private fun initColorInt() {
            textColorIntEInk = textColorEInk.toColorInt()
            textColorIntNight = textColorNight.toColorInt()
            textColorInt = textColor.toColorInt()
            initColorInt = true
        }

        @Transient
        private var textAccentColorIntEInk = -1

        @Transient
        private var textAccentColorIntNight = -1

        @Transient
        private var textAccentColorInt = -1

        @Transient
        private var initAccentColorInt = false

        private fun initAccentColorInt() {
            textAccentColorIntEInk = textAccentColorEInk.toColorInt()
            textAccentColorIntNight = textAccentColorNight.toColorInt()
            textAccentColorInt = textAccentColor.toColorInt()
            initAccentColorInt = true
        }

        fun setCurTextColor(color: Int) = setTextColorForMode(color, ReadAppearanceMode.current())

        internal fun setTextColorForMode(color: Int, mode: ReadAppearanceMode) {
            when (mode) {
                ReadAppearanceMode.EINK -> {
                    textColorEInk = "#${color.hexString}"
                    textColorIntEInk = color
                }

                ReadAppearanceMode.NIGHT -> {
                    textColorNight = "#${color.hexString}"
                    textColorIntNight = color
                }

                else -> {
                    textColor = "#${color.hexString}"
                    textColorInt = color
                }
            }
        }

        fun curTextColor(): Int = textColorForMode(ReadBookConfig.isNightTheme)

        /** Read-only preview access; selecting a preview never changes the effective reader mode. */
        fun textColorForMode(isNight: Boolean): Int = textColorForMode(
            if (AppConfig.isEInkMode) ReadAppearanceMode.EINK
            else if (isNight) ReadAppearanceMode.NIGHT else ReadAppearanceMode.DAY,
        )

        internal fun textColorForMode(mode: ReadAppearanceMode): Int {
            if (!initColorInt) {
                initColorInt()
            }
            return when (mode) {
                ReadAppearanceMode.EINK -> textColorIntEInk
                ReadAppearanceMode.NIGHT -> textColorIntNight
                else -> textColorInt
            }
        }

        fun setCurTextAccentColor(color: Int) = setTextAccentColorForMode(color, ReadAppearanceMode.current())

        internal fun setTextAccentColorForMode(color: Int, mode: ReadAppearanceMode) {
            when (mode) {
                ReadAppearanceMode.EINK -> {
                    textAccentColorEInk = "#${color.hexString}"
                    textAccentColorIntEInk = color
                }

                ReadAppearanceMode.NIGHT -> {
                    textAccentColorNight = "#${color.hexString}"
                    textAccentColorIntNight = color
                }

                else -> {
                    textAccentColor = "#${color.hexString}"
                    textAccentColorInt = color
                }
            }
        }

        fun curTextAccentColor(): Int = textAccentColorForMode(ReadAppearanceMode.current())

        internal fun textAccentColorForMode(mode: ReadAppearanceMode): Int {
            if (!initAccentColorInt) {
                initAccentColorInt()
            }
            return when (mode) {
                ReadAppearanceMode.EINK -> textAccentColorIntEInk
                ReadAppearanceMode.NIGHT -> textAccentColorIntNight
                else -> textAccentColorInt
            }
        }

        fun curShadowColor(): Int {
            return runCatching {
                if (ReadBookConfig.isNightTheme) shadowColorNight.toColorInt()
                else shadowColor.toColorInt()
            }.getOrDefault(curTextColor())
        }

        fun curTitleColor(): Int = when {
            ReadBookConfig.isNightTheme && titleColorNight != 0 -> titleColorNight
            titleColor != 0 -> titleColor
            else -> curTextColor()
        }

        fun curTipHeaderColor(): Int = when {
            ReadBookConfig.isNightTheme && tipHeaderColorNight != 0 -> tipHeaderColorNight
            tipHeaderColor != 0 -> tipHeaderColor
            tipColor != 0 -> tipColor
            else -> curTextColor()
        }

        fun curTipFooterColor(): Int = when {
            ReadBookConfig.isNightTheme && tipFooterColorNight != 0 -> tipFooterColorNight
            tipFooterColor != 0 -> tipFooterColor
            tipColor != 0 -> tipColor
            else -> curTextColor()
        }

        // 保留预设已有的虚线字段，线型切换不重置虚线的长度和间距。
        internal var fullLineUnderlineStyle: FullLineUnderlineStyle
            get() = when {
                wavyLine -> FullLineUnderlineStyle.WAVY
                dottedLine -> FullLineUnderlineStyle.DASHED
                else -> FullLineUnderlineStyle.SOLID
            }
            set(value) {
                dottedLine = value == FullLineUnderlineStyle.DASHED
                wavyLine = value == FullLineUnderlineStyle.WAVY
            }

        fun curUnderlineColor(): Int = runCatching {
            if (ReadBookConfig.isNightTheme) underlineColorNight.toColorInt()
            else underlineColor.toColorInt()
        }.getOrDefault(curTextColor())

        internal fun underlineColorForMode(mode: ReadAppearanceMode): Int = runCatching {
            if (mode == ReadAppearanceMode.NIGHT) underlineColorNight.toColorInt()
            else underlineColor.toColorInt()
        }.getOrDefault(textColorForMode(mode))

        fun setCurUnderlineColor(color: Int) {
            setUnderlineColorForMode(color, if (ReadBookConfig.isNightTheme) ReadAppearanceMode.NIGHT else ReadAppearanceMode.DAY)
        }

        internal fun setUnderlineColorForMode(color: Int, mode: ReadAppearanceMode) {
            if (mode == ReadAppearanceMode.NIGHT) {
                underlineColorNight = "#${color.hexString}"
            } else {
                underlineColor = "#${color.hexString}"
            }
        }

        fun copyUnderlineColorsFrom(source: Config) {
            underlineColor = source.underlineColor
            underlineColorNight = source.underlineColorNight
        }

        fun curStatusIconDark(): Boolean = !ReadBookConfig.isNightTheme

        fun setCurPageAnim(@PageAnim.Anim anim: Int) {
            when {
                AppConfig.isEInkMode -> pageAnimEInk = anim
                else -> pageAnim = anim
            }
        }

        fun curPageAnim(): Int {
            return when {
                AppConfig.isEInkMode -> pageAnimEInk
                else -> pageAnim
            }
        }

        fun setCurBg(bgType: Int, bg: String) = setBackgroundForMode(bgType, bg, ReadAppearanceMode.current())

        internal fun setBackgroundForMode(bgType: Int, bg: String, mode: ReadAppearanceMode) {
            when (mode) {
                ReadAppearanceMode.EINK -> {
                    bgTypeEInk = bgType
                    bgStrEInk = bg
                }

                ReadAppearanceMode.NIGHT -> {
                    bgTypeNight = bgType
                    bgStrNight = bg
                }

                else -> {
                    this.bgType = bgType
                    bgStr = bg
                }
            }
        }

        fun setCurReadFloatingSeed(color: Int) = setReadFloatingSeedForMode(
            color, if (ReadBookConfig.isNightTheme) ReadAppearanceMode.NIGHT else ReadAppearanceMode.DAY,
        )

        internal fun setReadFloatingSeedForMode(color: Int, mode: ReadAppearanceMode) {
            if (mode == ReadAppearanceMode.EINK) return
            val opaqueColor = color or 0xFF000000.toInt()
            if (mode == ReadAppearanceMode.NIGHT) {
                readFloatingSeedNight = opaqueColor
                readFloatingFollowAppNight = false
            } else {
                readFloatingSeed = opaqueColor
            }
        }

        fun clearCurReadFloatingSeed() = clearReadFloatingSeedForMode(
            if (ReadBookConfig.isNightTheme) ReadAppearanceMode.NIGHT else ReadAppearanceMode.DAY,
        )

        internal fun clearReadFloatingSeedForMode(mode: ReadAppearanceMode) {
            if (mode == ReadAppearanceMode.EINK) return
            if (mode == ReadAppearanceMode.NIGHT) {
                readFloatingSeedNight = 0
                readFloatingFollowAppNight = false
            } else {
                readFloatingSeed = 0
            }
        }

        fun curReadFloatingSeed(): Int = readFloatingSeedForMode(ReadAppearanceMode.current())

        internal fun readFloatingSeedForMode(mode: ReadAppearanceMode): Int = when (mode) {
            ReadAppearanceMode.EINK -> 0
            ReadAppearanceMode.NIGHT -> readFloatingSeedNight
            else -> readFloatingSeed
        }

        fun curReadFloatingTransparency(): Int =
            ReadFloatingAppearanceConfig.normalizePercent(readFloatingTransparency)

        fun curReadFloatingPrimaryStrength(): Int =
            ReadFloatingAppearanceConfig.normalizePercent(readFloatingPrimaryStrength)

        fun curReadFloatingColorStyle(): ReadFloatingColorStyle = readFloatingColorStyle

        fun curBgStr(): String = backgroundForMode(ReadAppearanceMode.current())

        internal fun backgroundForMode(mode: ReadAppearanceMode): String {
            val background = when (mode) {
                ReadAppearanceMode.EINK -> bgStrEInk
                ReadAppearanceMode.NIGHT -> bgStrNight
                else -> bgStr
            }
            return if (backgroundTypeForMode(mode) == 1) {
                resolveBundledReadBackgroundName(background)
            } else {
                background
            }
        }

        fun curBgType(): Int = backgroundTypeForMode(ReadAppearanceMode.current())

        internal fun backgroundTypeForMode(mode: ReadAppearanceMode): Int {
            return when (mode) {
                ReadAppearanceMode.EINK -> bgTypeEInk
                ReadAppearanceMode.NIGHT -> bgTypeNight
                else -> bgType
            }
        }

        fun curBgDrawable(width: Int, height: Int): Drawable {
            val mode = ReadAppearanceMode.current()
            isNineBgImg = backgroundForMode(mode).endsWith(".9.png")
            return backgroundDrawableForMode(mode, width, height)
        }

        /** Preview decoding never changes the live reader's nine-patch/cache flags. */
        internal fun backgroundDrawableForMode(mode: ReadAppearanceMode, width: Int, height: Int): Drawable {
            val curBgStr = backgroundForMode(mode)
            val ninePatch = curBgStr.endsWith(".9.png")
            if (width == 0 || height == 0) {
                return appCtx.getCompatColor(R.color.background).toDrawable()
            }
            var bgDrawable: Drawable? = null
            try {
                bgDrawable = when (backgroundTypeForMode(mode)) {
                    0 -> curBgStr.toColorInt().toDrawable()
                    1 -> {
                        val path = "bg" + File.separator + curBgStr
                        val bitmap = BitmapUtils.decodeAssetsBitmap(appCtx, path, width, height)
                        bitmap?.resizeAndRecycle(width, height)?.toDrawable(appCtx.resources)
                    }

                    else -> {
                        val path = curBgStr.let {
                            if (it.contains(File.separator)) it
                            else FileUtils.getPath(appCtx.externalFiles, "bg", it)
                        }
                        if (ninePatch) {
                            BitmapUtils.decodeNinePatchDrawable(path)
                        } else {
                            val bitmap = BitmapUtils.decodeBitmap(path, width, height)
                            bitmap?.resizeAndRecycle(width, height)?.toDrawable(appCtx.resources)
                        }
                    }
                }
            } catch (e: OutOfMemoryError) {
                e.printOnDebug()
            } catch (e: Exception) {
                e.printOnDebug()
            }
            return bgDrawable ?: appCtx.getCompatColor(R.color.background).toDrawable()
        }

        fun getBgPath(bgIndex: Int): String? {
            val bgType = when (bgIndex) {
                0 -> bgType
                1 -> bgTypeNight
                2 -> bgTypeEInk
                else -> error("unknown bgIndex: $bgIndex")
            }
            if (bgType != 2) {
                return null
            }
            val bgStr = when (bgIndex) {
                0 -> bgStr
                1 -> bgStrNight
                2 -> bgStrEInk
                else -> error("unknown bgIndex: $bgIndex")
            }
            val path = if (bgStr.contains(File.separator)) {
                bgStr
            } else {
                FileUtils.getPath(appCtx.externalFiles, "bg", bgStr)
            }
            return path
        }

        fun toMap() = mapOf(
            "name" to name,
            "bgStr" to bgStr,
            "bgStrNight" to bgStrNight,
            "bgStrEInk" to bgStrEInk,
            "bgAlpha" to bgAlpha,
            "bgType" to bgType,
            "bgTypeNight" to bgTypeNight,
            "bgTypeEInk" to bgTypeEInk,
            "darkStatusIcon" to darkStatusIcon,
            "darkStatusIconNight" to darkStatusIconNight,
            "darkStatusIconEInk" to darkStatusIconEInk,
            "textColor" to textColor,
            "textColorNight" to textColorNight,
            "textColorEInk" to textColorEInk,
            "textColorInt" to textColorInt,
            "textColorIntNight" to textColorIntNight,
            "textColorIntEInk" to textColorIntEInk,
            "textAccentColor" to textAccentColor,
            "textAccentColorNight" to textAccentColorNight,
            "textAccentColorEInk" to textAccentColorEInk,
            "textAccentColorInt" to textAccentColorInt,
            "textAccentColorIntNight" to textAccentColorIntNight,
            "textAccentColorIntEInk" to textAccentColorIntEInk,
            "pageAnim" to pageAnim,
            "pageAnimEInk" to pageAnimEInk,
            "textFont" to textFont,
            "textBold" to textBold,
            "textSize" to textSize,
            "letterSpacing" to letterSpacing,
            "lineSpacingExtra" to lineSpacingExtra,
            "paragraphSpacing" to paragraphSpacing,
            "titleMode" to titleMode,
            "titleSize" to titleSize,
            "titleTopSpacing" to titleTopSpacing,
            "titleBottomSpacing" to titleBottomSpacing,
            "paragraphIndent" to paragraphIndent,
            "underlineMode" to underlineMode,
            "paddingBottom" to paddingBottom,
            "paddingLeft" to paddingLeft,
            "paddingRight" to paddingRight,
            "paddingTop" to paddingTop,
            "headerPaddingBottom" to headerPaddingBottom,
            "headerPaddingLeft" to headerPaddingLeft,
            "headerPaddingRight" to headerPaddingRight,
            "headerPaddingTop" to headerPaddingTop,
            "footerPaddingBottom" to footerPaddingBottom,
            "footerPaddingLeft" to footerPaddingLeft,
            "footerPaddingRight" to footerPaddingRight,
            "footerPaddingTop" to footerPaddingTop,
            "showHeaderLine" to showHeaderLine,
            "showFooterLine" to showFooterLine,
            "tipHeaderLeft" to tipHeaderLeft,
            "tipHeaderMiddle" to tipHeaderMiddle,
            "tipHeaderRight" to tipHeaderRight,
            "tipFooterLeft" to tipFooterLeft,
            "tipFooterMiddle" to tipFooterMiddle,
            "tipFooterRight" to tipFooterRight,
            "tipColor" to tipColor,
            "tipDividerColor" to tipDividerColor,
            "headerMode" to headerMode,
            "headerImage" to headerImage,
            "headerImageEnabled" to headerImageEnabled,
            "headerImageWidth" to headerImageWidth,
            "headerImageHeight" to headerImageHeight,
            "footerImage" to footerImage,
            "footerImageEnabled" to footerImageEnabled,
            "footerImageWidth" to footerImageWidth,
            "footerImageHeight" to footerImageHeight,
            "showHeaderBackButton" to showHeaderBackButton,
            "footerMode" to footerMode
        )

    }

}
