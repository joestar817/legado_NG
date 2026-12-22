package io.legado.app.ui.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup.LayoutParams
import androidx.test.core.app.ApplicationProvider
import io.legado.app.R
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadTipConfig
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.book.read.page.PageView
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import kotlin.math.ceil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class BatteryViewTest {
    private val context = ContextThemeWrapper(
        ApplicationProvider.getApplicationContext<Context>(), R.style.AppTheme_Light,
    )

    private fun BatteryView.spans(): List<ReplacementSpan> {
        val label = text as? Spanned ?: return emptyList()
        return label.getSpans(0, label.length, ReplacementSpan::class.java)
            .sortedBy { label.getSpanStart(it) }
    }

    @Test
    fun clockUsesTheTipFontAndCentersTheColonOnTheDigits() {
        val time = "00:48"
        val view = BatteryView(context).apply { isBattery = true }
        for (font in listOf(Typeface.DEFAULT, Typeface.SERIF, Typeface.MONOSPACE)) {
            view.typeface = font
            view.setBattery(70, time)
            val span = view.spans().first()
            for (size in listOf(24f, 42f, 60f)) {
                val paint = Paint(view.paint).apply {
                    textSize = size
                    color = Color.BLACK
                }
                val clock = Paint(paint).apply { typeface = font }
                val width = span.getSize(paint, view.text, 0, time.length, null)
                assertEquals(ceil(clock.measureText(time)).toInt(), width)
                val bitmap = Bitmap.createBitmap(width, 100, Bitmap.Config.ARGB_8888)
                span.draw(Canvas(bitmap), view.text, 0, time.length, 0f, 0, 76, 100, paint)
                fun center(left: Int, right: Int): Float {
                    val rows = (0 until bitmap.height).filter { y ->
                        (left until right).any { x -> Color.alpha(bitmap.getPixel(x, y)) > 80 }
                    }
                    assertTrue(rows.isNotEmpty())
                    return (rows.first() + rows.last() + 1) / 2f
                }
                val start = clock.measureText("00").toInt()
                val end = clock.measureText("00:").toInt()
                assertEquals(center(0, start), center(start, end), 1f)
                assertEquals(view.typeface, paint.typeface)
            }
        }
    }

    @Test
    fun clockKeepsOriginalLineMetricsAndStandaloneBatteryArtwork() {
        val view = BatteryView(context).apply {
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            isBattery = true
            typeface = Typeface.MONOSPACE
            textSize = 16f
        }
        val paint = Paint(view.paint).apply { color = Color.BLACK }
        fun batteryImage(): Bitmap {
            val label = view.text as Spanned
            val span = view.spans().last()
            val start = label.getSpanStart(span)
            val width = span.getSize(paint, label, start, label.length, null)
            val image = Bitmap.createBitmap(width, 120, Bitmap.Config.ARGB_8888)
            span.draw(Canvas(image), label, start, label.length, 0f, 0, 84, 120, paint)
            return image
        }
        fun geometry(): Pair<Int, Int> {
            view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            return view.measuredHeight to view.baseline
        }
        for (level in listOf(0, 9, 70, 100)) {
            view.setBattery(level)
            assertEquals(1, view.spans().size)
            val battery = batteryImage()
            view.setBattery(level, "23:59")
            assertEquals("23:59  $level", view.text.toString())
            assertEquals(2, view.spans().size)
            assertTrue(battery.sameAs(batteryImage()))
            val withClock = geometry()
            // Recreate the old label with only the battery span to compare line height and baseline.
            val original = SpannableString(view.text)
            original.removeSpan(view.spans().first())
            view.text = original
            assertEquals(1, view.spans().size)
            assertEquals(geometry(), withClock)
        }
    }

    @Test
    fun headerAndFooterUseTheClockSpanOnlyForBoxedTime() {
        val config = ReadBookConfig.config
        val original = config.copy()
        try {
            config.tipHeaderLeft = ReadTipConfig.none
            config.tipFooterLeft = ReadTipConfig.page
            config.tipHeaderRight = ReadTipConfig.timeBattery
            config.tipFooterRight = ReadTipConfig.timeBatteryPercentage
            val page = PageView(Robolectric.buildActivity(ReadBookActivity::class.java).get())
            val header = page.findViewById<BatteryView>(R.id.tv_header_right)
            val footer = page.findViewById<BatteryView>(R.id.tv_footer_right)
            page.upBattery(100)
            assertEquals(2, header.spans().size)
            assertTrue(footer.text.endsWith(" 100%"))
            assertTrue(footer.spans().isEmpty())

            config.tipHeaderRight = ReadTipConfig.timeBatteryPercentage
            config.tipFooterRight = ReadTipConfig.timeBattery
            page.upStyle()
            assertTrue(header.text.endsWith(" 100%"))
            assertTrue(header.spans().isEmpty())
            assertEquals(2, footer.spans().size)

            config.tipHeaderRight = ReadTipConfig.battery
            config.tipFooterRight = ReadTipConfig.time
            page.upStyle()
            assertEquals("100", header.text.toString())
            assertEquals(1, header.spans().size)
            assertTrue(footer.spans().isEmpty())
        } finally {
            config.tipHeaderLeft = original.tipHeaderLeft
            config.tipHeaderRight = original.tipHeaderRight
            config.tipFooterLeft = original.tipFooterLeft
            config.tipFooterRight = original.tipFooterRight
        }
    }
}
