package io.legado.app.ui.design.components.compose

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.materialkolor.hct.Hct
import io.legado.app.ui.design.theme.NgColorMath
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import io.legado.app.ui.design.theme.NgThemeSnapshot

/** 只在听书窗口的液态抽屉内提供，不改变播放器和其它窗口的卡片、开关。 */
internal val LocalNgListeningDrawerGlass = staticCompositionLocalOf { false }

/** 播放器底图始终偏暗。玻璃明度由应用日夜决定，封面只提供色相。 */
internal object NgListeningDrawerGlass {
    fun snapshot(app: NgThemeSnapshot, seed: Int): NgThemeSnapshot {
        if (app.isEInk) return app
        val dark = app.isDark
        val hue = Hct.fromInt(seed).hue
        fun tone(chroma: Double, light: Double, night: Double): Int =
            Hct.from(hue, chroma, if (dark) night else light).toInt()

        val top = tone(if (dark) 26.0 else 18.0, 94.0, 25.0)
        val bottom = tone(26.0, 90.0, 28.0)
        val card = tone(if (dark) 23.0 else 4.0, 99.0, 16.0)
        val accent = tone(36.0, 24.0, 94.0)
        val selected = tone(28.0, 83.0, 32.0)
        val theme = NgThemeResolver.resolve(
            NgLegacyThemeInput(
                primaryColor = top,
                accentColor = accent,
                backgroundColor = top,
                bottomBackground = card,
                errorColor = app.colors.error,
                isDark = dark,
                isEInk = false,
            )
        )
        // 倍速刻度、目录、配乐和分组标题会直接落在玻璃上，不能只按卡片底色计算对比度。
        return theme.copy(colors = theme.colors.copy(
            drawerContainer = bottom,
            cardContainer = card,
            surfaceTint = tone(42.0, 50.0, 84.0),
            onSurface = tone(12.0, 13.0, 98.0),
            onSurfaceVariant = tone(17.0, 23.0, 94.0),
            primaryContainer = selected,
            onPrimaryContainer = NgColorMath.contentColorFor(selected),
            selectedContainer = selected,
        ))
    }

    fun cardAlpha(dark: Boolean): Float = if (dark) .54f else .72f

    fun style(theme: NgThemeSnapshot, base: NgGlassStyle): NgGlassStyle {
        val colors = theme.colors
        return base.copy(
            containerTop = Color(colors.background).copy(alpha = base.containerTop.alpha),
            containerBottom = Color(colors.drawerContainer).copy(alpha = base.containerBottom.alpha),
            contentColor = Color(colors.onSurface),
        )
    }

    // 沿用 OVERLAY 的背景采样和折射。白天抬亮深色底图，夜间限制动效亮斑对小字的影响。
    fun spec(dark: Boolean): NgLiquidGlassSpec =
        NgLiquidGlassDefaults.spec(NgMaterialRole.OVERLAY).copy(
            blurRadius = 9.dp,
            surfaceAlphaScale = if (dark) .82f else .75f,
            saturation = if (dark) 1.32f else 1.5f,
            highlightAlphaScale = if (dark) .60f else .88f,
        )
}
