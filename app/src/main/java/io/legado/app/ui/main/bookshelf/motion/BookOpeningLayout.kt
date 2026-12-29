package io.legado.app.ui.main.bookshelf.motion

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.core.animation.doOnEnd
import androidx.core.view.doOnPreDraw
import io.legado.app.help.config.BookshelfOpenAnimation
import io.legado.app.ui.book.read.page.PageView
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/** Only the shelf entry wraps the normal FrameLayout draw in a temporary transform.
 * Children keep their actual dimensions, lifecycle, layout and data throughout. */
class BookOpeningLayout(context: Context, attrs: AttributeSet) : FrameLayout(context, attrs) {
    private var incoming: ViewTreeObserver.OnPreDrawListener? = null
    private var animation: ValueAnimator? = null
    private var surface: BookOpeningSurface? = null
    private var backgroundFrame: Bitmap? = null
    private var renderer: BookMotionRenderer? = null
    private var waitingCover: Bitmap? = null
    private var target: BookReturnTarget? = null
    private val coverBounds = RectF()
    private val frameBounds = RectF()
    private val texture = Paint(Paint.FILTER_BITMAP_FLAG)
    private var progress = 0f
    private val livePage: (Canvas) -> Unit = { drawReader(it) }

    internal fun openFrom(intent: Intent, window: Window, readerPage: PageView) {
        reset()
        val request = ShelfBookTransfer.take(intent) ?: return
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            private var retried = false

            override fun onPreDraw(): Boolean {
                if (incoming !== this) return true
                val shelf = request.snapshot()
                // PixelCopy can finish behind the first traversal. Give its callback one vsync,
                // never wait for reader content or leave the window waiting on a failed copy.
                if (shelf == null && !retried) {
                    retried = true
                    postInvalidateOnAnimation()
                    return false
                }
                clearIncoming()
                if (shelf != null && ShelfBookTransfer.animationsAllowed()) {
                    beginOpening(request, window, readerPage, shelf)
                }
                return true
            }
        }
        incoming = listener
        viewTreeObserver.addOnPreDrawListener(listener)
    }

    private fun clearIncoming() {
        val listener = incoming ?: return
        incoming = null
        val observer = viewTreeObserver
        if (observer.isAlive) observer.removeOnPreDrawListener(listener)
    }

    private fun beginOpening(
        request: ShelfBookTransfer, window: Window, readerPage: PageView, shelf: Bitmap,
    ) {
        if ((request.width > request.height) != (width > height) || width <= 0 || height <= 0) {
            return
        }
        val cover = try {
            extractCover(shelf, request)
        } catch (_: OutOfMemoryError) {
            null
        } ?: return
        val rect = request.bounds
        val scaleX = width.toFloat() / request.width
        val scaleY = height.toFloat() / request.height
        coverBounds.set(rect.left * scaleX, rect.top * scaleY, rect.right * scaleX, rect.bottom * scaleY)
        frameBounds.set(0f, 0f, width.toFloat(), height.toFloat())
        val options = request.options
        if (options.close && request.source.get()?.view?.isAttachedToWindow == true) {
            target = BookReturnTarget(request.source, request.bookUrl, options, cover)
        }
        val motion = BookMotionRenderer(options.style, cover)
        val duration = options.durationMs(opening = true)
        backgroundFrame = shelf
        progress = 0f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            surface = BookOpeningSurface.launch(
                this, window, readerPage, shelf, coverBounds, motion, duration,
            ) { retry ->
                surface = null
                if (retry) animateInWindow(motion, duration) else releaseFrame()
            }
            if (surface != null) {
                // Keep the first window buffer identical to the shelf until the layer is ready.
                waitingCover = cover
                return
            }
        }
        animateInWindow(motion, duration)
    }

    private fun animateInWindow(motion: BookMotionRenderer, duration: Long) {
        renderer = motion
        animation = bookAnimator(duration, {
            progress = it
            invalidate()
        }, ::releaseFrame).also { it.start() }
    }

    /** Erase only the original cover in the temporary backdrop, using its two margins. */
    private fun extractCover(shelf: Bitmap, request: ShelfBookTransfer): Bitmap? {
        val rect = request.bounds
        val sx = shelf.width.toFloat() / request.width
        val sy = shelf.height.toFloat() / request.height
        val left = (rect.left * sx).roundToInt().coerceAtLeast(0)
        val right = (rect.right * sx).roundToInt().coerceAtMost(shelf.width)
        val top = (rect.top * sy).roundToInt().coerceAtLeast(0)
        val bottom = (rect.bottom * sy).roundToInt().coerceAtMost(shelf.height)
        if (right - left < 2 || bottom - top < 2) return null
        val cover = Bitmap.createBitmap(shelf, left, top, right - left, bottom - top)
        val middle = (left + right) / 2
        val above = shelf.getPixel(middle, (top - 3).coerceAtLeast(0))
        val below = shelf.getPixel(middle, (bottom + 3).coerceAtMost(shelf.height - 1))
        val fill = Paint().apply {
            shader = LinearGradient(
                0f, top.toFloat(), 0f, bottom.toFloat(), above, below, Shader.TileMode.CLAMP,
            )
        }
        Canvas(shelf).drawRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), fill)
        return cover
    }

    private fun drawReader(canvas: Canvas) = super.dispatchDraw(canvas)

    override fun dispatchDraw(canvas: Canvas) {
        val frame = backgroundFrame
        val motion = renderer
        val cover = waitingCover
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && cover != null && frame != null &&
            surface?.showing == false
        ) {
            canvas.drawBitmap(frame, null, frameBounds, texture)
            canvas.drawBitmap(cover, null, coverBounds, texture)
            return
        }
        if (motion == null || frame == null) {
            super.dispatchDraw(canvas)
            return
        }
        canvas.drawBitmap(frame, null, frameBounds, texture)
        motion.draw(canvas, coverBounds, progress, livePage)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && (animation != null || surface != null)) {
            stopOpening()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    internal fun prepareReturn(window: Window, bookUrl: String): Boolean {
        val returnTo = target ?: return false
        target = null
        if (animation != null || surface != null || returnTo.bookUrl != bookUrl ||
            !ShelfBookTransfer.animationsAllowed()
        ) {
            return false
        }
        return returnTo.capture(window)
    }

    private fun releaseFrame() {
        animation = null
        renderer = null
        waitingCover = null
        backgroundFrame = null
        invalidate()
    }

    internal fun stopOpening() {
        clearIncoming()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) surface?.stop()
        animation?.cancel()
    }

    internal fun reset() {
        stopOpening()
        target = null
    }

    override fun onDetachedFromWindow() {
        reset()
        super.onDetachedFromWindow()
    }
}

