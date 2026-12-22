package io.legado.app.help.book

import android.graphics.BitmapFactory
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.utils.SvgUtils
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException

internal val Book.isOnlineManga: Boolean
    get() = isImage && !isLocal && !isAudio && !isVideo

private class ImageLock {
    val mutex = Mutex()
    var users = 0
}

private val imageLocks = mutableMapOf<File, ImageLock>()

/** 同一书籍图片的阅读、预加载和手动下载共用锁，等待者也算持有者。 */
internal suspend fun <T> withMangaImageLock(file: File, block: suspend () -> T): T {
    val lock = synchronized(imageLocks) {
        imageLocks.getOrPut(file) { ImageLock() }.also { it.users++ }
    }
    try {
        return lock.mutex.withLock { block() }
    } finally {
        synchronized(imageLocks) {
            if (--lock.users == 0) imageLocks.remove(file)
        }
    }
}

/** 只保存 Glide 已取得的未变换原图。空间不足等写入错误不应阻断这一次阅读。 */
internal suspend fun loadMangaImageFile(
    destination: File,
    onSaved: () -> Unit,
    loadOriginal: suspend () -> File,
): File = withMangaImageLock(destination) {
    getCachedBookImage(destination)?.let { return@withMangaImageLock it }
    val original = loadOriginal()
    currentCoroutineContext().ensureActive()
    try {
        BookHelp.writeImageForCache(destination) { temporary ->
            original.inputStream().use { input ->
                temporary.outputStream().use { output -> input.copyTo(output) }
            }
        }
    } catch (e: IOException) {
        AppLog.put("保存漫画图片失败", e)
        return@withMangaImageLock original
    } catch (e: SecurityException) {
        AppLog.put("无法写入漫画图片", e)
        return@withMangaImageLock original
    }
    onSaved()
    destination
}

/** 已下载并解密的书籍图片。仅在 IO/图片加载线程调用；检查不删除或改写缓存。 */
internal fun getCachedBookImage(book: Book, src: String): File? {
    return getCachedBookImage(BookHelp.getImage(book, src))
}

internal fun getCachedBookImage(file: File): File? {
    if (!file.isFile || file.length() == 0L) return null
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        file.takeIf {
            (bounds.outWidth > 0 && bounds.outHeight > 0) ||
                file.inputStream().use { SvgUtils.getSize(it) } != null
        }
    } catch (_: IOException) {
        null
    }
}
