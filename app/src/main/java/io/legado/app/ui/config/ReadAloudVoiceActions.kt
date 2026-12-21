package io.legado.app.ui.config

import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.help.tts.ReadAloudVoices
import io.legado.app.help.tts.ReadingVoiceDefaults
import io.legado.app.help.tts.ReadingVoiceSettings
import io.legado.app.help.tts.TtsEngineSetting
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.help.tts.TtsEngineType
import io.legado.app.help.tts.VoiceSelection
import io.legado.app.help.tts.VoiceUse
import io.legado.app.help.tts.voiceWorkKey
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class VoiceSettingsState(
    val single: String,
    val narrator: String,
    val roleEngine: String,
    val multiSummary: String
) {
    companion object {
        suspend fun load(key: String, multi: Boolean? = null): VoiceSettingsState =
            from(ReadAloudVoices.prepare(key, multi), TtsEngineStore.engines())

        fun from(settings: ReadingVoiceSettings, engines: List<TtsEngineSetting>): VoiceSettingsState {
            fun engineName(id: String): String {
                val name = engines.firstOrNull { it.id == id }?.name
                return when (id) {
                    TtsEngineStore.FISH_AUDIO_ID -> name ?: "Fish Audio"
                    TtsEngineStore.NEXT_EDGE_PROXY_ID -> name ?: "Next Edge TTS"
                    else -> name ?: id
                }
            }
            fun voiceName(pick: VoiceSelection): String? {
                val engine = engines.firstOrNull { it.id == pick.engineId }
                return engine?.effectiveVoices()?.firstOrNull { it.id == pick.voiceId }?.name ?: when (pick) {
                    ReadingVoiceDefaults.single -> "云希"
                    ReadingVoiceDefaults.narrator -> "说书先生"
                    else -> pick.voiceId
                }
            }
            fun label(name: String, usable: Boolean) = if (usable) name else "不可用 · $name"
            fun voiceLabel(pick: VoiceSelection, usable: Boolean) =
                label(listOfNotNull(voiceName(pick), engineName(pick.engineId)).joinToString(" · "), usable)

            val single = settings.choice(VoiceUse.SINGLE)
            val narrator = settings.choice(VoiceUse.NARRATOR)
            val narratorAvailable = narrator.resolve(engines, VoiceUse.NARRATOR) != null
            val roleName = engineName(settings.roleEngineId)
            val roleAvailable = settings.roleEngine(engines)?.enabledVoices()?.any { it.id.isNotBlank() } == true
            val summary = listOfNotNull(roleName, voiceName(narrator)).joinToString(" · ")
            return VoiceSettingsState(
                single = voiceLabel(single, single.resolve(engines, VoiceUse.SINGLE) != null),
                narrator = voiceLabel(narrator, narratorAvailable),
                roleEngine = label(roleName, roleAvailable),
                multiSummary = label(summary, roleAvailable && narratorAvailable)
            )
        }
    }
}

internal class ReadAloudVoiceActions(
    private val activity: FragmentActivity,
    private val scope: LifecycleCoroutineScope = activity.lifecycleScope,
    private val onChanged: () -> Unit = {}
) {
    private fun <T> load(block: suspend () -> T, ready: (T) -> Unit) {
        scope.launch {
            try {
                val value = withContext(IO) { block() }
                if (!activity.isFinishing && !activity.isDestroyed) ready(value)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                activity.toastOnUi(error.message ?: "配音设置失败")
                onChanged()
            }
        }
    }

    private fun save(key: String, use: VoiceUse?, change: suspend () -> Unit) = load({
        change()
        val active = ReadBook.book?.voiceWorkKey
        if (BaseReadAloudService.isRun && active != null && AppConfig.readAloudMultiRole == (use != VoiceUse.SINGLE) &&
            (key == active || key.isEmpty() && ReadAloudVoices.settings(active).followsDefault(use))
        ) {
            ReadAloudVoices.prepare(active, multi = use != VoiceUse.SINGLE)
            ReadAloud.voiceSettingsChanged(active)
        }
    }) { onChanged() }

    fun chooseRoleEngine(key: String) = load({
        ReadAloudVoices.settings(key) to TtsEngineStore.engines().filter { it.usesGeneratedAudio && it.isSelectable }
    }) { (settings, engines) ->
        fun select(id: String?) = save(key, null) {
            if (id != null) TtsEngineStore.ensureVoiceCatalog(id, restartReadAloud = false)
            ReadAloudVoices.chooseRoleEngine(key, id)
        }
        TtsEngineSelectionSheet(
            context = activity,
            lifecycleScope = scope,
            title = activity.getString(R.string.speak_engine),
            searchHint = "搜索朗读引擎",
            emptyText = "请先启用支持角色配音的朗读引擎",
            engines = engines,
            selectedEngineId = settings.roleEngineId,
            onSelect = { select(it.id) },
            onClear = if (settings.followsDefault(null)) null else ({ select(null) }),
            clearLabel = activity.getString(R.string.restore_default),
        ).show()
    }

    fun choose(key: String, use: VoiceUse) = load({
        ReadAloudVoices.settings(key)
    }) { settings ->
        val single = use == VoiceUse.SINGLE
        val selected = settings.choice(use)
        fun select(value: VoiceSelection?) = save(key, use) { ReadAloudVoices.choose(key, use, value) }
        TtsVoiceSelectionSheet(
            context = activity,
            lifecycleScope = scope,
            title = activity.getString(when {
                single && key.isEmpty() -> R.string.ng_single_reading
                single -> R.string.tts_voices
                key.isEmpty() -> R.string.ng_default_narrator
                else -> R.string.character_tts_narrator
            }),
            emptyText = "请先启用朗读引擎和发音人",
            engines = {
                TtsEngineStore.engines().filter {
                    it.isSelectable && (it.usesGeneratedAudio || single && it.type == TtsEngineType.SYSTEM)
                }
            },
            isSelected = { option ->
                option.engine.id == selected.engineId &&
                    (if (option.systemDefault) null else option.voice.id) == selected.voiceId
            },
            onSelect = { option ->
                select(VoiceSelection(option.engine.id, option.voice.id.takeUnless { option.systemDefault }))
            },
            beforePreview = { if (BaseReadAloudService.isPlay()) ReadAloud.pause(activity) },
            onRestoreDefault = if (settings.followsDefault(use)) null else ({ select(null) }),
            onCatalogRefreshed = onChanged
        ).show()
    }
}
