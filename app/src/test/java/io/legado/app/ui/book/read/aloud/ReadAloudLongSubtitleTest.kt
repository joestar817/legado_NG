package io.legado.app.ui.book.read.aloud

import com.google.gson.Gson
import com.google.gson.JsonObject
import io.legado.app.help.tts.estimateReadAloudSpeechOffset
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ReadAloudLongSubtitleTest {
    @Test fun completeSubtitleRetainsEveryCharacterAndAbsoluteOffsets() {
        val long = "开头😀" + "测试长段文字，前后完整。".repeat(180) + "最后一句"
        val text = "标题\n\n  \n　　" + long + "  \n下一段\n"
        val paragraphs = readAloudSubtitleParagraphs(text)
        assertEquals(3, paragraphs.size)
        val active = paragraphs[1]
        assertEquals(long, active.text)
        assertTrue(active.text.length > 2000)
        assertEquals(text.indexOf(long), active.displayStart)
        val emoji = active.displayStart + long.indexOf("😀")
        assertEquals(long.indexOf("😀"), active.displayOffset(emoji + 1))
        assertEquals(0, active.displayOffset(active.range.first))
        assertEquals(active.text.lastIndex, active.displayOffset(active.range.last))
        assertEquals("下一段", paragraphs[2].text)
        for (paragraph in paragraphs) {
            assertEquals(paragraph.text, text.substring(paragraph.displayStart, paragraph.displayStart + paragraph.text.length))
        }
    }

    @Test fun scrollTargetKeepsAllLinesVisibleAcrossViewportSizesAndReachesTail() {
        for (lineHeight in listOf(23, 34, 60)) {
            val n = 87
            val textHeight = n * lineHeight
            for (viewport in listOf(lineHeight, lineHeight * 3, lineHeight * 9, textHeight + 100)) {
                var previous = 0
                for (line in 0 until n) {
                    val top = line * lineHeight
                    val bottom = top + lineHeight
                    val offset = readAloudSubtitleScrollOffset(textHeight, viewport, top, bottom)
                    assertTrue("line $line / $viewport: $offset", offset <= top && bottom <= offset + viewport)
                    assertTrue(offset >= previous)
                    assertTrue(offset <= (textHeight - viewport).coerceAtLeast(0))
                    previous = offset
                }
                assertEquals((textHeight - viewport).coerceAtLeast(0), previous)
            }
        }
    }

    @Test fun audioClockEstimateNeverRunsPastTheCurrentItem() {
        assertEquals(0, estimateReadAloudSpeechOffset(100, 1000, 0))
        assertEquals(0, estimateReadAloudSpeechOffset(100, -100, 2000))
        assertEquals(25, estimateReadAloudSpeechOffset(100, 500, 2000))
        assertEquals(50, estimateReadAloudSpeechOffset(100, 1000, 2000))
        assertEquals(99, estimateReadAloudSpeechOffset(100, 2000, 2000))
        assertEquals(99, estimateReadAloudSpeechOffset(100, 9999, 2000))
    }

    @Test fun realChapterParagraphsRemainComplete() {
        val dir = System.getProperty("subtitleFixtures")?.let(::File)
        assumeTrue(dir?.isDirectory == true)
        val real = Gson().fromJson(File(dir, "real-current-chapter.json").readText().removePrefix("\uFEFF"), JsonObject::class.java)
        val chapters = mutableListOf(real.get("title").asString to real.getAsJsonArray("paragraphs").map { it.asString })
        val matrix = File(requireNotNull(dir).parentFile,"tts-unified-20261223")
        for (label in listOf("basic","next","mimo","fish","step-long","english","english-next","classical")) {
            val data = Gson().fromJson(File(matrix,"$label-mapped.json").readText(), JsonObject::class.java)
            chapters += label to data.getAsJsonArray("paragraphs").map { it.asJsonObject.get("text").asString }
        }
        for ((name, raw) in chapters) {
            val text = raw.joinToString("\n")
            val rendered = readAloudSubtitleParagraphs(text)
            assertEquals(raw.map { it.trim() }.filter { it.isNotBlank() }, rendered.map { it.text })
            assertTrue(rendered.all { text.substring(it.displayStart, it.displayStart + it.text.length) == it.text })
            val longest = rendered.maxOf { it.text.length }
            println("Subtitle $name: paragraphs=${rendered.size}, longest=$longest, over160=${rendered.count { it.text.length > 160 }}")
        }
    }
}
