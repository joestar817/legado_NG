package io.legado.app.ui.main.bookshelf.motion

import android.graphics.RectF
import android.view.View
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider

/** Keep the layout handle, never a stream of scroll positions or the Book object. */
internal class ShelfCoverAnchor(val bookUrl: String, val view: View) {
    var coordinates: LayoutCoordinates? = null
    var returning by mutableStateOf(false)

    fun window(activityWindow: Window): Window? {
        if (view.rootView === activityWindow.decorView) return activityWindow
        return (view.parent as? DialogWindowProvider)?.window
    }

    fun bounds(): RectF? {
        val position = coordinates?.takeIf { it.isAttached } ?: return null
        val box = position.boundsInWindow()
        // Do not animate a sliver cut off by the toolbar or an offscreen list.
        if (box.width < position.size.width * .95f || box.height < position.size.height * .95f ||
            box.width < 2f || box.height < 2f
        ) return null
        return RectF(box.left, box.top, box.right, box.bottom)
    }
}

@Composable
internal fun rememberShelfCoverAnchor(bookUrl: String): ShelfCoverAnchor {
    val view = LocalView.current
    return remember(view, bookUrl) { ShelfCoverAnchor(bookUrl, view) }
}

internal fun Modifier.shelfCoverAnchor(anchor: ShelfCoverAnchor): Modifier =
    onPlaced { anchor.coordinates = it }.drawWithContent {
        if (!anchor.returning) drawContent()
    }
