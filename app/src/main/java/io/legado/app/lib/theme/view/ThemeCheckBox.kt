package io.legado.app.lib.theme.view

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.util.AttributeSet
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.core.widget.CompoundButtonCompat
import io.legado.app.R
import io.legado.app.ui.design.theme.NgColorMath
import io.legado.app.ui.design.theme.NgSolidButtonPalette
import io.legado.app.ui.design.theme.NgThemeResolver
import io.legado.app.utils.dpToPx

class ThemeCheckBox @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    AppCompatCheckBox(context, attrs) {

    private var isUserAction = false

    init {
        if (!isInEditMode) {
            applyCircularIndicator()
        }
    }

    /** 保留原生复选框的占位、点击和事件，只替换按钮图形。 */
    private fun applyCircularIndicator() {
        val theme = NgThemeResolver.resolve(context)
        val primary = NgSolidButtonPalette.resolveContainer(theme.colors.primary, Color.WHITE, theme.isDark)
        val diameter = 20.dpToPx()
        val original = CompoundButtonCompat.getButtonDrawable(this)
        val slotWidth = (original?.intrinsicWidth ?: 32.dpToPx()).coerceAtLeast(diameter)
        val slotHeight = (original?.intrinsicHeight ?: 32.dpToPx()).coerceAtLeast(diameter)
        fun colors(color: Int, enabledAlpha: Float, disabledAlpha: Float) = ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(NgColorMath.withAlpha(color, disabledAlpha), NgColorMath.withAlpha(color, enabledAlpha)),
        )
        val ring = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setSize(diameter, diameter)
            setStroke(1.dpToPx(), colors(theme.colors.onSurfaceVariant, 0.62f, 0.28f))
        }
        val disk = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setSize(diameter, diameter)
            setColor(colors(primary, 1f, 0.38f))
        }
        val tick = requireNotNull(AppCompatResources.getDrawable(context, R.drawable.ic_check)).mutate()
        tick.setTint(Color.WHITE)
        val pad = diameter - 15.dpToPx()
        val checked = LayerDrawable(arrayOf(disk, tick)).apply {
            setLayerInset(1, pad / 2, pad / 2, pad - pad / 2, pad - pad / 2)
        }
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), checked)
            addState(intArrayOf(), ring)
        }
        // 状态列表可以重建内部图层。由最外层固定原控件尺寸，避免对勾资源撑大选中态。
        val dx = slotWidth - diameter
        val dy = slotHeight - diameter
        buttonTintList = null
        setButtonDrawable(object : InsetDrawable(states, dx / 2, dy / 2, dx - dx / 2, dy - dy / 2) {
            override fun getIntrinsicWidth() = slotWidth
            override fun getIntrinsicHeight() = slotHeight
        })
    }

    override fun performClick(): Boolean {
        isUserAction = true
        val result = super.performClick()
        isUserAction = false
        return result
    }

    fun setOnUserCheckedChangeListener(listener: ((Boolean) -> Unit)?) {
        if (listener == null) {
            return super.setOnCheckedChangeListener(null)
        }
        super.setOnCheckedChangeListener { _, isChecked ->
            if (isUserAction) {
                listener.invoke(isChecked)
            }
        }
    }

}
