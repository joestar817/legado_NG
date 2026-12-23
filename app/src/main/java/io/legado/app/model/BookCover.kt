package io.legado.app.model

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.annotation.Keep
import androidx.collection.LruCache
import androidx.core.graphics.drawable.toDrawable
import com.bumptech.glide.Glide
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.Transformation
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.Target
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.data.entities.BaseSource
import io.legado.app.data.entities.Book
import io.legado.app.help.CacheManager
import io.legado.app.help.DefaultData
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isOnlineManga
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.NgCoverAlbumStore
import io.legado.app.help.glide.BlurTransformation
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.MangaImageRequest
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.help.glide.withReaderDecodeBudget
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.utils.BitmapUtils
import io.legado.app.utils.ReaderBitmapBudget
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefString
import kotlinx.coroutines.currentCoroutineContext
import splitties.init.appCtx
import java.io.File
import kotlin.random.Random

@Keep
@Suppress("ConstPropertyName")
object BookCover {

    private const val coverRuleConfigKey = "legadoCoverRuleConfig"
    const val configFileName = "coverRule.json"

    var drawBookName = true
        private set
    var drawBookAuthor = true
        private set
    lateinit var defaultDrawable: Drawable
        private set
    private val defaultDrawableCache = LruCache<String, Drawable>(16)
    private val builtInCoverCache = LruCache<Configuration, Drawable.ConstantState>(1)


    init {
        upDefaultCover()
    }

    @SuppressLint("UseCompatLoadingForDrawables")
    fun upDefaultCover(isNightTheme: Boolean = AppConfig.isNightTheme) {
        if (isNightTheme) {
            drawBookName = appCtx.getPrefBoolean(PreferKey.coverShowNameN, true)
            drawBookAuthor = appCtx.getPrefBoolean(PreferKey.coverShowAuthorN, true)
        } else {
            drawBookName = appCtx.getPrefBoolean(PreferKey.coverShowName, true)
            drawBookAuthor = appCtx.getPrefBoolean(PreferKey.coverShowAuthor, true)
        }
        defaultDrawableCache.evictAll()
        builtInCoverCache.evictAll()
        defaultDrawable = getDefaultDrawable(isNight = isNightTheme)
    }

    fun getDefaultPath(
        seed: Any? = null,
        isNight: Boolean = AppConfig.isNightTheme,
    ): String? {
        val albumPaths = NgCoverAlbumStore.selectedImagePaths(appCtx, isNight)
        if (albumPaths.isNotEmpty()) {
            val random = seed?.let { Random(it.hashCode()) } ?: Random
            return albumPaths[random.nextInt(albumPaths.size)]
        }
        val preferenceKey = if (isNight) PreferKey.defaultCoverDark else PreferKey.defaultCover
        return appCtx.getPrefString(preferenceKey)?.takeIf { File(it).isFile }
    }

    @SuppressLint("UseCompatLoadingForDrawables")
    fun getDefaultDrawable(
        seed: Any? = null,
        isNight: Boolean = AppConfig.isNightTheme,
    ): Drawable {
        val path = getDefaultPath(seed, isNight) ?: return builtInCover()
        val file = File(path)
        val cacheKey = "${file.absolutePath}:${file.lastModified()}:${file.length()}"
        val drawable = defaultDrawableCache[cacheKey] ?: runCatching {
            requireNotNull(BitmapUtils.decodeBitmap(path, 600, 900)).toDrawable(appCtx.resources)
        }.getOrElse {
            return builtInCover()
        }.also { defaultDrawableCache.put(cacheKey, it) }
        return drawable.constantState?.newDrawable(appCtx.resources)?.mutate() ?: drawable
    }

    @SuppressLint("UseCompatLoadingForDrawables")
    private fun builtInCover(): Drawable {
        val resources = appCtx.resources
        val configuration = Configuration(resources.configuration)
        builtInCoverCache[configuration]?.let { return it.newDrawable(resources) }
        return resources.getDrawable(R.drawable.image_cover_default, null).also { drawable ->
            drawable.constantState?.let { builtInCoverCache.put(configuration, it) }
        }
    }

