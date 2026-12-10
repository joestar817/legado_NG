package io.legado.app.ui.book.read

import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.allViews
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.databinding.ViewReadMenuBinding
import io.legado.app.help.config.ReadBottomTool
import io.legado.app.help.config.ReadBottomToolbarSettings
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.utils.defaultSharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h891dp-xxhdpi", application = InterfaceFontTestApplication::class)
class ReadBottomToolbarTest {
    private val aiHidden = setOf(ReadBottomTool.AI)

    @Test
    fun defaultsShowOnlyTheFirstRowAndKeepMoreReachable() {
        assertEquals(
            listOf(listOf(ReadBottomTool.CATALOG, ReadBottomTool.READ_ALOUD, ReadBottomTool.INTERFACE, ReadBottomTool.MORE)),
            ReadBottomToolbarSettings.visibleRows(),
        )
        assertEquals(
            listOf(listOf(ReadBottomTool.MORE)),
            ReadBottomToolbarSettings.visibleRows(ReadBottomTool.entries.toSet()),
        )
    }

    @Test
    fun hiddenShortcutsIncludeCharactersAndScrollButExcludeMore() {
        assertEquals(
            listOf(
                ReadBottomTool.CATALOG,
                ReadBottomTool.READ_ALOUD,
                ReadBottomTool.INTERFACE,
                ReadBottomTool.PAGE_TURNING,
                ReadBottomTool.CONTENT,
                ReadBottomTool.FLOATING,
                ReadBottomTool.CHARACTERS,
                ReadBottomTool.SCROLL,
                ReadBottomTool.AI,
            ),
            ReadBottomToolbarSettings.shortcuts(ReadBottomTool.entries.toSet()),
        )
    }

    @Test
    fun scrollAndCharactersReplaceEachOtherInTheToolbar() {
        val scrollShown = ReadBottomToolbarSettings.updateVisibility(
            aiHidden, ReadBottomTool.SCROLL, visible = true,
        )
        assertEquals(listOf(ReadBottomTool.CHARACTERS, ReadBottomTool.AI), ReadBottomToolbarSettings.shortcuts(scrollShown))
        assertEquals(ReadBottomTool.SCROLL, ReadBottomToolbarSettings.visibleRows(scrollShown).last().last())

        val charactersShown = ReadBottomToolbarSettings.updateVisibility(
            scrollShown, ReadBottomTool.CHARACTERS, visible = true,
        )
        assertEquals(listOf(ReadBottomTool.SCROLL, ReadBottomTool.AI), ReadBottomToolbarSettings.shortcuts(charactersShown))
        assertEquals(ReadBottomTool.CHARACTERS, ReadBottomToolbarSettings.visibleRows(charactersShown).last().last())
    }

