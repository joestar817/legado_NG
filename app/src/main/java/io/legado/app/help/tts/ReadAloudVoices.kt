package io.legado.app.help.tts

import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.data.entities.TtsReadingProfile
import io.legado.app.data.entities.VoiceRef
import kotlinx.coroutines.CancellationException

internal val Book.voiceWorkKey: String get() = BookCharacterProfile.workKey(name, author)

internal val BookCharacterTtsBinding.voiceRef: VoiceRef?
    get() = voiceId?.takeIf(String::isNotBlank)?.let { VoiceRef(engineId, it) }

internal enum class VoiceUse { SINGLE, NARRATOR }

internal data class VoiceSelection(val engineId: String, val voiceId: String?) {
    fun resolve(engines: List<TtsEngineSetting>, use: VoiceUse): TtsEngineSetting? {
        val engine = engines.firstOrNull { it.id == engineId && it.isSelectable } ?: return null
        if (engine.type == TtsEngineType.SYSTEM) {
            return engine.takeIf { use == VoiceUse.SINGLE && voiceId == null }
        }
        if (!engine.usesGeneratedAudio || voiceId.isNullOrBlank() ||
            engine.enabledVoices().none { it.id == voiceId }
        ) return null
        return engine.copy(activeVoiceId = voiceId)
    }
}

internal fun TtsReadingProfile.choice(use: VoiceUse): VoiceSelection? = when (use) {
    VoiceUse.SINGLE -> singleEngine?.let { VoiceSelection(it, singleVoice) }
    VoiceUse.NARRATOR -> narratorEngine?.let { VoiceSelection(it, narratorVoice) }
}

/** 按引擎和音色的固定 ID 匹配，避免把其他引擎的同名声音当作默认值。 */
internal object ReadingVoiceDefaults {
    val single = VoiceSelection(TtsEngineStore.NEXT_EDGE_PROXY_ID, TtsEngineStore.NEXT_EDGE_DEFAULT_VOICE_ID)
    val narrator = VoiceSelection(TtsEngineStore.FISH_AUDIO_ID, TtsEngineStore.FISH_NARRATOR_ID)
}

internal data class PlaybackVoice(val engine: TtsEngineSetting? = null, val error: String? = null)

/** 书内只覆盖用户指定的项。引擎停用或目录失效时保留原值，不悄悄切到别的声音。 */
internal data class ReadingVoiceSettings(
    val local: TtsReadingProfile,
    val defaults: TtsReadingProfile
) {
    fun choice(use: VoiceUse): VoiceSelection = local.choice(use) ?: defaults.choice(use) ?: when (use) {
        VoiceUse.SINGLE -> ReadingVoiceDefaults.single
        VoiceUse.NARRATOR -> ReadingVoiceDefaults.narrator
    }

    val roleEngineId get() = local.roleEngine ?: defaults.roleEngine ?: TtsEngineStore.FISH_AUDIO_ID

    fun followsDefault(use: VoiceUse?): Boolean =
        if (use == null) local.roleEngine == null else local.choice(use) == null

    fun roleEngine(engines: List<TtsEngineSetting>): TtsEngineSetting? =
        engines.firstOrNull { it.id == roleEngineId && it.usesGeneratedAudio && it.isSelectable }

    fun playback(multi: Boolean, engines: List<TtsEngineSetting>): PlaybackVoice {
        if (multi) {
            val engine = roleEngine(engines)
                ?: return PlaybackVoice(error = "多人朗读引擎暂不可用，请检查引擎设置")
            if (engine.enabledVoices().none { it.id.isNotBlank() }) {
                return PlaybackVoice(error = "多人朗读引擎没有可用的发音人")
            }
        }
        val use = if (multi) VoiceUse.NARRATOR else VoiceUse.SINGLE
        val engine = choice(use).resolve(engines, use)
            ?: return PlaybackVoice(
                error = if (multi) "旁白暂不可用，请在角色朗读中选择旁白" else "发音人暂不可用，请重新选择发音人"
            )
        return PlaybackVoice(engine)
    }
}

internal fun TtsEngineSetting.castingVoices(): Map<VoiceRef, TtsVoice> {
    if (!usesGeneratedAudio || !isSelectable) return emptyMap()
    return enabledVoices().filter { it.id.isNotBlank() }.associateBy { VoiceRef(id, it.id) }
}

internal object ReadAloudVoices {
    private val dao get() = appDb.ttsReadingProfileDao

    fun settings(key: String): ReadingVoiceSettings {
        val defaults = dao.profile("") ?: TtsReadingProfile("")
        val local = if (key.isEmpty()) defaults else dao.profile(key) ?: TtsReadingProfile(key)
        return ReadingVoiceSettings(local, defaults)
    }

    fun choice(key: String, use: VoiceUse) = settings(key).choice(use)

    /** 进入设置时准备两种模式，播放时仅加载当前模式需要的随包目录。 */
    suspend fun prepare(key: String, multi: Boolean? = null): ReadingVoiceSettings {
        val settings = settings(key)
        val ids = buildSet {
            if (multi != true) add(settings.choice(VoiceUse.SINGLE).engineId)
            if (multi != false) {
                add(settings.roleEngineId)
                add(settings.choice(VoiceUse.NARRATOR).engineId)
            }
        }
        for (id in ids) {
            try {
                TtsEngineStore.prepareBundledCatalog(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 目录读取失败时沿用已有的不可用提示，用户仍可更换引擎或发音人。
            }
        }
        return settings
    }

    fun playback(key: String, multi: Boolean) = settings(key).playback(multi, TtsEngineStore.engines())

    fun roleEngine(key: String) = settings(key).roleEngine(TtsEngineStore.engines())

    fun usesEngine(key: String, engineId: String): Boolean =
        settings(key).roleEngineId == engineId || appDb.bookCharacterDao.getTtsBindings(key).any {
            it.targetType == BookCharacterTtsBinding.TargetType.CAST_ROLE &&
                it.bindingMode == BookCharacterTtsBinding.BindingMode.MANUAL && it.engineId == engineId
        }

    fun choose(key: String, use: VoiceUse, value: VoiceSelection?) {
        if (value != null) {
            check(value.resolve(TtsEngineStore.engines(), use) != null) { "发音人暂不可用" }
        }
        appDb.runInTransaction {
            val profile = dao.profile(key) ?: TtsReadingProfile(key)
            dao.save(when (use) {
                VoiceUse.SINGLE -> profile.copy(singleEngine = value?.engineId, singleVoice = value?.voiceId)
                VoiceUse.NARRATOR -> profile.copy(narratorEngine = value?.engineId, narratorVoice = value?.voiceId)
            })
        }
    }

    fun chooseRoleEngine(key: String, engineId: String?) {
        if (engineId != null) {
            val engine = TtsEngineStore.engine(engineId)
            check(engine != null && engine.usesGeneratedAudio && engine.isSelectable) { "多人朗读引擎暂不可用" }
            check(engine.enabledVoices().any { it.id.isNotBlank() }) { "该引擎没有可用的发音人" }
        }
        appDb.runInTransaction {
            val profile = dao.profile(key) ?: TtsReadingProfile(key)
            dao.save(profile.copy(roleEngine = engineId))
        }
    }
}
