package io.legado.app.help.tts

import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.data.dao.BookCharacterDao.ActiveVoiceStage

internal object BookTtsBindingPolicy {

    const val STABLE_AUTO_CONFIDENCE = 0.85f

    enum class AutoState {
        PENDING,
        PROVISIONAL,
        STABLE,
        PROTECTED
    }

    fun autoState(
        binding: BookCharacterTtsBinding?,
        usableVoiceIds: Set<String>
    ): AutoState {
        binding ?: return AutoState.PENDING
        if (binding.pending) return AutoState.PENDING
        if (binding.bindingMode != BookCharacterTtsBinding.BindingMode.AUTO) {
            return AutoState.PROTECTED
        }
        binding.voiceId?.takeIf { it.isNotBlank() && it in usableVoiceIds }
            ?: return AutoState.PENDING
        return if (binding.autoConfidence >= STABLE_AUTO_CONFIDENCE) {
            AutoState.STABLE
        } else {
            AutoState.PROVISIONAL
        }
    }
}

internal data class RoleVoiceKey(val roleId: Long, val slot: String) {
    // 数据库的演播角色 ID 始终大于零。客串的 slot 仅是本章的临时标识，绝不入库。
    val isGuest get() = roleId == 0L
}

/** 已有声音只在读者主动要求重新匹配时调整。目录暂时不可用不会覆盖保存的选择。 */
internal fun Map<RoleVoiceKey, BookCharacterTtsBinding>.needsAssignment(
    key: RoleVoiceKey, replaceAuto: Boolean = false
): Boolean {
    if (containsKey(RoleVoiceKey(key.roleId, BookCharacterTtsBinding.Slot.ALL))) return false
    val binding = get(key) ?: return true
    return binding.bindingMode == BookCharacterTtsBinding.BindingMode.AUTO &&
        (replaceAuto || !binding.pending && binding.voiceId.isNullOrBlank())
}

internal fun List<BookCharacterTtsBinding>.roleBindings(): Map<RoleVoiceKey, BookCharacterTtsBinding> =
    filter { it.targetType == BookCharacterTtsBinding.TargetType.CAST_ROLE && it.archived.isEmpty() }
        .associateBy { RoleVoiceKey(it.targetId, it.slot) }

/** 角色手选和旁白代读跨引擎保留；自动配音只复用当前角色引擎的记录。 */
internal fun BookCharacterTtsBinding.appliesToRoleEngine(roleEngineId: String?): Boolean =
    bindingMode != BookCharacterTtsBinding.BindingMode.AUTO || engineId == roleEngineId


/** Old automatic stage bindings are retained for cache/voice reuse, but not an active stage without a trusted event. */
internal fun BookCharacterTtsBinding.isActiveStage(staged: Boolean, activeStages: Set<ActiveVoiceStage>): Boolean =
    slot == BookCharacterTtsBinding.Slot.ALL || slot == BookCharacterTtsBinding.Slot.BASE || staged &&
        (bindingMode != BookCharacterTtsBinding.BindingMode.AUTO || ActiveVoiceStage(targetId, slot) in activeStages)
