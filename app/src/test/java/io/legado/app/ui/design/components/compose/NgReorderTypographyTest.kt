package io.legado.app.ui.design.components.compose

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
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
class NgReorderTypographyTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    // 模拟大字号下中英文行高不同。用实际绘制位置校验位移，不能只检查顺序。
    private val heights = mapOf("first" to 50, "moving" to 82, "short" to 64, "tall" to 76, "last" to 90)
    private var order by mutableStateOf(heights.keys.toList())
    private lateinit var state: NgLazyReorderState
    private var finished = 0

    private fun mount(height: Int, startDrag: Boolean = true) {
        compose.setContent {
            state = rememberNgLazyReorderState(
                onMove = { from, to -> order = order.toMutableList().apply { add(to, removeAt(from)) } },
                onFinished = { finished++ },
            )
            LazyColumn(state = state.listState, modifier = Modifier.testTag("list").height(height.dp)) {
                items(order.size, key = { order[it] }) { index ->
                    val key = order[index]
                    Box(
                        Modifier.ngDraggedItem(state, key)
                            .testTag(key)
                            .ngReorderHandle(state, key, enabled = true)
                            .fillMaxWidth()
                            .height(heights.getValue(key).dp)
                    )
                }
            }
        }
        if (startDrag) compose.runOnIdle { state.start("moving") }
    }

    private fun top() = compose.onNodeWithTag("moving").fetchSemanticsNode().boundsInRoot.top

    @Test
    fun localOrderSurvivesAnIdenticalListButRefreshesSameUrlObjects() {
        val first = BookSourcePart("local:first", "第一条")
        val second = BookSourcePart("local:second", "第二条")
        var snapshot by mutableStateOf(listOf(first, second), referentialEqualityPolicy())
        lateinit var local: MutableState<List<BookSourcePart>>
        compose.setContent { local = rememberNgOrderedItems(snapshot) }
        compose.runOnIdle { local.value = listOf(second, first) }
        compose.runOnIdle { snapshot = listOf(first, second) }
        compose.runOnIdle { assertSame(second, local.value.first()) }
        val refreshed = first.copy(hasJs = true)
        compose.runOnIdle { snapshot = listOf(refreshed, second) }
        compose.runOnIdle { assertSame(refreshed, local.value.first()) }
    }

    @Test
    fun crossingTheVisibleFirstRowInSmallStepsFinishesOnlyOnRelease() {
        mount(190, startDrag = false)
        val list = compose.onNodeWithTag("list")
        for (offset in listOf(0, 36)) { // 首行完整可见，或已滚出 18dp。
            for ((from, to) in listOf(0 to 1, 1 to 0)) {
                compose.runOnIdle {
                    order = heights.keys.toList()
                    state.listState.requestScrollToItem(0, offset)
                    finished = 0
                }
                val (start, end) = compose.runOnIdle {
                    val items = state.listState.layoutInfo.visibleItemsInfo
                    fun center(index: Int) = items.single { it.index == index }.let { it.offset + it.size / 2f }
                    center(from) to center(to)
                }
                list.performTouchInput { down(Offset(centerX, start)) }
                for (step in 1..6) {
                    list.performTouchInput { moveTo(Offset(centerX, start + (end - start) * step / 6)) }
                    compose.waitForIdle()
                }
                assertTrue(state.isDragging)
                assertEquals(0, finished)
                val expected = heights.keys.toMutableList().apply { add(to, removeAt(from)) }
                assertEquals(expected, order)
                list.performTouchInput { up() }
                compose.waitForIdle()
                assertFalse(state.isDragging)
                assertEquals(expected, order)
                assertEquals(1, finished)
            }
        }
    }

    @Test
    fun crossingDifferentRowHeightsInEitherDirectionFollowsTheFinger() {
        mount(340)
        for (destination in listOf("short", "tall", "tall", "short")) {
            val before = top()
            val delta = compose.runOnIdle {
                val items = state.listState.layoutInfo.visibleItemsInfo
                val source = items.single { it.key == "moving" }
                val target = items.single { it.key == destination }
                val move = target.offset + target.size / 2f - (source.offset + source.size / 2f + state.draggedOffset)
                state.dragBy(move)
                move
            }
            assertEquals(destination, before + delta, top(), 1f)
            assertTrue(state.isDragging)
            assertEquals(0, finished)
        }
        compose.runOnIdle { state.finish() }
        assertEquals(heights.keys.toList(), order)
        assertEquals(1, finished)
    }

    @Test
    fun edgeScrollingIsCompensatedOnceAndCancellationIsIdempotent() {
        mount(190)
        val before = top()
        val delta = compose.runOnIdle {
            val last = state.listState.layoutInfo.visibleItemsInfo.single { it.key == "short" }
            val source = state.listState.layoutInfo.visibleItemsInfo.single { it.key == "moving" }
            val move = last.offset + last.size / 2f - (source.offset + source.size / 2f)
            state.dragBy(move)
            move
        }
        assertEquals(before + delta, top(), 1f)
        assertTrue(state.listState.firstVisibleItemScrollOffset > 0)
        assertEquals(2, order.indexOf("moving"))
        compose.runOnIdle {
            state.finish()
            state.finish()
        }
        assertFalse(state.isDragging)
        assertEquals(0f, state.draggedOffset, 0f)
        assertEquals(1, finished)
    }
}
