package io.legado.app.help.video

import android.content.SharedPreferences
import io.legado.features.adskip.ContentAdDetector

/** Stores only audio signatures. Playback positions are always taken from the current scan. */
internal class AdAudioTemplates(private val preferences: SharedPreferences) {
    private val key = "audio_templates_v1"
    private var templates = preferences.getString(key, null).orEmpty().lineSequence().take(16).mapNotNull { line ->
        val values = line.split(',').map { it.toIntOrNull() ?: return@mapNotNull null }
        values.takeIf(ContentAdDetector::isValidTemplate)
    }.toList()

    fun read(): List<List<Int>> = templates

    fun add(template: List<Int>) {
        templates = (listOf(template) + templates.filterNot { it == template }).take(16)
        preferences.edit().putString(key, templates.joinToString("\n") { it.joinToString(",") }).apply()
    }

    fun clear() {
        templates = emptyList()
        preferences.edit().remove(key).apply()
    }
}
