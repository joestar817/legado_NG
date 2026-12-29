package io.legado.app.ui.main

import android.graphics.drawable.Drawable
import android.view.View
import android.widget.ImageView
import io.legado.app.databinding.ActivityMainBinding
import io.legado.app.ui.design.components.view.NgFloatingTabItem
import io.legado.app.ui.design.theme.NgColorScheme

/** Keep menu selection, hit targets and badges intact. Only the two moving icons participate. */
internal class MainPageTabMotion(
    private val binding: ActivityMainBinding,
    private val menuId: (Int) -> Int,
) {
    private class Artwork(val normal: Drawable, val selected: Drawable)

    private var items: List<NgFloatingTabItem> = emptyList()
    private var artwork: List<Artwork?> = emptyList()
    private var palette: NgColorScheme? = null
    private var floating = false
    private var pair = -1
    private var left: SwipeIcon? = null
    private var right: SwipeIcon? = null
    private var idleAlpha = 1f
    private var activeScale = 1f
    val enabled: Boolean get() = palette != null

    fun bind(items: List<NgFloatingTabItem>) {
        this.items = items
        configure(palette)
    }

    /** Resolve theme colors and prepare the small vectors when binding, never on a drag frame. */
    fun configure(colors: NgColorScheme?) {
        clear()
        palette = colors
        if (colors == null) {
            artwork = emptyList()
            return
        }
        floating = binding.floatingBottomNavigationContainer.visibility == View.VISIBLE
        val tint = if (floating) null else binding.bottomNavigationView.itemIconTintList
        val normalColor = tint?.defaultColor ?: colors.onSurface
        val selectedColor = tint?.getColorForState(
            intArrayOf(android.R.attr.state_enabled, android.R.attr.state_selected, android.R.attr.state_checked),
            colors.primary,
        ) ?: colors.primary
        val context = binding.root.context
        artwork = items.map { item ->
            // Custom theme icons share one bitmap across both states. Keep the actual image.
            if (item.iconDrawable != null) return@map null
            val normal = item.iconRes?.let(context::getDrawable)?.mutate() ?: return@map null
            val selected = item.selectedIconRes?.let(context::getDrawable)?.mutate() ?: return@map null
            if (item.tintIcon) {
                normal.setTint(normalColor)
                selected.setTint(selectedColor)
            }
            Artwork(normal, selected)
        }
    }

    fun scroll(position: Int, progress: Float) {
        if (progress <= 0f || progress >= 1f || position !in 0 until artwork.lastIndex) {
            clear()
            return
        }
        if (position != pair) {
            clear()
            val bar = binding.floatingBottomNavigation
            val idle = if (bar.selectedIndex == position) position + 1 else position
            activeScale = if (floating) bar.iconAt(bar.selectedIndex)?.scaleX ?: 1f else 1f
            idleAlpha = if (floating) bar.iconAt(idle)?.alpha ?: 1f else 1f
            left = icon(position)
            right = icon(position + 1)
            pair = position
        }
        left?.applyWeight(1f - progress)
        right?.applyWeight(progress)
    }

    fun clear() {
        left?.restore()
        right?.restore()
        left = null
        right = null
        pair = -1
    }

    private fun icon(index: Int): SwipeIcon? {
        val view = if (floating) {
            binding.floatingBottomNavigation.iconAt(index)
        } else {
            binding.bottomNavigationView.findViewById<View>(menuId(index))
                ?.findViewById<ImageView>(com.google.android.material.R.id.navigation_bar_item_icon_view)
        } ?: return null
        if (view.width == 0 || view.height == 0) return null
        return SwipeIcon(view, artwork[index])
    }

    private inner class SwipeIcon(private val view: ImageView, private val art: Artwork?) {
        private val alpha = view.alpha
        private val imageAlpha = view.imageAlpha
        private val scale = view.scaleX

        init {
            if (art != null) {
                art.normal.setBounds(0, 0, view.width, view.height)
                art.selected.setBounds(0, 0, view.width, view.height)
                view.imageAlpha = 0
                view.overlay.add(art.normal)
                view.overlay.add(art.selected)
            }
        }

        fun applyWeight(weight: Float) {
            if (art != null) {
                art.normal.alpha = (255f * idleAlpha * (1f - weight)).toInt()
                art.selected.alpha = (255f * weight).toInt()
                view.alpha = 1f
            } else if (idleAlpha < 1f) {
                view.alpha = idleAlpha + (1f - idleAlpha) * weight
            } else {
                // Traditional custom icons are opaque at both ends of the gesture.
                view.alpha = 1f - .75f * weight * (1f - weight) * (1f - weight)
            }
            view.scaleX = 1f + (activeScale - 1f) * weight
            view.scaleY = view.scaleX
        }

        fun restore() {
            if (art != null) {
                view.overlay.remove(art.normal)
                view.overlay.remove(art.selected)
                view.imageAlpha = imageAlpha
            }
            view.alpha = alpha
            view.scaleX = scale
            view.scaleY = scale
        }
    }
}
