package io.legado.app.help.tts

import io.legado.app.help.tts.ReadAloudTaskLog.Stage
import io.legado.app.service.runStoryboardPreloadStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadAloudTaskLogTest {
    private var now = 1000L
    private val log = ReadAloudTaskLog { now }
    private fun start(book: String = "book", index: Int = 16) =
        log.start(book, index, "第十七章", hasNext = true, preload = true)

    @Test fun storyboardAndPreloadedAudioAreDifferentAndCanOverlapCasting() {
        val current = start()
        current.stage(Stage.GENERATING)
        current.audio(114, cached = 2, paragraph = 1)
        current.casting(true)
        current.started(3)
        now += 100
        current.following.stage(Stage.GENERATING, "下一章")
        current.following.stage(Stage.WAIT_AUDIO)
        val live = log.state.value
        val playing = requireNotNull(live.current)
        val next = requireNotNull(live.next)
        assertTrue(playing.casting)
        assertEquals(2, playing.ready)
        assertEquals(mapOf(3 to 1000L), playing.active)
        assertEquals(Stage.WAIT_AUDIO, next.stage)
        assertEquals(0, next.total)
        current.casting(false)
        current.following.audio(10)
        current.following.started(1)
        current.following.finished(1)
        current.following.prepared(1, 1)
        assertEquals(1, log.state.value.next!!.ready)
        assertEquals(2, current.readyCount())
    }

    @Test fun parallelCompletionAndRepeatedAudioKeysOnlyAdvanceTheOrderedPrefix() = runBlocking {
        withTimeout(3000) {
            val task = start()
            task.audio(5, cached = 1, paragraph = 1)
            val first = CompletableDeferred<Unit>()
            val laterFinished = CompletableDeferred<Unit>()
            var calls = 0
            val jobs = listOf("a", "b", "b", "c").mapIndexed { index, key ->
                ReadAloudAudioTask(key, "engine", { it }) {
                    calls++
                    task.started(index + 2)
                    if (key == "a") first.await()
                    task.finished(index + 2)
                    if (key == "c") laterFinished.complete(Unit)
                    index
                }
            }
            val production = launch {
                prepareReadAloudAudioTasks(jobs, MutableStateFlow(3)) {
                    task.prepared(task.readyCount() + 1, 2)
                }
            }
            laterFinished.await()
            assertEquals(1, task.readyCount())
            assertEquals(setOf(2), log.state.value.current!!.active.keys)
            first.complete(Unit)
            production.join()
            assertEquals(3, calls)
            assertEquals(5, task.readyCount())
            assertEquals(Stage.READY, log.state.value.current!!.stage)
        }
    }

    @Test fun staleTasksCannotOverwriteRetriesNewBooksOrStoppedServices() {
        val first = start()
        first.audio(10)
        val retry = start()
        first.prepared(1, 1)
        first.following.stage(Stage.AUDIO_FAILED)
        first.stop()
        assertEquals(Stage.READING, log.state.value.current!!.stage)
        assertEquals(Stage.PENDING, log.state.value.next!!.stage)
        val switched = start("other")
        retry.stage(Stage.STORYBOARD_FAILED)
        assertTrue(log.state.value.forBook("book").events.isEmpty())
        assertEquals(1, log.state.value.events.size)
        switched.stop()
        val stopped = log.state.value
        switched.following.stage(Stage.GENERATING)
        assertEquals(stopped, log.state.value)
        assertNull(stopped.current)
        assertNull(stopped.next)
    }

    @Test fun handoffKeepsInFlightAudioAndRejectsPreviousChapterUpdates() {
        val first = start()
        val second = first.following
        second.chapterTitle("新章")
        second.audio(4, cached = 2, paragraph = 3)
        second.started(3)
        second.handoff(hasNext = true)
        first.stop()
        first.stage(Stage.AUDIO_FAILED)
        assertEquals(17, log.state.value.current!!.index)
        assertEquals(18, log.state.value.next!!.index)
        assertEquals(setOf(3), log.state.value.current!!.active.keys)
        second.finished(3)
        second.prepared(3, 5)
        assertEquals(3, second.readyCount())
        second.following.handoff(hasNext = false)
        assertNull(log.state.value.next)
    }

    @Test fun clearingOnlyClearsHistoryAndDoesNotResetTheTimerOrWork() {
        val task = start()
        task.audio(3)
        task.started(1)
        task.playbackWaiting(true)
        repeat(120) { task.event("事件 $it") }
        assertEquals(100, log.state.value.events.size)
        assertEquals("事件 119", log.state.value.events.first().message)
        val live = log.state.value
        log.clearHistory()
        assertEquals(live.copy(events = emptyList()), log.state.value)
        now += 3700L
        task.playbackWaiting(false)
        assertEquals("恢复播放 · 等待 3 秒", log.state.value.events.single().message)
    }

    @Test fun disabledPreloadsAndFullyCachedAudioDoNotClaimToBeGenerating() {
        val task = log.start("book", 0, null, hasNext = true, preload = false)
        task.audio(12, cached = 12, paragraph = 10)
        assertEquals(Stage.READY, log.state.value.current!!.stage)
        assertEquals(Stage.DISABLED, log.state.value.next!!.stage)
        assertTrue(log.state.value.current!!.active.isEmpty())
        assertTrue(log.state.value.events.first().message.contains("复用"))
    }

    @Test fun failureCancelsPreloadAndStopsPlaybackWaitTime() {
        val task = start()
        task.audio(5)
        task.following.stage(Stage.GENERATING)
        task.casting(true)
        task.playbackWaiting(true)
        task.stage(Stage.CASTING_FAILED)
        task.cancelPreload()
        task.paused()
        task.following.stage(Stage.WAIT_AUDIO)
        assertNull(log.state.value.waitingSince)
        assertFalse(log.state.value.current!!.casting)
        assertEquals(Stage.CASTING_FAILED, log.state.value.current!!.stage)
        assertEquals(Stage.CANCELLED, log.state.value.next!!.stage)
    }

    @Test fun cancelledPreloadRejectsLateStartWithoutErasingPreviousFailure() {
        for (stage in listOf(Stage.PENDING, Stage.CASTING_FAILED)) {
            val chapter = start()
            if (stage != Stage.PENDING) chapter.following.stage(stage)
            val before = log.state.value
            chapter.cancelPreload()
            chapter.following.stage(Stage.READING)
            assertEquals(before, log.state.value)
        }
    }

    @Test fun preloadFailureIsReportedOnceEvenWithTwoWaiters() = runBlocking {
        for (stage in listOf(Stage.UNAVAILABLE, Stage.STORYBOARD_FAILED, Stage.CASTING_FAILED)) {
            val next = start().following
            log.clearHistory()
            val reports = mutableListOf<Stage>()
            val preload = async {
                runStoryboardPreloadStep<String>(next, stage, { kind, _ -> reports += kind }) {
                    yield()
                    error("测试异常，不写入听书日志")
                }
            }
            val audio = async { preload.await() }
            val laterChapters = async { preload.await() }
            assertNull(audio.await())
            assertNull(laterChapters.await())
            assertEquals(listOf(stage), reports)
            assertEquals(stage, log.state.value.next!!.stage)
            assertEquals(stage.label, log.state.value.events.single().message)
        }
    }

    @Test fun cancelledPreloadPropagatesCancellationWithoutReportingFailure() = runBlocking {
        val next = start().following
        val before = log.state.value
        val cancelled = CancellationException("换章")
        val thrown = runCatching {
            runStoryboardPreloadStep<Unit>(next, Stage.STORYBOARD_FAILED, { _, _ -> error("unexpected failure") }) {
                throw cancelled
            }
        }.exceptionOrNull()
        assertTrue(thrown === cancelled)
        assertEquals(before, log.state.value)
    }
}
