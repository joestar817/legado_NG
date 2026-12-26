package io.legado.app.ui.book.character

import android.content.Context
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookCharacterDao.ActiveVoiceStage
import io.legado.app.data.entities.BookCharacterTtsBinding.BindingMode
import io.legado.app.data.entities.BookCharacterTtsBinding.Slot
import io.legado.app.data.entities.VoiceRef
import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.help.config.AppConfig
import io.legado.app.help.tts.BookTtsAutomationConfig
import io.legado.app.help.tts.BookTtsBindingPolicy
import io.legado.app.help.tts.BookTtsCastingCoordinator
import io.legado.app.help.tts.ReadAloudVoices
import io.legado.app.help.tts.VoiceSelection
import io.legado.app.help.tts.VoiceUse
import io.legado.app.help.tts.appliesToRoleEngine
import io.legado.app.help.tts.isActiveStage
import io.legado.app.help.tts.voiceRef
import io.legado.app.help.tts.voiceWorkKey
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.model.ReadBook
import io.legado.app.model.ReadAloud
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.config.TtsVoiceSelectionSheet
import io.legado.app.ui.config.VoiceSettingsState
import io.legado.app.ui.config.TtsVoiceMenuAction
import io.legado.app.ui.config.TtsVoiceCategory
import io.legado.app.ui.config.voiceCategory
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun FragmentActivity.showBookCharacterVoiceSheet(
    title: String,
    target: BookCharacterTtsBinding,
    onCatalogRefreshed: () -> Unit,
    resolveTarget: (() -> BookCharacterTtsBinding?)? = null,
) {
    val key = target.workKey
    val dao = appDb.bookCharacterDao
    lifecycleScope.launch {
        val (roleEngineId, records, activeStages) = withContext(IO) {
            Triple(ReadAloudVoices.settings(key).roleEngineId, dao.getTtsBindings(key).filter {
                it.targetId == target.targetId && it.targetType == BookCharacterTtsBinding.TargetType.CAST_ROLE
            }, dao.activeVoiceStages(key).toSet())
        }
        val fixed = records.firstOrNull { it.slot == Slot.ALL }
        val summary = records.roleVoiceSummaries(BookTtsAutomationConfig.stagedVoicesEnabled(key), roleEngineId, activeStages)[target.targetId]
        val active = summary?.choices.orEmpty()
        val selected = active.filterNot { it.pending }.mapNotNullTo(hashSetOf()) { it.voiceRef }
        val restorable = active.filter { it.pending && it.voiceRef != null }

        fun change(refs: Set<VoiceRef>, write: (BookCharacterTtsBinding) -> Unit) {
            lifecycleScope.launch {
                val saved = withContext(IO) {
                    val engines = TtsEngineStore.engines()
                    if (refs.any { VoiceSelection(it.engineId, it.voiceId).resolve(engines, VoiceUse.NARRATOR) == null }) {
                        return@withContext false
                    }
                    appDb.runInTransaction<Boolean> {
                        val current = if (resolveTarget == null) target else resolveTarget()
                        val role = current?.let { dao.getTtsCastRole(it.targetId) }
                        if (current == null || role == null || role.ignored || role.workKey != key ||
                            target.targetId != 0L && current.targetId != target.targetId
                        ) return@runInTransaction false
                        val rows = dao.getTtsBindings(key).filter { it.targetId == current.targetId &&
                            it.targetType == BookCharacterTtsBinding.TargetType.CAST_ROLE }
                        if (rows.firstOrNull { it.slot == Slot.ALL } != fixed ||
                            refs.isNotEmpty() && !rows.containsAll(restorable)
                        ) return@runInTransaction false
                        write(current)
                        true
                    }
                }
                if (saved) {
                    toastOnUi(R.string.character_tts_binding_saved)
                    refreshRunningReadAloud(key)
                } else toastOnUi("配音已变更或声音不可用，请重新选择")
                onCatalogRefreshed()
            }
        }

        val options = buildList<TtsVoiceMenuAction> {
            if (fixed != null) {
                val label = if (fixed.bindingMode == BindingMode.INHERIT) {
                    R.string.character_tts_cancel_narrator
                } else {
                    R.string.character_tts_restore_auto
                }
                add(TtsVoiceMenuAction(
                    R.id.menu_character_restore_auto, label, R.drawable.ic_menu_tabler_restore
                ) {
                    change(emptySet()) { dao.deleteTtsBinding(key, it.targetType, it.targetId, fixed.engineId) }
                })
            }
            if (restorable.isNotEmpty()) {
                add(TtsVoiceMenuAction(
                    R.id.menu_character_restore_voice, R.string.character_tts_restore_voice, R.drawable.ic_menu_tabler_history
                ) {
                    change(restorable.mapNotNullTo(hashSetOf()) { it.voiceRef }) {
                        restorable.forEach { row ->
                            dao.upsertTtsBinding(row.copy(pending = false, updatedAt = System.currentTimeMillis()))
                        }
                    }
                })
            }
            if (fixed == null && active.any { it.pending }) {
                add(TtsVoiceMenuAction(
                    R.id.menu_character_rematch, R.string.character_tts_rematch, R.drawable.ic_menu_tabler_arrows_exchange
                ) {
                    lifecycleScope.launch {
                        val result = runCatching {
                            withContext(IO) { BookTtsCastingCoordinator.reassignTemporaryRoles(key, target.targetId) }
                        }
                        result.onSuccess {
                            toastOnUi(getString(R.string.character_reassign_done, it))
                            if (it > 0) refreshRunningReadAloud(key)
                        }.onFailure { toastOnUi(it.localizedMessage) }
                    }
                })
            }
            if (fixed?.bindingMode != BindingMode.INHERIT) {
                add(TtsVoiceMenuAction(
                    R.id.menu_character_narrator_reads, R.string.character_tts_narrator_reads, R.drawable.ic_menu_tabler_microphone
                ) {
                    change(emptySet()) { dao.upsertTtsBinding(it.withSelectedVoice("", null, BindingMode.INHERIT)) }
                })
            }
        }
        TtsVoiceSelectionSheet(
            context = this@showBookCharacterVoiceSheet, lifecycleScope = lifecycleScope,
            title = title,
            emptyText = "请先启用支持角色配音的引擎和发音人",
            engines = { TtsEngineStore.engines().filter { it.isSelectable && it.usesGeneratedAudio } },
            isSelected = { it.ref in selected },
            preferredEngineId = roleEngineId,
            onSelect = { option ->
                change(setOf(option.ref)) {
                    dao.upsertTtsBinding((fixed ?: it).withSelectedVoice(
                        option.engine.id, option.voice.id, BindingMode.MANUAL
                    ))
                }
            },
            beforePreview = { if (BaseReadAloudService.isPlay()) ReadAloud.pause(this@showBookCharacterVoiceSheet) },
            onCatalogRefreshed = onCatalogRefreshed, menuActions = options
        ).show()
    }
}

