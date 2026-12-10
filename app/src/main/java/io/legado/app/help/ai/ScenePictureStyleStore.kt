package io.legado.app.help.ai

import android.content.Context
import io.legado.app.R

internal enum class ScenePictureStyle(private val title: Int, private val description: Int) {
    GUOMAN(R.string.reader_scene_style_guoman, 0),
    CAMPUS(R.string.ai_character_portrait_style_campus, R.string.reader_scene_style_campus_direction),
    CEL_ANIMATION(R.string.ai_character_portrait_style_cel_animation, R.string.reader_scene_style_cel_animation_direction),
    DONGHUA_3D(R.string.ai_character_portrait_style_donghua_3d, R.string.reader_scene_style_donghua_3d_direction),
    URBAN_3D(R.string.ai_character_portrait_style_urban_3d, R.string.reader_scene_style_urban_3d_direction);

    fun template(context: Context): AiImageStyle {
        val prompt = if (this == GUOMAN) {
            context.assets.open("skills/scene_image_prompt/style.md")
                .bufferedReader(Charsets.UTF_8).use { it.readText().trim() }
        } else {
            context.getString(description)
        }
        return AiImageStyle(name, context.getString(title), prompt)
    }
}

internal object ScenePictureStyleStore : AiImageStyleStore(
    preferencesName = "scene-generation-styles",
    builtInStyles = { context -> ScenePictureStyle.entries.map { it.template(context) } },
    templateIds = ScenePictureStyle.entries.mapTo(linkedSetOf()) { it.name },
    retiredTemplateIds = setOf("INK", "PAINTED"),
) {
    fun available(context: Context): List<AiImageStyle> = list(context).filter(AiImageStyle::enabled)

    fun resolve(styles: List<AiImageStyle>, selectedId: String?): AiImageStyle? =
        styles.firstOrNull { it.id == selectedId && it.enabled }

    fun resolveStandard(styles: List<AiImageStyle>, selectedId: String?, lastInsertedId: String?): AiImageStyle? {
        if (lastInsertedId == "") return null
        return resolve(styles, lastInsertedId) ?: resolve(styles, selectedId)
    }
}

internal fun sceneImagePromptWithStyle(prompt: String, style: AiImageStyle?): String =
    style?.let { "$prompt\n\n${it.prompt}" } ?: prompt
