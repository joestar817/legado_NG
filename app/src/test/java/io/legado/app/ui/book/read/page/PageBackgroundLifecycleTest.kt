package io.legado.app.ui.book.read.page

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Looper
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import io.legado.app.R
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.read.page.delegate.EffectPageDelegate
import io.legado.app.ui.book.read.page.entities.PageDirection
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class PageBackgroundLifecycleTest {
    @Test
    fun openingOnlyCopiesAWindowWhenTheVisiblePageHasContent() {
        val host = Robolectric.buildActivity(ReadBookActivity::class.java).get()
        val page = PageView(host)
        page.contentViewport.visibility = View.VISIBLE
        assertFalse(page.hasPageContent)
        page.textPage.addLine(TextLine(text = "正文"))
        page.textPage.isMsgPage = true
        assertFalse(page.hasPageContent)
        page.textPage.isMsgPage = false
        assertTrue(page.hasPageContent)

        // A hidden native page can still contain lines while the document is being laid out.
        page.contentViewport.visibility = View.INVISIBLE
        assertFalse(page.hasPageContent)
        page.setLayoutPageLabel(1, 12)
        assertTrue(page.hasPageContent)
        page.setLayoutPageLabel(0, 0)
        assertFalse(page.hasPageContent)
    }

    @Test
    fun pagesSharePixelsButHaveIndependentDrawingState() {
        val host = Robolectric.buildActivity(ReadBookActivity::class.java).get()
        val pages = List(3) { PageView(host) }
        val bitmap = Bitmap.createBitmap(80, 120, Bitmap.Config.ARGB_8888)
        val source = BitmapDrawable(host.resources, bitmap)
        val originalAlpha = ReadBookConfig.bgAlpha
        try {
            ReadBookConfig.bgAlpha = 100
            pages.forEach { it.setPageBackground(source) }
            val images = pages.map { it.layers().getDrawable(1) as BitmapDrawable }
            images.forEach { assertSame(bitmap, it.bitmap) }
            assertNotSame(images[0], images[1])
            assertNotSame(images[1], images[2])

            ReadBookConfig.bgAlpha = 50
            pages[0].upBgAlpha()
            assertEquals(listOf(127, 255, 255), images.map { it.alpha })
            pages.forEach { it.upBgAlpha() }
            assertEquals(listOf(127, 127, 127), images.map { it.alpha })
        } finally {
            ReadBookConfig.bgAlpha = originalAlpha
        }
    }

    @Test
    fun cancelAndDisposeBlockLateEffectRedraws() {
        val host = Robolectric.buildActivity(ReadBookActivity::class.java).get()
        Settings.System.putInt(host.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 30_000)
        val reader = ReadView(host, Robolectric.buildAttributeSet().build())
        val delegate = EffectPageDelegate(reader)
        delegate.setViewSize(360, 720)
        reader.setStartPoint(300f, 580f, false)
        reader.setTouchPoint(120f, 580f, false)
        delegate.mDirection = PageDirection.NEXT
        delegate.isMoved = true
        val cancel = MotionEvent.obtain(0, 1, MotionEvent.ACTION_CANCEL, 120f, 580f, 0)
        try {
            delegate.onTouch(cancel)
            assertTrue(delegate.isCancel)
            assertTrue(delegate.isStarted)
            delegate.postInvalidate()
        } finally {
            cancel.recycle()
            delegate.onDestroy()
            reader.onDestroy()
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(delegate.isStarted)
        assertFalse(delegate.isRunning)
    }

    @Test
    fun replacementAndDestructionDetachBackgroundsWithoutInvalidatingAnOldFrame() {
        val host = Robolectric.buildActivity(ReadBookActivity::class.java).get()
        Settings.System.putInt(host.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 30_000)
        val original = ReadBookConfig.durConfig
        val meanColor = ReadBookConfig.bgMeanColor
        val ninePatch = ReadBookConfig.isNineBgImg
        // 未编译的 .9.png 由 Android 解码为普通位图，不依赖仅在设备端可用的缩放库。
        val file = File.createTempFile("page", ".9.png", host.cacheDir)
        try {
            val target = Bitmap.createBitmap(80, 120, Bitmap.Config.ARGB_8888)
            file.outputStream().use { check(target.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val reader = ReadView(host, Robolectric.buildAttributeSet().build())
            val pages = listOf(reader.curPage, reader.prevPage, reader.nextPage)
            ReadBookConfig.durConfig = original.copy().apply { setCurBg(2, file.absolutePath) }
            val source = ReadBookConfig.createPageBackground(80, 120) as BitmapDrawable
            pages.forEach { it.setPageBackground(source) }
            val previous = pages.map { it.layers() }

            // 新阅读页在首次布局前用零尺寸初始化，旧页此时仍可绘制。
            ReadBookConfig.createPageBackground(0, 0)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(source.bitmap.isRecycled)
            val canvas = Canvas(target)
            previous.forEach {
                it.setBounds(0, 0, canvas.width, canvas.height)
                it.draw(canvas)
            }

            reader.upBg()
            previous.forEach { assertNull(it.callback) }
            pages.forEach { it.setPageBackground(source) }
            reader.onDestroy()
            shadowOf(Looper.getMainLooper()).idle()
            pages.forEach { assertNull(it.findViewById<View>(R.id.vw_root).background) }
            assertFalse(source.bitmap.isRecycled)
        } finally {
            ReadBookConfig.durConfig = original
            ReadBookConfig.bgMeanColor = meanColor
            ReadBookConfig.isNineBgImg = ninePatch
            file.delete()
        }
    }

    private fun PageView.layers() = findViewById<View>(R.id.vw_root).background as LayerDrawable
}
