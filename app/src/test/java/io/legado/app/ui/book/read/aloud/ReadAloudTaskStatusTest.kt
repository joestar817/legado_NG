package io.legado.app.ui.book.read.aloud

import io.legado.app.help.tts.ReadAloudTaskLog
import io.legado.app.help.tts.ReadAloudTaskLog.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadAloudTaskStatusTest {
    private val log = ReadAloudTaskLog { 1000L }
    private val task = log.start("book", 5, "本章", hasNext = true, preload = true)

    @Test fun statusFollowsChapterIndexEvenInReverseOrFilteredOrder() {
        task.audio(114, 8, 4)
        task.started(9)
        task.following.stage(Stage.WAIT_AUDIO)
        val snapshot = log.state.value
        assertEquals(ChapterStatus(ChapterIcon.GENERATING, "分镜中"), snapshot.chapterStatus(7, true))
        assertEquals(ChapterStatus(ChapterIcon.WAITING, "等待预合成"), snapshot.chapterStatus(6, false))
        assertEquals(ChapterStatus(ChapterIcon.AUDIO, "合成中 8/114", true), snapshot.chapterStatus(5, false))
        assertNull(snapshot.chapterStatus(4, false))
        assertNull(snapshot.forBook("other").chapterStatus(5, false))
        task.following.audio(10, 3, 2)
        task.following.started(4)
        assertEquals(ChapterStatus(ChapterIcon.AUDIO, "预合成中 3/10", true), log.state.value.chapterStatus(6, false))
    }

    @Test fun onlyActualSynthesisAnimatesTheWaveformAndCompletedChaptersReturnToMovieIcon() {
        fun marker() = checkNotNull(log.state.value.chapterStatus(5, generating = false, cached = true))
        assertEquals(ChapterStatus(ChapterIcon.STORYBOARD, "已分镜"), marker())
        task.audio(1)
        assertEquals(ChapterStatus(ChapterIcon.AUDIO, "准备音频 0/1"), marker())
        task.casting(true)
        assertEquals(ChapterIcon.CASTING, marker().icon)
        task.started(1)
        assertTrue(marker().synthesizing)
        task.finished(1)
        task.casting(false)
        assertFalse(marker().synthesizing)
        task.prepared(1, 1)
        assertEquals(ChapterStatus(ChapterIcon.STORYBOARD, "音频已就绪"), marker())
        assertEquals(ChapterIcon.GENERATING, log.state.value.chapterStatus(5, true, true)?.icon)
        assertEquals(ChapterStatus(ChapterIcon.AUDIO, "音频已就绪"), log.state.value.chapterStatus(5, false))
    }

    @Test fun timedTextDoesNotConfuseCastingSynthesisAndWaitingForPlayback() {
        task.audio(30, cached = 12, paragraph = 8)
        task.casting(true)
        task.started(15)
        task.started(13)
        val text = log.state.value.current!!.description(now = 48000, waitingSince = 43000)
        assertTrue(text.contains("分配发音人"))
        assertTrue(text.contains("13、15"))
        assertTrue(text.contains("47 秒"))
        assertTrue(text.contains("12/30"))
        assertTrue(text.contains("第 8 段"))
        assertTrue(text.contains("等待下一段音频 · 5 秒"))
    }

    @Test fun emptyAndPendingPreloadsAreNotShownAsCompleted() {
        assertNull(log.state.value.chapterStatus(6, false))
        task.following.stage(Stage.STORYBOARD_FAILED)
        val status = requireNotNull(log.state.value.chapterStatus(6, false))
        assertEquals(ChapterIcon.ERROR, status.icon)
        assertEquals("分镜失败", status.label)
        assertEquals(log.state.value.events.first().id, status.failureEventId)
        task.stage(Stage.GENERATING)
        assertFalse(log.state.value.current!!.description(10000, null).contains("就绪"))
    }

    @Test fun regenerationWinsOverAnEarlierCachedVersionOfThisChapterOnly() {
        task.following.stage(Stage.GENERATING)
        assertTrue(log.state.value.generatingStoryboard(6))
        assertFalse(log.state.value.generatingStoryboard(5))
        task.following.stage(Stage.WAIT_AUDIO)
        assertFalse(log.state.value.generatingStoryboard(6))
    }

    @Test fun errorOpensItsOwnLogEventEvenWhenTheChapterHasACachedStoryboard() {
        task.audio(93, cached = 93)
        for (stage in listOf(Stage.STORYBOARD_FAILED, Stage.CASTING_FAILED, Stage.AUDIO_FAILED)) {
            task.following.stage(stage, "下一章")
            val failure = log.state.value.events.first()
            assertTrue(failure.failed)
            repeat(16) { task.event("本章后续记录") }
            val snapshot = log.state.value
            assertEquals("下一章${stage.label}", snapshot.entrySummary())
            for (cached in listOf(true, false)) {
                val status = requireNotNull(snapshot.chapterStatus(6, generating = false, cached = cached))
                var target: Long? = null
                val action = status.clickAction(
                    openStoryboard = if (cached) ({ error("不应打开分镜") }) else null,
                    openFailure = { target = it },
                )
                requireNotNull(action).invoke()
                assertEquals(failure.id, target)
                assertEquals(19, snapshot.failurePosition(target))
            }
        }
        val ready = requireNotNull(log.state.value.chapterStatus(5, generating = false, cached = true))
        var opened = false
        ready.clickAction({ opened = true }) { error("正常图标不应打开日志") }?.invoke()
        assertTrue(opened)
    }

    @Test fun sameTitleAndSameFailureDoNotConfuseRetriesOrOtherChapters() {
        task.stage(Stage.CASTING_FAILED)
        val first = requireNotNull(log.state.value.current?.failureEventId)
        task.following.stage(Stage.CASTING_FAILED, "本章")
        val next = requireNotNull(log.state.value.next?.failureEventId)
        task.stage(Stage.CASTING_FAILED)
        val retry = requireNotNull(log.state.value.current?.failureEventId)
        task.paused()
        val snapshot = log.state.value
        assertEquals(4, snapshot.failurePosition(retry))
        assertEquals(5, snapshot.failurePosition(next))
        assertEquals(6, snapshot.failurePosition(first))
        assertEquals("选音失败", snapshot.entrySummary())
        assertNull(snapshot.failurePosition(snapshot.events.first().id))
        assertNull(snapshot.forBook("other").failurePosition(first))
        task.stop()
        assertEquals(3, log.state.value.failurePosition(retry))
    }

    @Test fun clearedOrExpiredFailuresLocateOnlyTheMatchingLiveStatus() {
        task.stage(Stage.AUDIO_FAILED)
        task.following.stage(Stage.CASTING_FAILED)
        val current = requireNotNull(log.state.value.current?.failureEventId)
        val next = requireNotNull(log.state.value.next?.failureEventId)
        repeat(100) { task.event("进度更新") }
        assertEquals(0, log.state.value.failurePosition(current))
        assertEquals(1, log.state.value.failurePosition(next))
        log.clearHistory()
        assertEquals(0, log.state.value.failurePosition(current))
        assertEquals(1, log.state.value.failurePosition(next))
        task.audio(4)
        task.following.stage(Stage.WAIT_AUDIO)
        assertNull(log.state.value.failurePosition(current))
        assertNull(log.state.value.failurePosition(next))
        assertNull(log.state.value.failurePosition(null))
    }
}
