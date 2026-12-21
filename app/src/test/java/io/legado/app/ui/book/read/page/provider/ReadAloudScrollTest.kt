package io.legado.app.ui.book.read.page.provider

import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.page.api.DataSource
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextPage
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [35], application = InterfaceFontTestApplication::class, manifest = Config.NONE,
    shadows = [ReadAloudScrollTest.FixtureLayout::class]
)
class ReadAloudScrollTest {
    // 用例直接提供排好的页。避免创建 TextPage 时额外读取设备字体、默认样式和主题资源。
    @Implements(value = ChapterProvider::class, isInAndroidSdk = false)
    class FixtureLayout {
        @Implementation
        fun upStyle() = Unit
    }

    private val book = Book(bookUrl = "local:scroll-test")
    private val first = chapter(0)
    private val second = chapter(1)
    private val source = object : DataSource {
        override var isScroll = true
        override val currentChapter get() = ReadBook.curTextChapter
        override val prevChapter get() = ReadBook.prevTextChapter
        override val nextChapter get() = ReadBook.nextTextChapter
        override fun hasNextChapter() = ReadBook.durChapterIndex == 0
        override fun hasPrevChapter() = ReadBook.durChapterIndex == 1
        override fun upContent(relativePosition: Int, resetPageOffset: Boolean) {
            assertFalse(resetPageOffset)
        }
    }
    private val pages = TextPageFactory(source)

    @Before
    fun setUp() {
        ReadBook.book = book
        ReadBook.chapterSize = 2
        ReadBook.simulatedChapterSize = 2
        speak(first, 1)
    }

    @After
    fun tearDown() {
        pages.endScrollPreview()
        pages.clearScrollHighlight()
        ReadBook.book = null
        ReadBook.curTextChapter = null
        ReadBook.prevTextChapter = null
        ReadBook.nextTextChapter = null
        ReadBook.durChapterIndex = 0
        ReadBook.durChapterPos = 0
        ReadBook.chapterSize = 0
        ReadBook.simulatedChapterSize = 0
    }

    @Test
    fun scrollingBackAndRenderingNeighborsNeverErasesTheActiveParagraph() {
        speak(first, 2)
        val speaking = pages.curPage
        pages.startScrollPreview(speaking)
        assertTrue(pages.moveToNext(true))
        assertSame(speaking, pages.prevPage)
        assertTrue(speaking.getLine(0).isReadAloud)
        repeat(3) { assertTrue(pages.moveToPrev(true)) }
        assertSame(speaking, pages.nextPlusPage)
        assertTrue(speaking.hasReadAloudSpan)
        assertTrue(pages.moveToNext(true))
        assertSame(speaking, pages.nextPage)
        assertTrue(pages.moveToNext(true))
        assertSame(speaking, pages.curPage)
        assertTrue(speaking.getLine(0).isReadAloud)
        assertEquals(2, ReadBook.durPageIndex)
        assertEquals(speaking.chapterPosition + 1, ReadBook.durChapterPos)
    }

    @Test
    fun partialDragHoldsTheViewportWhileSpeechAdvancesUntilOriginalIsRequested() {
        val visible = pages.curPage
        pages.startScrollPreview(visible)
        speak(first, 1, 1)
        assertFalse(visible.getLine(0).isReadAloud)
        assertTrue(visible.getLine(1).isReadAloud)
        speak(first, 2)
        assertSame(visible, pages.curPage)
        assertFalse(visible.hasReadAloudSpan)
        assertTrue(pages.nextPage.getLine(0).isReadAloud)
        pages.endScrollPreview()
        assertSame(first.pages[2], pages.curPage)
        assertTrue(pages.curPage.getLine(0).isReadAloud)
        speak(first, 3)
        assertSame(first.pages[3], pages.curPage)
        assertFalse(first.pages[2].hasReadAloudSpan)
    }

    @Test
    fun browsingAcrossChaptersDoesNotChangePlaybackOrMarkTheSameOffsetInAnotherChapter() {
        speak(first, 3)
        pages.startScrollPreview(pages.curPage)
        assertTrue(pages.moveToNext(true))
        assertSame(second.pages[0], pages.curPage)
        assertSame(first, ReadBook.curTextChapter)
        assertEquals(0, ReadBook.durChapterIndex)
        assertTrue(pages.prevPage.hasReadAloudSpan)
        assertFalse(pages.curPage.hasReadAloudSpan)
        speak(first, 0)
        assertFalse(pages.curPage.hasReadAloudSpan)
        assertTrue(pages.moveToPrev(true))
        assertSame(first.pages[3], pages.curPage)
        speak(second, 0)
        assertSame(first.pages[3], pages.curPage)
        assertTrue(pages.nextPage.getLine(0).isReadAloud)
        assertFalse(first.pages[0].hasReadAloudSpan)
        pages.endScrollPreview()
        assertSame(second.pages[0], pages.curPage)
    }

    @Test
    fun longParagraphSpansPagesAndPauseClearsEveryMarkedPart() {
        val current = chapter(0, split = true)
        speak(current, 0, 1)
        assertFalse(pages.curPage.getLine(0).isReadAloud)
        assertTrue(pages.curPage.getLine(1).isReadAloud)
        assertTrue(pages.nextPage.getLine(0).isReadAloud)
        assertFalse(pages.nextPage.getLine(1).isReadAloud)
        pages.clearScrollHighlight()
        assertTrue(current.pages.none { it.hasReadAloudSpan || it.lines.any { line -> line.isReadAloud } })
        speak(current, 1, 0)
        assertTrue(pages.prevPage.getLine(1).isReadAloud)
        assertTrue(pages.curPage.getLine(0).isReadAloud)
    }

