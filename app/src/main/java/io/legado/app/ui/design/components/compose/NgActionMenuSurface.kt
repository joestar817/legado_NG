package io.legado.app.ui.design.components.compose

import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.design.theme.NgThemeSnapshot

enum class NgActionMenuMaterial { STANDARD, FROSTED }

/** 在进入独立的 Popup 窗口前获取宿主，避免菜单把自己的内容录进背景。 */
@Composable
internal fun ngActionMenuBackdrop(
    material: NgActionMenuMaterial = NgActionMenuMaterial.FROSTED,
): NgActionMenuHost? = if (material == NgActionMenuMaterial.FROSTED && !NgTheme.snapshot.isEInk) {
    rememberNgActionMenuHost()
} else null

/** 延续编辑弹窗的主题色。无实时虚化时加实底色，保护菜单与下层文字的对比度。 */
internal fun resolveNgActionMenuGlassStyle(
    snapshot: NgThemeSnapshot,
    floatingStyle: NgGlassStyle? = null,
): NgGlassStyle {
    val dialog = resolveNgFloatingGlassStyle(snapshot, transparencyPercent = 10)
    if (snapshot.isEInk) return dialog
    val dark = snapshot.isDark
    val tint = Color(snapshot.colors.surfaceTint)
    val top = if (dark) dialog.containerTop else lerp(Color.White, tint, 0.04f)
    // 阅读浮窗有独立的主色浓度与透明度。默认浓度和不透明度下与普通操作菜单一致。
    val bottom = floatingStyle?.containerBottom ?: dialog.containerBottom
    return dialog.copy(
        containerTop = top.copy(alpha = 0.98f * (floatingStyle?.containerTop?.alpha ?: 1f)),
        containerBottom = bottom.copy(alpha = 0.97f * (floatingStyle?.containerBottom?.alpha ?: 1f)),
        accentGlow = dialog.edgeHighlight.copy(alpha = if (dark) 0.05f else 0.16f),
        surfaceGloss = dialog.surfaceGloss.copy(alpha = if (dark) 0.10f else 0.24f),
        contentColor = Color(snapshot.colors.onSurface),
        // 外沿与投影由同一个轮廓绘制，避免叠上弹窗原有的描边。
        shadowElevation = 0.dp,
        borderWidth = 0.dp,
        highlightWidth = 0.dp,
    )
}

internal fun ngActionMenuLiquidSpec(dark: Boolean): NgLiquidGlassSpec =
    NgLiquidGlassDefaults.spec(NgMaterialRole.OVERLAY).copy(
        blurRadius = 12.5.dp,
        refractionHeight = 3.dp,
        refractionAmount = 4.dp,
        surfaceAlphaScale = if (dark) 0.90f else 0.82f,
        accentAlphaScale = 1f,
        surfaceGlossAlphaScale = 1f,
        depthEdgeAlphaScale = 1f,
        highlightWidth = 0.dp,
    )

/** 仅装饰承载面。图标、文字、点击反馈和滚动内容均在玻璃层上方。 */
@Composable
internal fun NgActionMenuSurface(
    modifier: Modifier,
    shape: Shape,
    color: Color,
    frostedSource: NgActionMenuHost?,
    cornerRadius: Dp = NgTheme.shapes.largeDp.dp,
    contentColor: Color = contentColorFor(color),
    border: BorderStroke? = null,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp,
    content: @Composable () -> Unit,
) {
    if (frostedSource == null) {
        Surface(
            modifier = modifier,
            shape = shape,
            color = color,
            contentColor = contentColor,
            border = border,
            tonalElevation = tonalElevation,
            shadowElevation = shadowElevation,
            content = content,
        )
        return
    }

    CompositionLocalProvider(LocalNgActiveMenuHost provides frostedSource) {
        NgFrostedActionMenu(
            modifier = modifier.shadow(shadowElevation, shape, clip = false),
            shape = shape,
            cornerRadius = cornerRadius,
            source = frostedSource.page,
        ) { content() }
    }
}

