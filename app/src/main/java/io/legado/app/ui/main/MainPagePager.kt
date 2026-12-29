package io.legado.app.ui.main

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.viewpager.widget.ViewPager
import io.legado.app.R
import io.legado.app.help.config.MainPageSwipeStyle

/** ViewPager owns touch routing and scrolling. Page styles only affect drawing. */
class MainPagePager(context: Context, attrs: AttributeSet) : ViewPager(context, attrs) {
    private val transition = MainPageTransition()
    internal val currentPosition: Float get() = transition.position
    private val painter = MainPagePainter()
    internal val pageSurfaceColor: Int get() = painter.surfaceColor
    private var wallpaper: ViewGroup? = null
    internal var style by mutableStateOf(MainPageSwipeStyle.CLASSIC)
        private set
    private var headerScroll by mutableIntStateOf(0)

    private var dragStartPage = -1
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragVelocity: VelocityTracker? = null
    internal var confirmedReleaseVelocity: Float? = null
        private set

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                clearDrag()
                // Leave interrupted transitions to ViewPager, including an immediate reversal.
                if (width > 0 && scrollX == currentItem * width) {
                    dragStartPage = currentItem
                    dragStartX = event.x
                    dragStartY = event.y
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> clearDrag()
            MotionEvent.ACTION_MOVE -> {
                // Only allocate a tracker when the pager itself has begun to move.
                if (dragStartPage >= 0 && scrollX != dragStartPage * width) {
                    val tracker = dragVelocity ?: VelocityTracker.obtain().also { dragVelocity = it }
                    tracker.addMovement(event)
                }
            }
            MotionEvent.ACTION_UP -> {
                val start = dragStartPage
                val velocity = dragVelocity?.run {
                    addMovement(event)
                    computeCurrentVelocity(1000)
                    xVelocity
                } ?: 0f
                clearDrag()
                if (start != currentItem || width <= 0) return super.dispatchTouchEvent(event)
                val step = pageSwipeDirection(
                    event.x - dragStartX, event.y - dragStartY, velocity, resources.displayMetrics.density,
                )
                val target = start + step
                val movedTowardTarget = (scrollX - start * width) * step > 0
                val handled = super.dispatchTouchEvent(event)
                // The stock pager sends a slow drag back until it crosses 60% of the page.
                // Correct only that snap-back, synchronously before its first animation frame.
                if (handled && movedTowardTarget && currentItem == start &&
                    target in 0 until (adapter?.count ?: 0)
                ) {
                    confirmedReleaseVelocity = velocity
                    try {
                        setCurrentItem(target, true)
                    } finally {
                        confirmedReleaseVelocity = null
                    }
                }
                return handled
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun clearDrag() {
        dragVelocity?.recycle()
        dragVelocity = null
        dragStartPage = -1
    }

    internal fun configure(style: MainPageSwipeStyle, surfaceColor: Int) {
        if (style != MainPageSwipeStyle.PARALLAX && wallpaper != null) resetMotion()
        this.style = style
        painter.surfaceColor = surfaceColor
        transition.move(currentItem, 0f)
        if (style == MainPageSwipeStyle.PARALLAX) {
            wallpaper = rootView.findViewById(R.id.ng_liquid_glass_backdrop_source)
            updateParallax()
        }
        invalidate()
    }

    internal fun resetMotion() {
        clearDrag()
        style = MainPageSwipeStyle.CLASSIC
        if (wallpaper != null) {
            positionWallpaper(1f, 0f)
            wallpaper = null
        }
        headerScroll = 0
        invalidate()
    }

    override fun onDetachedFromWindow() {
        resetMotion()
        super.onDetachedFromWindow()
    }

    override fun onPageScrolled(position: Int, offset: Float, offsetPixels: Int) {
        transition.move(position, offset)
        when (style) {
            MainPageSwipeStyle.CLASSIC -> Unit
            MainPageSwipeStyle.PARALLAX -> updateParallax()
            else -> invalidate()
        }
        super.onPageScrolled(position, offset, offsetPixels)
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (child.width == 0 || style == MainPageSwipeStyle.CLASSIC ||
            style == MainPageSwipeStyle.PARALLAX
        ) return super.drawChild(canvas, child, drawingTime)
        val x = child.left - scrollX
        return painter.draw(
            canvas, style, x.toFloat() / child.width, transition.fromLeft,
            child.left.toFloat(), child.top.toFloat(), child.width.toFloat(), child.height.toFloat(),
        ) { super.drawChild(canvas, child, drawingTime) }
    }

    private fun updateParallax() {
        headerScroll = scrollX
        val count = adapter?.count ?: return
        if (count == 0) return
        positionWallpaper(
            mainWallpaperScale(count),
            mainWallpaperOffset(transition.position.coerceIn(0f, count - 1f), count) * width,
        )
    }

    private fun positionWallpaper(scale: Float, offset: Float) {
        val host = wallpaper ?: return
        // Transform the artwork inside its existing host. The glass pass samples this same host.
        for (index in 0 until host.childCount) {
            val layer = host.getChildAt(index)
            layer.scaleX = scale
            layer.scaleY = scale
            layer.translationX = offset
        }
    }

    internal fun headerShift(page: View): Float {
        val w = page.width
        if (w == 0) return 0f
        return mainPageHeaderShift((page.left - headerScroll).toFloat() / w) * w
    }
}

/** Only the graphics layer observes the moving offset. The lists do not recompose on every tick. */
@Composable
internal fun Modifier.mainPageParallax(depth: Float = 1f): Modifier {
    if (depth == 0f) return this
    val view = LocalView.current
    val page = remember(view) {
        generateSequence<View>(view) { it.parent as? View }.firstOrNull { it.parent is MainPagePager }
    } ?: return this
    val pager = page.parent as? MainPagePager ?: return this
    if (pager.style != MainPageSwipeStyle.PARALLAX) return this
    return graphicsLayer { translationX = pager.headerShift(page) * depth }
}