    @Test
    fun layoutPositionCanMoveBetweenChaptersWithoutChangingTheSpokenOffset() {
        pages.startScrollPreview(pages.curPage)
        val preview = requireNotNull(pages.scrollPreview)
        val spoken = ReadBook.durChapterPos
        val visible = second.pages[0].getLine(1).chapterPosition + 2
        assertTrue(preview.moveToChapterPosition(1, visible))
        pages.updateScrollHighlight(first, spoken)
        assertSame(second, preview.currentChapter)
        assertEquals(visible, preview.position)
        assertEquals(spoken, ReadBook.durChapterPos)
        assertSame(first.pages[1].getLine(0), pages.scrollAloudLine)
        assertFalse(second.pages[0].hasReadAloudSpan)
        assertTrue(preview.moveToChapterPosition(0, spoken - 1))
        assertEquals(spoken - 1, preview.position)
        assertTrue(pages.curPage.hasReadAloudSpan)
        assertFalse(preview.moveToChapterPosition(3, 1))
        assertSame(first, preview.currentChapter)
    }

    @Test
    fun playbackPageTurnCannotLeaveHalfOfALongParagraphUnmarked() {
        val chapter = chapter(0, split = true)
        speak(chapter, 0, 1)
        pages.startScrollPreview(pages.curPage)
        // ReadBook.moveToNextPage clears the previous page before sending progress.
        chapter.pages[0].removePageAloudSpan()
        speak(chapter, 1, 0)
        assertTrue(pages.curPage.getLine(1).isReadAloud)
        assertTrue(pages.nextPage.getLine(0).isReadAloud)
        assertFalse(pages.nextPage.getLine(1).isReadAloud)
    }

    @Test
    fun adjacentChapterLoadedAfterTheDragRemainsReadableWhenSpeechMovesFarAway() {
        ReadBook.nextTextChapter = null
        pages.startScrollPreview(pages.curPage)
        ReadBook.nextTextChapter = second
        pages.updateScrollHighlight(first, ReadBook.durChapterPos)
        ReadBook.simulatedChapterSize = 4
        ReadBook.chapterSize = 4
        val later = chapter(3)
        ReadBook.prevTextChapter = chapter(2)
        ReadBook.curTextChapter = later
        ReadBook.nextTextChapter = null
        ReadBook.durChapterIndex = 3
        ReadBook.durChapterPos = 1
        pages.updateScrollHighlight(later, 1)
        repeat(3) { assertTrue(pages.moveToNext(true)) }
        assertSame(second.pages[0], pages.curPage)
        assertSame(later, ReadBook.curTextChapter)
        assertFalse(pages.curPage.hasReadAloudSpan)
    }

    @Test
    fun newBookCannotReuseTheOldViewport() {
        pages.startScrollPreview(pages.curPage)
        ReadBook.book = Book(bookUrl = "local:other")
        assertNull(pages.scrollPreview)
    }

    @Test
    fun nonScrollingTurnsStillClearAdjacentPagesAndCannotStartAPreview() {
        source.isScroll = false
        pages.startScrollPreview(pages.curPage)
        assertNull(pages.scrollPreview)
        val marked = pages.curPage
        ReadBook.durChapterPos = first.pages[2].chapterPosition
        assertSame(marked, pages.prevPage)
        assertFalse(marked.hasReadAloudSpan)
        marked.upPageAloudSpan(1)
        ReadBook.durChapterPos = 0
        assertSame(marked, pages.nextPage)
        assertFalse(marked.hasReadAloudSpan)
    }

    private fun speak(chapter: TextChapter, page: Int, line: Int = 0) {
        ReadBook.curTextChapter = chapter
        ReadBook.prevTextChapter = first.takeIf { chapter.position > 0 }
        ReadBook.nextTextChapter = second.takeIf { chapter.position == 0 }
        ReadBook.durChapterIndex = chapter.position
        ReadBook.durChapterPos = chapter.pages[page].getLine(line).chapterPosition + 1
        pages.updateScrollHighlight(chapter, ReadBook.durChapterPos)
    }

    private fun chapter(index: Int, split: Boolean = false) = TextChapter(
        BookChapter(bookUrl = book.bookUrl, index = index), index, "章节", 2,
        false, emptyList(), false, false, null
    ).apply {
        var position = 0
        var paragraph = 1
        repeat(4) { number ->
            val page = TextPage(index = number, chapterIndex = index, text = "")
            page.textChapter = this
            repeat(2) { row ->
                val end = !split || number != 0 || row != 1
                val line = TextLine(
                    text = "第${paragraph}段", paragraphNum = paragraph, chapterPosition = position,
                    pagePosition = page.text.length, isParagraphEnd = end
                )
                page.addLine(line)
                page.text += line.text + if (end) "\n" else ""
                position += line.text.length + if (end) 1 else 0
                if (end) paragraph++
            }
            page.isCompleted = true
            (pages as MutableList<TextPage>).add(page)
        }
        isCompleted = true
    }
}
