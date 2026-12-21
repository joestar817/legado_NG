package io.legado.app.ui.book.read.page.entities

import android.graphics.RectF
import io.legado.app.ui.book.read.page.provider.ChapterProvider
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.utils.dpToPx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [35], application = InterfaceFontTestApplication::class, manifest = Config.NONE,
    qualifiers = "xxhdpi", shadows = [FullLineUnderlineTest.FixedLayout::class],
)
class FullLineUnderlineTest {
    @Implements(value = ChapterProvider::class, isInAndroidSdk = false)
    class FixedLayout {
        @Implementation
        fun upStyle() = Unit
    }

    private val clip = RectF(0f, 0f, 1116f, 2382f)
    private val page = TextPage(text = "正文")
    private val last = TextLine(lineTop = 2280f, lineBase = 2338f, lineBottom = 2352f)
        .also(page::addLine)

    private fun fit(
        width: Float,
        offset: Float = 30f,
        line: TextLine = last,
        viewHeight: Int = 2376,
    ): Pair<Float, Float> {
        val requested = line.height + offset
        val fit = line.fitPageUnderline(requested, width, viewHeight, clip)
        return line.lineTop + (fit?.y ?: requested) to (fit?.width ?: width)
    }

    @Test
    fun waveTroughAndStrokeFitAboveTheFooter() {
        val fit = checkNotNull(last.fitPageUnderline(last.height + 30f, 2f, 2376, clip, waveHeight = 9f))
        assertEquals(9f, fit.waveHeight, 0f)
        assertEquals(2f, fit.width, 0f)
        assertEquals(2376f - 1f.dpToPx(), last.lineTop + fit.y + (fit.width + fit.waveHeight) / 2f, 0f)
        assertNull(last.fitPageUnderline(last.height + 6f, 2f, 2376, clip, waveHeight = 9f))
    }

    @Test
    fun thickWaveReducesAmplitudeBeforeStrokeWidth() {
        val fit = checkNotNull(last.fitPageUnderline(last.height + 30f, 18f, 2376, clip, waveHeight = 9f))
        assertEquals(18f, fit.width, 0f)
        assertEquals(6f, fit.waveHeight, 0f)
        assertEquals(2364f, last.lineTop + fit.y, 0f)
        val edge = checkNotNull(last.fitPageUnderline(last.height + 30f, 18f, 2352, clip, waveHeight = 9f))
        assertEquals(1f, edge.width, 0f)
        assertEquals(0f, edge.waveHeight, 0f)
    }

    @Test
    fun clippedThinAndThickStrokesFitAboveTheFooterWithoutMovingText() {
        val edge = 2376f - 1f.dpToPx()
        assertEquals(edge - 1f to 2f, fit(2f))
        assertEquals(edge - 9f to 18f, fit(18f))
        assertEquals(2280f, last.lineTop, 0f)
        assertEquals(2338f, last.lineBase, 0f)
        assertEquals(2352f, last.lineBottom, 0f)
    }

    @Test
    fun leavesFittingAndUpwardStrokesAlone() {
        assertEquals(2358f to 2f, fit(2f, 6f))
        assertEquals(2367f to 18f, fit(18f, 15f))
        assertEquals(2352f to 18f, fit(18f, 0f))
        assertEquals(2348f to 18f, fit(18f, -4f, viewHeight = 2352))
    }

    @Test
    fun respectsTheTextClipWhenItEndsBeforeTheView() {
        assertEquals(2382f - 1f.dpToPx() - 9f to 18f, fit(18f, viewHeight = 2500))
    }

    @Test
    fun handlesEachColumnEndButNotAnInteriorLine() {
        val right = TextLine(lineTop = last.lineTop, lineBottom = last.lineBottom)
        page.addLine(right)
        assertEquals(2382f to 2f, fit(2f))
        page.doublePage = true
        page.leftLineSize = 1
        val expected = 2376f - 1f.dpToPx() - 1f to 2f
        assertEquals(expected, fit(2f))
        assertEquals(expected, fit(2f, line = right))
    }

    @Test
    fun neverPinsPartiallyVisibleLinesToTheFooter() {
        assertEquals(2382f to 18f, fit(18f, viewHeight = 2351))
        clip.top = last.lineTop + 1f
        assertEquals(2382f to 18f, fit(18f))
    }

    @Test
    fun smallMarginsDoNotPushTheEntireThickStrokeOntoText() {
        assertEquals(2355f to 6f, fit(18f, viewHeight = 2358))
        assertEquals(2351.5f to 1f, fit(18f, viewHeight = 2352))
    }
}
