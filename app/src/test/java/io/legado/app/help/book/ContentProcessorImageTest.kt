package io.legado.app.help.book

import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.model.ParagraphCommentIconParser
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class ContentProcessorImageTest {
    private val book = Book(
        bookUrl = "test:illustrations", origin = "test:source", name = "插图净化", type = BookType.text,
    ).apply {
        setUseReplaceRule(true)
        setRemoveSameTitle(false)
    }
    private val chapter = BookChapter(bookUrl = book.bookUrl, url = "test:chapter", title = "第一章")

    @Test
    fun orderedRulesCanRewriteAndRemoveImagesWithoutChangingTheBubbleAction() {
        val svg = Base64.getEncoder().encodeToString("<svg><text>61</text></svg>".toByteArray())
        val src = """data:image/svg+xml;base64,$svg,{"click":"fqShowReviews('b','c',2,'')","style":"TEXT"}"""
        val bubble = """<img src="$src">"""
        val image = """<img src="https://old.example/cover.png">"""
        val rules = arrayOf(
            ReplaceRule(id = 15701, order = 1, scope = book.name, pattern = "不存在", replacement = "无"),
            ReplaceRule(id = 15702, order = 2, scope = book.name, pattern = "old.example",
                replacement = "new.example", isRegex = false),
            ReplaceRule(id = 15703, order = 3, scope = book.name, pattern = """new\.example/(cover)""",
                replacement = "new.example/edited-\$1"),
            ReplaceRule(id = 15704, order = 4, scope = book.name, pattern = "ad.png", isRegex = false),
        )
        val dao = appDb.replaceRuleDao
        dao.insert(*rules)
        try {
            val processor = ContentProcessor.get(book)
            processor.upReplaceRules()
            val input = "  甲$image$bubble<img src=\"ad.png\">乙  "
            val expected = ReadBookConfig.paragraphIndent +
                "甲<img src=\"https://new.example/edited-cover.png\">${bubble}乙"
            val result = processor.getContent(book, chapter, input, includeTitle = false)
            assertEquals(listOf(expected), result.textList)
            assertEquals(rules.drop(1).map { it.id }, result.effectiveReplaceRules?.map { it.id })
            assertEquals("61", ParagraphCommentIconParser.displayText(src))
        } finally {
            dao.delete(*rules)
            ContentProcessor.get(book).upReplaceRules()
        }
    }

    @Test
    fun paragraphBoundariesPreserveIndentationAndUtf16SourceOffsets() {
        val raw = "　 \n\t😀第一段　\r\n\n　<img src=\"one.png\"> \n  末段\r\n"
        val trace = ContentPositionMap(raw)
        val processor = ContentProcessor.get(book)
        val indent = ReadBookConfig.paragraphIndent
        val result = processor.getContent(book, chapter, raw, includeTitle = false, positionMap = trace)
        assertEquals(listOf("${indent}😀第一段", "${indent}<img src=\"one.png\">", "${indent}末段"), result.textList)
        assertEquals(result.toString(), trace.text)
        val offset = trace.text.indexOf("one.png")
        assertEquals(raw.indexOf("one.png"), trace.sourcePosition(offset, ContentPositionMap.Affinity.AFTER))
        assertEquals(listOf(chapter.title) + result.textList, processor.getContent(book, chapter, raw).textList)
    }

    @Test
    fun aSingleAlreadyIndentedImageDoesNotNeedAnotherChapterString() {
        val raw = ReadBookConfig.paragraphIndent + "<img src=\"data:image/png;base64," + "QUJD".repeat(16384) + "\">"
        val result = ContentProcessor.get(book).getContent(book, chapter, raw, includeTitle = false)
        assertSame(raw, result.textList.single())
        assertSame(raw, result.toString())
    }
}
