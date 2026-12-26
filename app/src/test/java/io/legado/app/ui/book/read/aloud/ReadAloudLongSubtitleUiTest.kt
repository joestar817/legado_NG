package io.legado.app.ui.book.read.aloud

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.help.config.ListeningMotionConfig
import io.legado.app.help.config.ListeningMotionSettings
import io.legado.app.help.config.NgDrawerAppearanceConfig
import io.legado.app.help.config.ReadAloudPlayerBackground
import io.legado.app.help.config.ReadAloudPlayerDisplaySettings
import io.legado.app.ui.config.ngThemeSheetActionContainerColor
import io.legado.app.ui.design.components.compose.LocalNgDrawerContentCardAlpha
import io.legado.app.ui.design.components.compose.NgDrawerContentCardStyle
import io.legado.app.ui.design.components.compose.NgDrawerThemeProvider
import io.legado.app.ui.design.components.compose.ngDrawerAccentColor
import io.legado.app.ui.design.components.compose.ngDrawerPrimaryTextColor
import io.legado.app.ui.design.components.compose.resolveNgLiquidGlassStyle
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgDrawerPalette
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import com.google.gson.Gson
import com.google.gson.JsonObject

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w372dp-h826dp-xxhdpi", application = InterfaceFontTestApplication::class)
class ReadAloudLongSubtitleUiTest {
    @get:Rule val compose = createComposeRule()
    private val snapshot = NgThemeResolver.resolve(NgLegacyThemeInput(
        primaryColor = 0xFFFFF1E8.toInt(), accentColor = 0xFF008577.toInt(),
        backgroundColor = 0xFFFFF9F5.toInt(), bottomBackground = 0xFFFFF1E8.toInt(),
        errorColor = 0xFFB3261E.toInt(), isDark = false, isEInk = false,
    ))

    private fun realParagraph(): String {
        val file = System.getProperty("subtitleFixtures")?.let { File(it,"real-current-chapter.json") }
        if (file?.isFile == true) {
            val chapter = Gson().fromJson(file.readText().removePrefix("\uFEFF"), JsonObject::class.java)
            return chapter.getAsJsonArray("paragraphs").map { it.asString.trim() }.maxBy { it.length }
        }
        return "实际段落显示测试，不能截断。".repeat(20)
    }

