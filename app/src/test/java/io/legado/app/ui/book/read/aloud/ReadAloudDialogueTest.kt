package io.legado.app.ui.book.read.aloud

import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.help.config.ReadAloudDialogueSettings
import io.legado.app.help.config.ReadAloudPlayerDisplaySettings
import io.legado.app.help.tts.ReadAloudCursor
import io.legado.app.help.tts.readAloudCharacter
import io.legado.app.ui.book.character.ChapterStoryboard
import io.legado.app.ui.book.character.StoryboardScene
import io.legado.app.ui.book.character.StoryboardSegment
import io.legado.app.ui.book.character.StoryboardSegmentType
import org.junit.Assert.*
import org.junit.Test

class ReadAloudDialogueTest {
    private val lead = BookCharacter(
        id = 13L, name = "小宁", roleTag = BookCharacter.RoleTag.FEMALE_LEAD, avatarUri = "n.png",
    )
    private val other = BookTtsCastRole(id = 13L, name = "司机")
    private val linked = BookTtsCastRole(id = 41L, name = "阿宁", linkedCharacterId = lead.id)

    private fun board(vararg parts: StoryboardSegment) = ChapterStoryboard(
        "测试", listOf(StoryboardScene(0, "", "", emptyList(), parts.toList())),
    )

    private fun speech(start: Int, value: String, role: BookTtsCastRole) = StoryboardSegment(
        type = StoryboardSegmentType.DIALOGUE, paragraphIndex = 0, text = value,
        speakerName = role.name, castRoleId = role.id, evidence = "", start = start,
    )

    @Test fun keepsParagraphAndRawOffsetsIncludingBlankLinesAndGaps() {
        val prefix = "章名\n\n  \n"
        val first = "“几点？”"
        val second = "「到了。」"
        val text = prefix + "她说：" + first + "他答：" + second + "尾声"
        val chapter = readAloudDialogue(
            text, board(
                speech(6 + first.length, second, other).copy(paragraphIndex = 2),
                speech(3, first, linked).copy(paragraphIndex = 2),
            ), listOf(lead), listOf(other, linked),
        )
        assertEquals(listOf("章名", "她说：", "几点？", "他答：", "到了。", "尾声"), chapter.lines.map { it.text })
        val question = chapter.lines[2]
        assertEquals(text.indexOf(first), question.start)
        assertEquals(text.indexOf("几点"), question.displayStart)
        assertEquals(1, question.paragraph)
        assertEquals(2, chapter.indexAt(question.start))
        assertEquals(4, chapter.indexAt(text.indexOf(second)))
        assertEquals("小宁", question.speaker?.name)
        assertEquals("n.png", question.speaker?.avatarUri)
        assertEquals(question.speaker?.key, chapter.rightSpeaker)
        assertNull(chapter.lines[4].speaker?.avatarUri)
        assertNotEquals(question.speaker?.key, chapter.lines[4].speaker?.key)
    }

    @Test fun repeatedRoleKeepsItsSideAndGuestDoesNotBorrowThePortrait() {
        val chapter = readAloudDialogue(
            "甲乙丙", board(
                speech(0, "甲", linked),
                speech(1, "乙", linked).copy(type = StoryboardSegmentType.THOUGHT),
                speech(2, "丙", linked).copy(
                    identityType = StoryboardSegment.IdentityType.GUEST, speakerId = lead.id, guestToken = "guest",
                ),
            ), listOf(lead), listOf(linked),
        )
        assertSame(chapter.lines.first().speaker, chapter.lines[1].speaker)
        assertTrue(chapter.lines[1].thought)
        assertNull(chapter.lines.last().speaker?.avatarUri)
        assertNotEquals(chapter.rightSpeaker, chapter.lines.last().speaker?.key)
    }

    @Test fun invalidOrOverlappingRangesNeverLoseNarration() {
        for (story in listOf(
            null, board(speech(1, "旧", other)), board(speech(0, "开头", linked), speech(1, "头", other)),
        )) {
            val chapter = readAloudDialogue(" 开头 ".trim(), story, emptyList(), emptyList())
            assertEquals("开头", chapter.lines.single().text)
            assertNull(chapter.lines.single().speaker)
        }
        assertEquals(-1, readAloudDialogue(" \n\n", null, emptyList(), emptyList()).indexAt(0))
    }

