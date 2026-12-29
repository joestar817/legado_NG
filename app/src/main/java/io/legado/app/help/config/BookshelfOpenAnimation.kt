package io.legado.app.help.config

import androidx.core.content.edit
import io.legado.app.utils.defaultSharedPreferences
import splitties.init.appCtx
import kotlin.math.roundToInt

internal enum class BookshelfOpenStyle(val value: Int, val openMs: Int, val closeMs: Int) {
    SPINE(0, 440, 330),
    LEAVES(1, 600, 380),
    PUSH(2, 240, 180);

    companion object {
        fun fromValue(value: Int) = entries.firstOrNull { it.value == value } ?: SPINE
    }
}

/** All shelf layouts use the same speed, independently of grid effects and in-reader page turns. */
internal data class BookshelfOpenAnimation(
    val enabled: Boolean = true,
    val style: BookshelfOpenStyle = BookshelfOpenStyle.SPINE,
    val speed: Int = DEFAULT_SPEED,
    val close: Boolean = true,
) {
    fun durationMs(opening: Boolean): Long {
        val duration = if (opening) style.openMs else style.closeMs
        return (duration * 100f / normalizeSpeed(speed)).roundToInt().toLong()
    }

    companion object {
        const val MIN_SPEED = 25
        const val MAX_SPEED = 100
        const val STEP = 5
        const val DEFAULT_SPEED = 50

        fun normalizeSpeed(value: Int): Int =
            (value.coerceIn(MIN_SPEED, MAX_SPEED).toFloat() / STEP).roundToInt() * STEP
    }
}

internal object BookshelfOpenAnimationStore {
    private const val ENABLED = "bookshelfOpenAnimation"
    private const val STYLE = "bookshelfOpenStyle"
    private const val SPEED = "bookshelfOpenSpeedPercent"
    private const val CLOSE = "bookshelfCloseAnimation"

    fun read(): BookshelfOpenAnimation = with(appCtx.defaultSharedPreferences) {
        val defaults = BookshelfOpenAnimation()
        BookshelfOpenAnimation(
            enabled = getBoolean(ENABLED, defaults.enabled),
            style = BookshelfOpenStyle.fromValue(getInt(STYLE, defaults.style.value)),
            speed = BookshelfOpenAnimation.normalizeSpeed(getInt(SPEED, defaults.speed)),
            close = getBoolean(CLOSE, defaults.close),
        )
    }

    fun save(animation: BookshelfOpenAnimation) {
        appCtx.defaultSharedPreferences.edit {
            putBoolean(ENABLED, animation.enabled)
            putInt(STYLE, animation.style.value)
            putInt(SPEED, animation.speed)
            putBoolean(CLOSE, animation.close)
        }
    }
}
