package io.legado.app.ui.book.read.config

import android.content.Context
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.constant.PageAnim
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.widget.dialog.NgBottomDrawerHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi", application = InterfaceFontTestApplication::class)
class ReadDrawerWindowTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private var outsideTaps = 0
    private val actions = mutableListOf<String>()

    class TestDrawer : ReadSettingsDialogFragment() {
        override fun createReaderSettingsContent(): @Composable () -> Unit = {
            Box(Modifier.size(100.dp))
        }
    }

    @Test
    fun dialogWindowDoesNotFollowTheHeightOfItsContent() {
        Robolectric.buildActivity(FragmentActivity::class.java).use { controller ->
            val activity = controller.setup().get()
            val drawer = TestDrawer()
            drawer.showNow(activity.supportFragmentManager, "drawer")
            val attributes = drawer.requireDialog().window!!.attributes
            assertEquals(MATCH_PARENT, attributes.height)
            assertEquals(MATCH_PARENT, attributes.width)
            drawer.dismissNow()
        }
    }

    private fun render(height: Dp, mode: Int = PageAnim.coverPageAnim) {
        val state = ReadMoreConfigUiState(emptyMap(), emptyMap(), emptyMap(), emptyMap(), mode)
        val callbacks = ReadMoreConfigActions(
            onBooleanChanged = { _, _ -> error("Unexpected switch") },
            onValueChanged = { _, _ -> error("Unexpected change") },
            onAction = { actions += it },
            onPageAnimChanged = { error("Unexpected page mode") },
            onThresholdChanged = { _, _ -> error("Unexpected threshold") },
            onPageKeysChanged = { _, _ -> error("Unexpected binding") },
            pageKeyCapture = PageKeyCaptureController { _, _ -> },
        )
        compose.setContent {
            Box(Modifier.size(width = 372.dp, height = height)) {
                NgBottomDrawerHost(onOutsideTap = { outsideTaps++ }, onDismiss = { error("Unexpected dismiss") }) {
                    NgAppTheme(updateSystemBars = false) {
                        ReadPageTurningScreen(state, callbacks)
                    }
                }
            }
        }
    }

    private fun row(id: Int) = compose.onNodeWithText(context.getString(id))

    @Test
    fun tallWindowKeepsTheLastRowAnchoredThroughoutExpansionAndCollapse() {
        render(820.dp)
        val last = row(R.string.click_regional_config)
        val start = last.assertIsDisplayed().getUnclippedBoundsInRoot()
        val title = row(R.string.read_settings_tab_page)
        val originalTop = title.getUnclippedBoundsInRoot().top
        compose.mainClock.autoAdvance = false
        try {
            for (id in listOf(R.string.custom_page_key, R.string.page_touch_slop_title, R.string.page_touch_click_title)) {
                repeat(2) { step ->
                    row(id).performClick()
                    repeat(12) {
                        compose.mainClock.advanceTimeBy(32)
                        val current = last.assertIsDisplayed().getUnclippedBoundsInRoot()
                        assertEquals(start.top.value, current.top.value, 0.5f)
                    }
                    if (step == 0) assertTrue(title.getUnclippedBoundsInRoot().top < originalTop)
                }
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        title.performTouchInput { click() }
        compose.runOnIdle { assertEquals(0, outsideTaps) }
        compose.onRoot().performTouchInput { click(Offset(100f, 10f)) }
        compose.runOnIdle { assertEquals(1, outsideTaps) }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w372dp-h640dp-xxhdpi")
    fun effectsLeaveRoomAboveTheDrawerAndKeepTheLastActionReachable() {
        render(640.dp, PageAnim.effectPageAnim)
        val title = row(R.string.read_settings_tab_page)
        val header = title.assertIsDisplayed().getUnclippedBoundsInRoot()
        // At 85% the sheet leaves 96 dp above it. The title sits inside that sheet.
        assertTrue(header.top >= 95.dp)
        row(R.string.read_effect_style).assertIsDisplayed()
        row(R.string.click_regional_config).performScrollTo().assertIsDisplayed()
        assertEquals(header, title.getUnclippedBoundsInRoot())
    }

    @Test
    fun shortWindowKeepsHeaderAndAllowsScrollingToEveryExpandedControlAndLastAction() {
        render(520.dp)
        val title = row(R.string.read_settings_tab_page)
        val fixed = title.assertIsDisplayed().getUnclippedBoundsInRoot()
        row(R.string.custom_page_key).performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(750)
        row(R.string.next_page).assertIsDisplayed()
        for (id in listOf(R.string.page_touch_slop_title, R.string.page_touch_click_title)) {
            row(id).performScrollTo().performClick()
            compose.mainClock.advanceTimeBy(750)
            val slider = compose.onNodeWithContentDescription(context.getString(id))
            val bounds = slider.assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(bounds.top >= fixed.bottom && bounds.bottom <= 520.dp)
        }
        val last = row(R.string.click_regional_config).performScrollTo().assertIsDisplayed()
        assertTrue(last.getUnclippedBoundsInRoot().bottom <= 520.dp)
        last.performClick()
        assertEquals(fixed, title.getUnclippedBoundsInRoot())
        compose.runOnIdle {
            assertEquals(listOf(ReadMoreConfigKeys.CLICK_REGIONAL_CONFIG), actions)
            assertEquals(0, outsideTaps)
        }
    }
}
