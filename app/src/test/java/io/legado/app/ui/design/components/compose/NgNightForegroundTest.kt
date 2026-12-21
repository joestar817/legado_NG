package io.legado.app.ui.design.components.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.model.CheckSourceItemState
import io.legado.app.model.CheckSourceItemStatus
import io.legado.app.model.CheckSourceTaskState
import io.legado.app.model.CheckSourceTaskStatus
import io.legado.app.ui.book.source.manage.BookSourceCheckScreen
import io.legado.app.ui.config.AiModelSelectionSheet
import io.legado.app.ui.config.AiModelSelectionSheetState
import io.legado.app.ui.config.TtsCompactVoiceRow
import io.legado.app.ui.config.TtsVoiceCategory
import io.legado.app.ui.config.TtsVoiceListEntry
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgDrawerPalette
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgSolidButtonPalette
import io.legado.app.ui.design.theme.NgThemeResolver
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
@Config(sdk = [35], qualifiers = "zh-rCN-w375dp-h812dp-night-xhdpi", application = InterfaceFontTestApplication::class)
class NgNightForegroundTest {
    @get:Rule val compose = createComposeRule()

    private val night = NgThemeResolver.resolve(NgLegacyThemeInput(
        primaryColor = 0xFF455A64.toInt(), accentColor = 0xFFFFB5A0.toInt(),
        backgroundColor = 0xFF212121.toInt(), bottomBackground = 0xFF303030.toInt(),
        errorColor = 0xFFEB4333.toInt(), isDark = true, isEInk = false,
    ))
    private val cream = NgDrawerPalette.applyAdaptiveContentCardRoles(night, 0, 0xFFFFF3E0.toInt())

    private fun text(label: String) = compose.onNodeWithText(label, useUnmergedTree = true)

    private fun SemanticsNodeInteraction.ink(): Int {
        val layouts = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single().layoutInput.style.color.toArgb()
    }

    @Test
    fun managementCardRespectsCustomDrawerAndExplicitTitleButKeepsResourceDefaults() {
        var custom by mutableStateOf(true)
        compose.setContent {
            NgDrawerThemeProvider(if (custom) cream else night, NgDrawerContentCardStyle.ADAPTIVE, custom) {
                Column {
                    NgManagementListCard(title = "名称", summary = "分组", leading = {})
                    NgManagementListCard(title = "指定颜色", titleColor = Color.Red, leading = {})
                }
            }
        }
        assertEquals(cream.colors.onSurface, text("名称").ink())
        assertEquals(cream.colors.onSurfaceVariant, text("分组").ink())
        assertEquals(Color.Red.toArgb(), text("指定颜色").ink())
        compose.runOnIdle { custom = false }
        assertEquals(appCtx.getColor(R.color.ng_on_surface), text("名称").ink())
        assertEquals(appCtx.getColor(R.color.ng_on_surface_variant), text("分组").ink())
    }

