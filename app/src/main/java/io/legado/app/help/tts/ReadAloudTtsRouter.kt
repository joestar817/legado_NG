package io.legado.app.help.tts

import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.data.entities.BookCharacterTtsBinding.BindingMode
import io.legado.app.data.entities.BookCharacterTtsBinding.Slot
import io.legado.app.data.entities.VoiceRef
import io.legado.app.help.config.AppConfig
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.character.StoryboardSegment
import io.legado.app.ui.book.character.StoryboardSegmentType

/** 以整章快照查表，逐句不访问数据库，不按性别、年龄或引擎的当前声音另做选择。 */
class ReadAloudTtsRouter internal constructor(
    bindings: Map<RoleVoiceKey, BookCharacterTtsBinding>,
    private val roleEngineId: String?,
    private val engines: Map<String, TtsEngineSetting>,
    private val knownRoles: Set<Long>,
    private val names: Map<String, Long> = emptyMap(),
    private val linkedRoles: Map<Long, Long> = emptyMap(),
    private val ignoredRoles: Set<Long> = emptySet(),
    private val ignoredNames: Set<String> = emptySet(),
    private val guests: Map<String, VoiceRef> = emptyMap()
) {
    private val bindings = bindings.filterValues { it.appliesToRoleEngine(roleEngineId) }
    private val usable = buildSet {
        val engineIds = this@ReadAloudTtsRouter.bindings.values.mapTo(hashSetOf()) { it.engineId }
        roleEngineId?.let(engineIds::add)
        engineIds.forEach { id ->
            val engine = engines[id] ?: return@forEach
            if (engine.isSelectable && engine.usesGeneratedAudio) {
                engine.enabledVoices().forEach { add(VoiceRef(id, it.id)) }
            }
        }
    }

    data class Route(
        val engine: TtsEngineSetting,
        val voiceId: String?,
        val voiceStage: String? = null,
        val roleId: Long? = null,
        val needsAssignment: Boolean = false,
        val problem: String? = null,
        val byNarrator: Boolean = false
    ) {
        val bindingUnavailable: Boolean get() = problem != null
    }

    fun route(segment: StoryboardSegment?, narrator: TtsEngineSetting): Route {
        if (segment == null || segment.type == StoryboardSegmentType.NARRATION) {
            return Route(narrator, narrator.activeVoiceId)
        }
        segment.guestToken?.let { guest ->
            val ref = guests[guest]?.takeIf { it.engineId == roleEngineId }
                ?: return Route(narrator, null, needsAssignment = true)
            if (ref !in usable) return Route(narrator, null, problem = "客串发音人暂不可用，请检查引擎")
            return Route(engines.getValue(ref.engineId), ref.voiceId)
        }
        val roleId = roleId(segment) ?: return Route(narrator, narrator.activeVoiceId, byNarrator = true)
        val fixed = bindings[RoleVoiceKey(roleId, Slot.ALL)]
        val stage = segment.voiceStage.takeIf { fixed == null }
        val binding = fixed ?: bindings[RoleVoiceKey(roleId, stage ?: Slot.BASE)]
        if (binding == null) return Route(narrator, null, stage, roleId, needsAssignment = true)
        if (!binding.pending && binding.bindingMode == BindingMode.INHERIT) {
            return Route(narrator, narrator.activeVoiceId, roleId = roleId, byNarrator = true)
        }
        val ref = binding.voiceRef
        val engine = engines[binding.engineId]
        val problem = when {
            binding.pending -> "待分配，请在角色朗读中确认或重新选声"
            engine == null || ref !in usable -> "发音人暂不可用，请检查引擎和发音人"
            else -> null
        }
        return Route(engine ?: narrator, binding.voiceId, stage, roleId, problem = problem)
    }

    private fun roleId(segment: StoryboardSegment): Long? {
        if (segment.identityType == StoryboardSegment.IdentityType.GUEST) return null
        val linked = segment.speakerId?.let(linkedRoles::get)
        if (linked in ignoredRoles) return null
        linked?.takeIf(knownRoles::contains)?.let { return it }
        if (segment.castRoleId in ignoredRoles) return null
        segment.castRoleId?.takeIf(knownRoles::contains)?.let { return it }
        return segment.speakerName?.let(BookTtsCastingCoordinator::normalizeIdentityName)
            ?.takeUnless(ignoredNames::contains)?.let(names::get)
    }

    companion object {
        fun createForCurrentBook(): ReadAloudTtsRouter? =
            if (AppConfig.readAloudMultiRole) ReadBook.book?.let(::create) else null

        fun create(book: Book): ReadAloudTtsRouter = create(book.voiceWorkKey)

        internal fun create(key: String): ReadAloudTtsRouter {
            val dao = appDb.bookCharacterDao
            val engines = TtsEngineStore.engines().associateBy { it.id }
            return appDb.runInTransaction<ReadAloudTtsRouter> {
                val roster = dao.getTtsCastRoles(key)
                val roles = roster.filter { it.isRoutableRole() }
                val cards = BookTtsCastingCoordinator.canonicalCardRoleNames(dao.getCharacters(key), roles)
                ReadAloudTtsRouter(
                    bindings = dao.getTtsBindings(key).roleBindings(),
                    roleEngineId = ReadAloudVoices.settings(key).roleEngineId,
                    engines = engines,
                    knownRoles = roles.mapTo(hashSetOf()) { it.id },
                    names = (BookTtsCastingCoordinator.roleNameIndex(roles) + cards).mapValues { it.value.id },
                    linkedRoles = roster.mapNotNull { role -> role.linkedCharacterId?.let { it to role.id } }.toMap(),
                    ignoredRoles = roster.filter { it.ignored }.mapTo(hashSetOf()) { it.id },
                    ignoredNames = BookTtsCastingCoordinator.blockedIdentityNames(roster) - cards.keys,
                    guests = BookTtsCastingCoordinator.guests(key)
                )
            }
        }
    }
}
