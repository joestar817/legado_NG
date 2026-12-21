package io.legado.app.ui.book.read.page.provider

import io.legado.app.R
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.page.api.DataSource
import io.legado.app.ui.book.read.page.api.PageFactory
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.entities.TextPage
import splitties.init.appCtx

class TextPageFactory(dataSource: DataSource) : PageFactory<TextPage>(dataSource) {

    private val keepSwipeTip = appCtx.getString(R.string.keep_swipe_tip)

    @Volatile
    private var preview: ReadAloudScrollPreview? = null
    internal val scrollPreview get() = preview?.takeIf { it.isCurrent }
    private val pages: DataSource get() = scrollPreview ?: dataSource

    internal fun startScrollPreview(page: TextPage) {
        if (scrollPreview != null || !dataSource.isScroll || page.isMsgPage || page.lineSize == 0) return
        val book = ReadBook.book ?: return
        if (page.textChapter.chapter.bookUrl != book.bookUrl) return
        val token = ReadBook.captureProgressSync(book) ?: return
        endScrollPreview()
        preview = ReadAloudScrollPreview(dataSource, page, token)
    }

    internal fun endScrollPreview() {
        preview?.close()
        preview = null
    }

    private val highlightedPages = ArrayList<TextPage>()
    internal val scrollAloudLine get() = highlightedPages.firstOrNull()?.lines?.firstOrNull { it.isReadAloud }

    internal fun clearScrollHighlight() {
        highlightedPages.forEach { it.removePageAloudSpan() }
        highlightedPages.clear()
    }

    /** 进度来自朗读所在章。手动浏览时即使同一章重新排过版，也只标记屏幕使用的那份正文。 */
    internal fun updateScrollHighlight(speaking: TextChapter?, position: Int) {
        val preview = scrollPreview
        if (preview == null && this.preview != null) endScrollPreview()
        preview?.retainNeighbors()
        val chapter = if (preview == null || speaking == null) speaking else
            preview.chapterAt(speaking.position)?.takeIf { it.chapter.bookUrl == speaking.chapter.bookUrl }
        val page = chapter?.getPageByReadPos(position)
        val line = page?.lines?.firstOrNull { it.paragraphNum > 0 && position in it.chapterIndices }
        if (line?.isReadAloud == true && highlightedPages.any { it === page } &&
            highlightedPages.all { it.hasReadAloudSpan }
        ) return
        clearScrollHighlight()
        if (page == null) return
        // 正常排版的长段可以横跨多个内部分页，滚动时两半可能同时可见。
        val paragraph = if (line != null && chapter.isCompleted) {
            chapter.paragraphs.getOrNull(line.paragraphNum - 1)
        } else null
        if (paragraph == null) {
            page.upPageAloudSpan(position - page.chapterPosition)
            highlightedPages.add(page)
        } else {
            for (part in paragraph.textLines) {
                part.isReadAloud = true
                if (highlightedPages.lastOrNull() !== part.textPage) highlightedPages.add(part.textPage)
            }
        }
    }

    // 滚动时相邻页可能正在屏幕上，不能在预绘或取页时清除正在朗读的段落。
    private fun TextPage.forPreview() = if (dataSource.isScroll) this else removePageAloudSpan()

    override fun hasPrev(): Boolean = with(pages) {
        return hasPrevChapter() || pageIndex > 0
    }

    override fun hasNext(): Boolean = with(pages) {
        return hasNextChapter() || (currentChapter != null && currentChapter?.isLastIndex(pageIndex) != true)
    }

    override fun hasNextPlus(): Boolean = with(pages) {
        return hasNextChapter() || pageIndex < (currentChapter?.pageSize ?: 1) - 2
    }

    override fun moveToFirst() {
        ReadBook.setPageIndex(0)
    }

    override fun moveToLast() = with(dataSource) {
        currentChapter?.let {
            if (it.pageSize == 0) {
                ReadBook.setPageIndex(0)
            } else {
                ReadBook.setPageIndex(it.pageSize.minus(1))
            }
        } ?: ReadBook.setPageIndex(0)
    }

