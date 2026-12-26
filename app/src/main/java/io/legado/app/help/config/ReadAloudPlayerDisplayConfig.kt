package io.legado.app.help.config

import io.legado.app.constant.PreferKey
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.putPrefBoolean
import splitties.init.appCtx

internal enum class ReadAloudPlayerBackground {
    SOFT_LIGHT, COVER_FILL, MOTION,
}

data class ReadAloudPlayerDisplaySettings(
    val showPageIndicator: Boolean = true,
    val showCover: Boolean = true,
    val showBookName: Boolean = true,
    val showSubtitle: Boolean = true,
    val immersive: Boolean = false,
    val immersiveSubtitle: Boolean = true,
    val softLight: Boolean = true,
    val liquidDrawer: Boolean = true,
) {
    val activeSubtitle: Boolean get() = if (immersive) immersiveSubtitle else showSubtitle

    internal fun background(motionEnabled: Boolean): ReadAloudPlayerBackground = when {
        motionEnabled -> ReadAloudPlayerBackground.MOTION
        softLight -> ReadAloudPlayerBackground.SOFT_LIGHT
        else -> ReadAloudPlayerBackground.COVER_FILL
    }
}

object ReadAloudPlayerDisplayConfig {

    var immersive: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readAloudPlayerImmersive, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.readAloudPlayerImmersive, value)

    var immersiveSubtitle: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readAloudPlayerImmersiveSubtitle, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.readAloudPlayerImmersiveSubtitle, value)

    var softLight: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readAloudPlayerSoftLight, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.readAloudPlayerSoftLight, value)

    // 沿用原有偏好。选择动效保留上一款静态背景，选择静态背景保留动效包和各自的强度。
    internal fun selectBackground(background: ReadAloudPlayerBackground) {
        if (background != ReadAloudPlayerBackground.MOTION) {
            softLight = background == ReadAloudPlayerBackground.SOFT_LIGHT
        }
        ListeningMotionConfig.enabled = background == ReadAloudPlayerBackground.MOTION
    }

    var liquidDrawer: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readAloudPlayerLiquidDrawer, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.readAloudPlayerLiquidDrawer, value)

    var showPageIndicator: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readAloudPlayerShowPageIndicator, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.readAloudPlayerShowPageIndicator, value)

    var showCover: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readAloudPlayerShowCover, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.readAloudPlayerShowCover, value)

    var showBookName: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readAloudPlayerShowBookName, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.readAloudPlayerShowBookName, value)

    var showSubtitle: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readAloudPlayerShowSubtitle, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.readAloudPlayerShowSubtitle, value)

    // 录制有声书沿用共享显示开关，独立的播放器样式只供文字朗读使用。
    fun forReadAloud() = current().copy(
        immersive = immersive,
        immersiveSubtitle = immersiveSubtitle,
        softLight = softLight,
        liquidDrawer = liquidDrawer,
    )

    fun current() = ReadAloudPlayerDisplaySettings(
        showPageIndicator = showPageIndicator,
        showCover = showCover,
        showBookName = showBookName,
        showSubtitle = showSubtitle,
        liquidDrawer = false,
    )
}