internal fun BookCharacterTtsBinding.withSelectedVoice(
    engineId: String,
    voiceId: String?,
    bindingMode: String,
    now: Long = System.currentTimeMillis(),
): BookCharacterTtsBinding = copy(
    engineId = engineId,
    voiceId = voiceId,
    bindingMode = bindingMode,
    slot = Slot.ALL,
    pending = false,
    archived = "",
    createdAt = createdAt.takeIf { it > 0L } ?: now,
    updatedAt = now,
)

internal fun Context.refreshRunningReadAloud(workKey: String) {
    if (BaseReadAloudService.isRun && AppConfig.readAloudMultiRole && ReadBook.book?.voiceWorkKey == workKey) {
        ReadAloud.refreshTtsRoute(this)
    }
}

internal data class RoleVoiceSummary(
    val binding: BookCharacterTtsBinding?,
    val voiceCount: Int,
    val choices: List<BookCharacterTtsBinding>
)

/** 列表没有播放坐标。全书手选优先，仅汇总当前角色引擎对应的自动配音。 */
internal fun List<BookCharacterTtsBinding>.roleVoiceSummaries(
    staged: Boolean,
    roleEngineId: String?,
    activeStages: Set<ActiveVoiceStage>,
): Map<Long, RoleVoiceSummary> =
    asSequence().filter { it.targetType == BookCharacterTtsBinding.TargetType.CAST_ROLE && it.archived.isEmpty() }
        .filter { it.appliesToRoleEngine(roleEngineId) }
        .filter { it.isActiveStage(staged, activeStages) }
        .groupBy { it.targetId }
        .mapValues { (_, rows) ->
            val fixed = rows.firstOrNull { it.slot == Slot.ALL }
            if (fixed != null) return@mapValues RoleVoiceSummary(fixed, 1, listOf(fixed))
            val choices = rows.filter { it.voiceRef != null }.distinctBy { it.voiceRef }
            RoleVoiceSummary(choices.singleOrNull(), choices.size, rows)
        }

/** 基础槽只是原声绑定，不等于年龄未知。分组兜底只用于展示。 */
internal data class RoleVoiceStageLabel(val title: Int, val order: Int)

internal fun roleVoiceStageLabel(
    slot: String,
    originalBand: String?,
    category: TtsVoiceCategory?,
): RoleVoiceStageLabel {
    val band = if (slot == Slot.BASE) originalBand else slot
    when (band) {
        "child" -> return RoleVoiceStageLabel(R.string.character_tts_stage_child, 0)
        "teen" -> return RoleVoiceStageLabel(R.string.character_tts_stage_teen, 1)
        "young_adult" -> return RoleVoiceStageLabel(R.string.character_tts_stage_young_adult, 2)
        "middle_aged" -> return RoleVoiceStageLabel(R.string.character_tts_stage_middle_aged, 3)
        "older_adult" -> return RoleVoiceStageLabel(R.string.character_tts_stage_older_adult, 4)
    }
    if (slot == Slot.BASE && category != null && category != TtsVoiceCategory.UNSPECIFIED) {
        val order = when (category) {
            TtsVoiceCategory.BOY, TtsVoiceCategory.GIRL -> 0
            TtsVoiceCategory.TEEN_MALE, TtsVoiceCategory.TEEN_FEMALE -> 1
            TtsVoiceCategory.YOUNG_MALE, TtsVoiceCategory.YOUNG_FEMALE -> 2
            TtsVoiceCategory.MIDDLE_MALE, TtsVoiceCategory.MIDDLE_FEMALE -> 3
            TtsVoiceCategory.OLDER_MALE, TtsVoiceCategory.OLDER_FEMALE -> 4
            else -> 5
        }
        return RoleVoiceStageLabel(category.title, order)
    }
    return RoleVoiceStageLabel(R.string.character_tts_stage_base, 6)
}