    @Test fun bothDrawerStylesFollowTheCoverAndKeepReadableLabels() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val blue = SoftLightPalette.from(IntArray(100) { 0xFFB8D8F8.toInt() })
        val gold = SoftLightPalette.from(IntArray(100) {
            if (it < 20) 0xFFF7C748.toInt() else 0xFF171717.toInt()
        })
        for (liquid in listOf(false, true)) {
            val cool = ReadAloudPlayerTheme.controlDrawerSnapshot(context, blue, liquid)
            val warm = ReadAloudPlayerTheme.controlDrawerSnapshot(context, gold, liquid)
            assertTrue(Color(cool.colors.primary).blue > Color(cool.colors.primary).red)
            assertTrue(Color(warm.colors.primary).red > Color(warm.colors.primary).blue)
            assertNotEquals(cool.colors.background, warm.colors.background)
            for (theme in listOf(cool, warm)) {
                assertEquals(liquid, theme.isDark)
                val bg = Color(theme.colors.background).luminance()
                val fg = Color(theme.colors.onSurface).luminance()
                assertTrue((maxOf(bg, fg) + .05f) / (minOf(bg, fg) + .05f) >= 4.5f)
            }
        }
    }

    @Test fun nestedActionsUseTheCoverPaletteAndKeepTheBackArrowReadable() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val palette = SoftLightPalette.from(IntArray(100) { 0xFFB8D8F8.toInt() })
        compose.setContent {
            for (liquid in listOf(false, true)) {
                val theme = NgDrawerPalette.applyAdaptiveContentCardRoles(
                    ReadAloudPlayerTheme.controlDrawerSnapshot(context, palette, liquid),
                    NgDrawerAppearanceConfig.DEFAULT_PRIMARY_STRENGTH_PERCENT,
                )
                NgDrawerThemeProvider(theme, NgDrawerContentCardStyle.ADAPTIVE, hasThemeProfile = true) {
                    val alpha = if (liquid) .52f else 1f
                    CompositionLocalProvider(LocalNgDrawerContentCardAlpha provides alpha) {
                        val circle = ngThemeSheetActionContainerColor()
                        val arrow = ngDrawerPrimaryTextColor(Color.Gray)
                        assertEquals(alpha, circle.alpha, .01f)
                        assertEquals(Color(theme.colors.primary), ngDrawerAccentColor(Color.Magenta))
                        val sampled = if (liquid) Color(0xFF497099) else Color.White
                        val bg = circle.compositeOver(sampled).luminance()
                        val fg = arrow.luminance()
                        assertTrue((maxOf(bg, fg) + .05f) / (minOf(bg, fg) + .05f) >= 4.5f)
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun motionOnlyRevealsOneSeparateSettingsEntry() {
        var display by mutableStateOf(ReadAloudPlayerDisplaySettings())
        var motion by mutableStateOf(ListeningMotionSettings())
        var opened = 0
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                androidx.compose.foundation.layout.Column {
                    PlayerBackgroundChoice(
                        display = display,
                        motion = motion,
                        containerColor = Color.White,
                        onSelected = {
                            motion = motion.copy(enabled = it == ReadAloudPlayerBackground.MOTION)
                            if (!motion.enabled) display = display.copy(softLight = it == ReadAloudPlayerBackground.SOFT_LIGHT)
                        },
                        onOpenMotion = { opened++ },
                    )
                }
            }
        }
        compose.onNodeWithText("动效设置").assertDoesNotExist()
        for (label in listOf("封面填充", "柔光")) {
            val before = opened
            compose.onNodeWithText("动效").performClick()
            compose.onNodeWithText("动效").performClick()
            compose.runOnIdle { assertEquals(before, opened) }
            compose.onNodeWithText("动效强度").assertDoesNotExist()
            compose.onNodeWithText("动效设置").assertIsDisplayed().performClick()
            compose.runOnIdle { assertEquals(before + 1, opened) }
            compose.onNodeWithText(label).performClick()
            compose.onNodeWithText("动效设置").assertDoesNotExist()
        }
    }

    @Test fun motionPickerKeepsRgbToolsAndResetInsideTheDrawer() {
        var color by mutableIntStateOf(0xFF2680B5.toInt())
        var closed = false
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                ReadAloudMotionColorPicker(
                    color = color,
                    onBack = { closed = true },
                    onColorChanged = { color = it },
                )
            }
        }
        compose.onNodeWithText("不透明度").assertDoesNotExist()
        compose.onNodeWithContentDescription("添加常用颜色").assertIsDisplayed()
        for (mode in listOf("光谱", "滑块", "网格")) {
            compose.onNodeWithText(mode).assertIsDisplayed().performClick()
        }
        compose.runOnIdle { assertEquals(0xFF2680B5.toInt(), color) }
        compose.onNodeWithText("重置").performClick()
        compose.runOnIdle { assertEquals(ListeningMotionConfig.DEFAULT_CUSTOM_COLOR, color) }
        compose.onNodeWithContentDescription("返回").performClick()
        compose.runOnIdle { assertTrue(closed) }
    }

    @Test fun classicGlassShowsTheBackgroundWhileKeepingLightTextReadable() {
        val backdrop = Color(0xFF626971)
        for (panel in PlayerGlassPanel.entries) {
            val liquid = resolveNgLiquidGlassStyle(panel.style, panel.spec)
            for (style in listOf(panel.style, liquid)) {
                for (tint in listOf(style.containerTop, style.containerBottom)) {
                    val light = tint.compositeOver(Color.White)
                    val dark = tint.compositeOver(Color.Black)
                    assertTrue("Background obscured by $panel", light.red - dark.red >= .40f)
                    val contrast = (style.contentColor.luminance() + .05f) /
                        (tint.compositeOver(backdrop).luminance() + .05f)
                    assertTrue("Low text contrast on $panel", contrast >= 4.5f)
                }
            }
        }
    }

    @Test fun coverCardScrollsCompleteRealParagraphToEndAndBack() {
        val text = realParagraph()
        var cursor by mutableIntStateOf(0)
        var playing by mutableStateOf(false)
        lateinit var scope: CoroutineScope
        lateinit var scroll: ScrollState
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                scroll = rememberScrollState()
                scope = rememberCoroutineScope()
                Box(Modifier.size(220.dp, 100.dp)) {
                    FollowingSubtitleText(text, cursor, Color.Black,
                        TextStyle(fontSize = 17.sp, lineHeight = 25.sp, textAlign = TextAlign.Center),
                        scrollState = scroll, playing = playing)
                }
            }
        }
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue(action(results))
        }
        assertEquals(text, results.single().layoutInput.text.text)
        assertFalse(results.single().hasVisualOverflow)
        compose.runOnIdle { assertTrue(scroll.maxValue > 0 && scroll.value == 0); cursor = text.lastIndex }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(scroll.maxValue, scroll.value); scope.launch { scroll.scrollTo(0) } }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(0, scroll.value); playing = true }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(scroll.maxValue, scroll.value); cursor = 0 }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(0, scroll.value) }
    }

    @Test fun textPageRetainsRealParagraphAndAdvancesInsideTheSameLazyItem() {
        val text = realParagraph()
        val paragraph = ReadAloudParagraphUi(0..text.length,text)
        var cursor by mutableIntStateOf(0)
        var playing by mutableStateOf(false)
        lateinit var scope: CoroutineScope
        lateinit var list: LazyListState
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                list = rememberLazyListState()
                scope = rememberCoroutineScope()
                Box(Modifier.size(300.dp, 290.dp)) {
                    PlayerTextScene(
                        state = ReadAloudPlayerUiState(subtitle=text, subtitleOffset=cursor, isPlaying=playing,
                            paragraphs=listOf(paragraph), currentParagraphIndex=0,
                            displaySettings = ReadAloudPlayerDisplaySettings(showCover=false,showBookName=false)),
                        artwork=null, listState=list
                    )
                }
            }
        }
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue(action(results))
        }
        assertEquals(text, results.single().layoutInput.text.text)
        assertFalse(results.single().hasVisualOverflow)
        compose.runOnIdle { assertEquals(0,list.firstVisibleItemIndex); assertEquals(0,list.firstVisibleItemScrollOffset); cursor=text.lastIndex }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(0,list.firstVisibleItemIndex)
            assertTrue("tail must scroll inside the original paragraph",list.firstVisibleItemScrollOffset>0)
            scope.launch { list.scrollToItem(0, 0) }
        }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(0,list.firstVisibleItemScrollOffset); playing=true }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(list.firstVisibleItemScrollOffset>0); cursor=0 }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(0,list.firstVisibleItemScrollOffset) }
    }

    @Test fun immersiveToolsReplaceCaptionsWithoutMovingPlaybackOrLosingTheParagraph() {
        val text = realParagraph()
        val actions = mutableListOf<ReadAloudPlayerAction>()
        val state = ReadAloudPlayerUiState(
            bookName = "测试书名",
            chapterTitle = "第一章",
            subtitle = text,
            displaySettings = ReadAloudPlayerDisplaySettings(immersive = true),
        )
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                ImmersivePlayer(state, compact = false, toolbarTop = 27.dp, bottomPadding = 43.dp) {
                    actions.add(it)
                }
            }
        }
        val original = compose.onNodeWithContentDescription("播放").fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText(text).assertIsDisplayed()
        compose.onNodeWithText("更多").assertDoesNotExist()
        compose.onRoot().performTouchInput { click(Offset(center.x, height * .3f)) }
        compose.onNodeWithText("更多").assertIsDisplayed().performClick()
        compose.onNodeWithText("测试书名").assertIsDisplayed()
        compose.onNodeWithText(text).assertDoesNotExist()
        compose.onNodeWithText("声音").performClick()
        compose.onNodeWithText("目录").performClick()
        assertEquals(original, compose.onNodeWithContentDescription("播放").fetchSemanticsNode().boundsInRoot)
        compose.onRoot().performTouchInput { click(Offset(center.x, height * .3f)) }
        compose.onNodeWithText(text).assertIsDisplayed()
        compose.onNodeWithText("更多").assertDoesNotExist()
        assertEquals(listOf(ReadAloudPlayerAction.More, ReadAloudPlayerAction.Mode, ReadAloudPlayerAction.Catalog), actions)
    }

    @Test fun hidingImmersiveSubtitlesOnlyHidesTheCaptionAndChapter() {
        val display = ReadAloudPlayerDisplaySettings(immersive = true, immersiveSubtitle = false)
        val state = ReadAloudPlayerUiState(
            bookName = "测试书名", subtitle = "测试字幕", chapterTitle = "测试章节", displaySettings = display,
        )
        val actions = mutableListOf<ReadAloudPlayerAction>()
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                Box(Modifier.size(320.dp, 640.dp)) {
                    ImmersivePlayer(state, compact = true, toolbarTop = 27.dp, bottomPadding = 24.dp) {
                        actions.add(it)
                    }
                }
            }
        }
        assertFalse(display.activeSubtitle)
        assertTrue(display.copy(immersive = false).activeSubtitle)
        listOf("测试书名", "测试字幕", "测试章节", "更多", "模式", "配音").forEach {
            compose.onNodeWithText(it).assertDoesNotExist()
        }
        compose.onNodeWithText("声音").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放").performClick()
        compose.onRoot().performTouchInput { click(Offset(center.x, height * .3f)) }
        compose.onNodeWithText("测试章节").assertIsDisplayed()
        compose.onNodeWithText("更多").performClick()
        assertEquals(listOf(ReadAloudPlayerAction.TogglePlay, ReadAloudPlayerAction.More), actions)
    }
}
