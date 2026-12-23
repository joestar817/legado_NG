package io.legado.app.help.ai

import io.legado.app.help.tts.TtsCapabilityRegistry
import io.legado.app.help.tts.TtsEngineCapability

internal object ReadAloudStoryboardRouting {
    fun capabilities(declared: Set<String>): List<String> {
        val normalized = TtsCapabilityRegistry.normalize(declared)
        return listOf(
            TtsEngineCapability.SCENE_CONTEXT,
            TtsEngineCapability.PERFORMANCE_INSTRUCTION,
            TtsEngineCapability.STYLE_TAGS,
            TtsEngineCapability.EMOTION,
            TtsEngineCapability.EMOTION_INTENSITY,
        ).filter { it in normalized }
    }

    /** Retired source-route capability grouping, retained solely to locate compatible cached files. */
    fun legacyExplicitSourceCache(capabilities: List<String>): Boolean = capabilities.all {
        it == TtsEngineCapability.SCENE_CONTEXT || it == TtsEngineCapability.STYLE_TAGS || it == TtsEngineCapability.EMOTION
    }
}
