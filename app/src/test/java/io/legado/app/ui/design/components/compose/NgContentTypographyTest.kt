package io.legado.app.ui.design.components.compose

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.data.entities.BookGroup
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.help.bgm.BgmPlaybackStatus
import io.legado.app.help.bgm.BgmPreviewController
import io.legado.app.help.bgm.BgmPreviewProgress
import io.legado.app.help.bgm.MusicPlatform
import io.legado.app.help.bgm.MusicTrack
import io.legado.app.help.config.BookshelfFloatingDockSearchPosition
import io.legado.app.model.CheckSourceTaskState
import io.legado.app.model.CheckSourceTaskStatus
import io.legado.app.ui.book.bgm.BgmPreviewControls
import io.legado.app.ui.book.searchContent.SearchChapterBubble
import io.legado.app.ui.book.source.manage.BookSourceCheckScreen
import io.legado.app.ui.book.source.manage.BookSourceManageAction
import io.legado.app.ui.book.source.manage.BookSourceManageScreen
import io.legado.app.ui.book.source.manage.BookSourceNameAndTags
import io.legado.app.ui.book.source.manage.BookSourceSort
import io.legado.app.ui.book.source.manage.BookSourceViewMode
import io.legado.app.ui.book.source.manage.rememberBookSourceNameWidths
import io.legado.app.ui.config.AiChatSearchStatus
import io.legado.app.ui.design.components.NgManagementListCardVariant
import io.legado.app.ui.design.components.NgStatusTagSpec
import io.legado.app.ui.design.components.NgStatusTagStyle
import io.legado.app.ui.design.components.NgStatusTagVariant
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import io.legado.app.ui.main.bookshelf.BookshelfDockGroup
import io.legado.app.ui.main.bookshelf.BookshelfFloatingDock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w375dp-h812dp-xhdpi", application = InterfaceFontTestApplication::class)
class NgContentTypographyTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var scale by mutableStateOf(1f)
    private val snapshot = NgThemeResolver.resolve(
        NgLegacyThemeInput(
            primaryColor = 0xFFFFF1E8.toInt(),
            accentColor = 0xFF007D69.toInt(),
            backgroundColor = 0xFFFFF9F5.toInt(),
            bottomBackground = 0xFFFFF1E8.toInt(),
            errorColor = 0xFFB3261E.toInt(),
            isDark = false,
            isEInk = false,
        )
    )

    private fun mount(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, scale)) {
                NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                    content()
                }
            }
        }
    }

    private fun label(text: String) = compose.onNodeWithText(text, useUnmergedTree = true)

    private fun assertLine(
        text: String,
        size: Int,
        height: Int,
        weight: FontWeight = FontWeight.Normal,
    ): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        label(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val result = results.single()
        val style = result.layoutInput.style
        assertEquals(text, weight, style.fontWeight)
        assertEquals(text, size.sp, style.fontSize)
        assertEquals(text, height.sp, style.lineHeight)
        assertEquals(text, 1, result.lineCount)
        assertTrue(text, result.size.width > 0)
        assertTrue(text, result.size.height + 0.5f >= result.getLineBottom(0))
        return result
    }

    @Test
    fun managementVariantsShareNameWeightButKeepDensityAndExplicitOverrides() {
        mount {
            CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(fontWeight = FontWeight.Medium)) {
                Column {
                    NgManagementListCard("普通名称", summary = "一般说明", leading = {})
                    NgManagementListCard("模型服务", variant = NgManagementListCardVariant.PROVIDER_TWO_ROW, leading = {})
                    NgManagementListCard("技能", variant = NgManagementListCardVariant.MULTILINE_SUMMARY, leading = {})
                    NgManagementListCard("矩阵", variant = NgManagementListCardVariant.COMPACT_GRID, leading = {})
                    NgManagementListCard("本地字体", size = NgManagementListCardSize.COMPACT_SINGLE_LINE, leading = {})
                    NgManagementListCard("自定义", titleFontWeight = FontWeight.Medium, leading = {})
                }
            }
        }
        listOf("普通名称", "模型服务", "技能", "本地字体").forEach { assertLine(it, 16, 19) }
        assertLine("矩阵", 11, 14)
        assertLine("一般说明", 13, 16)
        assertLine("自定义", 16, 19, FontWeight.Medium)
    }

    @Test
    fun rolesKeepTheHostFontAndSpacingAndSeparateChapterNamesFromListHeaders() {
        mount {
            val host = LocalTextStyle.current.copy(
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp,
                fontWeight = FontWeight.Medium,
            )
            CompositionLocalProvider(LocalTextStyle provides host) {
                Column {
                    Text("第一章 ABC", style = NgContentTypography.chapterName)
                    Text("模型选择", style = NgContentTypography.longListHeader)
                    Text("资源", style = NgContentTypography.compactCardName)
                    Text("说明", style = NgContentTypography.smallSummary)
                }
            }
        }
        val style = assertLine("第一章 ABC", 17, 21).layoutInput.style
        assertEquals(FontFamily.Monospace, style.fontFamily)
        assertEquals(1.sp, style.letterSpacing)
        assertLine("模型选择", 17, 21, FontWeight.Medium)
        assertLine("资源", 15, 20)
        assertLine("说明", 11, 14)
    }

    @Test
    fun sourceCheckUsesToolbarTypographyAndRegularStatusTitles() {
        var status by mutableStateOf(CheckSourceTaskStatus.RUNNING)
        mount {
            BookSourceCheckScreen(
                state = CheckSourceTaskState(status = status),
                onBack = {},
                onCancel = {},
                onHandleResults = {},
            )
        }
        val title = compose.activity.getString(R.string.book_source_check_task_title)
        assertFalse(assertLine(title, 17, 21, FontWeight.Medium).isLineEllipsized(0))
        for ((state, text) in listOf(
            CheckSourceTaskStatus.RUNNING to R.string.book_source_check_running,
            CheckSourceTaskStatus.COMPLETED to R.string.book_source_check_completed,
            CheckSourceTaskStatus.CANCELLED to R.string.book_source_check_cancelled,
        )) {
            compose.runOnIdle { status = state }
            assertLine(compose.activity.getString(text), 21, 26)
        }
    }

    @Test
    fun singleLineTagsAndGroupRowsGrowWithoutClippingTheLastLine() {
        mount {
            Column {
                NgReorderableSwitchRow(
                    title = "分组样例",
                    summary = "内置分组",
                    checked = false,
                    onCheckedChange = {},
                    onNavigate = {},
                    modifier = Modifier.testTag("row"),
                    showDivider = false,
                )
                NgStatusTag("短标签", NgStatusTagVariant.INFO, Modifier.testTag("tag"), NgStatusTagStyle.COMPACT)
            }
        }
        fun height(key: String) = compose.onNodeWithTag(key).fetchSemanticsNode().boundsInRoot.height
        assertEquals(124f, height("row"), 1f)
        assertEquals(40f, height("tag"), 1f)
        compose.runOnIdle { scale = 1.6f }
        assertLine("分组样例", 15, 19)
        assertLine("内置分组", 12, 16)
        assertLine("短标签", 11, 13)
        assertTrue(height("row") > 124f)
        assertTrue(height("tag") > 40f)
        val title = label("分组样例").fetchSemanticsNode().boundsInRoot
        val summary = label("内置分组").fetchSemanticsNode().boundsInRoot
        assertTrue(title.bottom <= summary.top)
    }

    @Test
    fun enlargedGroupRowExtendsBothSideActionsToItsEdges() {
        scale = 1.6f
        var navigations = 0
        mount {
            NgReorderableSwitchRow(
                title = "分组样例",
                summary = "自定义分组",
                checked = false,
                onCheckedChange = { error("不应触发开关") },
                onNavigate = { navigations++ },
                dragHandleModifier = Modifier.testTag("handle"),
                modifier = Modifier.testTag("row"),
                showDivider = false,
            )
        }
        val row = compose.onNodeWithTag("row")
        val handle = compose.onNodeWithTag("handle").fetchSemanticsNode().boundsInRoot
        val bounds = row.fetchSemanticsNode().boundsInRoot
        assertEquals(bounds.top, handle.top, 0.5f)
        assertEquals(bounds.bottom, handle.bottom, 0.5f)
        row.performTouchInput { click(Offset(width - 38f, 10f)) }
        row.performTouchInput { click(Offset(width - 38f, height - 10f)) }
        compose.runOnIdle { assertEquals(2, navigations) }
    }

    @Test
    fun groupedSourceActionsFollowNewObjectsWithTheSameUrl() {
        val initial = BookSourcePart("local:a", "星海阅读", bookSourceGroup = "测试组", hasJs = false)
        val updated = initial.copy(hasJs = true, hasSearchUrl = true)
        var sources by mutableStateOf(listOf(initial), referentialEqualityPolicy())
        var action: BookSourceManageAction? = null
        mount {
            BookSourceManageScreen(
                sources = sources,
                groups = listOf("测试组"),
                query = "",
                selectedUrls = emptySet(),
                viewMode = BookSourceViewMode.GROUP,
                sort = BookSourceSort.Default,
                sortAscending = true,
                expandedSections = setOf("group:测试组"),
                checkTaskState = CheckSourceTaskState(),
                onAction = { action = it },
            )
        }
        val js = label(compose.activity.getString(R.string.book_source_format_js))
        label(initial.bookSourceName).assertExists()
        js.assertDoesNotExist()
        compose.runOnIdle { sources = listOf(updated) }
        js.assertExists()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.book_source_switches)).performClick()
        assertSame(updated, (action as BookSourceManageAction.ConfigureCapabilities).source)
        compose.onAllNodesWithContentDescription(compose.activity.getString(R.string.menu)).onLast().performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.search)).assertExists()
        compose.onNodeWithText(compose.activity.getString(R.string.edit)).performClick()
        assertSame(updated, (action as BookSourceManageAction.Edit).source)
    }

    @Test
    fun sourceBadgesUseOneRowWhenPossibleAndWrapBeforeTheyCrowdOutTheName() {
        val name = "书源名称 ABC 2026 很长很长的名字"
        val source = BookSourcePart(
            bookSourceName = name,
            hasJs = true,
            hasSearchUrl = true,
            hasExploreUrl = true,
        )
        val tags = listOf(
            R.string.book_source_format_js,
            R.string.book_source_tag_type_text,
            R.string.book_source_capability_search_short,
            R.string.book_source_capability_explore_short,
        ).map { compose.activity.getString(it) }
        var available by mutableStateOf(240.dp)
        mount {
            BookSourceNameAndTags(
                source, Color.Black, rememberBookSourceNameWidths(),
                Modifier.width(available).heightIn(min = 52.dp),
            )
        }
        fun bounds(text: String) = label(text).fetchSemanticsNode().boundsInRoot
        assertTrue(bounds(name).right <= bounds(tags.first()).left)
        tags.forEach {
            assertEquals(it, bounds(name).center.y, bounds(it).center.y, 1f)
        }
        // 320dp 屏幕扣除左右边距、选择框和两个行尾操作后，正文恰好剩 178dp。
        compose.runOnIdle { available = 178.dp }
        val narrow = assertLine(name, 14, 18)
        assertTrue(narrow.getLineEnd(0, visibleEnd = true) >= 4)
        assertTrue(bounds(tags.first()).top >= bounds(name).bottom)

        compose.runOnIdle {
            available = 132.dp
            scale = 1.6f
        }
        assertTrue(assertLine(name, 14, 18).isLineEllipsized(0))
        tags.forEach {
            assertLine(it, 11, 13)
            assertTrue(it, bounds(it).top >= bounds(name).bottom)
            assertTrue(it, bounds(it).width > 0f && bounds(it).right <= 264f)
        }
    }

    @Test
    fun sourcePrefixWidthsFollowFontScaleAndHostSpacing() {
        var spacing by mutableStateOf(0.sp)
        var width = 0
        mount {
            CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(letterSpacing = spacing)) {
                val widths = rememberBookSourceNameWidths()
                width = widths.minimumWidth("云端书库 · 精选")
                assertEquals(width, widths.minimumWidth("云端书库 · 备份"))
                assertTrue(width > widths.minimumWidth("云端书库"))
            }
        }
        val initial = compose.runOnIdle { width }
        compose.runOnIdle { scale = 1.6f }
        val enlarged = compose.runOnIdle { width }
        assertTrue(enlarged > initial)
        compose.runOnIdle { spacing = 2.sp }
        compose.runOnIdle { assertTrue(width > enlarged) }
    }

    @Test
    fun narrowSourceNamesRemainDistinctAtTheFourthCharacter() {
        val names = listOf("云端书库 · 精选", "云端书城 · 排行")
        mount {
            val widths = rememberBookSourceNameWidths()
            Column(Modifier.width(178.dp)) {
                names.forEach { name ->
                    val source = BookSourcePart(
                        bookSourceName = name, hasJs = true, hasSearchUrl = true, hasExploreUrl = true,
                    )
                    BookSourceNameAndTags(source, Color.Black, widths)
                }
            }
        }
        for (name in names) {
            val title = assertLine(name, 14, 18)
            assertTrue(name, title.getLineEnd(0, visibleEnd = true) >= 4)
        }
    }

    @Test
    fun shortSearchViewportKeepsCountOnTheTitleLineUntilThereIsRoomToStack() {
        scale = 1.6f
        var height by mutableStateOf(81)
        val title = "第五章 那天开始的故事和很长很长的标题 再次出发的一天"
        val count = compose.activity.getString(R.string.search_chapter_result_count, 12)
        mount {
            Box(Modifier.width(320.dp).height(height.dp)) {
                SearchChapterBubble(
                    title = title,
                    resultCount = 12,
                    containerSize = IntSize(640, height * 2),
                    pointerCenterYPx = height.toFloat(),
                    textMeasurer = rememberTextMeasurer(),
                    mutedColor = Color.Gray,
                    accentColor = Color.Blue,
                )
            }
        }
        val line = assertLine(count, 13, 16)
        val number = label(count).fetchSemanticsNode().boundsInRoot
        val chapter = label(title).fetchSemanticsNode().boundsInRoot
        assertFalse(line.isLineEllipsized(0))
        assertTrue(number.height + 0.5f >= line.getLineBottom(0))
        assertTrue(chapter.right <= number.left && chapter.center.y in number.top..number.bottom)
        compose.runOnIdle { height = 220 }
        assertTrue(label(title).fetchSemanticsNode().boundsInRoot.bottom <= label(count).fetchSemanticsNode().boundsInRoot.top)
    }

    @Test
    fun narrowPreviewLeavesTheArtistAndCutoffReadableWithoutShrinkingControls() {
        scale = 2f
        val controller = compose.runOnUiThread { BgmPreviewController(compose.activity) }
        try {
            val track = MusicTrack("one", MusicPlatform.NETEASE, "风吹麦浪 · 现场版", "歌手")
            var width by mutableStateOf(296.dp)
            val progress = mutableStateOf(
                BgmPreviewProgress(18_000L, 30_000L, 3_711_000L, isPreview = true, canSeek = true)
            )
            val volume = mutableStateOf(1f)
            mount {
                BgmPreviewControls(
                    track, BgmPlaybackStatus.PAUSED, progress, volume, controller, Modifier.width(width),
                )
            }
            fun button(name: String) = compose.onNodeWithContentDescription(name).fetchSemanticsNode().boundsInRoot
            fun assertVisible() {
                assertFalse(assertLine("歌手", 12, 16).isLineEllipsized(0))
                assertFalse(assertLine("试听截止", 11, 13).isLineEllipsized(0))
                assertFalse(assertLine("1:01:51", 11, 14).isLineEllipsized(0))
                assertFalse(assertLine("100%", 11, 16).isLineEllipsized(0))
                assertTrue(button("试听音量").height >= 88f)
                assertTrue(button("继续试听").width >= 88f && button("关闭试听").width >= 88f)
            }
            assertVisible()
            assertTrue(button("试听音量").bottom <= label("试听截止").fetchSemanticsNode().boundsInRoot.top)
            compose.runOnIdle { width = 351.dp }
            assertVisible()
            assertTrue(button("试听音量").top < label("试听截止").fetchSemanticsNode().boundsInRoot.bottom)
        } finally {
            compose.runOnUiThread { controller.release() }
        }
    }

    @Test
    fun longProviderAndEngineNamesLeaveSpaceForAllStatusLabels() {
        val provider = "Aurora Book Chat · 企业服务"
        val engine = "Android 系统语音引擎"
        val domain = "api.example.org"
        val status = listOf("已禁用", "未配置 Key")
        val details = listOf("已启用", "系统", "默认发音人")
        mount {
            Column(Modifier.width(288.dp)) {
                NgManagementListCard(
                    title = provider,
                    headerTags = status.map { NgStatusTagSpec(it, NgStatusTagVariant.WARNING, NgStatusTagStyle.COMPACT) },
                    summaryTag = NgStatusTagSpec(domain, NgStatusTagVariant.INFO, NgStatusTagStyle.COMPACT),
                    variant = NgManagementListCardVariant.PROVIDER_TWO_ROW,
                    trailingContent = {},
                    leading = {},
                )
                NgManagementListCard(
                    title = engine,
                    detailTags = details.map { NgStatusTagSpec(it, NgStatusTagVariant.INFO) },
                    trailingContent = {},
                    leading = {},
                )
            }
        }
        for (factor in listOf(1f, 1.6f)) {
            compose.runOnIdle { scale = factor }
            for (name in listOf(provider, engine)) {
                assertTrue(assertLine(name, 16, 19).getLineEnd(0, visibleEnd = true) >= 4)
            }
            val labels = status + details + domain
            for (text in labels) {
                val result = if (text in details) assertLine(text, 12, 15) else assertLine(text, 11, 13)
                assertFalse(text, result.isLineEllipsized(0))
                val bounds = label(text).fetchSemanticsNode().boundsInRoot
                assertTrue(text, bounds.width >= result.size.width - 0.5f && bounds.height >= result.getLineBottom(0) - 0.5f)
            }
            val regions = (labels + provider + engine).associateWith { label(it).fetchSemanticsNode().boundsInRoot }
            for ((name, bounds) in regions) {
                for ((other, region) in regions) {
                    if (name != other) assertFalse("$name overlaps $other", bounds.overlaps(region))
                }
            }
        }
    }

    @Test
    fun chatSearchStatusUsesRegularTextEvenWhenTheHostUsesMedium() {
        mount {
            CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(fontWeight = FontWeight.Medium)) {
                AiChatSearchStatus(R.string.ai_chat_find_empty)
            }
        }
        assertLine(compose.activity.getString(R.string.ai_chat_find_empty), 12, 16)
    }

    @Test
    fun shelfDockRetainsDefaultHeightAndFitsCustomGroupSymbolsAtSystemScale() {
        val groups = listOf(
            BookshelfDockGroup(BookGroup.IdNoGroup, "未分组"),
            BookshelfDockGroup(1L, "Arts"),
            BookshelfDockGroup(2L, "林间"),
        )
        mount {
            BookshelfFloatingDock(
                groups = groups,
                selectedIndex = 0,
                onSearchClick = {},
                onGroupClick = {},
                onGroupLongClick = {},
                topDistancePx = 0,
                contentTopInsetPx = 0,
                transparencyPercent = 80,
                searchPosition = BookshelfFloatingDockSearchPosition.RIGHT,
                backdropSource = null,
                modifier = Modifier.width(320.dp).testTag("dock"),
            )
        }
        fun height() = compose.onNodeWithTag("dock").fetchSemanticsNode().boundsInRoot.height
        assertEquals(116f, height(), 1f)
        compose.runOnIdle { scale = 2f }
        assertTrue(height() > 116f)
        assertFalse(assertLine("林", 18, 22, FontWeight.Medium).isLineEllipsized(0))
        assertFalse(assertLine("林间", 11, 14).isLineEllipsized(0))
        assertFalse(assertLine("未分组", 11, 14, FontWeight.SemiBold).isLineEllipsized(0))
        assertFalse(assertLine(compose.activity.getString(R.string.search), 11, 14).isLineEllipsized(0))
    }
}
