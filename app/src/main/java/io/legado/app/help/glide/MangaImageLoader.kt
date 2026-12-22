package io.legado.app.help.glide

import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import com.bumptech.glide.Glide
import com.bumptech.glide.Priority
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.data.DataFetcher
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.load.model.ModelLoaderFactory
import com.bumptech.glide.load.model.MultiModelLoaderFactory
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.bumptech.glide.signature.ObjectKey
import io.legado.app.constant.EventBus
import io.legado.app.help.book.loadMangaImageFile
import io.legado.app.utils.postEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import splitties.init.appCtx
import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 绑定发起请求时的书籍和目标文件，完成时不再读取当前阅读页。 */
internal data class MangaImageRequest(
    val bookUrl: String,
    val url: String,
    val destination: File,
    val options: RequestOptions,
    val preload: Boolean,
) {
    suspend fun file(priority: Priority): File = loadMangaImageFile(
        destination,
        onSaved = { notifyImageSaved(bookUrl) },
    ) {
        // 内层仍用原 URL 和原始数据缓存键，复用已有的 Glide 数据及书源解密流程。
        val manager = Glide.with(appCtx)
        var target: CustomTarget<File>? = null
        try {
            suspendCancellableCoroutine { continuation ->
                val receiver = object : CustomTarget<File>() {
                    override fun onResourceReady(resource: File, transition: Transition<in File>?) {
                        continuation.resume(resource)
                    }

                    override fun onLoadFailed(errorDrawable: Drawable?) {
                        continuation.resumeWithException(IOException("漫画图片加载失败"))
                    }

                    override fun onLoadCleared(placeholder: Drawable?) {
                        continuation.cancel()
                    }
                }
                target = receiver
                manager.downloadOnly().apply(options).priority(priority).load(url).into(receiver)
            }
        } finally {
            target?.let { manager.clear(it) }
        }
    }

    private companion object {
        private val main = Handler(Looper.getMainLooper())
        private val pending = mutableSetOf<String>()

        /** 连续完成一批预加载时合并通知，避免每写一张就让详情页扫描整本书。 */
        fun notifyImageSaved(bookUrl: String) {
            if (!synchronized(pending) { pending.add(bookUrl) }) return
            main.postDelayed({
                synchronized(pending) { pending.remove(bookUrl) }
                postEvent(EventBus.UP_DOWNLOAD, bookUrl)
            }, 250)
        }
    }
}

/** 阅读消费解密后的字节流，预加载消费文件。外层不再缓存变换后的图或重复请求原地址。 */
internal class MangaImageLoader<T : Any>(
    private val type: Class<T>,
    private val read: (File) -> T,
) : ModelLoader<MangaImageRequest, T>, ModelLoaderFactory<MangaImageRequest, T> {
    override fun build(multiFactory: MultiModelLoaderFactory) = this
    override fun teardown() = Unit
    override fun handles(model: MangaImageRequest) = model.preload == (type == File::class.java)

    override fun buildLoadData(model: MangaImageRequest, width: Int, height: Int, options: Options) =
        ModelLoader.LoadData(ObjectKey(model.destination), object : DataFetcher<T> {
            private val scope = CoroutineScope(Dispatchers.IO)
            private var data: T? = null

            override fun loadData(priority: Priority, callback: DataFetcher.DataCallback<in T>) {
                scope.launch {
                    val result = try {
                        val file = model.file(priority)
                        ensureActive()
                        read(file)
                    } catch (e: Exception) {
                        // 取消也要通知 Glide 结束等待，不再尝试读取或持久化图片。
                        callback.onLoadFailed(e)
                        return@launch
                    }
                    data = result
                    callback.onDataReady(result)
                }
            }

            override fun getDataClass() = type
            override fun getDataSource() = DataSource.LOCAL
            override fun cancel() = scope.cancel()
            override fun cleanup() {
                cancel()
                (data as? Closeable)?.let { runCatching { it.close() } }
            }
        })
}
