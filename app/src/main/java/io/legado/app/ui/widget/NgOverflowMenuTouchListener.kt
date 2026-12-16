package io.legado.app.ui.widget

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.PopupWindow

/** 点击仍由按钮处理。单指拖出触摸容差后，把同一次手势交给 NG 操作菜单。 */
internal class NgOverflowMenuTouchListener(
    private val open: (View) -> PopupWindow?,
) : View.OnTouchListener {
    private val location = IntArray(2)
    private var tracking = false
    private var popup: PopupWindow? = null
    private var pressedRow: View? = null
        set(value) {
            if (field === value) return
            field?.isPressed = false
            field = value
            value?.isPressed = true
        }

    override fun onTouch(anchor: View, event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            reset()?.dismiss()
            tracking = anchor.isEnabled
            return false
        }
        val window = popup
        if (window == null) {
            if (action != MotionEvent.ACTION_MOVE || !tracking || event.pointerCount != 1) {
                tracking = false
                return false
            }
            val slop = ViewConfiguration.get(anchor.context).scaledTouchSlop
            if (event.x >= -slop && event.x < anchor.width + slop &&
                event.y >= -slop && event.y < anchor.height + slop
            ) return false

            tracking = false
            val opened = open(anchor) ?: return false
            popup = opened
            opened.setOnDismissListener { if (popup === opened) reset() }
            anchor.parent?.requestDisallowInterceptTouchEvent(true)
            // 结束按钮自己的按压反馈和待触发的长按，防止松手时再次打开。
            val cancel = MotionEvent.obtain(event)
            try {
                cancel.action = MotionEvent.ACTION_CANCEL
                anchor.onTouchEvent(cancel)
            } finally {
                cancel.recycle()
            }
            return true
        }

        if (!window.isShowing || event.pointerCount != 1 || action == MotionEvent.ACTION_CANCEL) {
            reset()?.dismiss()
            return true
        }
        val content = window.contentView
        val row = content.actionRowAt(event.rawX, event.rawY)
        if (action == MotionEvent.ACTION_MOVE) {
            pressedRow = row
        } else if (action == MotionEvent.ACTION_UP) {
            val select = row != null && row === pressedRow
            reset()
            // 快速划出时弹层可能还在布局，不让刚出现在手指下的操作被误选。
            if (select) {
                row.performClick()
            } else if (row == null && content.isLaidOut) {
                window.dismiss()
            }
        }
        return true
    }

    private fun reset(): PopupWindow? {
        tracking = false
        pressedRow = null
        val window = popup
        popup = null
        return window
    }

    // 触发按钮和菜单不在同一窗口。逐层检查屏幕边界，排除滚动区域外的行和分隔线。
    private fun View.actionRowAt(x: Float, y: Float): View? {
        if (!isShown || !isEnabled) return null
        getLocationOnScreen(location)
        if (x < location[0] || x >= location[0] + width ||
            y < location[1] || y >= location[1] + height
        ) return null
        if (isClickable && hasOnClickListeners()) return this
        if (this is ViewGroup) {
            for (index in 0 until childCount) {
                getChildAt(index).actionRowAt(x, y)?.let { return it }
            }
        }
        return null
    }
}