    /**
     * 加载封面
     */
    fun load(
        context: Context,
        path: String?,
        loadOnlyWifi: Boolean = false,
        sourceOrigin: String? = null,
        onLoadFinish: (() -> Unit)? = null,
    ): RequestBuilder<Drawable> {
        val currentDefault = getDefaultDrawable(seed = path)
        if (AppConfig.useDefaultCover) {
            return ImageLoader.load(context, currentDefault)
                .centerCrop()
        }
        var options = RequestOptions().set(OkHttpModelLoader.loadOnlyWifiOption, loadOnlyWifi)
        if (sourceOrigin != null) {
            options = options.set(OkHttpModelLoader.sourceOriginOption, sourceOrigin)
        }
        var builder = ImageLoader.load(context, path)
            .apply(options)
        if (onLoadFinish != null) {
            builder = builder.addListener(object : RequestListener<Drawable> {
                override fun onLoadFailed(
                    e: GlideException?,
                    model: Any?,
                    target: Target<Drawable?>,
                    isFirstResource: Boolean,
                ): Boolean {
                    onLoadFinish.invoke()
                    return false
                }

                override fun onResourceReady(
                    resource: Drawable,
                    model: Any,
                    target: Target<Drawable?>?,
                    dataSource: DataSource,
                    isFirstResource: Boolean,
                ): Boolean {
                    onLoadFinish.invoke()
                    return false
                }
            })
        }
        return builder.placeholder(currentDefault)
            .error(currentDefault)
            .centerCrop()
    }

    /**
     * 加载漫画图片
     */
    fun loadManga(
        context: Context,
        path: String?,
        loadOnlyWifi: Boolean = false,
        sourceOrigin: String? = null,
        transformation: Transformation<Bitmap>? = null,
        bookUrl: String? = null,
        viewportWidth: Int = context.resources.displayMetrics.widthPixels,
        viewportHeight: Int? = null,
    ): RequestBuilder<Drawable> {
        val options = mangaOptions(loadOnlyWifi, sourceOrigin)
        val request = mangaRequest(options, path, sourceOrigin, bookUrl, preload = false)
        val builder = if (request != null) {
            Glide.with(context).load(request).diskCacheStrategy(DiskCacheStrategy.NONE)
        } else {
            // Keep source data, never consume an oversized raster cached by the old sizing policy.
            ImageLoader.load(context, path).apply(options).diskCacheStrategy(DiskCacheStrategy.DATA)
        }
        val budget = ReaderBitmapBudget.forContext(context,
            if (transformation == null) ReaderBitmapBudget.Use.MANGA else ReaderBitmapBudget.Use.FILTERED_MANGA)
        return builder.skipMemoryCache(true).withReaderDecodeBudget(
            budget, viewportWidth, viewportHeight ?: budget.maxEdge, transformation
        )
    }

    fun preloadManga(
        context: Context,
        path: String?,
        loadOnlyWifi: Boolean = false,
        sourceOrigin: String? = null,
        bookUrl: String? = null,
        metadataOnly: Boolean = false,
    ): RequestBuilder<File?> {
        val options = mangaOptions(loadOnlyWifi, sourceOrigin)
        val builder = Glide.with(context).downloadOnly()
        // 反向尺寸探测只查询 Glide 缓存，不能触发下载或把非预加载范围的图片落盘。
        if (metadataOnly) return builder.apply(options).onlyRetrieveFromCache(true).load(path)
        val request = mangaRequest(options, path, sourceOrigin, bookUrl, preload = true)
        return if (request != null) {
            builder.diskCacheStrategy(DiskCacheStrategy.NONE).load(request)
        } else {
            builder.apply(options).load(path)
        }
    }

