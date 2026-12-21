package io.legado.app.ui.design.components.compose

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.graphics.ColorUtils
import androidx.core.view.drawToBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.help.config.NgThemeDrawerProfile
import io.legado.app.help.config.NgThemeDrawerStyle
import io.legado.app.ui.book.listen.ListeningCoverTheme
import io.legado.app.ui.book.read.CatalogToolsPanel
import io.legado.app.ui.book.read.CatalogToolsPanelVariant
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import splitties.init.appCtx

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h891dp-night-xxhdpi", application = InterfaceFontTestApplication::class)
class NgPanelSearchTest {
    @get:Rule val compose = createComposeRule()

    private val drawer get() = ListeningCoverTheme.drawerSnapshot(
        ListeningCoverTheme.seedSnapshot(appCtx, 0xFF994466.toInt())
    )

    @Test
    fun listeningCatalogKeepsItsLightCardAtNight() {
        var query by mutableStateOf("")
        lateinit var root: View
        val snapshot = drawer
        compose.setContent {
            root = LocalView.current
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                NgBottomDrawerSurface(themeProfile = null) {
                    CatalogToolsPanel(query, "Find", { query = it }, variant = CatalogToolsPanelVariant.LISTENING) {}
                }
            }
        }
        val field = compose.onNode(hasSetTextAction())
        val hint = compose.onNodeWithText("Find", useUnmergedTree = true).textColor()
        field.performTextInput("29")
        field.assertTextEquals("29")
        val center = field.fetchSemanticsNode().boundsInRoot.center
        val card = compose.runOnIdle { root.drawToBitmap().getPixel(center.x.toInt(), center.y.toInt()) }
        assertEquals(Color.White.toArgb(), card)
        assertTrue(ColorUtils.calculateContrast(hint, card) >= 4.5)
        assertTrue(ColorUtils.calculateContrast(field.textColor(), card) >= 4.5)
        compose.onNodeWithContentDescription(appCtx.getString(R.string.clear)).performClick()
        compose.runOnIdle { assertEquals("", query) }
    }

    @Test
    fun transparentToolbarOnlyUsesPanelColorsWhenRequested() {
        val light = drawer
        var mode by mutableStateOf(NgSearchBarColorMode.DEFAULT)
        var query by mutableStateOf("")
        var submitted = ""
        compose.setContent {
            NgAppTheme(snapshot = light, updateSystemBars = false) {
                Box(Modifier.background(Color.White)) {
                    NgSearchBar(
                        query = query, onQueryChange = { query = it }, hint = "Find",
                        variant = NgSearchBarVariant.TOOLBAR, containerColor = Color.Transparent,
                        colorMode = mode, onSearch = { submitted = it },
                    )
                }
            }
        }
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("29")
        assertEquals(appCtx.getColor(R.color.ng_search_content), field.textColor())
        compose.runOnIdle { mode = NgSearchBarColorMode.PANEL }
        field.assertIsFocused().assertTextEquals("29")
        assertEquals(light.colors.onSurface, field.textColor())
        field.performImeAction()
        compose.runOnIdle { assertEquals("29", submitted) }
        compose.onNodeWithContentDescription(appCtx.getString(R.string.clear)).performClick()
        field.assertIsFocused()
        compose.runOnIdle { assertEquals("", query) }
    }

    @Test
    fun transparentSearchContrastsWithRenderedCustomDrawer() {
        val night = ListeningCoverTheme.seedSnapshot(appCtx, 0xFF994466.toInt())
        val profile = NgThemeDrawerProfile(
            source = "custom_color",
            dark = NgThemeDrawerStyle(backgroundColor = 0xFFFFF3E0.toInt()),
        )
        lateinit var root: View
        compose.setContent {
            root = LocalView.current
            NgAppTheme(snapshot = night, updateSystemBars = false) {
                Box(Modifier.background(Color(0xFF212121))) {
                    NgBottomDrawerSurface(
                        themeProfile = profile,
                        contentCardStyle = NgDrawerContentCardStyle.ADAPTIVE,
                    ) {
                        NgSearchBar(
                            query = "29", onQueryChange = {}, hint = "Find",
                            variant = NgSearchBarVariant.TOOLBAR, containerColor = Color.Transparent,
                            colorMode = NgSearchBarColorMode.PANEL,
                        )
                    }
                }
            }
        }
        val field = compose.onNode(hasSetTextAction())
        val center = field.fetchSemanticsNode().boundsInRoot.center
        val surface = compose.runOnIdle { root.drawToBitmap().getPixel(center.x.toInt(), center.y.toInt()) }
        assertTrue(ColorUtils.calculateContrast(field.textColor(), surface) >= 4.5)
    }

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h891dp-notnight-xxhdpi")
    fun darkInputUsesItsOwnBackgroundEvenWithALightPanel() {
        val light = drawer
        var query by mutableStateOf("")
        val background = Color(0xFF264560)
        compose.setContent {
            NgAppTheme(snapshot = light, updateSystemBars = false) {
                NgSearchBar(query, { query = it }, "Find", containerColor = background,
                    colorMode = NgSearchBarColorMode.PANEL)
            }
        }
        val hint = compose.onNodeWithText("Find", useUnmergedTree = true)
        assertTrue(ColorUtils.calculateContrast(hint.textColor(), background.toArgb()) >= 4.5)
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("29")
        assertTrue(ColorUtils.calculateContrast(field.textColor(), background.toArgb()) >= 4.5)
    }

    private fun SemanticsNodeInteraction.textColor(): Int {
        val results = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single().layoutInput.style.color.toArgb()
    }
}
