package io.legado.app.ui.book.read.aloud

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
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
import io.legado.app.help.config.ReadAloudDialogueSettings
import io.legado.app.help.config.ReadAloudPlayerBackground
import io.legado.app.help.config.ReadAloudPlayerDisplaySettings
import io.legado.app.help.tts.ReadAloudCursor
import io.legado.app.ui.config.ngThemeSheetActionContainerColor
import io.legado.app.ui.design.components.compose.LocalNgDrawerContentCardAlpha
import io.legado.app.ui.design.components.compose.LocalNgListeningDrawerGlass
import io.legado.app.ui.design.components.compose.NgListeningDrawerGlass
import io.legado.app.ui.design.components.compose.resolveNgDrawerGlassStyle
import io.legado.app.ui.book.read.catalogCardColor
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
        for (dark in listOf(false, true)) for (liquid in listOf(false, true)) {
            val app = snapshot.copy(isDark = dark)
            val cool = ReadAloudPlayerTheme.controlDrawerSnapshot(context, blue, liquid, app)
            val warm = ReadAloudPlayerTheme.controlDrawerSnapshot(context, gold, liquid, app)
            assertTrue(Color(cool.colors.primary).blue > Color(cool.colors.primary).red)
            assertTrue(Color(warm.colors.primary).red > Color(warm.colors.primary).blue)
            assertNotEquals(cool.colors.background, warm.colors.background)
            for (theme in listOf(cool, warm)) {
                assertEquals(liquid && dark, theme.isDark)
                val bg = Color(theme.colors.background).luminance()
                val fg = Color(theme.colors.onSurface).luminance()
                assertTrue((maxOf(bg, fg) + .05f) / (minOf(bg, fg) + .05f) >= 4.5f)
            }
        }
    }

    @Test fun listeningGlassKeepsHeadingsAndSliderLabelsReadableOverBrightAndDarkArtwork() {
        for (dark in listOf(false, true)) {
            for (seed in listOf(0xFFA5C1EC, 0xFFFFCA71, 0xFF78D8C0, 0xFFCE93D8)) {
                val theme = NgListeningDrawerGlass.snapshot(snapshot.copy(isDark = dark), seed.toInt())
                val base = resolveNgDrawerGlassStyle(
                    theme, NgDrawerAppearanceConfig.DEFAULT_TRANSPARENCY_PERCENT,
                    NgDrawerAppearanceConfig.DEFAULT_PRIMARY_STRENGTH_PERCENT,
                )
                val style = resolveNgLiquidGlassStyle(
                    NgListeningDrawerGlass.style(theme, base), NgListeningDrawerGlass.spec(dark),
                )
                for (tint in listOf(style.containerTop, style.containerBottom)) {
                    assertTrue(tint.alpha in 0.68f..0.85f)
                    for (back in listOf(Color.White, Color.Black, Color(0xFF233249), Color(0xFFA9C4E8))) {
                        val glass = tint.compositeOver(back)
                        val card = Color(theme.colors.cardContainer)
                            .copy(alpha = NgListeningDrawerGlass.cardAlpha(dark)).compositeOver(glass)
                        for (bg in listOf(glass, card)) {
                            for (ink in listOf(theme.colors.primary, theme.colors.onSurface, theme.colors.onSurfaceVariant)) {
                                val a = bg.luminance()
                                val b = Color(ink).luminance()
                                assertTrue((maxOf(a, b) + .05f) / (minOf(a, b) + .05f) >= 4.5f)
                            }
                        }
                    }
                }
            }
        }
        val ink = snapshot.copy(isEInk = true)
        assertSame(ink, NgListeningDrawerGlass.snapshot(ink, 0xFFA5C1EC.toInt()))
    }

    @Test fun nestedActionsUseTheCoverPaletteAndKeepTheBackArrowReadable() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val palette = SoftLightPalette.from(IntArray(100) { 0xFFB8D8F8.toInt() })
        compose.setContent {
            for (dark in listOf(false, true)) for (liquid in listOf(false, true)) {
                val base = ReadAloudPlayerTheme.controlDrawerSnapshot(context, palette, liquid, snapshot.copy(isDark = dark))
                val theme = if (liquid) base else NgDrawerPalette.applyAdaptiveContentCardRoles(
                    base, NgDrawerAppearanceConfig.DEFAULT_PRIMARY_STRENGTH_PERCENT,
                )
                NgDrawerThemeProvider(theme, NgDrawerContentCardStyle.ADAPTIVE, hasThemeProfile = true) {
                    val alpha = if (liquid) NgListeningDrawerGlass.cardAlpha(dark) else 1f
                    CompositionLocalProvider(
                        LocalNgDrawerContentCardAlpha provides alpha,
                        LocalNgListeningDrawerGlass provides liquid,
                    ) {
                        assertEquals(alpha, catalogCardColor().alpha, .01f)
                        val circle = ngThemeSheetActionContainerColor()
                        val arrow = ngDrawerPrimaryTextColor(Color.Gray)
                        assertEquals(alpha, circle.alpha, .01f)
                        assertEquals(Color(theme.colors.primary), ngDrawerAccentColor(Color.Magenta))
                        val sampled = Color(theme.colors.drawerContainer).copy(alpha = 1f)
                        val bg = circle.compositeOver(sampled).luminance()
                        val fg = arrow.luminance()
                        assertTrue((maxOf(bg, fg) + .05f) / (minOf(bg, fg) + .05f) >= 4.5f)
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun drawerBackgroundAndSubtitleStyleUseIndependentInlineChoices() {
        var background by mutableIntStateOf(1)
        var subtitle by mutableIntStateOf(0)
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                androidx.compose.foundation.layout.Column(Modifier.size(340.dp, 120.dp).background(Color.LightGray)) {
                    PlayerDisplayChoiceRow("抽屉背景", listOf("动态取色", "液态玻璃"), background, Color.White) { background = it }
                    PlayerDisplayChoiceRow("字幕样式", listOf("卡片", "简洁"), subtitle, Color.White) { subtitle = it }
                }
            }
        }
        val tint = compose.onNodeWithText("动态取色")
        val glass = compose.onNodeWithText("液态玻璃")
        val card = compose.onNodeWithText("卡片")
        val simple = compose.onNodeWithText("简洁")
        glass.assertIsDisplayed().assertIsSelected()
        card.assertIsDisplayed().assertIsSelected()
        // 取未选中项顶部中点，避开圆角和文字，确认两行都保留传入的底色。
        for (choice in listOf(tint, simple)) {
            val pixels = choice.captureToImage().toPixelMap()
            assertEquals(Color.White, pixels[pixels.width / 2, 1])
        }
        assertEquals(tint.getUnclippedBoundsInRoot().left, card.getUnclippedBoundsInRoot().left)
        assertEquals(glass.getUnclippedBoundsInRoot().right, simple.getUnclippedBoundsInRoot().right)
        tint.assertIsDisplayed().performClick().assertIsSelected()
        card.assertIsSelected()
        simple.performClick().assertIsSelected()
        tint.assertIsSelected()
        glass.performClick().assertIsSelected()
        simple.assertIsSelected()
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
                            displaySettings = ReadAloudPlayerDisplaySettings(showCover=false,showBookName=false,showSubtitle=false)),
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

    @Test fun classicControlsFoldTogetherWithoutMovingTheSimpleSubtitle() {
        val text = realParagraph()
        val actions = mutableListOf<ReadAloudPlayerAction>()
        val state = ReadAloudPlayerUiState(
            bookName = "测试书名",
            chapterTitle = "第一章",
            subtitle = text,
            displaySettings = ReadAloudPlayerDisplaySettings(
                showCover = false, simpleSubtitle = true, autoHideControls = true,
            ),
        )
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                PlayerContent(state, artwork = null, twoPane = false, compact = false, toolbarTop = 27.dp, bottomPadding = 43.dp) {
                    actions.add(it)
                }
            }
        }
        val original = compose.onNodeWithText(text).assertIsDisplayed().getUnclippedBoundsInRoot()
        compose.onNodeWithText("更多").assertDoesNotExist()
        compose.onNodeWithContentDescription("播放").assertDoesNotExist()
        compose.onNodeWithContentDescription("配乐").assertDoesNotExist()
        compose.onNodeWithContentDescription("展开播放控件").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("展开播放控件").assertDoesNotExist()
        compose.onNodeWithContentDescription("播放").assertIsDisplayed()
        compose.onNodeWithContentDescription("配乐").assertIsDisplayed()
        compose.onNodeWithText("更多").assertIsDisplayed().performClick()
        compose.onNodeWithText("测试书名").assertIsDisplayed()
        assertEquals(original, compose.onNodeWithText(text).assertIsDisplayed().getUnclippedBoundsInRoot())
        compose.onNodeWithText("声音").performClick()
        compose.onNodeWithText("目录").performClick()
        compose.onRoot().performTouchInput { click(Offset(center.x, height * .3f)) }
        compose.onNodeWithContentDescription("展开播放控件").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放").assertDoesNotExist()
        compose.onNodeWithText("测试书名").assertIsDisplayed()
        assertEquals(original, compose.onNodeWithText(text).assertIsDisplayed().getUnclippedBoundsInRoot())
        compose.onNodeWithText("更多").assertDoesNotExist()
        assertEquals(listOf(ReadAloudPlayerAction.More, ReadAloudPlayerAction.Mode, ReadAloudPlayerAction.Catalog), actions)
    }

    @Test fun changingChapterWhileDraggingCancelsTheOldSeekEvenWithTheSameParagraphCount() {
        var chapter by mutableIntStateOf(1)
        var previews = 0
        var submitted = 0
        var cancelled = 0
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                ReadAloudProgressSlider(
                    0, 0, 12, true,
                    onValueChange = { previews++ },
                    onValueChangeFinished = { submitted++ },
                    modifier = Modifier.testTag("seek"),
                    style = ListeningSliderStyle.CLASSIC, chapterIndex = chapter,
                    onValueChangeCancelled = { cancelled++ },
                )
            }
        }
        val slider = compose.onNodeWithTag("seek")
        slider.performTouchInput { down(center) }
        compose.runOnIdle {
            assertTrue(previews > 0)
            chapter++
        }
        compose.waitForIdle()
        slider.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(1, cancelled)
            assertEquals(0, submitted)
        }
        slider.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, submitted) }
    }

    @Test fun dialoguePaintEndIncludesOnlyThePunctuationAttachedToTheSpokenWord() {
        assertEquals(0, dialoguePaintEnd("……好", 0))
        assertEquals(1, dialoguePaintEnd("好", 1))
        assertEquals(2, dialoguePaintEnd("好。", 1))
        assertEquals(4, dialoguePaintEnd("好！？\u201d\u201c下一句。", 1))
        assertEquals(4, dialoguePaintEnd("是吗？\"", 2))
        assertEquals(4, dialoguePaintEnd("等等……再说", 2))
        assertEquals(2, dialoguePaintEnd("好，继续", 1))
        assertEquals(1, dialoguePaintEnd("下一句。", 1))
        assertEquals(3, dialoguePaintEnd("𠀀。下一句", 2))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun activeLineKeepsFullBrightnessBetweenReadAndUnreadLines() {
        // 同段自然折行，确保三次裁剪绘制使用同一个段落画笔。重复同一字方便比较笔画亮度。
        val text = "朗".repeat(28)
        var end by mutableIntStateOf(3)
        lateinit var layout: TextLayoutResult
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                DialogueText(
                    text = text, style = TextStyle(fontSize = 22.sp, lineHeight = 34.sp),
                    modifier = Modifier.size(160.dp, 260.dp).background(Color.Black),
                    current = true, advancing = false, reveal = false, end = end, seek = 0, alpha = 1f,
                ) { result, _ -> layout = result }
            }
        }
        compose.runOnIdle {
            assertTrue(layout.lineCount >= 3)
            end = layout.getLineStart(1) + 3
        }
        val image = compose.onNodeWithContentDescription(text).captureToImage().toPixelMap()
        fun blue(row: Int, column: Int): Float {
            val box = layout.getBoundingBox(layout.getLineStart(row) + column)
            var value = 0f
            for (y in box.top.toInt() until box.bottom.toInt()) {
                for (x in box.left.toInt() until box.right.toInt()) {
                    value = maxOf(value, image[x, y].blue)
                }
            }
            return value
        }
        assertTrue(blue(0, 0) > .9f)
        assertEquals(blue(0, 0), blue(1, 0), .05f)
        assertTrue(blue(1, 2) > .9f)
        assertEquals(.65f, blue(1, 4), .05f)
        assertEquals(blue(2, 0), blue(1, 4), .05f)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun dialogueProgressKeepsTheReadPrefixAcrossLinesAndPause() {
        val text = "甲乙丙丁。\n戊己庚辛"
        var end by mutableIntStateOf(2)
        var playing by mutableStateOf(true)
        var current by mutableStateOf(true)
        var reveal by mutableStateOf(false)
        var seek by mutableIntStateOf(0)
        var row = -1
        lateinit var layout: TextLayoutResult
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                DialogueText(
                    text = text, style = TextStyle(fontSize = 24.sp, lineHeight = 36.sp),
                    modifier = Modifier.background(Color.Black),
                    current = current, advancing = playing, reveal = reveal,
                    end = end, seek = seek, alpha = if (current) 1f else .73f,
                ) { result, index ->
                    layout = result
                    row = index
                }
            }
        }
        fun label() = if (current && reveal) text.take(dialoguePaintEnd(text, end)) else text
        fun pixels() = compose.onNodeWithContentDescription(label()).captureToImage().toPixelMap()
        fun brightest(image: androidx.compose.ui.graphics.PixelMap, offset: Int): Color {
            val box = layout.getBoundingBox(offset)
            var best = Color.Black
            for (y in box.top.toInt() until box.bottom.toInt().coerceAtMost(image.height)) {
                for (x in box.left.toInt() until box.right.toInt().coerceAtMost(image.width)) {
                    if (image[x, y].blue > best.blue) best = image[x, y]
                }
            }
            return best
        }
        val initial = pixels()
        assertEquals(0, row)
        assertTrue(brightest(initial, 0).let { it.blue - it.red > .3f })
        assertTrue(brightest(initial, 1).let { it.red > .7f && it.blue > .85f })
        assertTrue(brightest(initial, 2).blue < .76f)
        // 游标只到“丁”。句号跟随变蓝，下一句保持隐藏。
        compose.runOnIdle { end = 4; reveal = true }
        val sentence = pixels()
        assertTrue(brightest(sentence, 3).let { it.blue - it.red > .3f })
        assertTrue(brightest(sentence, 4).let { it.blue - it.red > .3f })
        assertEquals(Color.Black, brightest(sentence, 6))
        compose.runOnIdle { end = 7; reveal = false }
        val next = pixels()
        assertEquals(1, row)
        assertTrue(brightest(next, 3).let { it.blue - it.red > .3f })
        assertTrue(brightest(next, 6).red > .7f)
        compose.runOnIdle { playing = false }
        val paused = pixels()
        assertEquals(brightest(next, 0), brightest(paused, 0))
        assertEquals(brightest(next, 6), brightest(paused, 6))
        compose.runOnIdle { reveal = true }
        val limited = pixels()
        assertEquals(initial.height, limited.height)
        assertEquals(initial.width, limited.width)
        assertEquals(Color.Black, brightest(limited, 8))
        compose.runOnIdle { playing = true; end = text.length }
        val finished = pixels()
        assertTrue(brightest(finished, text.lastIndex).let { it.blue - it.red > .3f })
        compose.runOnIdle { playing = false }
        assertEquals(brightest(finished, text.lastIndex), brightest(pixels(), text.lastIndex))
        compose.runOnIdle { seek++; end = 1 }
        val rewound = pixels()
        assertEquals(0, row)
        assertEquals(Color.Black, brightest(rewound, 6))
        compose.runOnIdle { current = false }
        val previous = pixels()
        assertTrue(brightest(previous, 0).let { it.blue - it.red < .1f && it.blue < .8f })
    }

    @Test fun dialogueUsesTheWholeRowBeforeWrappingAndStaysInPlaceWhenControlsOpen() {
        val text = "听你口音，是夏州本地人？"
        val speaker = DialogueSpeaker("lead", "陆行舟", null, "unknown")
        val line = DialogueLine(0, 0, 0, text, speaker, false)
        val chapter = DialogueChapter(listOf(line), speaker.key)
        val state = ReadAloudPlayerUiState(
            page = ReadAloudPlayerPage.DIALOGUE,
            dialogueChapter = chapter,
            displaySettings = ReadAloudPlayerDisplaySettings(
                dialogue = ReadAloudDialogueSettings(), autoHideControls = true,
            ),
        )
        val actions = mutableListOf<ReadAloudPlayerAction>()
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                PlayerContent(state, artwork = null, twoPane = false, compact = false, toolbarTop = 27.dp, bottomPadding = 43.dp) {
                    actions.add(it)
                }
            }
        }
        val bubble = compose.onNodeWithContentDescription(text)
        val original = bubble.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("a short question should fit on one line", original.bottom - original.top < 50.dp)
        assertTrue("bubble should use horizontal room", original.right - original.left > 195.dp)
        val expand = compose.onNodeWithContentDescription("展开播放控件")
        expand.performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithText("声音").assertDoesNotExist()
        expand.performClick()
        compose.onNodeWithText("更多").assertIsDisplayed()
        compose.onNodeWithText("声音").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放").assertIsDisplayed()
        assertEquals(original, bubble.getUnclippedBoundsInRoot())
        bubble.performClick()
        assertEquals(listOf(ReadAloudPlayerAction.TogglePlay, ReadAloudPlayerAction.PlayLine(chapter, line)), actions)
    }

    @Test fun longDialogueAlignsToOppositeAvatarWhileShortLinesHugTheirText() {
        val left = DialogueSpeaker("left", "小宁", null, "unknown")
        val right = DialogueSpeaker("right", "陈升", null, "unknown")
        val lines = listOf(
            DialogueLine(0, 0, 0, "等过了这座桥，能不能让司机在前面的灯塔旁边停一会儿？", left, false),
            DialogueLine(100, 100, 1, "当然可以，我们正好可以沿着江边走一段，再去找那封信。", right, false),
            DialogueLine(200, 200, 2, "好。", left, false),
            DialogueLine(300, 300, 3, "走吧。", right, false),
        )
        val chapter = DialogueChapter(lines, right.key)
        var avatarSize by mutableIntStateOf(40)
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                val state = ReadAloudPlayerUiState(
                    page = ReadAloudPlayerPage.DIALOGUE,
                    dialogueChapter = chapter, subtitleCursor = ReadAloudCursor(100, 101),
                    displaySettings = ReadAloudPlayerDisplaySettings(
                        dialogue = ReadAloudDialogueSettings(avatarSize = avatarSize), autoHideControls = true,
                    ),
                )
                PlayerContent(state, artwork = null, twoPane = false, compact = false, toolbarTop = 27.dp, bottomPadding = 43.dp) {}
            }
        }
        fun bounds(index: Int) = compose.onNodeWithContentDescription(lines[index].text)
            .assertIsDisplayed().getUnclippedBoundsInRoot()
        for (size in listOf(40, 32, 52)) {
            compose.runOnIdle { avatarSize = size }
            val screen = compose.onRoot().getUnclippedBoundsInRoot()
            val longLeft = bounds(0)
            val longRight = bounds(1)
            val shortLeft = bounds(2)
            val shortRight = bounds(3)
            // 两边均为页面边距 21dp 加头像框内缩 2dp。
            assertEquals(23f, (screen.right - longLeft.right).value, .5f)
            assertEquals(23f, (longRight.left - screen.left).value, .5f)
            assertEquals(longLeft.left, shortLeft.left)
            assertEquals(longRight.right, shortRight.right)
            assertTrue(shortLeft.right - shortLeft.left < 100.dp)
            assertTrue(shortRight.right - shortRight.left < 100.dp)
        }
    }

    @Test fun coverCanShowJustTheBackgroundWithOneFloatingButton() {
        val display = ReadAloudPlayerDisplaySettings(
            autoHideControls = true, showCover = false, showBookName = false, showSubtitle = false,
        )
        val state = ReadAloudPlayerUiState(
            bookName = "测试书名", subtitle = "测试字幕", chapterTitle = "测试章节", displaySettings = display,
        )
        val actions = mutableListOf<ReadAloudPlayerAction>()
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                Box(Modifier.size(320.dp, 640.dp)) {
                    PlayerContent(state, artwork = null, twoPane = false, compact = true, toolbarTop = 27.dp, bottomPadding = 24.dp) {
                        actions.add(it)
                    }
                }
            }
        }
        listOf("测试书名", "测试字幕", "测试章节", "更多", "模式", "配音").forEach {
            compose.onNodeWithText(it).assertDoesNotExist()
        }
        compose.onNodeWithContentDescription("展开播放控件").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithText("声音").assertDoesNotExist()
        compose.onRoot().performTouchInput { click(Offset(center.x, height * .3f)) }
        compose.onNodeWithText("声音").assertIsDisplayed()
        compose.onNodeWithText("测试字幕").assertDoesNotExist()
        compose.onNodeWithText("测试章节").assertDoesNotExist()
        compose.onNodeWithText("更多").performClick()
        assertEquals(listOf(ReadAloudPlayerAction.TogglePlay, ReadAloudPlayerAction.More), actions)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun playerPageIndicatorsKeepSevenDpBetweenMarks() {
        var pages by mutableStateOf(ReadAloudPlayerPage.entries.toList())
        var selected by mutableStateOf(ReadAloudPlayerPage.COVER)
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                Box(Modifier.size(340.dp, 48.dp).background(Color.Black)) {
                    PlayerTopBar(selected, 0.dp, pages, { selected = pages[it] }) {}
                }
            }
        }
        fun checkGaps(vararg labels: String) {
            val padding = labels.map { label ->
                val node = compose.onNodeWithContentDescription(label)
                val bounds = node.getUnclippedBoundsInRoot()
                assertEquals(48f, (bounds.bottom - bounds.top).value, .5f)
                val pixels = node.captureToImage().toPixelMap()
                val ink = (0 until pixels.width).filter { pixels[it, pixels.height / 2].blue > .12f }
                val dp = 48f / pixels.height
                ink.first() * dp to (pixels.width - ink.last() - 1) * dp
            }
            padding.zipWithNext { left, right -> assertEquals(7f, left.second + right.first, 1f) }
        }
        checkGaps("对白", "封面", "正文")
        compose.onNodeWithContentDescription("正文").performClick()
        checkGaps("对白", "封面", "正文")
        compose.runOnIdle { pages = pages.drop(1) }
        checkGaps("封面", "正文")
    }

    @Test fun swipesAndTabsChangeOnlyContentAndFollowTheVoiceMode() {
        var state by mutableStateOf(
            ReadAloudPlayerUiState(
                bookName = "测试书名",
                paragraphs = listOf(ReadAloudParagraphUi(0..3, "正文段落")),
                displaySettings = ReadAloudPlayerDisplaySettings(
                    showCover = false, showSubtitle = false, dialogue = ReadAloudDialogueSettings(),
                ),
            )
        )
        val otherActions = mutableListOf<ReadAloudPlayerAction>()
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                PlayerContent(state, null, false, false, 27.dp, 43.dp) { action ->
                    if (action is ReadAloudPlayerAction.SelectPage) state = state.copy(page = action.page)
                    else otherActions += action
                }
            }
        }
        compose.onNodeWithContentDescription("封面").assertIsSelected()
        compose.onRoot().performTouchInput { swipeRight() }
        compose.onNodeWithContentDescription("对白").assertIsSelected()
        compose.runOnIdle {
            val single = state.displaySettings.copy(dialogue = null)
            state = state.copy(displaySettings = single, page = single.resolvePage(state.page))
        }
        compose.onNodeWithContentDescription("对白").assertDoesNotExist()
        compose.onNodeWithContentDescription("封面").assertIsSelected()
        compose.onNodeWithContentDescription("正文").performClick()
        compose.onNodeWithText("正文段落").assertIsDisplayed()
        compose.runOnIdle {
            val multi = state.displaySettings.copy(dialogue = ReadAloudDialogueSettings())
            state = state.copy(displaySettings = multi, page = multi.resolvePage(state.page))
        }
        compose.onNodeWithContentDescription("正文").assertIsSelected()
        compose.runOnIdle {
            val fixed = state.displaySettings.copy(showPageIndicator = false)
            state = state.copy(displaySettings = fixed, page = fixed.resolvePage(state.page))
        }
        compose.onRoot().performTouchInput { swipeLeft() }
        compose.onNodeWithContentDescription("正文").assertDoesNotExist()
        compose.onNodeWithText("正文段落").assertDoesNotExist()
        compose.onNodeWithText("测试书名").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(ReadAloudPlayerPage.COVER, state.page)
            assertTrue(otherActions.isEmpty())
        }
    }

    @Test fun hidingIndicatorsWhileSwitchingPagesDiscardsThePreviousPager() {
        var state by mutableStateOf(
            ReadAloudPlayerUiState(
                bookName = "分页测试",
                displaySettings = ReadAloudPlayerDisplaySettings(showCover = false, showSubtitle = false),
            )
        )
        val actions = mutableListOf<ReadAloudPlayerAction>()
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                PlayerContent(state, null, false, false, 27.dp, 43.dp) { action ->
                    if (action is ReadAloudPlayerAction.SelectPage) state = state.copy(page = action.page)
                    else actions += action
                }
            }
        }
        for (dialogue in listOf(null, ReadAloudDialogueSettings())) {
            compose.runOnIdle {
                state = state.copy(displaySettings = state.displaySettings.copy(
                    showPageIndicator = true, dialogue = dialogue,
                ))
            }
            compose.onNodeWithContentDescription("封面").assertIsSelected()
            compose.mainClock.autoAdvance = false
            try {
                compose.onNodeWithContentDescription("正文").performClick()
                compose.mainClock.advanceTimeBy(64L)
                compose.runOnUiThread {
                    val fixed = state.displaySettings.copy(showPageIndicator = false)
                    state = state.copy(displaySettings = fixed, page = fixed.resolvePage(state.page))
                }
                compose.mainClock.advanceTimeByFrame()
            } finally {
                compose.mainClock.autoAdvance = true
            }
            compose.onNodeWithContentDescription("正文").assertDoesNotExist()
            compose.onNodeWithContentDescription("对白").assertDoesNotExist()
            compose.onNodeWithText("分页测试").assertIsDisplayed()
            compose.runOnIdle {
                assertEquals(ReadAloudPlayerPage.COVER, state.page)
                assertTrue(actions.isEmpty())
            }
        }
    }

    @Test fun shortCaptionShrinksTheCardWithoutMovingTheBook() {
        var line by mutableStateOf("好。")
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                PlayerContent(
                    ReadAloudPlayerUiState(bookName = "山河稷", coverPath = "test-cover", chapterTitle = "第一章", subtitle = line),
                    null, false, false, 27.dp, 43.dp,
                ) {}
            }
        }
        fun title() = compose.onNodeWithText("山河稷").getUnclippedBoundsInRoot()
        fun chapter() = compose.onNodeWithText("第一章").getUnclippedBoundsInRoot()
        val initialTitle = title()
        val initialChapter = chapter()
        compose.runOnIdle { line = "他抬起头，看着窗外那条通向山脚的小路。".repeat(5) }
        assertEquals(initialTitle, title())
        assertTrue(chapter().top < initialChapter.top)
    }
}