    private fun mangaOptions(loadOnlyWifi: Boolean, sourceOrigin: String?): RequestOptions {
        val options = RequestOptions().set(OkHttpModelLoader.loadOnlyWifiOption, loadOnlyWifi)
            .set(OkHttpModelLoader.mangaOption, true)
        if (sourceOrigin != null) {
            options.set(OkHttpModelLoader.sourceOriginOption, sourceOrigin)
        }
        return options
    }

    private fun mangaRequest(
        options: RequestOptions, path: String?, sourceOrigin: String?, bookUrl: String?, preload: Boolean,
    ): MangaImageRequest? {
        val book = ReadManga.book ?: return null
        if (!book.isOnlineManga || path.isNullOrEmpty()) return null
        if (sourceOrigin != null && sourceOrigin != book.origin || bookUrl != null && bookUrl != book.bookUrl) return null
        return MangaImageRequest(
            book.bookUrl, path, BookHelp.getImage(book, path),
            options.set(OkHttpModelLoader.mangaBookOption, book), preload
        )
    }

    /**
     * 加载模糊封面
     */
    fun loadBlur(
        context: Context,
        path: String?,
        loadOnlyWifi: Boolean = false,
        sourceOrigin: String? = null,
    ): RequestBuilder<Drawable> {
        val currentDefault = getDefaultDrawable(seed = path)
        val loadBlur = ImageLoader.load(context, currentDefault)
            .transform(BlurTransformation(25), CenterCrop())
        if (AppConfig.useDefaultCover) {
            return loadBlur
        }
        var options = RequestOptions().set(OkHttpModelLoader.loadOnlyWifiOption, loadOnlyWifi)
        if (sourceOrigin != null) {
            options = options.set(OkHttpModelLoader.sourceOriginOption, sourceOrigin)
        }
        return ImageLoader.load(context, path)
            .apply(options)
            .transform(BlurTransformation(25), CenterCrop())
            .transition(DrawableTransitionOptions.withCrossFade(1500))
            .thumbnail(loadBlur)
    }

    fun getCoverRule(): CoverRule {
        return getConfig() ?: DefaultData.coverRule
    }

    fun getConfig(): CoverRule? {
        return GSON.fromJsonObject<CoverRule>(CacheManager.get(coverRuleConfigKey))
            .getOrNull()
    }

    suspend fun searchCover(book: Book): String? {
        val config = getCoverRule()
        if (!config.enable || config.searchUrl.isBlank() || config.coverRule.isBlank()) {
            return null
        }
        val analyzeUrl = AnalyzeUrl(
            config.searchUrl,
            book.name,
            source = config,
            coroutineContext = currentCoroutineContext(),
            hasLoginHeader = false
        )
        val res = analyzeUrl.getStrResponseAwait()
        val analyzeRule = AnalyzeRule(book, config)
        analyzeRule.setCoroutineContext(currentCoroutineContext())
        analyzeRule.setContent(res.body)
        analyzeRule.setRedirectUrl(res.url)
        return analyzeRule.getString(config.coverRule, isUrl = true)
    }

    fun saveCoverRule(config: CoverRule) {
        val json = GSON.toJson(config)
        saveCoverRule(json)
    }

    fun saveCoverRule(json: String) {
        CacheManager.put(coverRuleConfigKey, json)
    }

    fun delCoverRule() {
        CacheManager.delete(coverRuleConfigKey)
    }

    @Keep
    data class CoverRule(
        var enable: Boolean = true,
        var searchUrl: String,
        var coverRule: String,
        override var concurrentRate: String? = null,
        override var loginUrl: String? = null,
        override var loginUi: String? = null,
        override var header: String? = null,
        override var jsLib: String? = null,
        override var enabledCookieJar: Boolean? = false,
    ) : BaseSource {

        override fun getTag(): String {
            return "CoverRule"
        }

        override fun getKey(): String {
            return searchUrl
        }
    }

}
