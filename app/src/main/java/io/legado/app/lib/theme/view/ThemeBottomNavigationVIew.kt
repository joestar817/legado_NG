package io.legado.app.lib.theme.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import io.legado.app.R
import io.legado.app.databinding.ViewNavigationBadgeBinding
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.FloatingBottomBarConfig
import io.legado.app.help.config.NgThemeModeStore
import io.legado.app.help.config.NgThemePresentationMode
import io.legado.app.lib.theme.Selector
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.lib.theme.getSecondaryTextColor
import io.legado.app.lib.theme.transparentNavBar
import io.legado.app.ui.widget.text.BadgeView
import io.legado.app.utils.ColorUtils
import androidx.core.graphics.drawable.toDrawable
import io.legado.app.lib.theme.elevation
import io.legado.app.ui.design.components.compose.NgLiquidGlassDefaults
import io.legado.app.ui.design.components.compose.NgMaterialRole
import io.legado.app.ui.design.components.view.NgViewLiquidGlassRenderer
import kotlin.math.roundToInt

class ThemeBottomNavigationVIew(context: Context, attrs: AttributeSet) :
    BottomNavigationView(context, attrs) {

    private val glassRenderer = NgViewLiquidGlassRenderer(this).apply {
        role = NgMaterialRole.BOTTOM_NAVIGATION
        // The traditional bar keeps its edge-to-edge rectangular shape.
        cornerRadiusPx = 0f
        drawsSurface = true
        // Stronger tint over bare wallpaper keeps the selected icon distinguishable.
        surfaceAlpha = 1f
    }

    init {
        val transparentNavBar = context.transparentNavBar
        val bgColor = context.bottomBackground
        // The traditional footer is independent of the system bar transparency.
        // E-ink retains the existing solid surface and border; other themes use the NG material.
        setBackgroundColor(if (AppConfig.isEInkMode) bgColor else Color.TRANSPARENT)
        elevation = if (AppConfig.isEInkMode) context.elevation else 0f
        setWillNotDraw(false)
        val textIsDark = ColorUtils.isColorLight(bgColor)
        val textColor = context.getSecondaryTextColor(textIsDark)
        val colorStateList = Selector.colorBuild()
            .setDefaultColor(textColor)
            .setSelectedColor(ThemeStore.accentColor(context))
            .create()
        itemIconTintList = colorStateList
        itemTextColor = colorStateList
        if (AppConfig.isEInkMode || transparentNavBar) {
            isItemHorizontalTranslationEnabled = false
            itemBackground = Color.TRANSPARENT.toDrawable()
        }

        ViewCompat.setOnApplyWindowInsetsListener(this, null)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        bindPageBackdrop()
        glassRenderer.onAttachedToWindow()
    }

    override fun onDetachedFromWindow() {
        glassRenderer.onDetachedFromWindow()
        glassRenderer.sourceView = null
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isAttachedToWindow) bindPageBackdrop()
    }

    private fun bindPageBackdrop() {
        // The traditional bar reserves space in the page, so sample the independent
        // wallpaper/gradient host rather than the pager or an ancestor containing this bar.
        glassRenderer.sourceView = if (isShown && !AppConfig.isEInkMode) {
            rootView.findViewById<View>(R.id.ng_liquid_glass_backdrop_source)
                ?.takeUnless { it === this }
        } else null
        glassRenderer.specOverride = NgLiquidGlassDefaults.spec(
            role = NgMaterialRole.BOTTOM_NAVIGATION,
            usesSoftGradient = NgThemeModeStore.current(context) == NgThemePresentationMode.SOFT_GRADIENT,
        )
        glassRenderer.surfaceColor = ContextCompat.getColor(context, R.color.ng_floating_dock_surface)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (!AppConfig.isEInkMode && !glassRenderer.draw(canvas)) {
            // Transparent visual system / Android 11 or older: same surface token and
            // opacity as the floating dock. Without a scene, use the regular theme color.
            val fallback = if (glassRenderer.sourceView != null) {
                androidx.core.graphics.ColorUtils.setAlphaComponent(
                    glassRenderer.surfaceColor,
                    (FloatingBottomBarConfig.surfaceAlpha(
                        FloatingBottomBarConfig.DEFAULT_TRANSPARENCY_PERCENT,
                    ) * 255f).roundToInt(),
                )
            } else context.bottomBackground
            canvas.drawColor(fallback)
        }
        super.onDraw(canvas)
    }

    fun addBadgeView(index: Int): BadgeView {
        //获取底部菜单view
        val menuView = getChildAt(0) as ViewGroup
        //获取第index个itemView
        val itemView = menuView.getChildAt(index) as ViewGroup
        val badgeBinding = ViewNavigationBadgeBinding.inflate(LayoutInflater.from(context))
        itemView.addView(badgeBinding.root)
        return badgeBinding.viewBadge
    }

}