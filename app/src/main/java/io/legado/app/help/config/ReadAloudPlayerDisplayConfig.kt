package io.legado.app.help.config

import androidx.core.content.edit
import io.legado.app.constant.PreferKey
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.putPrefBoolean
import splitties.init.appCtx

internal enum class ReadAloudPlayerBackground {
    SOFT_LIGHT, COVER_FILL, MOTION,
}

data class ReadAloudDialogueSettings(
    val separateSides: Boolean = true,
    val reveal: Boolean = false,
    val avatarSize: Int = 40,
    val fontSize: Int = 17,
    val transparency: Int = 80,
)

data class ReadAloudPlayerDisplaySettings(
    val showPageIndicator: Boolean = true,
    val showCover: Boolean = true,
    val showBookName: Boolean = true,
    val showSubtitle: Boolean = true,
    val autoHideControls: Boolean = false,
    val simpleSubtitle: Boolean = false,
    val softLight: Boolean = true,
    val liquidDrawer: Boolean = true,
    val dialogue: ReadAloudDialogueSettings? = null,
) {
    internal fun background(motionEnabled: Boolean): ReadAloudPlayerBackground = when {
        motionEnabled -> ReadAloudPlayerBackground.MOTION
        softLight -> ReadAloudPlayerBackground.SOFT_LIGHT
        else -> ReadAloudPlayerBackground.COVER_FILL
    }
}

object ReadAloudPlayerDisplayConfig {

    internal fun saveDialogue(settings: ReadAloudDialogueSettings) {
        appCtx.defaultSharedPreferences.edit {
            putBoolean(PreferKey.readAloudDialogueSides, settings.separateSides)
            putBoolean(PreferKey.readAloudDialogueReveal, settings.reveal)
            putInt(PreferKey.readAloudDialogueAvatar, settings.avatarSize)
            putInt(PreferKey.readAloudDialogueFont, settings.fontSize)
            putInt(PreferKey.readAloudDialogueTransparency, settings.transparency)
        }
    }

    private fun dialogueSettings(): ReadAloudDialogueSettings? {
        if (!AppConfig.readAloudMultiRole) return null
        val prefs = appCtx.defaultSharedPreferences
        val defaults = ReadAloudDialogueSettings()
        return ReadAloudDialogueSettings(
            separateSides = prefs.getBoolean(PreferKey.readAloudDialogueSides, defaults.separateSides),
            reveal = prefs.getBoolean(PreferKey.readAloudDialogueReveal, defaults.reveal),
            avatarSize = prefs.getInt(PreferKey.readAloudDialogueAvatar, defaults.avatarSize).coerceIn(32, 52),
            fontSize = prefs.getInt(PreferKey.readAloudDialogueFont, defaults.fontSize).coerceIn(14, 23),
            transparency = prefs.getInt(PreferKey.readAloudDialogueTransparency, defaults.transparency).coerceIn(0, 100),
        )
    }

    var autoHideControls: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readAloudPlayerAutoHideControls, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.readAloudPlayerAutoHideControls, value)

    var simpleSubtitle: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.readAloudPlayerSimpleSubtitle, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.readAloudPlayerSimpleSubtitle, value)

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

    // 录制有声书只使用 current() 的共享显示开关。
    fun forReadAloud() = current().copy(
        autoHideControls = autoHideControls,
        simpleSubtitle = simpleSubtitle,
        dialogue = dialogueSettings(),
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
