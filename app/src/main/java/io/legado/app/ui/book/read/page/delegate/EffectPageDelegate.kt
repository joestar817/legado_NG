package io.legado.app.ui.book.read.page.delegate

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.MotionEvent
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.ui.book.read.page.PageView
import io.legado.app.ui.book.read.page.ReadView
import io.legado.app.ui.book.read.page.effect.PageEffectRenderer
import io.legado.app.ui.book.read.page.effect.effectDuration
import io.legado.app.ui.book.read.page.effect.smooth
import io.legado.app.ui.book.read.page.entities.PageDirection
import kotlin.math.roundToInt

/** All six styles share the reader's horizontal gesture, boundary checks and single page commit. */
internal class EffectPageDelegate(readView: ReadView) : HorizontalPageDelegate(readView) {
    private var renderer: PageEffectRenderer? = null
    private var current: Bitmap? = null
    private var neighbor: Bitmap? = null
    private val recorder = Canvas()
    private var effect = ReadBookConfig.pageEffect
    private var releasedAt = 0f
    private var releaseY = .9f
    private var manual = false
    private val releaseBuffers = Runnable {
        if (!isRunning && !isStarted) clearFrames()
    }

    private fun clearFrames() {
        readView.removeCallbacks(releaseBuffers)
        renderer = null
        // Do not recycle images that may still be referenced by a submitted hardware frame.
        current = null
        neighbor = null
    }

    override fun setViewSize(width: Int, height: Int) {
        if (width != viewWidth || height != viewHeight) clearFrames()
        super.setViewSize(width, height)
    }

    override fun setBitmap() {
        if (mDirection == PageDirection.NONE || viewWidth <= 0 || viewHeight <= 0) return
        readView.removeCallbacks(releaseBuffers)
        effect = ReadBookConfig.pageEffect
        val forward = mDirection == PageDirection.NEXT
        val frames = readView.externalPageFrames
        val before: Bitmap
        val after: Bitmap
        if (frames != null) {
            // The EPUB controller owns these already composited frames through the handoff.
            val pair = frames.snapshots
            before = pair.first
            after = pair.second
        } else {
            before = capture(curPage, current).also { current = it }
            after = capture(if (forward) nextPage else prevPage, neighbor).also { neighbor = it }
        }
        renderer = PageEffectRenderer(
            effect, if (forward) before else after, if (forward) after else before,
            ReadBookConfig.bgMeanColor, ReadBookConfig.isNightTheme,
            inkOnly = frames == null && !effect.movesPaper,
        )
    }

    private fun capture(page: PageView, buffer: Bitmap?): Bitmap {
        val bitmap = buffer?.takeIf { it.width == viewWidth && it.height == viewHeight }
            ?: Bitmap.createBitmap(viewWidth, viewHeight, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(if (effect.movesPaper) ReadBookConfig.bgMeanColor else Color.TRANSPARENT)
        recorder.setBitmap(bitmap)
        try {
            if (effect.movesPaper) page.draw(recorder) else page.drawPageInk(recorder)
        } finally {
            recorder.setBitmap(null)
        }
        bitmap.prepareToDraw()
        return bitmap
    }

    override fun onTouch(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) isCancel = true
        super.onTouch(event)
    }

    private fun progress(): Float {
        val offset = if (mDirection == PageDirection.NEXT) startX - touchX else touchX - startX
        return (offset / viewWidth).coerceIn(0f, 1f)
    }

    private fun contact() = ((startY * .28f + touchY * .72f) / viewHeight).coerceIn(0f, 1f)

    override fun onAnimStart(animationSpeed: Int) {
        if (mDirection == PageDirection.NONE || viewWidth <= 0 || viewHeight <= 0) {
            abortAnim()
            return
        }
        manual = isMoved
        if (!manual) isCancel = false
        releasedAt = progress()
        releaseY = contact()
        val sign = if (mDirection == PageDirection.NEXT) -1 else 1
        val target = startX.roundToInt() + if (isCancel) 0 else sign * viewWidth
        val x = touchX.roundToInt()
        startScroll(x, touchY.roundToInt(), target - x, 0, effectDuration(animationSpeed, ReadBookConfig.pageEffectSpeed))
    }

    override fun onDraw(canvas: Canvas) {
        if (!isRunning || mDirection == PageDirection.NONE) return
        val frame = renderer ?: return
        var p = progress()
        if (isStarted) {
            val end = if (isCancel) 0f else 1f
            val travel = end - releasedAt
            val t = if (travel == 0f) 1f else ((p - releasedAt) / travel).coerceIn(0f, 1f)
            val eased = if (manual) t * (2f - t) else smooth(0f, 1f, t)
            p = releasedAt + travel * eased
        }
        if (!effect.movesPaper) curPage.drawPageBackground(canvas)
        frame.draw(canvas, if (mDirection == PageDirection.NEXT) p else 1f - p, if (isStarted) releaseY else contact())
    }

    override fun onAnimStop() {
        if (!isCancel) readView.fillPage(mDirection)
        if (readView.pageDelegate === this) readView.postDelayed(releaseBuffers, 1500L)
    }

    override fun abortAnim() {
        super.abortAnim()
        renderer = null
        readView.removeCallbacks(releaseBuffers)
        if (current != null) readView.postDelayed(releaseBuffers, 1500L)
    }

    override fun onDestroy() {
        // A queued image redraw must not capture pages after disposal. Calling
        // abortAnim() here would also commit a turn that is still in progress.
        isStarted = false
        isRunning = false
        clearFrames()
        super.onDestroy()
    }
}
