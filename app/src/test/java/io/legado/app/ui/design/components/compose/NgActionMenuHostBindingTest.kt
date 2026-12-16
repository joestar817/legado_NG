package io.legado.app.ui.design.components.compose

import android.graphics.RenderNode
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.ui.design.components.view.NgBackdropSourceLayout
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import io.legado.app.ui.widget.ngActionTitleWidths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class NgActionMenuHostBindingTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun pageIsSeparateFromWallpaperAndTracksItsComposeChild() {
        compose.runOnUiThread {
            val binding = NgActionMenuHostBinding.inflate(compose.activity.layoutInflater)
            val page = binding.root as NgBackdropSourceLayout
            val child = page.getChildAt(0)
            assertTrue(child is ComposeView)
            assertNull(page.findViewById<View>(R.id.ng_liquid_glass_backdrop_source))
            val revision = page.contentRevision
            page.onDescendantInvalidated(child, child)
            assertTrue(page.contentRevision > revision)
        }
    }

    @Test
    fun openingAgainReusesThePageMeasurerButPopupContentGetsItsOwnSource() {
        var open by mutableStateOf(true)
        val openings = mutableListOf<NgActionMenuHost>()
        val nested = mutableListOf<Pair<View, NgActionMenuHost?>>()
        val icons = mutableListOf<Painter>()
        compose.runOnUiThread {
            val binding = NgActionMenuHostBinding.inflate(compose.activity.layoutInflater)
            binding.setContent {
                if (open) {
                    val host = requireNotNull(currentNgActionMenuHost())
                    SideEffect {
                        assertSame(binding.root, host.page)
                        if (openings.lastOrNull() !== host) openings += host
                    }
                    Popup {
                        val view = LocalView.current
                        val inherited = currentNgActionMenuHost()
                        val icon = ngActionMenuPainter(R.drawable.ic_menu_tabler_plus)
                        SideEffect {
                            nested += view to inherited
                            icons += icon
                        }
                        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                    }
                }
            }
            compose.activity.setContentView(binding.root)
        }
        val first = compose.runOnIdle {
            assertTrue(nested.isNotEmpty())
            open = false
            openings.single()
        }
        compose.runOnIdle {
            openings.clear()
            nested.clear()
            open = true
        }
        compose.runOnIdle {
            assertEquals(1, openings.size)
            assertTrue(icons.size >= 2)
            assertSame(icons.first(), icons.last())
            assertSame(first.textMeasurer, openings.single().textMeasurer)
            assertTrue(nested.isNotEmpty())
            nested.forEach { (view, inherited) ->
                assertNotSame(first.owner, view)
                assertNull(inherited)
            }
        }
    }

    @Test
    fun newGroupNamesAndFontScaleStillChangeTheWidth() {
        var title by mutableStateOf<String?>("A")
        var scale by mutableStateOf(1f)
        var measured = 0.dp
        compose.runOnUiThread {
            val binding = NgActionMenuHostBinding.inflate(compose.activity.layoutInflater)
            binding.setContent {
                val density = Density(LocalDensity.current.density, scale)
                CompositionLocalProvider(LocalDensity provides density) {
                    title?.let { label ->
                        val width = rememberNgExpandableActionMenuContentWidth(
                            items = listOf(
                                NgExpandableActionMenuItem(1, 0, R.drawable.ic_menu_tabler_folder, title = label),
                            ),
                        )
                        SideEffect { measured = width }
                    }
                }
            }
            compose.activity.setContentView(binding.root)
        }
        val short = compose.runOnIdle {
            title = null
            measured
        }
        compose.runOnIdle { title = "MMMMMMMM" }
        val longer = compose.runOnIdle {
            assertTrue(measured > short)
            scale = 1.5f
            measured
        }
        compose.runOnIdle {
            assertTrue(measured > longer)
            assertTrue(measured <= 240.dp)
        }
    }

    @Test
    fun regularPageAndNestedPopupUseTheirOwnDrawingRoots() {
        lateinit var outer: NgActionMenuHost
        lateinit var nested: NgActionMenuHost
        compose.setContent {
            NgAppTheme(snapshot = snapshot(), updateSystemBars = false) {
                val page = requireNotNull(ngActionMenuBackdrop())
                val standard = ngActionMenuBackdrop(NgActionMenuMaterial.STANDARD)
                SideEffect {
                    outer = page
                    assertNull(standard)
                }
                Box(Modifier.size(80.dp)) {
                    Popup {
                        NgAppTheme(snapshot = snapshot(), updateSystemBars = false) {
                            val popup = requireNotNull(ngActionMenuBackdrop())
                            SideEffect { nested = popup }
                            Text("popup")
                        }
                    }
                }
            }
        }
        compose.runOnIdle {
            assertSame(outer.owner, outer.page)
            assertSame(nested.owner, nested.page)
            assertNotSame(outer.owner, nested.owner)
            assertNotSame(outer.icons, nested.icons)
            assertNotSame(outer.textMeasurer, nested.textMeasurer)
            val container = outer.owner.parent as AbstractComposeView
            assertTrue(container.canReuseMenuContent(outer.owner))
            outer.owner.translationX = 10f
            assertFalse(container.canReuseMenuContent(outer.owner))
            outer.owner.translationX = 0f
            container.setBackgroundColor(android.graphics.Color.BLUE)
            assertFalse(container.canReuseMenuContent(outer.owner))
        }
    }

    @Test
    fun inkModeAndPlainSelectorsKeepTheirOriginalSurface() {
        compose.setContent {
            NgAppTheme(snapshot = snapshot(ink = true), updateSystemBars = false) {
                val menu = ngActionMenuBackdrop()
                SideEffect { assertNull(menu) }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun rowMountsOnDemandAndKeepsExitAndNewActions() {
        var expanded by mutableStateOf(false)
        var row by mutableStateOf(1)
        var title by mutableStateOf("first")
        var visited = false
        val clicks = mutableListOf<String>()
        compose.setContent {
            NgAppTheme(snapshot = snapshot(), updateSystemBars = false) {
                key(row) {
                    Box(Modifier.size(48.dp)) {
                        val mounted = rememberNgMenuOpened(expanded)
                        SideEffect { visited = mounted }
                        if (mounted) {
                            NgExpandableActionMenu(
                                expanded = expanded,
                                onDismissRequest = { expanded = false },
                                items = listOf(
                                    NgExpandableActionMenuItem(1, 0, R.drawable.ic_menu_tabler_edit, title = title),
                                ),
                                onItemClick = {
                                    expanded = false
                                    clicks += requireNotNull(it.title)
                                },
                                widthVariant = NgExpandableActionMenuWidthVariant.VISIBLE_CONTENT,
                            )
                        }
                    }
                }
            }
        }
        compose.runOnIdle {
            assertFalse(visited)
            expanded = true
        }
        compose.onNodeWithText("first").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertTrue(visited)
            assertFalse(expanded)
            title = "different"
            expanded = true
        }
        compose.onNodeWithText("different").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(listOf("first", "different"), clicks)
            row++
        }
        compose.runOnIdle { assertFalse(visited) }
    }

    @Test
    fun foregroundKeepsTheChildReferenceUntilSizeParentOrLifetimeChanges() {
        compose.runOnUiThread {
            val page = View(compose.activity).apply { layout(0, 0, 240, 480) }
            val other = View(compose.activity).apply { layout(0, 0, 240, 480) }
            val target = RenderNode("test")
            val foreground = NgMenuForeground()
            var records = 0
            fun sample(source: View) {
                val canvas = target.beginRecording(140, 220)
                try {
                    foreground.draw(canvas, source) {
                        assertTrue(it.isHardwareAccelerated)
                        records++
                    }
                } finally {
                    target.endRecording()
                }
            }
            repeat(60) { sample(page) }
            assertEquals(1, records)
            sample(other)
            assertEquals(2, records)
            other.layout(0, 0, 480, 240)
            sample(other)
            assertEquals(3, records)
            foreground.release()
            sample(other)
            assertEquals(4, records)
            foreground.release()
            target.discardDisplayList()
        }
    }

    @Test
    fun nativeMenuWidthsFollowTheWindowAndFontSize() {
        compose.runOnUiThread {
            val activity = compose.activity
            val normal = activity.ngActionTitleWidths(14f)
            assertSame(normal, activity.ngActionTitleWidths(14f))
            val width = normal.measure("menu")
            assertTrue(width > 0)
            assertEquals(width, normal.measure("menu"), 0f)
            assertTrue(normal.measure("very long menu item") > width)
            val larger = activity.ngActionTitleWidths(20f)
            assertNotSame(normal, larger)
            assertTrue(larger.measure("menu") > width)
            assertSame(larger, activity.ngActionTitleWidths(20f))
        }
    }

    private fun snapshot(ink: Boolean = false) = NgThemeResolver.resolve(
        NgLegacyThemeInput(
            primaryColor = 0xFFFFF1E8.toInt(),
            accentColor = 0xFF007D69.toInt(),
            backgroundColor = 0xFFFFF9F5.toInt(),
            bottomBackground = 0xFFFFF1E8.toInt(),
            errorColor = 0xFFB3261E.toInt(),
            isDark = false,
            isEInk = ink,
        )
    )
}
