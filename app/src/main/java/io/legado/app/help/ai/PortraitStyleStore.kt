package io.legado.app.help.ai

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.annotations.SerializedName
import io.legado.app.R
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.GSONStrict
import io.legado.app.utils.fromJsonArray
import java.util.UUID

internal data class PortraitStyle(
    @SerializedName("id") val id: String,
    @SerializedName("name") val name: String,
    @SerializedName("prompt") val prompt: String,
    @SerializedName("enabled") val enabled: Boolean = true,
)

internal object PortraitStyleStore {
    private const val PREFERENCES_NAME = "portrait-generation-styles"
    private const val STYLES_KEY = "styles"

    @Synchronized
    fun list(context: Context): List<PortraitStyle> = read(context, preferences(context))

    fun lastUsedStyleId(context: Context, workKey: String): String? =
        preferences(context).getString(lastUsedKey(workKey), null)

    fun recordUsedStyle(context: Context, workKey: String, styleId: String) {
        preferences(context).edit().putString(lastUsedKey(workKey), styleId).apply()
    }

    private fun lastUsedKey(workKey: String) = "lastUsed:${MD5Utils.md5Encode(workKey)}"

    fun save(context: Context, id: String?, name: String, prompt: String): List<PortraitStyle> {
        val trimmedName = name.trim()
        val trimmedPrompt = prompt.trim()
        require(trimmedName.isNotEmpty() && trimmedPrompt.isNotEmpty())
        return update(context) { styles ->
            if (id == null) {
                styles + PortraitStyle(UUID.randomUUID().toString(), trimmedName, trimmedPrompt)
            } else {
                styles.map { style ->
                    if (style.id == id) style.copy(name = trimmedName, prompt = trimmedPrompt) else style
                }
            }
        }
    }

    fun setEnabled(context: Context, ids: Set<String>, enabled: Boolean): List<PortraitStyle> =
        update(context) { styles ->
            styles.map { style ->
                if (style.id in ids) style.copy(enabled = enabled) else style
            }
        }

    fun delete(context: Context, ids: Set<String>): List<PortraitStyle> =
        update(context) { styles -> styles.filterNot { it.id in ids } }

    fun reorder(context: Context, orderedIds: List<String>): List<PortraitStyle> =
        update(context) { styles ->
            val stylesById = styles.associateBy(PortraitStyle::id)
            val reordered = orderedIds.distinct().mapNotNull(stylesById::get)
            val reorderedIds = reordered.mapTo(hashSetOf(), PortraitStyle::id)
            val replacement = reordered.iterator()
            styles.map { style -> if (style.id in reorderedIds) replacement.next() else style }
        }

    @Synchronized
    private fun update(context: Context, transform: (List<PortraitStyle>) -> List<PortraitStyle>): List<PortraitStyle> {
        val preferences = preferences(context)
        val current = read(context, preferences)
        val updated = transform(current)
        if (updated != current) write(preferences, updated)
        return updated
    }

    private fun preferences(context: Context) = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    private fun read(context: Context, preferences: SharedPreferences): List<PortraitStyle> {
        val stored = preferences.getString(STYLES_KEY, null)
        if (stored != null) {
            val styles = GSONStrict.fromJsonArray<PortraitStyle>(stored).getOrThrow()
            check(styles.all { !it.id.isNullOrBlank() && !it.name.isNullOrBlank() && !it.prompt.isNullOrBlank() })
            check(styles.distinctBy(PortraitStyle::id).size == styles.size)
            return styles
        }
        return listOf(
            PortraitStyle(
                "campus",
                context.getString(R.string.ai_character_portrait_style_campus),
                context.getString(R.string.ai_character_portrait_direction_campus),
            ),
            PortraitStyle(
                "cel_animation",
                context.getString(R.string.ai_character_portrait_style_cel_animation),
                context.getString(R.string.ai_character_portrait_direction_cel_animation),
            ),
            PortraitStyle(
                "donghua_2d",
                context.getString(R.string.ai_character_portrait_style_donghua_2d),
                context.getString(R.string.ai_character_portrait_direction_donghua_2d),
            ),
            PortraitStyle(
                "donghua_3d",
                context.getString(R.string.ai_character_portrait_style_donghua_3d),
                context.getString(R.string.ai_character_portrait_direction_donghua_3d),
            ),
            PortraitStyle(
                "urban_3d",
                context.getString(R.string.ai_character_portrait_style_urban_3d),
                context.getString(R.string.ai_character_portrait_direction_urban_3d),
            ),
        ).also { write(preferences, it) }
    }

    private fun write(preferences: SharedPreferences, styles: List<PortraitStyle>) {
        preferences.edit().putString(STYLES_KEY, GSONStrict.toJson(styles)).apply()
    }
}

internal fun defaultPortraitStyleId(styles: List<PortraitStyle>, lastUsed: String?, suggested: String?): String {
    if (lastUsed == "") return "" // The book explicitly used the unspecified option.
    return listOfNotNull(lastUsed, suggested)
        .firstOrNull { id -> styles.any { it.enabled && it.id == id } }
        .orEmpty()
}
