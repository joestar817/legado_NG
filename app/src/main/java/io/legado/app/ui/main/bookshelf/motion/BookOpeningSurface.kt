package io.legado.app.ui.main.bookshelf.motion

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceControl
import android.view.View
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import androidx.annotation.RequiresApi
import io.legado.app.ui.book.read.page.PageView
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The reader's first layout, WebView and destruction of the shelf Activity share the UI looper.
 * Keep the book's frame clock on its own looper. Only the UI thread accesses Views; the producer
 * draws the same cover and page geometry against the latest committed reader image.
 */
@RequiresApi(Build.VERSION_CODES.S)
internal class BookOpeningSurface private constructor(
    private val host: View,
    private val window: Window,
    private val readerPage: PageView,
    private val control: SurfaceControl,
    private val shelf: Bitmap,
    private val origin: RectF,
    private val renderer: BookMotionRenderer,
    private val duration: Long,
    private val paper: Picture,
    private val finished: (Boolean) -> Unit,
) : ViewTreeObserver.OnPreDrawListener {
    private val main = Handler(Looper.getMainLooper())
    private val producer = HandlerThread("BookOpening", Process.THREAD_PRIORITY_DISPLAY)
    private val frame = RectF(0f, 0f, host.width.toFloat(), host.height.toFloat())
    private val pageRect = Rect().apply {
        val location = IntArray(2)
        host.getLocationInWindow(location)
        set(location[0], location[1], location[0] + host.width, location[1] + host.height)
    }
    private val texture = Paint(Paint.FILTER_BITMAP_FLAG)
    private var page: Bitmap? = null
    private val drawPage: (Canvas) -> Unit = { canvas ->
        val content = page
        if (content == null) canvas.drawPicture(paper)
        else canvas.drawBitmap(content, null, frame, texture)
    }
    private var surface: Surface? = null
    private var animator: ValueAnimator? = null
    @Volatile private var stopped = false
    @Volatile private var lastFrame = SystemClock.uptimeMillis()
    var showing = false
        private set

    // UI thread only. Never queue a stream of full-screen copies behind the animation.
    private var nextPage: Bitmap? = null
    private var copying = false
    private var dirty = false
    private var lastRequest = 0L
    private val committed = Runnable {
        dirty = true
        scheduleCopy()
    }
    private val capture = Runnable { copyPage() }
    // A stalled producer must never keep the reader covered. This is a frame inactivity
    // limit, not a duration limit: even very slow user / system animation scales still work.
    private val checkProgress = object : Runnable {
        override fun run() {
            if (stopped) return
            val remaining = lastFrame + STALL_MS - SystemClock.uptimeMillis()
            if (remaining <= 0L) end(false) else main.postDelayed(this, remaining)
        }
    }
    private val worker = Handler(producer.apply { start() }.looper)

    private fun start() {
        main.postDelayed(checkProgress, STALL_MS)
        worker.post {
            if (stopped) return@post
            try {
                surface = Surface(control)
                // Request the first vsync before setting up the hardware canvas. Both operations
                // run on this looper, so a nonzero tick cannot overtake the initial cover.
                animator = bookAnimator(duration, { progress ->
                    // Also draw 1f. The UI thread may still be busy when the book fills the screen.
                    if (progress > 0f && !stopped) render(progress)
                }, {
                    if (!stopped) main.post { end(false) }
                })
                animator?.start()
                if (!render(0f)) {
                    animator?.cancel()
                    return@post
                }
                main.post {
                    if (!stopped) {
                        showing = true
                        host.viewTreeObserver.addOnPreDrawListener(this)
                        host.invalidate()
                    }
                }
            } catch (e: RuntimeException) {
                failed(e)
            } catch (e: OutOfMemoryError) {
                failed(e)
            }
        }
    }

    private fun render(progress: Float): Boolean {
        val target = surface ?: return false
        return try {
            val canvas = target.lockHardwareCanvas()
            try {
                if (progress < 1f) canvas.drawBitmap(shelf, null, frame, texture)
                renderer.draw(canvas, origin, progress, drawPage)
            } finally {
                target.unlockCanvasAndPost(canvas)
            }
            lastFrame = SystemClock.uptimeMillis()
            true
        } catch (e: RuntimeException) {
            failed(e)
            false
        } catch (e: OutOfMemoryError) {
            failed(e)
            false
        }
    }

    private fun failed(error: Throwable) {
        if (!stopped) {
            Log.w(TAG, "Cannot draw book opening surface", error)
            main.post { end(!showing) }
        }
    }

    override fun onPreDraw(): Boolean {
        if (host.width != frame.width().toInt() || host.height != frame.height().toInt()) {
            end(false)
        } else if (!stopped && readerPage.hasPageContent) {
            // A copy blocks the same RenderThread used by our surface. While only the reading
            // preset is visible, the initial paper already contains it, including header/footer.
            host.viewTreeObserver.registerFrameCommitCallback(committed)
        }
        return true
    }

    private fun scheduleCopy() {
        if (!dirty || copying || stopped) return
        copying = true
        main.postAtTime(capture, maxOf(SystemClock.uptimeMillis(), lastRequest + 64L))
    }

    private fun copyPage() {
        if (stopped || !host.isAttachedToWindow) return
        if (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) {
            end(false)
            return
        }
        dirty = false
        lastRequest = SystemClock.uptimeMillis()
        try {
            val buffer = nextPage ?: pageBitmap(host)
            nextPage = null
            // The child surface is independent of the window buffer used as the source.
            PixelCopy.request(window, Rect(pageRect), buffer, { result ->
                if (stopped) return@request
                if (result == PixelCopy.SUCCESS) {
                    val previous = page
                    page = buffer
                    main.post { available(previous) }
                } else {
                    main.post { available(buffer) }
                }
            }, worker)
        } catch (_: RuntimeException) {
            end(false)
        } catch (_: OutOfMemoryError) {
            end(false)
        }
    }

    private fun available(spare: Bitmap?) {
        if (stopped) return
        nextPage = spare
        copying = false
        scheduleCopy()
    }

    fun stop() = end(false)

    private fun end(retry: Boolean) {
        if (stopped) return
        stopped = true
        main.removeCallbacks(capture)
        main.removeCallbacks(checkProgress)
        val observer = host.viewTreeObserver
        if (observer.isAlive) {
            observer.removeOnPreDrawListener(this)
            observer.unregisterFrameCommitCallback(committed)
        }
        detach(control)
        worker.post {
            try {
                animator?.cancel()
                surface?.release()
            } finally {
                control.release()
                producer.quitSafely()
            }
        }
        finished(retry)
    }

    companion object {
        private const val TAG = "BookOpeningSurface"
        private const val STALL_MS = 1_000L

        private fun pageBitmap(host: View): Bitmap {
            val scale = sqrt(1_600_000f / host.width / host.height).coerceAtMost(1f)
            return Bitmap.createBitmap(
                (host.width * scale).roundToInt(), (host.height * scale).roundToInt(),
                Bitmap.Config.ARGB_8888,
            ).apply { density = Bitmap.DENSITY_NONE }
        }

        private fun detach(control: SurfaceControl) {
            if (control.isValid) {
                SurfaceControl.Transaction().use { it.reparent(control, null).apply() }
            }
        }

        fun launch(
            host: View, window: Window, readerPage: PageView, shelf: Bitmap,
            origin: RectF, renderer: BookMotionRenderer, duration: Long,
            finished: (Boolean) -> Unit,
        ): BookOpeningSurface? {
            if (!host.isHardwareAccelerated || window.attributes.flags and
                WindowManager.LayoutParams.FLAG_SECURE != 0
            ) return null
            val root = host.rootSurfaceControl ?: return null
            val position = IntArray(2)
            host.getLocationInSurface(position)
            // On Android 12 a layer can use the default origin, but setPosition is API 33+.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
                (position[0] != 0 || position[1] != 0)
            ) return null
            var child: SurfaceControl? = null
            try {
                // Record the static background once on the UI thread. The worker can replay it
                // without a full-screen allocation or calling into any live views.
                val paper = Picture()
                val canvas = paper.beginRecording(host.width, host.height)
                try {
                    readerPage.drawPageBackground(canvas)
                    readerPage.drawInformation(canvas, hideHeader = false, hideFooter = false)
                } finally {
                    paper.endRecording()
                }
                val layer = SurfaceControl.Builder()
                    .setName(TAG)
                    .setBufferSize(host.width, host.height)
                    .setOpaque(true)
                    .build()
                child = layer
                val transaction = root.buildReparentTransaction(layer) ?: return null
                transaction.use {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        it.setPosition(layer, position[0].toFloat(), position[1].toFloat())
                    }
                    it.setLayer(layer, 1)
                        .setVisibility(layer, true)
                        .apply()
                }
                val task = BookOpeningSurface(
                    host, window, readerPage, layer, shelf, RectF(origin), renderer, duration, paper, finished,
                )
                task.start()
                child = null
                return task
            } catch (e: RuntimeException) {
                Log.w(TAG, "Use in-window opening", e)
            } catch (_: OutOfMemoryError) {
                return null
            } finally {
                child?.let {
                    detach(it)
                    it.release()
                }
            }
            return null
        }
    }
}