    override fun moveToNext(upContent: Boolean): Boolean = with(pages) {
        return if (hasNext()) {
            val pageIndex = pageIndex
            if (this is ReadAloudScrollPreview) {
                if (!moveTo(nextPage)) return@with false
            } else if (currentChapter == null || currentChapter?.isLastIndex(pageIndex) == true) {
                if ((currentChapter == null || isScroll) && nextChapter == null) {
                    return@with false
                }
                ReadBook.moveToNextChapter(upContent, false, restartReadAloud = !isScroll)
            } else {
                if (pageIndex < 0 || currentChapter?.isLastIndexCurrent(pageIndex) == true) {
                    return@with false
                }
                ReadBook.setPageIndex(pageIndex.plus(1))
            }
            if (upContent) upContent(resetPageOffset = false)
            true
        } else
            false
    }

    override fun moveToPrev(upContent: Boolean): Boolean = with(pages) {
        return if (hasPrev()) {
            if (this is ReadAloudScrollPreview) {
                if (pageIndex <= 0 && prevChapter?.isCompleted != true) return@with false
                if (!moveTo(prevPage)) return@with false
            } else if (pageIndex <= 0) {
                if (currentChapter == null && prevChapter == null) {
                    return@with false
                }
                if (prevChapter != null && prevChapter?.isCompleted == false) {
                    return@with false
                }
                ReadBook.moveToPrevChapter(
                    upContent, upContentInPlace = false, restartReadAloud = !isScroll
                )
            } else {
                if (currentChapter == null) {
                    return@with false
                }
                ReadBook.setPageIndex(pageIndex.minus(1))
            }
            if (upContent) upContent(resetPageOffset = false)
            true
        } else
            false
    }

    override val curPage: TextPage
        get() = with(pages) {
            ReadBook.msg?.let {
                return@with TextPage(text = it).format()
            }
            currentChapter?.let {
                return@with it.getPage(pageIndex)
                    ?: TextPage(title = it.title).apply { textChapter = it }.format()
            }
            return TextPage().format()
        }

    override val nextPage: TextPage
        get() = with(pages) {
            ReadBook.msg?.let {
                return@with TextPage(text = it).format()
            }
            currentChapter?.let {
                val pageIndex = pageIndex
                if (pageIndex < it.pageSize - 1) {
                    return@with it.getPage(pageIndex + 1)?.forPreview()
                        ?: TextPage(title = it.title).format()
                }
                if (!it.isCompleted) {
                    return@with TextPage(title = it.title).format()
                }
            }
            nextChapter?.let {
                return@with it.getPage(0)?.forPreview()
                    ?: TextPage(title = it.title).format()
            }
            return TextPage().format()
        }

    override val prevPage: TextPage
        get() = with(pages) {
            ReadBook.msg?.let {
                return@with TextPage(text = it).format()
            }
            currentChapter?.let {
                val pageIndex = pageIndex
                if (pageIndex > 0) {
                    return@with it.getPage(pageIndex - 1)?.forPreview()
                        ?: TextPage(title = it.title).format()
                }
                if (!it.isCompleted) {
                    return@with TextPage(title = it.title).format()
                }
            }
            prevChapter?.let {
                return@with it.lastPage?.forPreview()
                    ?: TextPage(title = it.title).format()
            }
            return TextPage().format()
        }

    override val nextPlusPage: TextPage
        get() = with(pages) {
            currentChapter?.let {
                val pageIndex = pageIndex
                if (pageIndex < it.pageSize - 2) {
                    return@with it.getPage(pageIndex + 2)?.forPreview()
                        ?: TextPage(title = it.title).format()
                }
                if (!it.isCompleted) {
                    return@with TextPage(title = it.title).format()
                }
                nextChapter?.let { nc ->
                    if (pageIndex < it.pageSize - 1) {
                        return@with nc.getPage(0)?.forPreview()
                            ?: TextPage(title = nc.title).format()
                    }
                    return@with nc.getPage(1)?.forPreview()
                        ?: TextPage(text = keepSwipeTip).format()
                }
            }
            return TextPage().format()
        }
}
