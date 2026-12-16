package io.legado.app.ui.design.components.view

import android.graphics.Canvas
import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgGlassStyle
import io.legado.app.ui.design.components.compose.NgMaterialRole
import io.legado.app.ui.design.components.compose.ngActionMenuLiquidSpec
import io.legado.app.ui.design.components.compose.ngGlassLayerPainter
import io.legado.app.ui.design.components.compose.ngMenuGlassRimPainter
import io.legado.app.ui.design.components.compose.resolveNgActionMenuGlassStyle
import io.legado.app.ui.design.components.compose.resolveNgLiquidGlassStyle
import io.legado.app.ui.design.theme.NgThemeSnapshot
import io.legado.app.ui.design.theme.findNgWindowVisualSystemOwner

/** PopupWindow 会在挂窗前测量菜单。只复用绘制逻辑，尺寸和滚动仍由原来的内容 View 决定。 */
internal class NgActionMenuFrame(
    content: View,
    snapshot: NgThemeSnapshot,
    radius: Dp,
    floatingStyle: NgGlassStyle? = null,
) : FrameLayout(content.context) {
    private val density = Density(resources.displayMetrics.density)
    private val radiusPx = with(density) { radius.toPx() }
    private val shape = RoundedCornerShape(radius)
    private val dark = snapshot.isDark
    private val spec = ngActionMenuLiquidSpec(dark)
    private val style = resolveNgActionMenuGlassStyle(snapshot, floatingStyle)
    private val renderer = NgViewLiquidGlassRenderer(this).apply {
        role = NgMaterialRole.OVERLAY
        specOverride = spec
        cornerRadiusPx = radiusPx
    }
    private val drawScope = CanvasDrawScope()
    private var paintedSize = Size.Zero
    private var paintedLiquid = false
    private lateinit var body: DrawScope.() -> Unit
    private lateinit var rim: DrawScope.() -> Unit

    init {
        setWillNotDraw(false)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }
        clipToOutline = true
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun bindBackdrop(anchor: View) {
        val window = anchor.context.findNgWindowVisualSystemOwner()
        renderer.visualSystemOverride = window?.windowVisualSystem
        // 只采样页面声明的背景，避免重绘整个浏览器或阅读窗口。
        renderer.sourceView = window?.windowLiquidGlassBackdropSource
            ?: anchor.rootView.findViewById(R.id.ng_liquid_glass_backdrop_source)
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val size = Size(width.toFloat(), height.toFloat())
        val liquid = renderer.draw(canvas)
        val direction = if (layoutDirection == LAYOUT_DIRECTION_RTL) LayoutDirection.Rtl else LayoutDirection.Ltr
        if (size != paintedSize || liquid != paintedLiquid) {
            val surface = if (liquid) resolveNgLiquidGlassStyle(style, spec) else style
            body = density.ngGlassLayerPainter(shape, surface, null, size, direction)
            rim = density.ngMenuGlassRimPainter(shape, dark, size, direction)
            paintedSize = size
            paintedLiquid = liquid
        }
        drawScope.draw(density, direction, ComposeCanvas(canvas), size) {
            body()
            rim()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        renderer.onAttachedToWindow()
    }

    override fun onDetachedFromWindow() {
        renderer.onDetachedFromWindow()
        renderer.sourceView = null
        super.onDetachedFromWindow()
    }
}
