package io.legado.app.ui.main.bookshelf.style1.books

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.data.entities.Book
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.BookshelfCoverOptions
import io.legado.app.help.config.BookshelfOpenStyle
import io.legado.app.ui.main.bookshelf.motion.BookMotionRenderer
import io.legado.app.help.config.BookshelfScrollEffect
import io.legado.app.help.config.BookshelfLayoutMode
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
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
@Config(sdk = [35], qualifiers = "zh-rCN-w375dp-h812dp-xhdpi", application = InterfaceFontTestApplication::class)
class GridCoverInteractionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val combined = BookshelfCoverOptions(
        showTitle = true, spineWidth = 15, lighting = true, angleDegrees = 8, scrollEffect = BookshelfScrollEffect.TURN,
    )
    private val choices = listOf(
        combined.copy(enabled = false),
        BookshelfCoverOptions(),
        BookshelfCoverOptions(lighting = true),
        BookshelfCoverOptions(angleDegrees = 12),
        BookshelfCoverOptions(scrollEffect = BookshelfScrollEffect.TURN),
        BookshelfCoverOptions(scrollEffect = BookshelfScrollEffect.FOCUS),
        combined.copy(scrollEffect = BookshelfScrollEffect.FOCUS),
        combined,
    )

    @Test
    fun gridOptionsSurviveSavingOtherLayouts() {
        val grid = BookshelfLayoutMode.GRID
        val initial = AppConfig.getBookshelfLayoutProfile(grid)
        try {
            for (cover in choices) {
                val edited = initial.copy(cover = cover)
                AppConfig.setBookshelfLayoutProfile(grid, edited)
                for (mode in BookshelfLayoutMode.entries.filterNot { it == grid }) {
                    val other = AppConfig.getBookshelfLayoutProfile(mode)
                    AppConfig.setBookshelfLayoutProfile(mode, other)
                    assertFalse(other.cover.enabled)
                }
                assertEquals(edited, AppConfig.getBookshelfLayoutProfile(grid))
            }
        } finally {
            AppConfig.setBookshelfLayoutProfile(grid, initial)
        }
    }

    @Test
    fun lightingControlsOnlyReflectionAndWarmInkAndShadowIsReused() {
        compose.runOnIdle {
            val matte = GridCoverMaterials(lighting = false)
            val materials = GridCoverMaterials(lighting = true)
            assertNull(matte.foil)
            assertNull(matte.reflection)
            assertTrue(materials.reflection != null)
            assertEquals(matte.shadowPaint.color, materials.shadowPaint.color)
            val shape = GridCoverProjection(combined, 0f)
            val mask = materials.shadow(shape, .012f)
            assertSame(mask, materials.shadow(shape, .012f))
            assertEquals(Bitmap.Config.ALPHA_8, mask.config)
            val original = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
            original.eraseColor(Color.GRAY)
            for (x in 0..11) for (y in 0..23) original.setPixel(x, y, Color.YELLOW)
            val image = ImageView(compose.activity).apply {
                setImageBitmap(original)
                layout(0, 0, 24, 24)
            }
            val layer = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
            requireNotNull(materials.foil).invoke(Canvas(layer), image)
            assertTrue(Color.alpha(layer.getPixel(4, 12)) > 0)
            assertEquals(0, Color.alpha(layer.getPixel(19, 12)))
            assertEquals(Color.YELLOW, original.getPixel(4, 12))
        }
    }

    @Test
    fun roundedSpineFillsBothArcsWithoutSquaringOffTheOuterCorners() {
        compose.runOnIdle {
            val bitmap = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
            val canvas = ComposeCanvas(Canvas(bitmap))
            val scope = CanvasDrawScope()
            val content = object : ContentDrawScope, DrawScope by scope {
                override fun drawContent() = drawRect(androidx.compose.ui.graphics.Color.White)
            }
            val materials = GridCoverMaterials(lighting = false)
            for (width in listOf(6, 10, 22)) for (radius in listOf(0, 6, 12)) {
                val projection = GridCoverProjection(BookshelfCoverOptions(spineWidth = width), 0f)
                val painter = GridCoverPainter(materials, projection, radius, title = null)
                bitmap.eraseColor(Color.TRANSPARENT)
                scope.draw(Density(1f), LayoutDirection.Ltr, canvas, Size(600f, 800f)) {
                    with(painter) { content.drawBoundCover(projection.rest, 0f, 0f, 0f) }
                }
                // 在书脊中点，旧直边位于缩进的 1/2 处。圆弧应在 1/3 处已有实色，最外角仍只见投影。
                val mid = (bitmap.width * projection.rest.hinge / 2).toInt()
                val inset = (bitmap.height * projection.rest.leftInset / 3).toInt()
                for (y in listOf(inset, bitmap.height - 1 - inset)) {
                    assertEquals(255, Color.alpha(bitmap.getPixel(mid, y)))
                    assertTrue(Color.alpha(bitmap.getPixel(0, y)) < 100)
                }
            }
        }
    }

    @Test
    fun spineMeshCompressesTheOuterEdgeAndBecomesSymmetricWhenFolded() {
        val projection = GridCoverProjection(combined, 0f)
        val mesh = GridSpineMesh()
        val end = GridSpineMesh.COLUMNS * 2
        for (step in 0..20) {
            val pose = projection.pose(0f, step / 20f, 0f, GridCoverPose())
            val w = 300f * pose.widthFraction
            mesh.update(pose, w, 400f, .012f, projection.spineRise)
            val v = mesh.vertices
            assertEquals(0f, v[0], 0f)
            assertEquals(w * pose.hinge, v[end], .5f)
            assertEquals(mesh.jointInset, v[end + 1], .001f)
            for (j in 2..end step 2) {
                assertTrue(v[j] > v[j - 2])
                assertEquals(400f, v[j + 1] + v[end + 2 + j + 1], .001f)
            }
            assertTrue(v[2] < v[end / 2] - v[end / 2 - 2])
            if (step == 20) {
                assertEquals(w / 2, mesh.radius, .001f)
                assertEquals(v[1], v[end + 1], .001f)
                assertEquals(0f, v[end / 2 + 1], .001f)
            }
        }
    }

    @Test
    fun turnRevealsMoreArtworkAcrossTheJointWithoutResizingTheLettering() {
        compose.runOnIdle {
            val options = BookshelfCoverOptions(showTitle = true, scrollEffect = BookshelfScrollEffect.TURN)
            val projection = GridCoverProjection(options, 0f)
            val materials = GridCoverMaterials(false, GridSpineSampler(options.spineWidth, options.scrollEffect))
            val painter = GridCoverPainter(materials, projection, 6, "遮天")
            // 前 14% 蓝色，其余红色。静止时接缝两边均为蓝，转到一半时两边都应露出红色。
            val source = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
            source.eraseColor(Color.RED)
            Canvas(source).drawRect(0f, 0f, 42f, 400f, android.graphics.Paint().apply { color = Color.BLUE })
            painter.onArtworkChanged(BitmapDrawable(compose.activity.resources, source))
            val frame = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(frame)
            val scope = CanvasDrawScope()
            val image = object : ContentDrawScope, DrawScope by scope {
                override fun drawContent() = canvas.drawBitmap(source, 0f, 0f, null)
            }
            val content = object : ContentDrawScope, DrawScope by scope {
                override fun drawContent() = with(painter) { image.drawFrontArtwork() }
            }
            fun render(fold: Float) {
                val pose = projection.pose(0f, fold, 0f, GridCoverPose())
                frame.eraseColor(Color.TRANSPARENT)
                scope.draw(Density(1f), LayoutDirection.Ltr, ComposeCanvas(canvas), Size(300f, 400f)) {
                    with(painter) { content.drawBoundCover(pose, 0f, 0f, 0f) }
                }
                assertEquals(30f * .63f, materials.lettering.textSize, .001f)
                if (fold < 1f) {
                    val w = 300f * pose.widthFraction
                    val joint = ((300f - w) * .5f + w * pose.hinge).toInt()
                    for (x in listOf(joint - 4, joint + 4)) {
                        val pixel = frame.getPixel(x, 200)
                        if (fold == 0f) assertTrue(Color.blue(pixel) > Color.red(pixel))
                        else assertTrue(Color.red(pixel) > Color.blue(pixel))
                    }
                }
            }
            render(1f) // 从边缘入画时也必须以静止尺寸排版。
            render(.48f)
            val midway = frame.copy(Bitmap.Config.ARGB_8888, false)
            render(0f)
            render(.48f)
            assertTrue(frame.sameAs(midway))
        }
    }

    @Test
    fun wrappingUsesAdjacentPixelsOfTheVisibleCoverAndDoesNotKeepTheGlideBitmap() {
        val source = Bitmap.createBitmap(360, 400, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.BLUE)
        // 居中裁剪后可见 x=30..329，默认卷起前 27 列，正面应从绿色像素开始。
        for (y in 0 until 400) {
            source.setPixel(30, y, Color.RED)
            source.setPixel(56, y, Color.YELLOW)
            source.setPixel(57, y, Color.GREEN)
        }
        val tone = GridSpineSampler().sample(BitmapDrawable(compose.activity.resources, source))
        val strip = requireNotNull(tone.strip)
        assertEquals(27, strip.width)
        assertEquals(27f / 300f, tone.fraction, .0001f)
        assertEquals(Color.RED, strip.getPixel(0, 100))
        assertEquals(Color.YELLOW, strip.getPixel(26, 100))
        source.eraseColor(Color.BLACK)
        assertEquals(Color.YELLOW, strip.getPixel(26, 100))
        assertNull(GridSpineSampler().sample(null).strip)
    }

    @Test
    fun spineUsesLeftEdgeAndUpdatesWhenArtworkChanges() {
        compose.runOnIdle {
            val sampler = GridSpineSampler()
            val original = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
            original.eraseColor(Color.BLACK)
            for (x in 0..10) for (y in 0..159) original.setPixel(x, y, Color.WHITE)
            val drawable = BitmapDrawable(compose.activity.resources, original)
            val tone = sampler.sample(drawable)
            assertTrue(tone.light)
            assertSame(tone, sampler.sample(BitmapDrawable(compose.activity.resources, original)))
            original.eraseColor(Color.BLACK)
            val updated = sampler.sample(drawable)
            assertNotSame(tone, updated)
            assertFalse(updated.light)
            assertSame(updated, sampler.sample(drawable))
            assertFalse(sampler.sample(null).light)
        }
    }

    @Test
    fun spineLetteringReusesLayoutAndRestoresTheSamePixelsAfterATurn() {
        compose.runOnIdle {
            val materials = GridCoverMaterials(lighting = false)
            val title = "书名𠀀，测试！作者：作者"
            val lettering = materials.letteringFor(title)
            assertSame(lettering, materials.letteringFor(title))
            fun render(width: Float, light: Boolean): Bitmap {
                val bitmap = Bitmap.createBitmap(120, 420, Bitmap.Config.ARGB_8888)
                lettering.draw(Canvas(bitmap), materials.lettering, width, 420f, light)
                return bitmap
            }
            val rest = render(32f, false)
            assertFalse(rest.sameAs(render(110f, true)))
            assertTrue(rest.sameAs(render(32f, false)))
            repeat(64) { materials.letteringFor("其他书名$it") }
            assertNotSame(lettering, materials.letteringFor(title))
        }
    }

    @Test
    fun scrollSettlesAndFlatOrEInkCreatesNoMotion() {
        var cover by mutableStateOf(combined)
        var ink by mutableStateOf(false)
        var motion: GridCoverMotion? = null
        lateinit var state: LazyGridState
        compose.setContent {
            state = rememberLazyGridState()
            motion = rememberGridCoverMotion(cover, state, columns = 3, isEInk = ink)
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = state,
                modifier = Modifier.size(300.dp).testTag("shelf"),
            ) {
                items(90) { Box(Modifier.size(100.dp)) }
            }
        }
        compose.onNodeWithTag("shelf").performTouchInput { swipeUp(durationMillis = 380) }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue(state.firstVisibleItemIndex > 0)
            assertFalse(state.isScrollInProgress)
            assertEquals(0f, requireNotNull(motion).sweep, .001f)
            assertEquals(0f, requireNotNull(motion).fast, .001f)
            cover = combined.copy(enabled = false)
        }
        compose.runOnIdle {
            assertNull(motion)
            cover = combined
            ink = true
        }
        compose.runOnIdle { assertNull(motion) }
    }

    @Test
    fun turnKeepsFullyVisibleRowsFacingForwardWithoutLighting() {
        val cover = BookshelfCoverOptions(scrollEffect = BookshelfScrollEffect.TURN)
        lateinit var state: LazyGridState
        lateinit var motion: GridCoverMotion
        var count by mutableStateOf(29)
        compose.setContent {
            state = rememberLazyGridState()
            motion = requireNotNull(rememberGridCoverMotion(cover, state, columns = 3, isEInk = false))
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = state,
                modifier = Modifier.size(width = 300.dp, height = 320.dp).testTag("turn"),
            ) {
                items(count) { Box(Modifier.size(100.dp)) }
            }
        }
        lateinit var middle: () -> GridCoverPose
        lateinit var edge: () -> GridCoverPose
        compose.runOnIdle {
            val height = state.layoutInfo.visibleItemsInfo.first().size.height.toFloat()
            middle = motion.poseReader(6, 0f, height)
            edge = motion.poseReader(9, 0f, height)
            assertSame(motion.projection(0).rest, motion.poseReader(0, 0f, height)())
            assertSame(motion.projection(4).rest, motion.poseReader(4, 0f, height)())
            assertSame(motion.projection(6).rest, middle())
            assertEquals(1f, edge().hinge, 0f)
            assertEquals(1f, motion.poseReader(11, 0f, height)().hinge, 0f)
            assertNull(motion.materials.reflection)
        }
        // 向上移动一行，6 号封面仍然转正，9 号封面从书脊转向正面。
        val changed = mutableSetOf<Int>()
        val onChange: (Int) -> Unit = { changed.add(it) }
        val observer = SnapshotStateObserver { command -> command() }
        try {
            compose.runOnIdle {
                observer.start()
                observer.observeReads(6, onChange) { middle() }
                observer.observeReads(9, onChange) { edge() }
            }
            compose.onNodeWithTag("turn").performScrollToIndex(3)
            compose.runOnIdle {
                assertEquals(setOf(9), changed)
                assertSame(motion.projection(6).rest, middle())
                assertSame(motion.projection(9).rest, edge())
            }
        } finally {
            observer.stop()
            observer.clear()
        }
        compose.onNodeWithTag("turn").performScrollToIndex(28)
        compose.runOnIdle {
            val first = state.layoutInfo.visibleItemsInfo.first()
            val last = state.layoutInfo.visibleItemsInfo.last()
            assertFalse(state.canScrollForward)
            // 滑到底后，最上排只剩 20%，下一排和末排的封面都应完整展开。
            val height = first.size.height.toFloat()
            assertEquals(1f, motion.poseReader(first.index, 0f, height)().hinge, 0f)
            val nextRow = first.index + 3
            assertSame(motion.projection(nextRow).rest, motion.poseReader(nextRow, 0f, height)())
            assertEquals(28, last.index)
            assertSame(motion.projection(28).rest, motion.poseReader(28, 0f, last.size.height.toFloat())())
            count = 3
        }
        compose.runOnIdle {
            assertFalse(state.canScrollForward || state.canScrollBackward)
            assertSame(motion.projection(0).rest, motion.poseReader(0, 0f, 100f)())
        }
    }

    @Test
    fun openingUsesTheTappedRectangleAndReleasesTheCanvasTransform() {
        val image = Bitmap.createBitmap(360, 720, Bitmap.Config.ARGB_8888)
        val cover = Bitmap.createBitmap(48, 64, Bitmap.Config.ARGB_8888).apply {
            density = Bitmap.DENSITY_NONE
            eraseColor(Color.RED)
        }
        val box = RectF(210f, 380f, 306f, 508f)
        val canvas = Canvas(image)
        for (style in BookshelfOpenStyle.entries) {
            val renderer = BookMotionRenderer(style, cover, dark = false)
            image.eraseColor(Color.WHITE)
            renderer.draw(canvas, box, 0f) { error("closed book exposed the reader") }
            assertEquals(Color.RED, image.getPixel(215, 385))
            assertEquals(Color.RED, image.getPixel(300, 500))
            assertEquals(Color.WHITE, image.getPixel(206, 390))
            assertEquals(Color.WHITE, image.getPixel(309, 490))
            renderer.draw(canvas, box, .51f) { it.drawColor(Color.BLUE) }
            renderer.draw(canvas, box, 1f) {
                it.drawRect(0f, 0f, 360f, 720f, android.graphics.Paint().apply { color = Color.GREEN })
            }
            assertEquals(Color.GREEN, image.getPixel(1, 1))
            assertEquals(Color.GREEN, image.getPixel(359, 719))
        }
    }

    @Test
    fun tapReadsAndLongPressOpensInfoOnceForIndependentEffectsAndEInk() {
        val title = "装帧测试"
        val book = Book(bookUrl = "local-test", name = title, author = "作者")
        // 保持可滚动，让点击与长按覆盖实际绘制动效的路径。
        val books = listOf(book) + List(17) { i ->
            Book(bookUrl = "local-test-$i", name = "书籍 $i", author = "作者")
        }
        val opened = mutableListOf<Book>()
        val details = mutableListOf<Book>()
        var cover by mutableStateOf(choices.first())
        var ink by mutableStateOf(false)
        val snapshot = NgThemeResolver.resolve(
            NgLegacyThemeInput(
                primaryColor = 0xFFFFF1E8.toInt(), accentColor = 0xFF007D69.toInt(),
                backgroundColor = 0xFFFFF9F5.toInt(), bottomBackground = 0xFFFFF1E8.toInt(),
                errorColor = 0xFFB3261E.toInt(), isDark = false, isEInk = false,
            )
        )
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) {
                BookshelfBooksScreen(
                    books = books, layoutMode = BookshelfLayoutMode.GRID,
                    columns = 3, spacing = 0, showBookName = 0, coverRadius = 6,
                    showUnread = false, highlightUnread = false, showLastUpdateTime = false,
                    showReadingProgress = false, showGridBackground = false, bottomInset = 0.dp,
                    scrollToTopToken = 0L, coverRevision = 0, lastUpdateTick = 0L,
                    isEInk = ink, updatingBookUrls = emptySet(), refreshEnabled = false,
                    isRefreshing = false, onRefresh = {},
                    onOpenBook = { selected, anchor ->
                        assertEquals(selected.bookUrl, anchor.bookUrl)
                        assertTrue(anchor.bounds()?.isEmpty == false)
                        opened.add(selected)
                    },
                    onOpenBookInfo = { details.add(it) },
                    onOpenBookActions = { error("网格长按不应打开列表菜单") },
                    coverOptions = cover,
                )
            }
        }
        val modes = choices.map { it to false } + (combined to true)
        for ((choice, eInk) in modes) {
            compose.runOnIdle {
                cover = choice
                ink = eInk
            }
            val item = compose.onNodeWithText(title)
            item.performTouchInput { click() }
            compose.runOnIdle {
                assertSame(book, opened.single())
                assertTrue(details.isEmpty())
            }
            item.performTouchInput { longClick() }
            compose.runOnIdle {
                assertSame(book, details.single())
                assertEquals(1, opened.size)
                opened.clear()
                details.clear()
            }
        }
    }
}
