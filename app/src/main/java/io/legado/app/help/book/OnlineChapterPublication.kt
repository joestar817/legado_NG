package io.legado.app.help.book

import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.exception.NoStackTraceException
import io.legado.app.model.AudioPlay
import io.legado.app.model.CacheBook
import io.legado.app.model.ReadBook
import io.legado.app.model.ReadManga
import io.legado.app.service.AudioPlayService
import io.legado.app.service.BaseReadAloudService
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Reader, shelf and Web refreshes share the same lock as content writes and manual reversal. */
internal suspend fun publishOnlineChapters(
    previous: Book,
    book: Book,
    chapters: List<BookChapter>,
    fromShelf: Boolean = false,
    checkCurrent: () -> Unit = {},
): Boolean {
    val context = currentCoroutineContext()
    return withChapterCachePublication(previous.bookUrl) {
        context.ensureActive()
        checkCurrent()
        publishOnlineChaptersLocked(previous, book, chapters, fromShelf = fromShelf) {
            context.ensureActive()
            checkCurrent()
        }
    }
}

/** The details page already owns the publication lock while merging the user's edits. */
internal fun publishOnlineChaptersLocked(
    previous: Book,
    book: Book,
    chapters: List<BookChapter>,
    fromShelf: Boolean = false,
    allowInsert: Boolean = false,
    checkCurrent: () -> Unit,
): Boolean {
    val url = previous.bookUrl
    val stored = appDb.bookDao.getBook(url)
    val plan = if (stored != null && stored.canReuseChapterCache(book)) {
        ChapterRefresh(url, appDb.bookChapterDao.getChapterList(url), chapters)
    } else null

    fun commit() {
        appDb.runInTransaction {
            val latest = appDb.bookDao.getBook(url)
            if (latest == null && (!allowInsert || stored != null) ||
                latest != null && (latest.origin != previous.origin ||
                    latest.getReverseToc() != previous.getReverseToc() ||
                    latest.readConfig?.customBookType != previous.readConfig?.customBookType ||
                    fromShelf && (latest.isNotShelf != previous.isNotShelf || latest.isLocal != previous.isLocal))
            ) {
                throw NoStackTraceException("书籍已变更，请重新刷新目录")
            }
            if (fromShelf) book.sync(previous)
            if (latest != null && plan != null) {
                if (!latest.canReuseChapterCache(book)) {
                    throw NoStackTraceException("书籍已变更，请重新刷新目录")
                }
                book.keepChapterProgress(latest, plan)
            }
            if (url == book.bookUrl) book.save() else appDb.bookDao.replace(previous, book)
            appDb.bookChapterDao.delByBook(url)
            appDb.bookChapterDao.insert(*chapters.toTypedArray())
            checkCurrent()
        }
    }

    val changed = plan?.changesExisting == true
    if (plan == null) {
        commit()
    } else if (changed) {
        // The queue owns chapter indices. Never retarget a running job at a different URL.
        CacheBook.withIdleBook(url) {
            plan.publish(book, ::commit)
            CacheBook.cacheBookMap[url]?.book = book
        }
    } else {
        plan.publish(book, ::commit)
    }
    if (url != book.bookUrl) BookHelp.updateCacheFolder(previous, book)
    if (changed) {
        ReadBook.onChapterRefresh(book)
        ReadManga.onChapterRefresh(book)
        if (book.isAudio) AudioPlay.onChapterRefresh(book, chapters)
    }
    return changed
}

private fun Book.keepChapterProgress(latest: Book, plan: ChapterRefresh) {
    // A user can turn pages while the request is in flight. Inactive readers can
    // retain an old book instance, so only prefer a live session to the stored row.
    val position = when {
        isAudio && AudioPlayService.isRun && AudioPlay.book?.bookUrl == bookUrl ->
            AudioPlay.durChapterIndex to AudioPlay.durChapterPos
        isImage && ReadManga.mCallback != null && ReadManga.book?.bookUrl == bookUrl ->
            ReadManga.durChapterIndex to ReadManga.durChapterPos
        (ReadBook.callBack != null || BaseReadAloudService.isRun) && ReadBook.book?.bookUrl == bookUrl ->
            ReadBook.durChapterIndex to ReadBook.durChapterPos
        latest.durChapterTime >= durChapterTime -> latest.durChapterIndex to latest.durChapterPos
        else -> durChapterIndex to durChapterPos
    }
    durChapterIndex = position.first
    durChapterPos = position.second
    durChapterTime = maxOf(durChapterTime, latest.durChapterTime)
    plan.remapProgress(this) {
        it.getDisplayTitle(ContentProcessor.get(this).getTitleReplaceRules(), getUseReplaceRule(),
            replaceBook = toReplaceBook())
    }
}
