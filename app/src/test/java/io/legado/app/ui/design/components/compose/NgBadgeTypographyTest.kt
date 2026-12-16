package io.legado.app.ui.design.components.compose

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ContextThemeWrapper
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.descendants
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.ui.design.components.view.NgFloatingTabBar
import io.legado.app.ui.design.components.view.NgFloatingTabBarVariant
import io.legado.app.ui.design.components.view.NgFloatingTabItem
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h812dp-xhdpi", application = InterfaceFontTestApplication::class)
class NgBadgeTypographyTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun overflowBadgeKeepsThePlusAndLeavesTheCenteredIconRecognizable() {
        val activity = compose.activity
        for (factor in listOf(1f, 1.6f, 2f)) {
            compose.runOnIdle {
                val config = Configuration(activity.resources.configuration).apply { fontScale = factor }
                val context = ContextThemeWrapper(activity.createConfigurationContext(config), R.style.AppTheme_Light)
                val bar = NgFloatingTabBar(context)
                bar.setVariant(NgFloatingTabBarVariant.CONTENT_OVERLAY)
                var selected = -1
                val tabs = List(5) { index ->
                    NgFloatingTabItem(iconRes = R.drawable.ic_bottom_books_e, count = if (index == 1) 125 else null)
                }
                bar.setItems(tabs, 0) { selected = it }
                fun exact(dp: Int) = MeasureSpec.makeMeasureSpec(dp * 2, MeasureSpec.EXACTLY)
                bar.measure(exact(288), exact(48))
                bar.layout(0, 0, bar.measuredWidth, bar.measuredHeight)
                val tab = bar.getChildAt(1) as ViewGroup
                val badge = tab.descendants.filterIsInstance<TextView>().single()
                assertEquals("99+", badge.text.toString())
                assertEquals(1, badge.lineCount)
                assertEquals(0, badge.layout.getEllipsisCount(0))
                assertTrue(badge.height >= 32 && badge.layout.height <= badge.height)
                // 单行横向滚动也会返回正确的行数和文本。离屏渲染能发现文字被移到色块外的情况。
                val image = Bitmap.createBitmap(badge.width, badge.height, Bitmap.Config.ARGB_8888)
                badge.draw(Canvas(image))
                val pixels = IntArray(image.width * image.height)
                image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
                image.recycle()
                assertTrue(pixels.any { it == badge.currentTextColor })
                assertTrue(badge.layout.getLineWidth(0) <= badge.width - badge.paddingLeft - badge.paddingRight + 0.5f)

                fun iconOffset(tabView: ViewGroup): Float {
                    val icon = tabView.descendants.filterIsInstance<ImageView>().single()
                    val host = icon.parent as View
                    val left = icon.left + if (host === tabView) 0 else host.left
                    return left + icon.width / 2f - tabView.width / 2f
                }
                assertEquals(iconOffset(bar.getChildAt(0) as ViewGroup), iconOffset(tab), 1f)
                val icon = tab.descendants.filterIsInstance<ImageView>().single()
                val host = icon.parent as View
                assertTrue(icon.bottom <= host.height)
                if (badge.width > host.width / 2) {
                    assertTrue(badge.bottom - icon.top <= icon.height / 3 + 1)
                }
                tab.performClick()
                assertEquals(1, selected)
            }
        }
    }
}
