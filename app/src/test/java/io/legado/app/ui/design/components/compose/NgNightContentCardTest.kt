package io.legado.app.ui.design.components.compose

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgColorMath
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h760dp-night-xxhdpi", application = InterfaceFontTestApplication::class)
class NgNightContentCardTest {
    @get:Rule val compose = createComposeRule()

    private fun theme(dark: Boolean = true, ink: Boolean = false) = NgThemeResolver.resolve(
        NgLegacyThemeInput(
            primaryColor = 0xFF455A64.toInt(), accentColor = 0xFF5CCBFF.toInt(),
            backgroundColor = 0xFF212121.toInt(), bottomBackground = 0xFF303030.toInt(),
            errorColor = 0xFFEB4333.toInt(), isDark = dark, isEInk = ink,
        )
    )

    @Test
    fun nightCardsUseBlueGlassAndKeepSearchResourcesSeparate() {
        var clicked = false
        compose.setContent {
            NgAppTheme(snapshot = theme(), updateSystemBars = false) {
                val style = NgGlassDefaults.contentCardStyle()
                val search = colorResource(R.color.ng_search_surface)
                assertEquals(colorResource(R.color.ng_surface_card), search)
                assertEquals(style.containerTop, ngContentCardColor())
                assertTrue(style.containerTop != style.containerBottom)
                val colors = listOf(
                    style.containerTop, style.containerBottom,
                    colorResource(R.color.ng_translucent_management_card_surface),
                )
                for (color in colors) {
                    assertTrue(color.blue > color.green && color.green > color.red)
                    assertTrue(color.alpha in 0.7f..0.95f)
                    val brightBackdrop = color.compositeOver(Color.White)
                    assertTrue(NgColorMath.contrastRatio(Color.White.toArgb(), brightBackdrop.toArgb()) >= 4.5)
                }
                NgManagementListCard(title = "Engine", onClick = { clicked = true }, leading = {})
            }
        }
        compose.onNodeWithText("Engine").performClick()
        compose.runOnIdle { assertTrue(clicked) }
    }

    @Test
    @Config(qualifiers = "en-rUS-w360dp-h760dp-notnight-xxhdpi")
    fun dayAndInkKeepOpaqueWhiteCards() {
        compose.setContent {
            for (ink in listOf(false, true)) {
                NgAppTheme(snapshot = theme(dark = false, ink = ink), updateSystemBars = false) {
                    val style = NgGlassDefaults.contentCardStyle()
                    assertEquals(Color.White, style.containerTop)
                    assertEquals(Color.White, style.containerBottom)
                    assertEquals(Color.White, ngContentCardColor())
                    assertEquals(colorResource(R.color.background_card), colorResource(R.color.ng_legacy_card_surface))
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun adaptiveCardsKeepTintedThemesAndApplyOpacityOnce() {
        val base = theme()
        val tinted = base.copy(colors = base.colors.copy(
            surface = 0xFF382E30.toInt(), cardContainer = 0xFF564340.toInt(),
        ))
        compose.setContent {
            NgDrawerThemeProvider(tinted, NgDrawerContentCardStyle.ADAPTIVE, hasThemeProfile = false) {
                assertEquals(Color(0xFF564340), ngContentCardColor())
            }
            NgDrawerThemeProvider(base, NgDrawerContentCardStyle.ADAPTIVE, hasThemeProfile = false) {
                val night = colorResource(R.color.ng_content_card_surface)
                CompositionLocalProvider(LocalNgDrawerContentCardAlpha provides 0.6f) {
                    assertEquals(night.copy(alpha = night.alpha * 0.6f), ngContentCardColor())
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun customDrawersImagesAndReaderRetainTheirPaletteAndAlpha() {
        val base = theme()
        val own = base.copy(colors = base.colors.copy(cardContainer = 0xFFFFF3E0.toInt()))
        compose.setContent {
            NgDrawerThemeProvider(own, NgDrawerContentCardStyle.ADAPTIVE, hasThemeProfile = true) {
                CompositionLocalProvider(LocalNgDrawerContentCardAlpha provides 0.6f) {
                    assertEquals(Color(0xFFFFF3E0).copy(alpha = 0.6f), ngContentCardColor())
                }
            }
            NgDrawerThemeProvider(base, NgDrawerContentCardStyle.ADAPTIVE, false, hasBackgroundImage = true) {
                assertEquals(ngDrawerContentCardColor(), ngContentCardColor())
            }
            NgDrawerThemeProvider(base, NgDrawerContentCardStyle.ADAPTIVE, false) {
                CompositionLocalProvider(LocalNgDialogColorMode provides NgDialogColorMode.INHERIT_HOST) {
                    assertEquals(ngDrawerContentCardColor(), ngContentCardColor())
                }
            }
        }
        compose.waitForIdle()
    }
}
