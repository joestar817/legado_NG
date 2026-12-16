package io.legado.app.ui.design.components.compose

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.legado.app.ui.book.bgm.bgmSortMenuItems
import org.junit.Assert.assertEquals
import org.junit.Test

class NgActionMenuWidthTest {
    private val density = Density(3f)
    private val add = NgExpandableActionMenuItem(itemId = 1, titleRes = 0, iconRes = 1)
    private val choice = add.copy(itemId = 3, reserveIndicatorSpace = true)
    private val sort = add.copy(itemId = 2, children = listOf(choice))

    @Test
    fun collapsedMenuSkipsHiddenTitlesAndReservesTheArrow() {
        val measured = mutableListOf<Int>()
        val width = density.measureNgActionMenuWidth(listOf(add, sort), 136.dp, 240.dp, emptySet()) {
            measured += it.itemId
            if (it == add) 219 else 87
        }
        assertEquals(listOf(1, 2), measured)
        assertEquals(136.dp, width)
        val filter = density.measureNgActionMenuWidth(listOf(sort), 96.dp, 240.dp, emptySet()) { 171 }
        assertEquals(144.dp, filter)
    }

    @Test
    fun visibleChoicesFitTheLongestSelectionRegardlessOfTheCurrentCheck() {
        for (checked in listOf(false, true)) {
            val parent = sort.copy(children = listOf(choice.copy(checked = checked)))
            val width = density.measureNgActionMenuWidth(listOf(parent), 136.dp, 240.dp, setOf(2)) {
                if (it.itemId == 3) 255 else 87
            }
            assertEquals(172.dp, width)
        }
    }

    @Test
    fun hiddenAndDisabledBranchesCannotWidenTheVisibleGroup() {
        val hidden = sort.copy(itemId = 4, children = listOf(choice.copy(itemId = 5)))
        val disabled = sort.copy(itemId = 6, enabled = false, children = listOf(choice.copy(itemId = 7)))
        val width = density.measureNgActionMenuWidth(
            listOf(sort, hidden, disabled), 96.dp, 240.dp, setOf(2, 6),
        ) {
            when (it.itemId) {
                3 -> 213
                5, 7 -> error("Unexpected measurement of a hidden child")
                else -> 87
            }
        }
        assertEquals(160.dp, width)
    }

    @Test
    fun shortRowsDockAndLongDynamicTitlesRespectWidthLimits() {
        val items = listOf(add)
        assertEquals(96.dp, density.measureNgActionMenuWidth(items, 96.dp, 240.dp, emptySet()) { 85 })
        assertEquals(144.dp, density.measureNgActionMenuWidth(items, 144.dp, 240.dp, emptySet()) { 255 })
        assertEquals(168.dp, density.measureNgActionMenuWidth(items, 144.dp, 240.dp, emptySet()) { 332 })
        assertEquals(240.dp, density.measureNgActionMenuWidth(items, 96.dp, 240.dp, emptySet()) { 1200 })
        assertEquals(120.dp, density.measureNgActionMenuWidth(items, 144.dp, 120.dp, emptySet()) { 255 })
    }

    @Test
    fun widthIncludesRoundingAllowanceAndStopsAtNarrowWindowBounds() {
        assertEquals(96.dp, fitNgMenuWidth(82.dp, 96.dp, 240.dp))
        assertEquals(128.dp, fitNgMenuWidth(125.dp, 96.dp, 240.dp))
        assertEquals(172.dp, fitNgMenuWidth(169.dp, 96.dp, 240.dp))
        assertEquals(125.dp, fitNgMenuWidth(170.dp, 136.dp, 125.dp))
    }

    @Test
    fun compactChecksAndTextOnlyChoicesKeepTheirOwnTrailingSlotSizes() {
        val compact = choice.copy(checked = true, selectionStyle = NgMenuSelectionStyle.COMPACT_CHECK)
        val textOnly = choice.copy(checked = true, selectionStyle = NgMenuSelectionStyle.TEXT_ONLY)
        fun width(item: NgExpandableActionMenuItem) =
            density.measureNgActionMenuWidth(listOf(item), 96.dp, 240.dp, emptySet()) { 255 }

        assertEquals(164.dp, width(compact))
        assertEquals(144.dp, width(textOnly))
        assertEquals(172.dp, width(choice))
    }

    @Test
    fun musicImportSortKeepsTheSameWidthForEverySelection() {
        val labels = listOf("名称", "歌手", "时长", "大小", "修改时间")
        for (selected in labels.indices) {
            val items = bgmSortMenuItems(labels, selected, loadedOnly = false)
            assertEquals(labels, items.map { it.title })
            assertEquals(selected + 1, items.single { it.checked }.itemId)
            val width = density.measureNgActionMenuWidth(items, 96.dp, 240.dp, null) {
                it.title.orEmpty().length * 42
            }
            // 4 个 14dp 汉字、两端 24dp 和 30dp 选中位，无前置图标。
            assertEquals(110.dp, width)
        }
    }

    @Test
    fun defaultSizingStillIncludesHiddenChildrenWithoutExtraPadding() {
        val parent = sort.copy(children = listOf(choice.copy(reserveIndicatorSpace = false)))
        val width = density.measureNgActionMenuWidth(listOf(parent), 96.dp, 240.dp, null) {
            if (it.itemId == 3) 255 else 87
        }
        assertEquals(139.dp, width)
    }
}