    @Test
    @Config(qualifiers = "zh-rCN-w375dp-h812dp-notnight-xhdpi")
    fun customDarkDrawerAdjustsSelectionWithoutChangingPlainDayOrInk() {
        val day = night.copy(isDark = false)
        val drawer = NgDrawerPalette.applyAdaptiveContentCardRoles(day, 0, 0xFF151515.toInt())
        val custom = drawer.copy(colors = drawer.colors.copy(primary = 0xFFF1423C.toInt()))
        val lightTag = Color(appCtx.getColor(R.color.ng_tts_language_container))
        compose.setContent {
            NgDrawerThemeProvider(custom, NgDrawerContentCardStyle.ADAPTIVE, true) {
                val card = ngContentCardColor()
                for (surface in listOf(card, lightTag)) {
                    val ink = ngDrawerSelectedTextColor(surface).toArgb()
                    assertTrue(ColorUtils.calculateContrast(ink, surface.toArgb()) >= 4.5)
                }
                val header = card.copy(alpha = 0.70f)
                val name = ngDrawerSelectedTextColor(header).toArgb()
                val composite = ColorUtils.compositeColors(header.toArgb(), custom.colors.drawerContainer)
                assertTrue(ColorUtils.calculateContrast(name, card.toArgb()) >= 4.5)
                assertTrue(ColorUtils.calculateContrast(name, composite) >= 4.5)
            }
            for (unchanged in listOf(day, night.copy(isEInk = true))) {
                NgDrawerThemeProvider(unchanged, NgDrawerContentCardStyle.ADAPTIVE, false) {
                    assertEquals(unchanged.colors.primary, ngDrawerSelectedTextColor(lightTag).toArgb())
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun emptyStateAllowsForGlassWithoutChangingTheCardSummary() {
        compose.setContent {
            NgDrawerThemeProvider(cream, NgDrawerContentCardStyle.ADAPTIVE, true) {
                val empty = ngDrawerSecondaryTextColor(Color.White, onGlass = true)
                assertTrue(ColorUtils.calculateContrast(empty.toArgb(), cream.colors.drawerContainer) >= 7.0)
                assertEquals(cream.colors.onSurfaceVariant, ngDrawerSecondaryTextColor(Color.White).toArgb())
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun modelSearchFollowsOnlyTheCustomDrawerWithoutLosingQuery() {
        var custom by mutableStateOf(true)
        compose.setContent {
            NgDrawerThemeProvider(if (custom) cream else night, NgDrawerContentCardStyle.ADAPTIVE, custom) {
                AiModelSelectionSheet(
                    state = AiModelSelectionSheetState("模型", "空", emptyList()),
                    isRefreshing = false, onRefresh = {}, onSelect = { _, _ -> },
                )
            }
        }
        compose.onNodeWithContentDescription(appCtx.getString(R.string.ai_search_model)).performClick()
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("29")
        assertTrue(ColorUtils.calculateContrast(field.ink(), cream.colors.cardContainer) >= 4.5)
        compose.runOnIdle { custom = false }
        field.assertTextEquals("29")
        assertEquals(appCtx.getColor(R.color.ng_search_content), field.ink())
        compose.onNodeWithContentDescription(appCtx.getString(R.string.clear)).performClick()
        field.assertTextEquals("")
    }

    @Test
    fun sourceActionsUseTheSolidButtonPairAndInvokeDistinctCallbacks() {
        var status by mutableStateOf(CheckSourceTaskStatus.RUNNING)
        val calls = mutableListOf<String>()
        val items = listOf(CheckSourceItemState("a", "甲", 0, CheckSourceItemStatus.FAILED))
        val colors = night.colors
        val pair = NgSolidButtonPalette.resolvePrimary(colors.primary, Color.White.toArgb(), colors.surface, true)
        compose.setContent {
            NgAppTheme(snapshot = night, updateSystemBars = false) {
                BookSourceCheckScreen(
                    CheckSourceTaskState(status = status, items = items), onBack = {},
                    onCancel = { calls += "cancel" }, onHandleResults = { calls += "handle" },
                )
            }
        }
        val cancel = text(appCtx.getString(R.string.cancel))
        assertEquals(pair.content, cancel.ink())
        cancel.performClick()
        compose.runOnIdle { status = CheckSourceTaskStatus.COMPLETED }
        val handle = text(appCtx.getString(R.string.book_source_check_handle_results))
        assertEquals(pair.content, handle.ink())
        handle.performClick()
        compose.runOnIdle { assertEquals(listOf("cancel", "handle"), calls) }
    }

    @Test
    fun selectedVoiceAndCurrentTagCheckDifferentBackgrounds() {
        val row = object : TtsVoiceListEntry {
            override val key = "voice"
            override val name = "示例发音人"
            override val category = TtsVoiceCategory.YOUNG_MALE
            override val genderLabel = null
            override val languageLabels = emptyList<String>()
            override val style = null
            override val selected = true
        }
        var primary by mutableStateOf(night.colors.primary)
        compose.setContent {
            val theme = night.copy(colors = night.colors.copy(primary = primary))
            NgDrawerThemeProvider(theme, NgDrawerContentCardStyle.ADAPTIVE, false) {
                TtsCompactVoiceRow(row, last = true, drawer = true) {}
            }
        }
        val name = text(row.name)
        val current = text(appCtx.getString(R.string.tts_group_current))
        val tag = appCtx.getColor(R.color.ng_tts_language_container)
        assertEquals(primary, name.ink())
        assertTrue(ColorUtils.calculateContrast(current.ink(), tag) >= 4.5)
        compose.runOnIdle { primary = 0xFFF35628.toInt() }
        val card = ColorUtils.compositeColors(appCtx.getColor(R.color.ng_content_card_surface), night.colors.surface)
        assertTrue(ColorUtils.calculateContrast(name.ink(), card) >= 4.5)
        assertTrue(ColorUtils.calculateContrast(current.ink(), tag) >= 4.5)
    }
}
