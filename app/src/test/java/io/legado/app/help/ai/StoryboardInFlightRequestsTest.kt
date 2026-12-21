package io.legado.app.help.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class StoryboardInFlightRequestsTest {

    @Test
    fun foregroundJoinsTheRunningPreload() = runBlocking {
        val lock = Mutex()
        val requests = StoryboardInFlightRequests<String>(lock)
        val preloaded = lock.withLock { requests.start("book/chapter") }
        val foreground = async(start = CoroutineStart.UNDISPATCHED) {
            val pending = lock.withLock { requests["book/chapter"] }
            assertSame(preloaded, pending)
            checkNotNull(pending).await()
        }

        requests.complete("book/chapter", preloaded, "storyboard")

        assertEquals("storyboard", foreground.await())
        assertNull(lock.withLock { requests["book/chapter"] })
    }

    @Test
    fun cancelledProducerReleasesAContendedSlotForTheActiveWaiter() = runBlocking {
        withTimeout(5_000) {
            val lock = Mutex()
            val requests = StoryboardInFlightRequests<String>(lock)
            val key = "book/chapter"
            val pending = lock.withLock { requests.start(key) }
            val preload = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } catch (error: CancellationException) {
                    requests.fail(key, pending, error)
                    throw error
                }
            }
            val foreground = async(start = CoroutineStart.UNDISPATCHED) { pending.await() }

            lock.withLock {
                preload.cancel()
                yield()
                assertSame(pending, requests[key])
            }
            assertNull(foreground.await())
            val replacement = lock.withLock {
                assertNull(requests[key])
                requests.start(key)
            }
            assertNotSame(pending, replacement)
            requests.complete(key, replacement, "new storyboard")
            assertEquals("new storyboard", replacement.await())
            preload.join()
        }
    }

    @Test
    fun providerCancellationIsReportedWhileItsProducerIsStillActive() = runBlocking {
        val lock = Mutex()
        val requests = StoryboardInFlightRequests<String>(lock)
        val pending = lock.withLock { requests.start("book/chapter") }

        requests.fail("book/chapter", pending, CancellationException("provider stopped"))

        val error = runCatching { pending.await() }.exceptionOrNull()
        assertEquals("provider stopped", error?.message)
        assertNull(lock.withLock { requests["book/chapter"] })
    }

    @Test
    fun leavingPlaybackDoesNotCancelTheSharedProducer() = runBlocking {
        val lock = Mutex()
        val requests = StoryboardInFlightRequests<String>(lock)
        val pending = lock.withLock { requests.start("book/chapter") }
        val foreground = async(start = CoroutineStart.UNDISPATCHED) { pending.await() }

        foreground.cancelAndJoin()

        assertSame(pending, lock.withLock { requests["book/chapter"] })
        requests.complete("book/chapter", pending, "storyboard")
        assertEquals("storyboard", pending.await())
    }
}
