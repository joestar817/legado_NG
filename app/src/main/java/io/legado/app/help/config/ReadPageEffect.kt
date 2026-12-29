package io.legado.app.help.config

import androidx.annotation.StringRes
import io.legado.app.R
import io.legado.app.constant.PageAnim

/** Stored keys are independent of both the presentation order and translated labels. */
internal enum class ReadPageEffect(val key: String, @get:StringRes val label: Int, val movesPaper: Boolean) {
    CURL("curl", R.string.read_effect_curl, true),
    GLIDE("glide", R.string.read_effect_glide, true),
    FAN("fan", R.string.read_effect_fan, true),
    INK("ink", R.string.read_effect_ink, false),
    FIREFLIES("fireflies", R.string.read_effect_fireflies, false),
    LINES("lines", R.string.read_effect_lines, false);

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: CURL
        fun speed(value: Float) = if (value.isFinite()) value.coerceIn(.5f, 2f) else 1f
    }
}

/** Keep the existing persisted values for scrolling (3) and no animation (4). */
internal val manualPageModes = listOf(
    PageAnim.coverPageAnim to R.string.page_anim_cover,
    PageAnim.slidePageAnim to R.string.page_anim_slide,
    PageAnim.simulationPageAnim to R.string.page_anim_simulation,
    PageAnim.effectPageAnim to R.string.page_anim_effect,
    PageAnim.scrollPageAnim to R.string.page_anim_scroll,
    PageAnim.noAnim to R.string.page_anim_none,
)
