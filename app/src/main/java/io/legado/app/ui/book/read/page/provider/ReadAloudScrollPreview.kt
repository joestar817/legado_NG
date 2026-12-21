package io.legado.app.ui.book.read.page.provider

import io.legado.app.constant.AppLog
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.page.api.DataSource
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.entities.TextPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 拖动后只移动阅读页。ReadBook 的当前章和位置继续由朗读推进，播放器换页、
 * 续章和「原文」都使用同一个真实进度。浏览只保留屏幕所在章和前后各一章。
 */
internal class ReadAloudScrollPreview(
    source: DataSource,
    initial: TextPage,
    private val session: ReadBook.ProgressSyncToken,
) : DataSource by source {
    @Volatile
    var page = initial
        private set
    var position = initial.chapterPosition
        private set
    @Volatile
    private var previous = source.prevChapter?.takeIf { it.position == initial.textChapter.position - 1 }
    @Volatile
    private var next = source.nextChapter?.takeIf { it.position == initial.textChapter.position + 1 }
    private var loading: Job? = null

    val isCurrent get() = ReadBook.isProgressSyncCurrent(session)
    override val pageIndex get() = page.index
    override val currentChapter get() = page.textChapter
    override val prevChapter get() = previous ?: loaded(currentChapter.position - 1)
    override val nextChapter get() = next ?: loaded(currentChapter.position + 1)
    override fun hasPrevChapter() = currentChapter.position > 0
    override fun hasNextChapter() = currentChapter.position < ReadBook.simulatedChapterSize - 1

    private fun loaded(index: Int) = ReadBook.textChapter(index - ReadBook.durChapterIndex)
        ?.takeIf { it.position == index && it.chapter.bookUrl == session.book.bookUrl }

    /** 手动滚动刚开始时，相邻章可能还在排版。保留后来加载的章节，避免朗读走远后无法滑回。 */
    fun retainNeighbors() {
        val index = currentChapter.position
        if (previous == null) previous = loaded(index - 1)
        if (next == null) next = loaded(index + 1)
    }

    fun chapterAt(index: Int): TextChapter? = when (index - currentChapter.position) {
        -1 -> prevChapter
        0 -> currentChapter
        1 -> nextChapter
        else -> null
    }?.takeIf { it.position == index && it.chapter.bookUrl == session.book.bookUrl }

    fun moveToChapterPosition(index: Int, offset: Int): Boolean {
        val target = chapterAt(index)?.getPageByReadPos(offset) ?: return false
        return moveTo(target, offset)
    }

    suspend fun chapterForSelection(index: Int): TextChapter? =
        chapterAt(index)?.takeIf { it.isCompleted } ?: loadChapter(index)

    private suspend fun loadChapter(index: Int): TextChapter? = try {
        ReadBook.loadScrollPreview(session, index)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.put("加载滚动浏览章节失败", e)
        null
    }

    fun openAdjacentChapter(direction: Int) {
        val target = currentChapter.position + direction
        if (target in 0 until ReadBook.chapterSize) ReadBook.openChapter(target)
    }

    fun moveTo(target: TextPage, offset: Int? = null): Boolean {
        if (!isCurrent || !target.isCompleted || target.isMsgPage || target.lineSize == 0 ||
            target.textChapter.chapter.bookUrl != session.book.bookUrl
        ) return false
        val old = currentChapter
        page = target
        position = offset ?: target.chapterPosition
        if (old.position != currentChapter.position) {
            val direction = currentChapter.position - old.position
            loading?.cancel()
            val index = currentChapter.position + direction
            val neighbor = loaded(index)
            previous = if (direction > 0) old else neighbor
            next = if (direction < 0) old else neighbor
            if (index in 0 until ReadBook.chapterSize && neighbor == null) {
                loading = ReadBook.launch {
                    val chapter = loadChapter(index) ?: return@launch
                    if (direction > 0) next = chapter else previous = chapter
                    upContent(direction, resetPageOffset = false)
                }
            }
        }
        return true
    }

    fun close() {
        loading?.cancel()
    }
}
