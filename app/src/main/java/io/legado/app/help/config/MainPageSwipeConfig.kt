package io.legado.app.help.config

import android.animation.ValueAnimator
import android.os.Build
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefInt
import splitties.init.appCtx

/** Main tabs only. BookshelfGestureConfig still decides which pager owns the gesture. */
internal enum class MainPageSwipeStyle(val value: Int) {
    CLASSIC(0), FLOAT(1), STACK(2), ROTATE(3), PARALLAX(4);

    companion object {
        fun fromValue(value: Int) = entries.firstOrNull { it.value == value } ?: CLASSIC
    }
}

internal object MainPageSwipeConfig {
    private const val STYLE = "mainPageSwipeStyle"
    private const val LINK_TABS = "mainPageSwipeLinkTabs"

    fun canAnimate(isEInk: Boolean): Boolean =
        !isEInk && (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled())

    var style: MainPageSwipeStyle
        get() = MainPageSwipeStyle.fromValue(appCtx.getPrefInt(STYLE, 0))
        set(value) = appCtx.putPrefInt(STYLE, value.value)

    var linkTabs: Boolean
        get() = appCtx.getPrefBoolean(LINK_TABS, true)
        set(value) = appCtx.putPrefBoolean(LINK_TABS, value)
}
