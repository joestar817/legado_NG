package io.legado.app.ui.main.bookshelf.style1.books

import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class GridFlingBehaviorTest {

    private val scroll = object : ScrollScope {
        override fun scrollBy(pixels: Float): Float = error("Only the delegate may request movement")
    }

    @Test
    fun `zero sample is immediate and later samples retain actual frame intervals`() {
        val frames = TestFrames(8_000_000L, 16_000_000L, 33_000_000L)
        val times = mutableListOf<Long>()
        val delegate = object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                assertSame(scroll, this)
                assertEquals(-2300f, initialVelocity, 0f)
                repeat(4) {
                    withFrameNanos { time ->
                        assertEquals(times.size, frames.count)
                        times.add(time)
                    }
                }
                return -125f
            }
        }
        // The first callback occurs 5 ms after handoff. Clock origins differ.
        val readings = listOf(500_000_000L, 505_000_000L).iterator()
        val behavior = GridFlingBehavior(delegate) { readings.next() }
        val remaining = runBlocking(frames) { with(behavior) { scroll.performFling(-2300f) } }
        assertEquals(listOf(0L, 5_000_000L, 13_000_000L, 30_000_000L), times)
        assertEquals(-125f, remaining, 0f)
    }

    @Test
    fun `each fling gets its own origin and the caller clock is restored`() {
        val frames = TestFrames(100L, 110L, 120L)
        val samples = mutableListOf<Long>()
        val delegate = object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                repeat(2) { samples.add(withFrameNanos { it }) }
                return initialVelocity
            }
        }
        val readings = listOf(10L, 10L, 12L, 20L).iterator()
        val behavior = GridFlingBehavior(delegate) { readings.next() }
        runBlocking(frames) {
            with(behavior) {
                assertEquals(2000f, scroll.performFling(2000f), 0f)
                assertEquals(-3000f, scroll.performFling(-3000f), 0f)
            }
            assertEquals(120L, withFrameNanos { it })
        }
        assertEquals(listOf(0L, 1L, 0L, 8L), samples)
    }

    @Test
    fun `delegate can finish without requesting a frame`() {
        val frames = TestFrames()
        val behavior = GridFlingBehavior(object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float) = initialVelocity
        }) { error("No clock needed") }
        runBlocking(frames) {
            assertEquals(0f, with(behavior) { scroll.performFling(0f) }, 0f)
        }
        assertEquals(0, frames.count)
    }

    private class TestFrames(private vararg val ticks: Long) : MonotonicFrameClock {
        var count = 0
            private set

        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R =
            onFrame(ticks[count++])
    }
}
