package io.legado.app.ui.book.read.page.delegate

import android.graphics.Bitmap
import android.graphics.Canvas
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.ui.book.read.page.ReadView
import io.legado.app.ui.book.read.page.effect.BitmapPageEffect
import io.legado.app.ui.book.read.page.effect.PageEffect
import io.legado.app.ui.book.read.page.effect.PageEffects
import io.legado.app.ui.book.read.page.entities.PageDirection
import kotlin.math.abs

/**
 * 翻页特效代理。
 *
 * 复用横向翻页的手势与位图快照，把「旧页 / 新页」两张帧交给
 * [PageEffect] 去画，进度取手指横向拖动比例。
 *
 * 支持 AGSL 的特效（水墨消散 / 柔边扫过 / 云雾消散）走 GPU：每翻一页只把
 * 两页各截一张位图，之后每帧只更新进度，与 novel-sound 的做法一致。
 */
class EffectPageDelegate(readView: ReadView) : HorizontalPageDelegate(readView) {

    private var effect: PageEffect = PageEffects.of(ReadBookConfig.pageEffect)

    private var pageBitmap: Bitmap? = null
    private var otherBitmap: Bitmap? = null
    private var bitmapsDirty = true

    private val bottomFrame = PageEffect.Frame { canvas ->
        val frames = readView.externalPageFrames
        if (frames != null) frames.first.draw(canvas) else curRecorder.draw(canvas)
    }

    private val topFrameNext = PageEffect.Frame { canvas ->
        val frames = readView.externalPageFrames
        if (frames != null) frames.second.draw(canvas) else nextRecorder.draw(canvas)
    }

    private val topFramePrev = PageEffect.Frame { canvas ->
        val frames = readView.externalPageFrames
        if (frames != null) frames.second.draw(canvas) else prevRecorder.draw(canvas)
    }

    fun refreshEffect() {
        effect = PageEffects.of(ReadBookConfig.pageEffect)
        bitmapsDirty = true
    }

    override fun setBitmap() {
        bitmapsDirty = true
        if (readView.externalPageFrames != null) return
        super.setBitmap()
    }

    override fun onAnimStart(animationSpeed: Int) {
        val distanceX: Float = when (mDirection) {
            PageDirection.NEXT ->
                if (isCancel) {
                    var dis = viewWidth - startX + touchX
                    if (dis > viewWidth) dis = viewWidth.toFloat()
                    viewWidth - dis
                } else {
                    -(touchX + (viewWidth - startX))
                }

            else ->
                if (isCancel) {
                    -(touchX - startX)
                } else {
                    viewWidth - (touchX - startX)
                }
        }
        // 用户开了「自由调节时长」就按倍率走，否则各特效用自己的默认节奏
        val base = if (ReadBookConfig.pageEffectCustomDuration) {
            ReadBookConfig.pageEffectDuration
        } else {
            1.2f
        }
        val speed = (animationSpeed * effect.durationScale * base).toInt().coerceAtLeast(120)
        startScroll(touchX.toInt(), 0, distanceX.toInt(), 0, speed)
    }

    override fun onDraw(canvas: Canvas) {
        if (mDirection == PageDirection.NONE) return
        if (!isRunning) return
        val offsetX = touchX - startX
        val progress = (abs(offsetX) / viewWidth).coerceIn(0f, 1f)
        val forward = mDirection == PageDirection.NEXT

        val gpu = effect as? BitmapPageEffect
        if (gpu != null) {
            if (bitmapsDirty) {
                captureBitmaps()
                bitmapsDirty = false
            }
            val old = pageBitmap
            val new = otherBitmap
            if (old != null && new != null && gpu.drawWithBitmaps(canvas, progress, forward, old, new, ReadBookConfig.pageEffectColor)) {
                return
            }
        }

        val top = if (forward) topFrameNext else topFramePrev
        effect.draw(canvas, progress, forward, viewWidth, viewHeight, bottomFrame, top)
    }

    /** 每翻一页只截一次，动画帧里不做任何分配。 */
    private fun captureBitmaps() {
        val w = viewWidth
        val h = viewHeight
        if (w <= 0 || h <= 0) return
        if (pageBitmap?.width != w || pageBitmap?.height != h) {
            pageBitmap?.recycle()
            otherBitmap?.recycle()
            pageBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            otherBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        }
        Canvas(pageBitmap!!).let { curRecorder.draw(it) }
        Canvas(otherBitmap!!).let {
            if (mDirection == PageDirection.PREV) prevRecorder.draw(it) else nextRecorder.draw(it)
        }
    }

    override fun onAnimStop() {
        if (!isCancel) {
            readView.fillPage(mDirection)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        pageBitmap?.recycle()
        otherBitmap?.recycle()
        pageBitmap = null
        otherBitmap = null
    }
}
