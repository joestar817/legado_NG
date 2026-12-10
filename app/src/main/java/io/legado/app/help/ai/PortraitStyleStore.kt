package io.legado.app.help.ai

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import io.legado.app.R
import io.legado.app.utils.MD5Utils
import io.legado.app.utils.GSONStrict
import io.legado.app.utils.fromJsonArray
import java.util.UUID

internal data class AiImageStyle(
    @SerializedName("id") val id: String,
    @SerializedName("name") val name: String,
    @SerializedName("prompt") val prompt: String,
    @SerializedName("enabled") val enabled: Boolean = true,
)

internal typealias PortraitStyle = AiImageStyle

internal fun imageStyleRecommendationOptions(
    styles: List<AiImageStyle>,
    tokenBudget: Int,
    estimate: (String) -> Int = AiChatContextManager::estimateTextTokens,
): JsonArray = JsonArray().apply {
    var remaining = tokenBudget
    for (style in styles) {
        if (!style.enabled) continue
        val option = JsonObject().apply {
            addProperty("id", style.id)
            addProperty("name", style.name)
            addProperty("direction", style.prompt.take(160))
        }
        val cost = estimate(option.toString()) + 1
        if (cost > remaining) continue
        add(option)
        remaining -= cost
    }
}

internal open class AiImageStyleStore(
    private val preferencesName: String,
    private val builtInStyles: (Context) -> List<AiImageStyle>,
    val templateIds: Set<String> = emptySet(),
    private val retiredTemplateIds: Set<String> = emptySet(),
) {
    private companion object {
        const val STYLES_KEY = "styles"
    }

    @Synchronized
    fun list(context: Context): List<AiImageStyle> = read(context, preferences(context))

    fun save(context: Context, id: String?, name: String, prompt: String): List<AiImageStyle> {
        val trimmedName = name.trim()
        val trimmedPrompt = prompt.trim()
        require(trimmedName.isNotEmpty() && trimmedPrompt.isNotEmpty())
        require(id == null || id !in templateIds)
        return update(context) { styles ->
            if (id == null) {
                styles + AiImageStyle(UUID.randomUUID().toString(), trimmedName, trimmedPrompt)
            } else {
                styles.map { style ->
                    if (style.id == id) style.copy(name = trimmedName, prompt = trimmedPrompt) else style
                }
            }
        }
    }

    fun setEnabled(context: Context, ids: Set<String>, enabled: Boolean): List<AiImageStyle> =
        update(context) { styles ->
            styles.map { style ->
                if (style.id in ids) style.copy(enabled = enabled) else style
            }
        }

    fun delete(context: Context, ids: Set<String>): List<AiImageStyle> =
        update(context) { styles -> styles.filterNot { it.id in ids && it.id !in templateIds } }

    fun reorder(context: Context, orderedIds: List<String>): List<AiImageStyle> =
        update(context) { styles ->
            val stylesById = styles.associateBy(AiImageStyle::id)
            val reordered = orderedIds.distinct().mapNotNull(stylesById::get)
            val reorderedIds = reordered.mapTo(hashSetOf(), AiImageStyle::id)
            val replacement = reordered.iterator()
            styles.map { style -> if (style.id in reorderedIds) replacement.next() else style }
        }

    @Synchronized
    private fun update(context: Context, transform: (List<AiImageStyle>) -> List<AiImageStyle>): List<AiImageStyle> {
        val preferences = preferences(context)
        val current = read(context, preferences)
        val updated = transform(current)
        if (updated != current) write(preferences, updated)
        return updated
    }

    protected fun preferences(context: Context) = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)

    private fun read(context: Context, preferences: SharedPreferences): List<AiImageStyle> {
        val stored = preferences.getString(STYLES_KEY, null)
        if (stored == null) return builtInStyles(context).also { write(preferences, it) }
        val styles = GSONStrict.fromJsonArray<AiImageStyle>(stored).getOrThrow()
        check(styles.all { !it.id.isNullOrBlank() && !it.name.isNullOrBlank() && !it.prompt.isNullOrBlank() })
        check(styles.distinctBy(AiImageStyle::id).size == styles.size)
        if (templateIds.isEmpty()) return styles
        val missingTemplates = builtInStyles(context).associateByTo(linkedMapOf(), AiImageStyle::id)
        val retained = styles.mapNotNull { style ->
            if (style.id in retiredTemplateIds) return@mapNotNull null
            missingTemplates.remove(style.id)?.copy(enabled = style.enabled) ?: style
        }
        val updated = retained + missingTemplates.values
        if (retained.size != styles.size || missingTemplates.isNotEmpty()) write(preferences, updated)
        return updated
    }

    private fun write(preferences: SharedPreferences, styles: List<AiImageStyle>) {
        preferences.edit().putString(STYLES_KEY, GSONStrict.toJson(styles)).apply()
    }
}

internal object PortraitStyleStore : AiImageStyleStore("portrait-generation-styles", ::portraitTemplates) {
    fun lastUsedStyleId(context: Context, workKey: String): String? =
        preferences(context).getString(lastUsedKey(workKey), null)

    fun recordUsedStyle(context: Context, workKey: String, styleId: String) {
        preferences(context).edit().putString(lastUsedKey(workKey), styleId).apply()
    }

    private fun lastUsedKey(workKey: String) = "lastUsed:${MD5Utils.md5Encode(workKey)}"
}

private fun portraitTemplates(context: Context): List<AiImageStyle> =
    listOf(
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
    )

internal fun defaultPortraitStyleId(styles: List<PortraitStyle>, lastUsed: String?, suggested: String?): String {
    if (lastUsed == "") return "" // The book explicitly used the unspecified option.
    return listOfNotNull(lastUsed, suggested)
        .firstOrNull { id -> styles.any { it.enabled && it.id == id } }
        .orEmpty()
}
