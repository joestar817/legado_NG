package io.legado.app.help.tts

import com.google.gson.Gson
import io.legado.app.help.ai.AiTtsStoryboardHelper
import io.legado.app.help.ai.AiTtsStoryboardHelper.StoryboardCache
import io.legado.app.ui.book.character.ChapterStoryboard
import io.legado.app.ui.book.character.StoryboardScene
import io.legado.app.ui.book.character.StoryboardSegment
import io.legado.app.ui.book.character.StoryboardSegmentType
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class StoryboardPlaybackProjectionTest {
    private class Pages(val pages: List<String>) : ReadAloudPageText {
        override val size get() = pages.size
        override val paragraphs = emptyList<ReadAloudParagraph>()
        override fun textAt(index: Int) = pages[index]
    }

    @Test fun pageBreaksAndMediaDoNotConsumeChapterPositions() {
        val pages = Pages(listOf("标题\n\n", "", "袮“甲😀", "", "乙。”꧁\n", "后文", "", "。\n"))
        val whole = pages.readTextRange()
        val playback = pages.readTextRange(pageSplit = true).split('\n').filter { it.isNotEmpty() }
        val projection = ReadAloudParagraphProjection(whole, playback)
        assertEquals(listOf("标题", " “甲😀乙。” ", "后文。"), projection.sourceParagraphs)
        assertEquals(listOf("标题", " “甲😀", "乙。” ", "后文", "。"), playback)
        assertEquals(listOf(0, 4, 9, 14, 16), projection.slices.map { it.chapterPosition })
        for (slice in projection.slices) {
            assertEquals(playback[slice.playbackIndex], whole.substring(slice.chapterPosition, slice.chapterPosition + slice.sourceEnd - slice.sourceStart))
            assertEquals(slice.playbackIndex, projection.playbackIndexAt(slice.chapterPosition))
        }
        assertEquals(1, projection.playbackIndexAt(3)) // original blank line
        assertEquals(1, projection.playbackIndexAt(8)) // second UTF-16 code unit
        assertEquals(2, projection.playbackIndexAt(9)) // synthetic page break consumes no character
        assertEquals(3, projection.playbackIndexAt(13)) // newline following paragraph
    }

    @Test fun completeDialogueKeepsAllVoiceAndSceneMetadataWhenSplitAcrossPages() {
        val dialogue = "“我们遵守“规则”。”"
        val original = StoryboardSegment(
            type = StoryboardSegmentType.DIALOGUE,
            paragraphIndex = 1, text = dialogue, speakerName = "甲", evidence = "对话",
            speakerId = 7, castRoleId = 9, start = 1, end = dialogue.length + 1,
            performanceContext = listOf("场景"), performanceInstruction = "认真提醒",
            styleConcepts = listOf("坚定"), emotion = "neutral", emotionIntensity = .5f,
            voiceStage = "adult", guestToken = "guest"
        )
        val scene = StoryboardScene(3, "第一幕", "概述", listOf("甲"), listOf(original), "场景")
        val board = ChapterStoryboard("标题", listOf(scene), sourceCacheKey = "whole", sourceCacheRevision = 123)
        val text = "标题\n " + dialogue + " 后文\n"
        val playback = listOf("标题", " " + dialogue.take(5), dialogue.drop(5) + " 后文")
        val output = projectStoryboardForPlayback(board, text, playback)
        val segments = output.scenes.single().segments
        assertEquals(2, segments.size)
        assertEquals(dialogue, segments.joinToString("") { it.text })
        segments.forEach { segment ->
            assertEquals(original, segment.copy(paragraphIndex = original.paragraphIndex, start = original.start, end = original.end, text = original.text))
            assertEquals(segment.text, playback[segment.paragraphIndex].substring(segment.start, segment.end))
        }
        assertEquals(board, output.copy(scenes = output.scenes.map { it.copy(segments = scene.segments) }))
        assertSame(board, projectStoryboardForPlayback(board, text, listOf("标题", " " + dialogue + " 后文")))
    }

    @Test(expected = IllegalStateException::class)
    fun changedOrMissingPlaybackTextCannotReuseUnrelatedCoordinates() {
        ReadAloudParagraphProjection("原文\n下一段", listOf("原", "字", "下一段"))
    }

    @Test(expected = IllegalStateException::class)
    fun incompletePlaybackCannotSilentlyLoseTail() {
        ReadAloudParagraphProjection("原文\n下一段", listOf("原文", "下一"))
    }

    @Test fun replayCompleteRealChaptersAtDifferentPageBoundaries() {
        val dir = System.getProperty("pageProjectionFixtures")?.let(::File)
        assumeTrue("Real chapter matrix not configured", dir?.isDirectory == true)
        val names = listOf("basic", "next", "mimo", "fish", "step-long", "english", "english-next", "classical")
        for (name in names) {
            val cache = Gson().fromJson(File(dir,"$name-mapped.json").readText(Charsets.UTF_8), StoryboardCache::class.java)
            val board = with(AiTtsStoryboardHelper) { cache.toChapterStoryboard() }
            val text = cache.paragraphs.joinToString("\n") { it.text } + "\n"
            val plain = cache.paragraphs.map { it.text }
            assertSame(board, projectStoryboardForPlayback(board, text, plain))
            val original = board.scenes.flatMap { scene -> scene.segments.map { scene.index to it } }
            val originalStarts = ReadAloudParagraphProjection(text, plain).slices.map { it.chapterPosition }
            fun attribution(segments: List<Pair<Int,StoryboardSegment>>, starts: List<Int>): Map<Int, Pair<Int,StoryboardSegment>> {
                val result = mutableMapOf<Int, Pair<Int,StoryboardSegment>>()
                for ((sceneIndex, segment) in segments) {
                    val absolute = starts[segment.paragraphIndex] + segment.start
                    assertEquals(segment.text, text.substring(absolute, absolute + segment.text.length))
                    segment.text.forEachIndexed { offset, c ->
                        if (!c.isWhitespace()) {
                            val metadata = segment.copy(paragraphIndex = 0, start = 0, end = 0, text = "")
                            assertNull("overlapping segment $name at ${absolute+offset}", result.put(absolute+offset, sceneIndex to metadata))
                        }
                    }
                }
                return result
            }
            val expected = attribution(original, originalStarts)
            var variants = 0
            for (width in listOf(97, 211, 337)) {
                val pageStarts = (width until text.length step width).map {
                    if (text[it].isLowSurrogate() && text[it-1].isHighSurrogate()) it+1 else it
                }
                val pageLayout = LayoutReadAloudPageText(text, pageStarts)
                val pages = (0 until pageLayout.size).flatMap { listOf(pageLayout.textAt(it), "") }
                val projected = Pages(pages).readTextRange(pageSplit = true).split('\n').filter { it.isNotEmpty() }
                val projection = ReadAloudParagraphProjection(text, projected)
                val mapped = projectStoryboardForPlayback(board, text, projected)
                val actual = mapped.scenes.flatMap { scene -> scene.segments.map { scene.index to it } }
                assertEquals(expected, attribution(actual, projection.slices.map { it.chapterPosition }))
                assertEquals(board.sourceCacheKey, mapped.sourceCacheKey)
                assertEquals(board.sourceCacheRevision, mapped.sourceCacheRevision)
                for (slice in projection.slices) {
                    assertEquals(slice.playbackIndex, projection.playbackIndexAt(slice.chapterPosition))
                    assertEquals(projected[slice.playbackIndex], text.substring(slice.chapterPosition,slice.chapterPosition+slice.sourceEnd-slice.sourceStart))
                }
                variants++
            }
            println("Projection $name: chars=${text.length}, sourceSegments=${original.size}, voiced=${original.count{it.second.type!=StoryboardSegmentType.NARRATION}}, positions=${expected.size}, variants=$variants")
        }
    }
}
