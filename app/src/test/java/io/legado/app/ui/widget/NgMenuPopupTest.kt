package io.legado.app.ui.widget

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.widget.PopupWindow
import androidx.appcompat.widget.ActionMenuView
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.Toolbar
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun hardwareMenuKeyOnlyOpensOnUncancelledReleaseOfABoundToolbar() {
        val toolbar = Toolbar(context)
        val button = object : View(context) {
            override fun isShown() = true
        }
        toolbar.addView(ActionMenuView(context).apply {
            addView(button, ActionMenuView.LayoutParams(48, 48).apply { isOverflowButton = true })
        })
        val down = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU)
        val up = KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MENU)
        assertFalse(NgMenuPopup.dispatchMenuKey(toolbar, up))

        val menu = newMenu(R.menu.web_view)
        var preparations = 0
        NgMenuPopup.bindToolbarMenu(context, toolbar, menu, prepareMenu = {
            preparations++
            // A menu that becomes empty must not fall through to AppCompat.
            repeat(menu.size()) { menu.getItem(it).isVisible = false }
        }) {}
        assertFalse(NgMenuPopup.dispatchMenuKey(toolbar, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK)))
        assertTrue(NgMenuPopup.dispatchMenuKey(toolbar, down))
        assertTrue(NgMenuPopup.dispatchMenuKey(toolbar, KeyEvent.changeFlags(up, KeyEvent.FLAG_CANCELED)))
        assertEquals(0, preparations)
        assertTrue(NgMenuPopup.dispatchMenuKey(toolbar, down))
        assertTrue(NgMenuPopup.dispatchMenuKey(toolbar, up))
        assertEquals(1, preparations)

        toolbar.layout(0, 0, 320, 64)
        assertTrue(button.performClick())
        assertEquals(2, preparations)
        button.layout(0, 0, 48, 48)
        fun dispatch(action: Int, y: Float) {
            val event = MotionEvent.obtain(0, 0, action, 22f, y, 0)
            try {
                button.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
        dispatch(MotionEvent.ACTION_DOWN, 22f)
        dispatch(MotionEvent.ACTION_MOVE, 172f)
        dispatch(MotionEvent.ACTION_CANCEL, 172f)
        assertEquals(3, preparations)
    }

    @Test
    fun dragSelectsOnlyThePressedActionAndRespectsCancellation() {
        val anchor = View(context).apply { layout(0, 0, 48, 48) }
        var clicks = 0
        var opens = 0
        var dismissed = 0
        val row = object : View(context) {
            override fun isShown() = true
            override fun getLocationOnScreen(outLocation: IntArray) {
                outLocation[0] = 100
                outLocation[1] = 200
            }
        }.apply {
            layout(0, 0, 160, 48)
            setOnClickListener { clicks++ }
        }
        val listener = NgOverflowMenuTouchListener {
            opens++
            object : PopupWindow(row, 160, 48) {
                override fun isShowing() = contentView != null
                override fun dismiss() { dismissed++ }
            }
        }
        fun send(action: Int, x: Float, y: Float): Boolean {
            val event = MotionEvent.obtain(0, 0, action, x, y, 0)
            return try {
                listener.onTouch(anchor, event)
            } finally {
                event.recycle()
            }
        }
        fun drag() {
            assertFalse(send(MotionEvent.ACTION_DOWN, 24f, 24f))
            assertTrue(send(MotionEvent.ACTION_MOVE, 24f, 160f))
            assertTrue(send(MotionEvent.ACTION_MOVE, 110f, 210f))
            assertTrue(row.isPressed)
        }

        assertFalse(send(MotionEvent.ACTION_DOWN, 24f, 24f))
        assertFalse(send(MotionEvent.ACTION_MOVE, 25f, 25f))
        assertFalse(send(MotionEvent.ACTION_UP, 25f, 25f))
        assertEquals(0, opens)
        drag()
        assertTrue(send(MotionEvent.ACTION_CANCEL, 110f, 210f))
        assertFalse(row.isPressed)
        drag()
        assertTrue(send(MotionEvent.ACTION_UP, 30f, 210f))
        assertEquals(2, dismissed)
        // Opening and releasing before a row is highlighted must not activate it.
        assertFalse(send(MotionEvent.ACTION_DOWN, 24f, 24f))
        assertTrue(send(MotionEvent.ACTION_MOVE, 24f, 160f))
        assertTrue(send(MotionEvent.ACTION_UP, 110f, 210f))
        assertEquals(0, clicks)
        drag()
        assertTrue(send(MotionEvent.ACTION_UP, 110f, 210f))
        assertFalse(row.isPressed)
        assertEquals(1, clicks)
        assertEquals(4, opens)
    }
}