/** 阅读浮窗中的操作菜单与选项共用定位，纯选项、漫画面板和墨水屏保留原有外观。 */
@Composable
internal fun NgFloatingActionMenuSurface(
    modifier: Modifier,
    cornerRadius: Dp,
    style: NgGlassStyle,
    actionMenu: Boolean = true,
    role: NgMaterialRole = NgMaterialRole.SOFT_SURFACE,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    if (!actionMenu || NgTheme.snapshot.isEInk || role == NgMaterialRole.MANGA_PANEL) {
        NgGlassSurface(
            modifier = modifier,
            shape = shape,
            style = style,
            role = role,
            liquidCornerRadius = cornerRadius,
            contentPadding = contentPadding,
            content = content,
        )
        return
    }
    NgFrostedActionMenu(
        modifier = modifier,
        shape = shape,
        cornerRadius = cornerRadius,
        // 阅读窗口提供专用的页面背景，避免把正文、工具栏或选字浮窗采样到菜单里。
        source = null,
        floatingStyle = style,
        contentPadding = contentPadding,
        content = content,
    )
}

@Composable
private fun NgFrostedActionMenu(
    modifier: Modifier,
    shape: Shape,
    cornerRadius: Dp,
    source: View?,
    floatingStyle: NgGlassStyle? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val snapshot = NgTheme.snapshot
    val style = remember(snapshot, floatingStyle) { resolveNgActionMenuGlassStyle(snapshot, floatingStyle) }
    val spec = remember(snapshot.isDark) { ngActionMenuLiquidSpec(snapshot.isDark) }
    NgVisualSurface(
        modifier = modifier,
        contentPadding = contentPadding,
        role = NgMaterialRole.OVERLAY,
        cornerRadius = cornerRadius,
        shape = shape,
        style = style,
        // Popup 使用独立窗口。由共享渲染器按屏幕坐标对齐打开菜单的页面。
        liquidBackdrop = null,
        viewBackdropSource = source,
        liquidSpecOverride = spec,
        surfaceDecoration = {
            Box(Modifier.matchParentSize().menuGlassRim(shape, snapshot.isDark))
        },
        content = content,
    )
}

private fun Modifier.menuGlassRim(shape: Shape, dark: Boolean) = drawWithCache {
    onDrawBehind(ngMenuGlassRimPainter(shape, dark, size, layoutDirection))
}

internal fun Density.ngMenuGlassRimPainter(
    shape: Shape,
    dark: Boolean,
    size: Size,
    layoutDirection: LayoutDirection,
): DrawScope.() -> Unit {
    val outline = shape.createOutline(size, layoutDirection, this)
    // 亮度沿完整对角线渐变，避免底边最后一段提前达到峰值。
    val end = Offset(size.width, size.height)
    val light = if (dark) 0.45f else 1f
    // 左上与右下两段亮边，中段退到半透明；宽一层的微光只落在轮廓内侧。
    val rim = Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.84f * light),
        0.23f to Color.White.copy(alpha = 0.62f * light),
        0.38f to Color(0xFFB9D5D7).copy(alpha = 0.30f * light),
        0.74f to Color(0xFFD0F1EE).copy(alpha = 0.36f * light),
        1f to Color.White.copy(alpha = 0.56f * light),
        end = end,
    )
    val glow = Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.38f * light),
        0.10f to Color.Transparent,
        0.66f to Color.Transparent,
        0.89f to Color.White.copy(alpha = 0.09f * light),
        1f to Color.White.copy(alpha = 0.24f * light),
        end = end,
    )
    val rimStroke = Stroke(1.6.dp.toPx())
    val glowStroke = Stroke(2.8.dp.toPx())
    return {
        drawOutline(outline, glow, style = glowStroke)
        drawOutline(outline, rim, style = rimStroke)
    }
}
