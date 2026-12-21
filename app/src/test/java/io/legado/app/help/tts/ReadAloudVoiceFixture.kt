package io.legado.app.help.tts

import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.model.ReadAloud

internal fun testSingleVoice(engine: String, voice: String) {
    ReadAloudVoices.choose("", VoiceUse.SINGLE, VoiceSelection(engine, voice))
    ReadAloud.refreshReadAloudClass()
}

internal fun clearTestPlayback() {
    ReadAloud::class.java.getDeclaredField("prepared").apply { isAccessible = true }.set(null, null)
}

/** 更新测试只断言引擎目录，不把绑定自动加入本书。 */
internal fun catalogMissing(binding: BookCharacterTtsBinding): Boolean =
    TtsEngineStore.engine(binding.engineId)?.takeIf { it.enabled }?.enabledVoices()?.none {
        it.id == binding.voiceId
    } != false