    @Test
    fun storesHiddenButtonsByKey() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.defaultSharedPreferences
        val key = PreferKey.readBottomToolbarHidden
        val optInKey = "readBottomToolbarAiEnabled"
        val original = preferences.getString(key, null)
        val optedIn = preferences.getBoolean(optInKey, false)
        try {
            preferences.edit().remove(key).remove(optInKey).commit()
            assertEquals(
                setOf(
                    ReadBottomTool.PAGE_TURNING, ReadBottomTool.CONTENT, ReadBottomTool.FLOATING,
                    ReadBottomTool.CHARACTERS, ReadBottomTool.SCROLL, ReadBottomTool.AI,
                ),
                ReadBottomToolbarSettings.hiddenTools(context),
            )
            val hidden = setOf(ReadBottomTool.INTERFACE, ReadBottomTool.SCROLL)
            ReadBottomToolbarSettings.saveHiddenTools(context, hidden + ReadBottomTool.MORE)
            assertEquals("interface,scroll", preferences.getString(key, null))
            assertEquals(hidden, ReadBottomToolbarSettings.hiddenTools(context))
        } finally {
            preferences.edit().putString(key, original).putBoolean(optInKey, optedIn).commit()
        }
    }

    @Test
    fun savesTheOrderAndKeepsMoreInItsSortedPosition() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.defaultSharedPreferences
        val key = PreferKey.readBottomToolbarOrder
        val original = preferences.getString(key, null)
        try {
            preferences.edit().remove(key).commit()
            assertEquals(ReadBottomTool.entries, ReadBottomToolbarSettings.order(context))
            val customOrder = listOf(ReadBottomTool.FLOATING, ReadBottomTool.MORE) +
                ReadBottomTool.entries.filterNot { it == ReadBottomTool.FLOATING || it == ReadBottomTool.MORE }
            ReadBottomToolbarSettings.saveOrder(context, customOrder)
            val savedOrder = ReadBottomToolbarSettings.order(context)
            assertEquals(customOrder, savedOrder)

            val hidden = setOf(ReadBottomTool.MORE, ReadBottomTool.CATALOG, ReadBottomTool.SCROLL, ReadBottomTool.AI)
            assertEquals(
                listOf(
                    listOf(ReadBottomTool.FLOATING, ReadBottomTool.MORE, ReadBottomTool.READ_ALOUD, ReadBottomTool.INTERFACE),
                    listOf(ReadBottomTool.PAGE_TURNING, ReadBottomTool.CONTENT, ReadBottomTool.CHARACTERS),
                ),
                ReadBottomToolbarSettings.visibleRows(hidden, savedOrder),
            )
        } finally {
            preferences.edit().putString(key, original).commit()
        }
    }

    @Test
    fun reflowsTheOriginalButtonsAndCollapsesAnEmptySecondRow() {
        val context = ContextThemeWrapper(
            ApplicationProvider.getApplicationContext<Context>(), R.style.AppTheme_Light,
        )
        val binding = ViewReadMenuBinding.inflate(LayoutInflater.from(context))
        val hidden = setOf(
            ReadBottomTool.READ_ALOUD,
            ReadBottomTool.INTERFACE,
            ReadBottomTool.SCROLL,
            ReadBottomTool.FLOATING,
            ReadBottomTool.CHARACTERS,
            ReadBottomTool.AI,
        )

        binding.applyBottomToolRows(ReadBottomToolbarSettings.visibleRows(hidden))

        val firstRow = binding.llBottomActionsPrimary
        assertEquals(4, firstRow.childCount)
        assertSame(binding.llCatalog, firstRow.getChildAt(0).findViewById<View>(R.id.ll_catalog))
        assertSame(binding.llSetting, firstRow.getChildAt(1).findViewById<View>(R.id.ll_setting))
        assertSame(binding.llPageTurning, firstRow.getChildAt(2).findViewById<View>(R.id.ll_page_turning))
        assertSame(binding.llContent, firstRow.getChildAt(3).findViewById<View>(R.id.ll_content))
        assertEquals(View.GONE, binding.llBottomActionsSecondary.visibility)
        assertNull(binding.llAutoPage.parent)

        binding.applyBottomToolRows(ReadBottomToolbarSettings.visibleRows(aiHidden))
        assertEquals(View.VISIBLE, binding.llBottomActionsSecondary.visibility)
        assertSame(binding.llReadCharacters, binding.llBottomActionsSecondary.findViewById<View>(R.id.ll_read_characters))
        assertNull(binding.llAutoPage.parent)

        val scrollShown = ReadBottomToolbarSettings.updateVisibility(
            aiHidden, ReadBottomTool.SCROLL, visible = true,
        )
        binding.applyBottomToolRows(ReadBottomToolbarSettings.visibleRows(scrollShown))
        assertSame(binding.llAutoPage, binding.llBottomActionsSecondary.findViewById<View>(R.id.ll_auto_page))
        assertNull(binding.llReadCharacters.parent)
    }

    @Test
    fun secondaryItemsUseTheSameColumnsAsTheFirstRow() {
        val context = ContextThemeWrapper(
            ApplicationProvider.getApplicationContext<Context>(), R.style.AppTheme_Light,
        )
        val binding = ViewReadMenuBinding.inflate(LayoutInflater.from(context))
        val firstRow = binding.llBottomActionsPrimary
        val secondRow = binding.llBottomActionsSecondary
        val width = View.MeasureSpec.makeMeasureSpec(1003, View.MeasureSpec.EXACTLY)
        val height = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        val optionalTools = listOf(ReadBottomTool.PAGE_TURNING, ReadBottomTool.CHARACTERS, ReadBottomTool.CONTENT)

        for (secondRowSize in 1..4) {
            val hidden = optionalTools.take(4 - secondRowSize).toSet() + ReadBottomTool.SCROLL + ReadBottomTool.AI
            binding.applyBottomToolRows(ReadBottomToolbarSettings.visibleRows(hidden))

            listOf(firstRow, secondRow).forEach { row ->
                row.measure(width, height)
                row.layout(0, 0, row.measuredWidth, row.measuredHeight)
            }
            assertEquals(secondRowSize, secondRow.childCount)
            for (column in 0 until secondRowSize) {
                val primary = firstRow.getChildAt(column)
                val secondary = secondRow.getChildAt(column)
                assertEquals(primary.left, secondary.left)
                assertEquals(primary.right, secondary.right)
            }
        }
    }

    @Test
    fun appliesReaderForegroundToEveryToolIncludingAiWhileHidden() {
        val context = ContextThemeWrapper(
            ApplicationProvider.getApplicationContext<Context>(), R.style.AppTheme_Light,
        )
        val binding = ViewReadMenuBinding.inflate(LayoutInflater.from(context))
        val originalViews = sequenceOf(binding.llBottomActionsPrimary, binding.llBottomActionsSecondary)
            .flatMap { it.allViews }
            .toList()
        val labels = originalViews.filterIsInstance<TextView>()
        val icons = originalViews.filterIsInstance<ImageView>()
        assertEquals(ReadBottomTool.entries.size, labels.size)
        assertEquals(ReadBottomTool.entries.size, icons.size)

        fun assertForeground(color: Int) {
            val expectedIconFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
            labels.zip(icons).forEach { (label, icon) ->
                assertEquals("${label.text} label", color, label.currentTextColor)
                assertEquals("${label.text} icon", expectedIconFilter, icon.colorFilter)
            }
        }

        val dayForeground = 0xFF243448.toInt()
        val nightForeground = 0xFFF4F9FF.toInt()
        binding.applyBottomToolForeground(dayForeground)
        assertForeground(dayForeground)

        binding.applyBottomToolRows(ReadBottomToolbarSettings.visibleRows(aiHidden))
        assertNull(binding.llReadAi.parent)
        binding.applyBottomToolForeground(nightForeground)
        assertForeground(nightForeground)

        val (hidden, order) = ReadBottomToolbarSettings.replace(
            aiHidden + ReadBottomTool.SCROLL, ReadBottomTool.entries, ReadBottomTool.CHARACTERS, ReadBottomTool.AI,
        )
        binding.applyBottomToolRows(ReadBottomToolbarSettings.visibleRows(hidden, order))
        assertSame(binding.llReadAi, binding.llBottomActionsSecondary.findViewById<View>(R.id.ll_read_ai))
        assertForeground(nightForeground)

        binding.applyBottomToolForeground(dayForeground)
        assertForeground(dayForeground)
    }

    @Test
    fun enablingAiInAFullToolbarUsesTheChosenSlot() {
        val hidden = setOf(ReadBottomTool.AI, ReadBottomTool.SCROLL)
        assertEquals(true, ReadBottomToolbarSettings.needsReplacement(hidden, ReadBottomTool.AI))
        val (updated, order) = ReadBottomToolbarSettings.replace(
            hidden, ReadBottomTool.entries, ReadBottomTool.CHARACTERS, ReadBottomTool.AI,
        )
        val rows = ReadBottomToolbarSettings.visibleRows(updated, order)
        assertEquals(2, rows.size)
        assertEquals(ReadBottomTool.AI, rows.last().last())
        assertEquals(true, ReadBottomTool.CHARACTERS in updated)
        assertEquals(true, ReadBottomTool.MORE in rows.flatten())
    }
}
