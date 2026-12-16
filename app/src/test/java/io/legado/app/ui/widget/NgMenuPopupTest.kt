package io.legado.app.ui.widget

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.appcompat.widget.PopupMenu
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class NgMenuPopupTest {
    private val context by lazy {
        ContextThemeWrapper(
            ApplicationProvider.getApplicationContext<Application>(),
            androidx.appcompat.R.style.Theme_AppCompat
        )
    }

    private fun newMenu(resource: Int): Menu =
        PopupMenu(context, View(context)).apply { inflate(resource) }.menu

    @Test
    fun webSourceActionsFollowPreparationOnEveryOpen() {
        val menu = newMenu(R.menu.web_view)
        val sourceIds = listOf(R.id.menu_disable_source, R.id.menu_delete_source)
        val initial = NgMenuPopup.preparedOverflowItemIds(menu, false) {}
        assertFalse(initial.any { it in sourceIds })
        assertFalse(R.id.menu_web_refresh in initial)
        assertFalse(R.id.menu_ok in initial)

        fun open(hasSource: Boolean) = NgMenuPopup.preparedOverflowItemIds(menu, false) {
            sourceIds.forEach { requireNotNull(menu.findItem(it)).isVisible = hasSource }
        }
        assertEquals(initial + sourceIds, open(true))
        assertEquals(initial, open(false))
        assertEquals(initial + sourceIds, open(true))
    }

    @Test
    fun progressActionsAppearInXmlOrderAfterWebDavBecomesAvailable() {
        val menu = newMenu(R.menu.book_read)
        fun open() = NgMenuPopup.preparedOverflowItemIds(menu, false) {}
        val initial = open()
        val progressIds = listOf(R.id.menu_get_progress, R.id.menu_cover_progress)
        assertFalse(initial.any { it in progressIds })
        progressIds.forEach { requireNotNull(menu.findItem(it)).isVisible = true }

        val visible = open()
        val position = initial.indexOf(R.id.menu_edit_content) + 1
        assertEquals(initial.toMutableList().apply { addAll(position, progressIds) }, visible)
        val rows = with(NgMenuPopup) { menu.toPopupItems(itemIds = visible) }
        assertEquals(
            listOf(R.drawable.ic_menu_tabler_cloud_download, R.drawable.ic_menu_tabler_cloud_upload),
            rows.filter { it.itemId in progressIds }.map { it.iconRes }
        )
        progressIds.forEach { requireNotNull(menu.findItem(it)).isVisible = false }
        assertEquals(initial, open())
    }

    @Test
    fun preparationPreservesToolbarAndSubmenuBoundaries() {
        val menu = newMenu(R.menu.web_view).apply {
            clear()
            add(0, R.id.menu_more, 0, "More")
            add(0, R.id.menu_search, 1, "Search").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            add(0, R.id.menu_save, 2, "Save").actionView = View(context)
            addSubMenu(0, R.id.menu_sort, 3, "Sort").add("Name")
        }
        assertEquals(emptyList<Int>(), NgMenuPopup.preparedOverflowItemIds(menu, false) {})
        assertEquals(listOf(R.id.menu_sort), NgMenuPopup.preparedOverflowItemIds(menu, true) {})
    }
}