    @Test fun seekPreviewAndReleaseSelectTheSameLineWithoutSpeakingTheFirstCharacter() {
        val text = "甲乙丙丁\n  戊己"
        val paragraphs = readAloudSubtitleParagraphs(text)
        val second = paragraphs[1]
        val chapter = DialogueChapter(
            listOf(DialogueLine(0, 0, 0, "甲乙丙丁", null, false), DialogueLine(7, 7, 1, "戊己", null, false)),
            null,
        )
        val preview = ReadAloudCursor(second.displayStart)
        val released = second.displayCursor(ReadAloudCursor(second.range.first))
        assertEquals(preview, released)
        assertEquals(1, chapter.indexAt(released.start))
        assertEquals(0, chapter.lines[1].visibleEnd(released.endExclusive))
        val spoken = readAloudCharacter(text, 7, 0)
        assertEquals(1, chapter.lines[1].visibleEnd(spoken.endExclusive))
        val lastOnLine = readAloudCharacter(text, 1, 0)
        assertEquals(1, paragraphs.first().displayOffset(lastOnLine.start))
        assertEquals(2, chapter.lines.first().visibleEnd(lastOnLine.endExclusive))
    }

    @Test fun revealDoesNotSplitEmojiOrLoseTheTrailingCharacter() {
        val line = DialogueLine(2, 4, 1, "😀甲", null, false)
        assertEquals(2, line.visibleEnd(5))
        assertEquals(3, line.visibleEnd(7))
        assertEquals(3, line.visibleEnd(100))
    }

    @Test fun shortLastLinesOnlyGiveUpALittleWidth() {
        assertEquals(236, dialogueWrapCandidate(236, 17f, 85f))
        assertEquals(214, dialogueWrapCandidate(236, 17f, 34f))
        assertEquals(126, dialogueWrapCandidate(144, 23f, 23f))
        assertEquals(100, dialogueWrapCandidate(100, 23f, 23f))
    }

    @Test fun dialogueAnchorKeepsTheSentenceAboveTheExpandedControls() {
        val center = dialogueScrollOffset(757, 48, 207, 379, 62, 30, false)
        assertEquals(371, 379 + 31 - center)
        val offset = dialogueScrollOffset(517, 48, 181, 259, 186, 30, false)
        val top = 259 - offset
        assertTrue(top > 48)
        assertTrue(top + 186 < 517 - 181)
        val first = dialogueScrollOffset(517, 48, 181, 315, 600, 40, true)
        val last = dialogueScrollOffset(517, 48, 181, 315, 600, 570, true)
        assertEquals(530, last - first)
        assertTrue(315 - last + 570 < 517 - 181)
    }

    @Test fun voiceModeSetsPageOrderAndOnlyResetsAnUnavailablePage() {
        val single = ReadAloudPlayerDisplaySettings(showSubtitle = false)
        val multi = single.copy(dialogue = ReadAloudDialogueSettings())
        val cover = ReadAloudPlayerPage.COVER
        val text = ReadAloudPlayerPage.TEXT
        val dialogue = ReadAloudPlayerPage.DIALOGUE
        assertEquals(cover, ReadAloudPlayerUiState(displaySettings = multi).page)
        assertEquals(listOf(cover, text), single.pages)
        assertEquals(listOf(dialogue, cover, text), multi.pages)
        assertEquals(cover, single.resolvePage(dialogue))
        assertEquals(text, single.resolvePage(text))
        assertEquals(text, multi.resolvePage(text))
        assertEquals(dialogue, multi.resolvePage(dialogue))
        for (display in listOf(single, multi)) {
            val fixed = display.copy(showPageIndicator = false)
            assertEquals(listOf(cover), fixed.pages)
            assertEquals(cover, fixed.resolvePage(text))
            assertEquals(cover, fixed.resolvePage(dialogue))
        }
    }
}