internal fun bookAnimator(durationMs: Long, onFrame: (Float) -> Unit, onEnd: () -> Unit): ValueAnimator =
    ValueAnimator.ofFloat(0f, 1f).apply {
        duration = durationMs
        interpolator = LinearInterpolator()
        addUpdateListener { onFrame(it.animatedFraction) }
        doOnEnd { onEnd() }
    }

/** While reading retain only the small jacket and a weak reference to its keyed shelf item. */
private class BookReturnTarget(
    val source: WeakReference<ShelfCoverAnchor>,
    val bookUrl: String,
    val options: BookshelfOpenAnimation,
    val cover: Bitmap,
) {
    fun capture(window: Window): Boolean {
        val origin = source.get()?.takeIf { it.view.isAttachedToWindow } ?: return false
        val host = origin.view.rootView as? ViewGroup ?: return false
        val started = SystemClock.uptimeMillis()
        return ShelfBookTransfer.copyWindow(window) { page ->
            if (SystemClock.uptimeMillis() - started > 400L || !host.isAttachedToWindow ||
                !origin.view.isAttachedToWindow || origin.view.rootView !== host
            ) return@copyWindow
            val overlay = BookClosingView(host, origin, page, this)
            host.addView(overlay, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            overlay.begin()
        }
    }
}

/** Draw over the resumed shelf so a changed reading-time sort can supply the new coordinates. */
private class BookClosingView(
    private val host: ViewGroup,
    private val origin: ShelfCoverAnchor,
    private val page: Bitmap,
    private val target: BookReturnTarget,
) : View(host.context) {
    private val renderer = BookMotionRenderer(target.options.style, target.cover)
    private val texture = Paint(Paint.FILTER_BITMAP_FLAG)
    private val frame = RectF()
    private var animation: ValueAnimator? = null
    private var progress = 1f
    private var finished = false
    private val lastPage: (Canvas) -> Unit = { it.drawBitmap(page, null, frame, texture) }
    private val expire = Runnable { finishOverlay() }

    fun begin() {
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnClickListener { finishOverlay() }
        postDelayed(expire, 1500L)
        doOnPreDraw {
            if (finished) return@doOnPreDraw
            if ((page.width > page.height) != (width > height) || origin.bounds() == null) {
                finishOverlay()
                return@doOnPreDraw
            }
            removeCallbacks(expire)
            origin.returning = true
            animation = bookAnimator(target.options.durationMs(opening = false), {
                progress = 1f - it
                invalidate()
            }, ::finishOverlay).also { it.start() }
        }
    }

    override fun onDraw(canvas: Canvas) {
        frame.set(0f, 0f, width.toFloat(), height.toFloat())
        val bounds = origin.bounds()
        if (bounds == null || origin.view.rootView !== host || !origin.view.isShown) {
            post(expire)
            return
        }
        renderer.draw(canvas, bounds, progress, lastPage)
    }

    private fun finishOverlay() {
        if (finished) return
        finished = true
        removeCallbacks(expire)
        animation?.cancel()
        origin.returning = false
        host.removeView(this)
    }

    override fun onDetachedFromWindow() {
        finished = true
        removeCallbacks(expire)
        animation?.cancel()
        origin.returning = false
        super.onDetachedFromWindow()
    }
}
