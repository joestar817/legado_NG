package io.legado.app.ui.main.bookshelf.style1.books

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.data.entities.Book
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.BookshelfCoverOptions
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
                    onOpenBook = { opened.add(it) }, onOpenBookInfo = { details.add(it) },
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
