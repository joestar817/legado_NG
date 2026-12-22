package io.legado.app.help.book

import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.exoplayer.AudioDownloadCache
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException

/** 仅统计实际缓存；本地原文件和虚拟分卷不算可清理的章节缓存。调用方在 IO 线程加载。 */
internal data class BookCacheStatus(
    val chapterUrls: Set<String>,
    val total: Int,
    val hasCache: Boolean,
) {
    val cached: Int get() = chapterUrls.size
}

internal fun loadBookCacheStatus(
    book: Book,
    chapters: List<BookChapter>,
    checkActive: () -> Unit = {},
): BookCacheStatus {
    checkActive()
    val files = File(BookHelp.cachePath, book.getFolderName()).listFiles().orEmpty()
    val names = if (book.isAudio) {
        appDb.bookSourceDao.getBookSource(book.origin)?.let {
            AudioDownloadCache.getCachedChapterFileNames(it, book)
        }.orEmpty()
    } else {
        files.asSequence().filter(File::isFile).map(File::getName).toSet()
    }
    val contentChapters = chapters.filterNot(BookChapter::isVolume)
    return BookCacheStatus(
        chapterUrls = contentChapters.asSequence()
            .filter { chapter ->
                checkActive()
                chapter.getFileName() in names &&
                    (book.isLocal || book.isAudio || isCompleteCachedChapter(book, chapter))
            }
            .map(BookChapter::url)
            .toSet(),
        total = if (chapters.isEmpty()) book.totalChapterNum.coerceAtLeast(0) else contentChapters.size,
        // 包括图片、音频清单及残留缓存；不能因为正文计数为零就禁止清理。
        hasCache = names.isNotEmpty() || files.any { it.isFile || !it.list().isNullOrEmpty() },
    )
}

/** 两个漫画目录都沿用详情页的完整性判断。只在 IO 线程扫描，正文文件本身不代表图片已齐。 */
internal suspend fun cachedMangaChapterFiles(
    book: Book,
    chapters: List<BookChapter> = appDb.bookChapterDao.getChapterList(book.bookUrl),
): Set<String> {
    val context = currentCoroutineContext()
    val cached = loadBookCacheStatus(book, chapters) { context.ensureActive() }.chapterUrls
    return chapters.asSequence().filter { it.url in cached }.map { it.getFileName() }.toSet()
}

private fun isCompleteCachedChapter(book: Book, chapter: BookChapter): Boolean {
    val file = File(File(BookHelp.cachePath, book.getFolderName()), chapter.getFileName())
    if (!file.isFile || file.length() == 0L) return false
    if (!book.isImage) return true
    return try {
        hasCompleteChapterImages(book, chapter, file.readText())
    } catch (_: IOException) {
        // 清理缓存或重排目录可能与后台扫描同时进行。
        false
    }
}
