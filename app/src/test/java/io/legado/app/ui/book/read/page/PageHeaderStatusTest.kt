package io.legado.app.ui.book.read.page

import android.view.View
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadTipConfig
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.utils.putPrefBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class PageHeaderStatusTest {
    @Test
    @Config(sdk = [29, 35])
    fun eachBarOnlyReservesItsOwnHeight() = withPage { page ->
        val status = page.findViewById<View>(R.id.vw_status_bar)
        val header = page.findViewById<View>(R.id.ll_header)
        val divider = page.findViewById<View>(R.id.vw_top_divider)
        for (night in listOf(false, true)) {
            ReadBookConfig.isNightTheme = night
            for (hidden in listOf(false, true)) {
                ReadBookConfig.hideStatusBar = hidden
                for (enabled in listOf(true, false)) {
                    ReadTipConfig.headerMode = if (enabled) 1 else 2
                    page.upStyle()
                    page.layoutWithInsets(statusVisible = !hidden)
                    val top = if (hidden) 0 else 48
                    assertEquals(if (hidden) View.GONE else View.VISIBLE, status.visibility)
                    assertEquals(if (enabled) View.VISIBLE else View.GONE, header.visibility)
                    assertEquals(header.visibility, divider.visibility)
                    if (enabled) {
                        assertEquals(top, header.top)
                        assertTrue(header.height > 0)
                        assertEquals(header.bottom, divider.top)
                    }
                    assertEquals(if (enabled) divider.bottom else top, page.contentViewport.top)
                    assertEquals(page.contentViewport.top, page.headerHeight)
                    assertTrue(page.contentViewport.height > 0)
                }
            }
        }
    }

    @Test
    fun temporaryMenuAndCatalogKeepTheSameBodyBounds() = withPage { page ->
        val header = page.findViewById<View>(R.id.ll_header)
        for (hidden in listOf(false, true)) {
            ReadBookConfig.hideStatusBar = hidden
            page.upStyle()
            page.layoutWithInsets(statusVisible = !hidden)
            val body = page.contentViewport
            val original = body.top to body.bottom
            for (scroll in listOf(false, true)) {
                page.setIsScroll(scroll)
                page.upTipVisibility(true)
                for (visible in listOf(true, false, true)) {
                    page.layoutWithInsets(statusVisible = visible)
                    assertEquals(View.INVISIBLE, header.visibility)
                    assertEquals(original, body.top to body.bottom)
                }
                page.upTipVisibility(false)
                page.layoutWithInsets(statusVisible = !hidden)
                assertEquals(View.VISIBLE, header.visibility)
                assertEquals(original, body.top to body.bottom)
            }
        }
    }

    @Test
    fun cutoutOnlyAddsSpaceNotAlreadyReservedByTheStatusBar() = withPage { page ->
        page.context.putPrefBoolean(PreferKey.paddingDisplayCutouts, true)
        val header = page.findViewById<View>(R.id.ll_header)
        for (hidden in listOf(false, true, false)) {
            ReadBookConfig.hideStatusBar = hidden
            page.upStyle()
            for (cutout in listOf(24, 48, 72)) {
                page.layoutWithInsets(statusVisible = true, cutoutTop = cutout)
                assertEquals(if (hidden) cutout else maxOf(48, cutout), header.top)
                assertEquals(18, header.left)
                assertEquals(page.width - 12, header.right)
            }
        }
    }

    private fun withPage(test: (PageView) -> Unit) {
        val host = Robolectric.buildActivity(ReadBookActivity::class.java).get()
        val original = ReadBookConfig.durConfig
        val hidden = ReadBookConfig.hideStatusBar
        val night = ReadBookConfig.isNightTheme
        val avoidCutout = AppConfig.paddingDisplayCutouts
        try {
            ReadBookConfig.durConfig = original.copy(
                headerMode = 1, showHeaderLine = true, headerImage = "", footerImage = "",
            )
            host.putPrefBoolean(PreferKey.paddingDisplayCutouts, false)
            test(PageView(host))
        } finally {
            ReadBookConfig.durConfig = original
            ReadBookConfig.hideStatusBar = hidden
            ReadBookConfig.isNightTheme = night
            host.putPrefBoolean(PreferKey.paddingDisplayCutouts, avoidCutout)
        }
    }

    private fun PageView.layoutWithInsets(statusVisible: Boolean, cutoutTop: Int = 0) {
        val bars = WindowInsetsCompat.Type.statusBars()
        val status = Insets.of(0, 48, 0, 0)
        val insets = WindowInsetsCompat.Builder()
            .setInsets(bars, if (statusVisible) status else Insets.NONE)
            .setInsetsIgnoringVisibility(bars, status)
            .setVisible(bars, statusVisible)
        if (cutoutTop > 0) {
            insets.setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(18, cutoutTop, 12, 0))
        }
        ViewCompat.dispatchApplyWindowInsets(this, insets.build())
        val (width, height) = if (cutoutTop > 0) 1920 to 900 else 1080 to 1920
        measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        layout(0, 0, width, height)
    }
}
