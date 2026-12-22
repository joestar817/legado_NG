package io.legado.app.help.glide

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import com.bumptech.glide.Glide
import com.bumptech.glide.Priority
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.data.DataFetcher
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.load.model.ModelLoaderFactory
import com.bumptech.glide.load.model.MultiModelLoaderFactory
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.signature.ObjectKey
import io.legado.app.help.book.BookChapterCacheTestApplication
import io.legado.app.help.book.getCachedBookImage
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import splitties.init.appCtx
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = BookChapterCacheTestApplication::class, manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MangaImageLoaderTest {

    @Test
    fun concurrentDisplayAndPreloadThenHotAndBookHitsFetchOnce() {
        val path = "test-manga://" + UUID.randomUUID()
        val file = File(appCtx.cacheDir, "manga-probe/${UUID.randomUUID()}.png")
        val bytes = ByteArrayOutputStream().use { stream ->
            val bitmap = Bitmap.createBitmap(12, 14, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.GREEN)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            bitmap.recycle()
            stream.toByteArray()
        }
        val calls = AtomicInteger()
        // 仅替换本测试的图片源，真实的 Glide 读写、漫画加载器和文件校验全部参与。
        val counter = object : ModelLoader<String, InputStream>, ModelLoaderFactory<String, InputStream> {
            override fun build(multiFactory: MultiModelLoaderFactory) = this
            override fun teardown() = Unit
            override fun handles(model: String) = model == path
            override fun buildLoadData(model: String, width: Int, height: Int, options: Options) =
                ModelLoader.LoadData(ObjectKey(path), object : DataFetcher<InputStream> {
                    override fun getDataClass() = InputStream::class.java
                    override fun getDataSource() = DataSource.REMOTE
                    override fun cleanup() = Unit
                    override fun cancel() = Unit
                    override fun loadData(priority: Priority, callback: DataFetcher.DataCallback<in InputStream>) {
                        calls.incrementAndGet()
                        Thread.sleep(90)
                        callback.onDataReady(bytes.inputStream())
                    }
                })
        }
        val glide = Glide.get(appCtx)
        glide.registry.prepend(String::class.java, InputStream::class.java, counter)
        val manager = Glide.with(appCtx)
        val model = MangaImageRequest("comic", path, file, RequestOptions(), false)
        fun checkRequests(request: MangaImageRequest = model) {
            val preload = manager.downloadOnly().diskCacheStrategy(DiskCacheStrategy.NONE)
                .load(request.copy(preload = true)).submit()
            val draw = manager.load(request).diskCacheStrategy(DiskCacheStrategy.NONE)
                .skipMemoryCache(true).submit(12, 14)
            val end = System.nanoTime() + 12_000_000_000L
            while ((!draw.isDone || !preload.isDone) && System.nanoTime() < end) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(20)
            }
            assertTrue(preload.isDone && draw.isDone)
            assertEquals(file, preload.get())
            assertEquals(12, draw.get().intrinsicWidth)
            assertNotNull(getCachedBookImage(file))
            assertArrayEquals(bytes, file.readBytes())
            manager.clear(preload)
            manager.clear(draw)
            assertEquals(1, calls.get())
        }
        try {
            checkRequests()
            // 仅剩 Glide 原图时，应该直接转存。
            assertTrue(file.delete())
            checkRequests()
            // 给内层请求一个全新缓存键，确保这次只能从书籍目录命中。
            checkRequests(model.copy(options = RequestOptions().signature(ObjectKey(UUID.randomUUID()))))
        } finally {
            file.delete()
        }
    }
}
