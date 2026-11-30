package io.legado.app.help.config

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefString
import splitties.init.appCtx

/** 声明顺序用于默认排序，偏好通过稳定的功能标识保存。 */
enum class TextSelectionBuiltInAction(
    val key: String,
    val menuId: Int,
    @StringRes val titleRes: Int,
    @DrawableRes val iconRes: Int,
) {
    REPLACE("replace", R.id.menu_replace, R.string.replace, R.drawable.ic_text_selection_replace),
    COPY("copy", R.id.menu_copy, android.R.string.copy, R.drawable.ic_text_selection_copy),
    HIGHLIGHT("highlight", R.id.menu_bookmark, R.string.text_highlight, R.drawable.ic_text_selection_highlight),
    READ_ALOUD("read_aloud", R.id.menu_aloud, R.string.read_aloud, R.drawable.ic_text_selection_aloud),
    SEARCH("search", R.id.menu_search_content, R.string.search, R.drawable.ic_search),
    AI_PURIFY("ai_purify", R.id.menu_ai_purify, R.string.ai_purify, R.drawable.ic_text_selection_ai_purify),
    SCENE_ILLUSTRATION(
        "scene_illustration", R.id.menu_scene_illustration, R.string.reader_scene_insert_action,
        R.drawable.ic_text_selection_illustration,
    ),
    CHARACTER_CARD(
        "character_card", R.id.menu_character_card, R.string.text_selection_generate_character,
        R.drawable.ic_text_selection_character,
    ),
    DICTIONARY("dictionary", R.id.menu_dict, R.string.dict, R.drawable.ic_text_selection_dictionary),
    BROWSER("browser", R.id.menu_browser, R.string.browser, R.drawable.ic_web_outline),
    SHARE("share", R.id.menu_share_str, R.string.share, R.drawable.ic_text_selection_share),
    EDIT("edit", R.id.menu_edit_content, R.string.edit, R.drawable.ic_text_selection_edit),
}

internal enum class TextSelectionColorMode(@StringRes val titleRes: Int) {
    BLACK_WHITE(R.string.text_selection_toolbar_black_white),
    FOLLOW_FLOATING(R.string.text_selection_toolbar_follow_floating),
}

object TextSelectionActionOrder {
    private const val PREF_KEY = "textSelectionActionOrder"
    private const val DISABLED_KEY = "textSelectionDisabledActions"

    fun showText(): Boolean = appCtx.getPrefBoolean(PreferKey.textSelectionShowText, true)

    fun setShowText(showText: Boolean) = appCtx.putPrefBoolean(PreferKey.textSelectionShowText, showText)

    internal fun colorMode(): TextSelectionColorMode =
        if (appCtx.getPrefBoolean(PreferKey.textSelectionFollowFloatingPalette, false)) {
            TextSelectionColorMode.FOLLOW_FLOATING
        } else {
            TextSelectionColorMode.BLACK_WHITE
        }

    internal fun setColorMode(mode: TextSelectionColorMode) = appCtx.putPrefBoolean(
        PreferKey.textSelectionFollowFloatingPalette,
        mode == TextSelectionColorMode.FOLLOW_FLOATING,
    )

    fun disabledKeys(): Set<String> = appCtx.getPrefString(DISABLED_KEY).orEmpty()
        .split(',').filter { it.isNotEmpty() }.toSet()

    fun load(): List<TextSelectionBuiltInAction> {
        val keys = appCtx.getPrefString(PREF_KEY).orEmpty().split(',')
        val saved = keys.mapNotNull { key -> TextSelectionBuiltInAction.entries.find { it.key == key } }
        // No migration of previously saved orders: new actions simply append after
        // the saved ones and users can reorder them in settings.
        return (saved + TextSelectionBuiltInAction.entries).distinct()
    }

    fun saveOrder(actions: List<TextSelectionBuiltInAction>) {
        appCtx.putPrefString(PREF_KEY, actions.joinToString(",") { it.key })
    }

    fun setDisabledKeys(disabledKeys: Set<String>) {
        appCtx.putPrefString(DISABLED_KEY, disabledKeys.joinToString(","))
    }

    fun save(actions: List<TextSelectionBuiltInAction>, disabledKeys: Set<String>) {
        saveOrder(actions)
        setDisabledKeys(disabledKeys)
    }
}
