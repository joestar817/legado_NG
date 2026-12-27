package io.legado.app.ui.main.bookshelf.style1.books

import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.remember
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

@Composable
internal fun rememberGridFlingBehavior(isEInk: Boolean): FlingBehavior {
    val default = ScrollableDefaults.flingBehavior()
    return if (isEInk) default else remember(default) { GridFlingBehavior(default) }
}

/**
 * Start the default decay at handoff. Compose normally spends its first animation
 * frame establishing time zero, when the displacement is still zero.
 * The delegate owns velocity, decay, boundary handling and unconsumed velocity.
 */
internal class GridFlingBehavior(
    private val delegate: FlingBehavior,
    private val nowNanos: () -> Long = System::nanoTime,
) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        val scroll = this
        val clock = currentCoroutineContext()[MonotonicFrameClock]
            ?: return with(delegate) { scroll.performFling(initialVelocity) }
        return withContext(FlingStartClock(clock, nowNanos)) {
            with(delegate) { scroll.performFling(initialVelocity) }
        }
    }
}

/** One clock per fling. Only the zero-distance sample runs before a real frame. */
private class FlingStartClock(
    private val parent: MonotonicFrameClock,
    private val nowNanos: () -> Long,
) : MonotonicFrameClock {
    private var startNanos = Long.MIN_VALUE
    private var originNanos = Long.MIN_VALUE

    override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
        if (startNanos == Long.MIN_VALUE) {
            startNanos = nowNanos()
            return onFrame(0L)
        }
        return parent.withFrameNanos { frameNanos ->
            if (originNanos == Long.MIN_VALUE) {
                // The parent can use a different time base. Measure the first wait once,
                // then retain its exact frame intervals, including missed refreshes.
                val elapsed = (nowNanos() - startNanos).coerceAtLeast(1L)
                originNanos = frameNanos - elapsed
            }
            onFrame(frameNanos - originNanos)
        }
    }
}