internal data class BookCharacterVoiceCatalog(
    val loaded: Boolean = false,
    val narrator: String = "",
    val roleEngineId: String? = null,
    val names: Map<VoiceRef, String> = emptyMap(),
    val engineNames: Map<String, String> = emptyMap(),
    val enabled: Map<String, Set<String>> = emptyMap(),
    val categories: Map<VoiceRef, TtsVoiceCategory> = emptyMap(),
) {
    fun rosterVoiceLines(
        context: Context,
        summary: RoleVoiceSummary?,
        originalBands: Map<Long, String> = emptyMap(),
    ): List<String> {
        if (!loaded || summary == null || summary.choices.size <= 1) {
            return listOf(context.getString(R.string.character_tts_speaker_summary, roleVoiceName(context, summary)))
        }
        // 按成长阶段排列，基准年龄未知时只读发音人既有分组；不改变真实绑定槽。
        return summary.choices.map { row ->
            row to roleVoiceStageLabel(row.slot, originalBands[row.targetId], categories[row.voiceRef])
        }.sortedWith(compareBy({ it.second.order }, { it.first.slot != Slot.BASE })).map { (row, label) ->
            val stage = context.getString(label.title)
            val voice = voiceLabel(context, row, includeEngine = false)
            "$stage · $voice"
        }
    }

    fun roleVoiceName(context: Context, summary: RoleVoiceSummary?): String {
        if (!loaded) return "正在读取…"
        if (summary == null) return context.getString(R.string.character_tts_pending_generic)
        if (summary.choices.any { it.pending }) return context.getString(R.string.character_tts_confirm_voice)
        if (summary.choices.any { it.voiceRef != null && it.voiceRef !in names }) {
            return context.getString(R.string.character_tts_unavailable)
        }
        if (summary.voiceCount > 1) {
            return context.getString(R.string.character_tts_staged_summary, summary.voiceCount)
        }
        val row = summary.binding ?: return context.getString(R.string.character_tts_pending_generic)
        return voiceLabel(context, row, includeEngine = true)
    }

    private fun voiceLabel(context: Context, row: BookCharacterTtsBinding, includeEngine: Boolean): String {
        if (row.pending) return context.getString(R.string.character_tts_pending_generic)
        if (row.bindingMode == BindingMode.INHERIT) return context.getString(R.string.character_tts_narrator_reads)
        val ref = row.voiceRef ?: return context.getString(R.string.character_tts_pending_generic)
        val voice = names[ref] ?: return context.getString(R.string.character_tts_unavailable)
        val name = if (includeEngine) engineNames[row.engineId]?.let { "$voice · $it" } ?: voice else voice
        return when (BookTtsBindingPolicy.autoState(row, enabled[row.engineId].orEmpty())) {
            BookTtsBindingPolicy.AutoState.PENDING -> context.getString(R.string.character_tts_pending_generic)
            BookTtsBindingPolicy.AutoState.PROVISIONAL,
            BookTtsBindingPolicy.AutoState.STABLE -> name
            BookTtsBindingPolicy.AutoState.PROTECTED -> "全书固定 · $name"
        }
    }

    companion object {
        suspend fun load(key: String): BookCharacterVoiceCatalog {
            val settings = ReadAloudVoices.prepare(key, multi = true)
            val engines = TtsEngineStore.engines()
            val labels = VoiceSettingsState.from(settings, engines)
            val names = mutableMapOf<VoiceRef, String>()
            val categories = mutableMapOf<VoiceRef, TtsVoiceCategory>()
            val enabled = mutableMapOf<String, Set<String>>()
            engines.filter { it.isSelectable && it.usesGeneratedAudio }.forEach { engine ->
                val voices = engine.enabledVoices()
                enabled[engine.id] = voices.mapTo(hashSetOf()) { it.id }
                voices.forEach { voice ->
                    val ref = VoiceRef(engine.id, voice.id)
                    names[ref] = voice.name
                    categories[ref] = voice.voiceCategory()
                }
            }
            return BookCharacterVoiceCatalog(
                loaded = true,
                narrator = labels.narrator,
                roleEngineId = settings.roleEngineId,
                names = names,
                engineNames = engines.associate { it.id to it.name },
                enabled = enabled,
                categories = categories,
            )
        }
    }
}
