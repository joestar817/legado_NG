package io.legado.app.help.tts

import android.util.Log
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import io.legado.app.BuildConfig
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.data.entities.VoiceRef
import io.legado.app.data.entities.BookCharacterTtsBinding.Slot
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.data.entities.BookTtsCastRoleContribution
import io.legado.app.help.ai.AiBuiltinFeature
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.resolveBuiltinTextModel
import io.legado.app.help.ai.AiManager
import io.legado.app.help.ai.AiMessage
import io.legado.app.ui.book.character.ChapterStoryboard
import io.legado.app.ui.book.character.StoryboardIdentityLink
import io.legado.app.ui.book.character.StoryboardSegment
import io.legado.app.ui.book.character.StoryboardSegmentType
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import splitties.init.appCtx
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap

/**
 * 把分镜里稳定但尚未进入正式角色卡的说话人沉淀为“演播角色”，并为当前多人引擎补空绑定。
 * 正式角色卡和手动／继承绑定都只读，绝不在这里静默创建或覆盖。
 */
object BookTtsCastingCoordinator {

    private const val PROMPT_ASSET = "skills/tts_casting/SKILL.md"
    private val castingJson = GsonBuilder().disableHtmlEscaping().create()
    private val voiceProfileKeys = setOf(
        "profile", "role_hints", "age_stage", "age_min", "age_max",
        "description", "timbre", "accent", "personality", "gender"
    )
    // 协议占位符和无独立身份的代词不能作为全书唯一键。第一人称“我”由分镜明确指定。
    private val reservedNames = setOf(
        "旁白", "心声", "对白男", "对白女", "待确认说话人", "未具名发言", "默认对白", "男声", "女声",
        "你", "他", "她", "它", "他们", "她们", "对方", "某人", "那人", "这人"
    )
    // 最近各章的客串与正式角色共用一次批量选音。分镜重做后修订号改变，旧客串不再命中。
    private val guestVoices = linkedMapOf<Pair<String, String>, VoiceRef>()

    internal fun guests(key: String): Map<String, VoiceRef> = synchronized(guestVoices) {
        guestVoices.filterKeys { it.first == key }.mapKeys { it.key.second }
    }

    private fun rememberGuest(key: String, token: String, ref: VoiceRef) = synchronized(guestVoices) {
        guestVoices[key to token] = ref
        while (guestVoices.size > 256) guestVoices.remove(guestVoices.keys.first())
    }

    private val prepareMutexes = ConcurrentHashMap<String, Mutex>()
    private val assignmentMutexes = ConcurrentHashMap<String, Mutex>()

    private fun prepareMutex(workKey: String): Mutex =
        prepareMutexes.getOrPut(workKey) { Mutex() }

    private fun assignmentMutex(workKey: String): Mutex =
        assignmentMutexes.getOrPut(workKey) { Mutex() }

    fun storyboardContextRoles(book: Book, chapterIndex: Int): List<BookTtsCastRole> {
        val workKey = BookCharacterProfile.workKey(book.name, book.author)
        return appDb.bookCharacterDao.getTtsCastRoles(workKey)
            .filter { it.isRoutableRole() }
            .filter { role ->
                role.identityState == BookTtsCastRole.IdentityState.STABLE ||
                    kotlin.math.abs(role.lastChapterIndex - chapterIndex) <= 12
            }
    }

    internal fun protectedStoryboardAliasNames(book: Book): Set<String> {
        val workKey = BookCharacterProfile.workKey(book.name, book.author)
        val dao = appDb.bookCharacterDao
        val bindings = dao.getTtsBindings(workKey)
        return dao.getTtsCastRoles(workKey).asSequence()
            .filter { role -> role.ignored || role.isPinnedInRoster() || hasProtectedBinding(role.id, bindings) }
            .flatMap { role -> (listOf(role.name) + roleAliases(role)).asSequence() }
            .toSet()
    }

    /** 只做本地角色同步。预取、播放和查看分镜可复用同一份结果，无需等整章选音。 */
    suspend fun prepareRoles(book: Book, storyboard: ChapterStoryboard): ChapterStoryboard {
        val workKey = BookCharacterProfile.workKey(book.name, book.author)
        return prepareMutex(workKey).withLock {
            val roles = try {
                appDb.runInTransaction(Callable {
                    syncCastRoles(book, storyboard.sourceChapterIndex.coerceAtLeast(0), storyboard)
                })
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                AppLog.put("演播角色同步失败，继续使用现有绑定\n${error.localizedMessage}", error)
                appDb.bookCharacterDao.getTtsCastRoles(workKey)
            }
            relinkStoryboard(workKey, storyboard, roles)
        }
    }

    internal fun relinkForPreview(workKey: String, storyboard: ChapterStoryboard): ChapterStoryboard =
        relinkStoryboard(workKey, storyboard, appDb.bookCharacterDao.getTtsCastRoles(workKey))

    /** 只请求本章实际缺失的角色和声龄，每个组合只出现一次。 */
    suspend fun assignMissingRolesForPlayback(
        workKey: String,
        storyboard: ChapterStoryboard,
        onAssignmentRequired: () -> Unit = {}
    ): Int = assignMissingVoices(
        workKey, storyboard.scenes.asSequence().flatMap { it.segments }, onAssignmentRequired
    )

    internal suspend fun assignMissingVoices(
        workKey: String,
        segments: Sequence<StoryboardSegment>,
        onAssignmentRequired: () -> Unit = {}
    ): Int {
        val groups = segments.filter {
            it.type != StoryboardSegmentType.NARRATION && (it.guestToken != null ||
                it.castRoleId != null && it.identityType != StoryboardSegment.IdentityType.GUEST)
        }.groupBy { segment ->
            segment.guestToken?.let { RoleVoiceKey(0, it) }
                ?: RoleVoiceKey(requireNotNull(segment.castRoleId), segment.voiceStage ?: Slot.BASE)
        }
        if (groups.isEmpty()) return 0
        return assignTargets(workKey, groups, replaceAuto = false, onRequired = onAssignmentRequired)
    }

    suspend fun reassignTemporaryRoles(workKey: String, roleId: Long? = null): Int =
        assignTargets(workKey, emptyMap(), replaceAuto = true, roleId = roleId)

    internal fun normalizeIdentityName(name: String): String {
        val boundaryPunctuation = setOf(
            '“', '”', '‘', '’', '「', '」', '『', '』', ':', '：', '，', ',', '。', '.', '！', '!', '？', '?'
        )
        return name.trim { it.isWhitespace() || it in boundaryPunctuation }
            .replace(Regex("\\s+"), " ")
            .lowercase()
    }

    internal fun isStableCastName(name: String): Boolean {
        val value = normalizeIdentityName(name)
        return value.length in 1..48 && value !in reservedNames &&
            value.none(Char::isISOControl) && value.any(Char::isLetter)
    }

    fun discardCachedChapter(workKey: String, bookUrl: String, chapterIndex: Int, cacheKeys: Set<String>) {
        appDb.runInTransaction {
            val dao = appDb.bookCharacterDao
            dao.invalidateVoiceChapters(bookUrl, chapterIndex)
            val removed = dao.getTtsCastRoleContributions(workKey, chapterIndex).filter { it.cacheKey in cacheKeys }
            removed.forEach(dao::deleteTtsCastRoleContribution)
            removed.forEach { rebuildRoleFromContributions(it.roleId) }
        }
    }

    private fun syncCastRoles(
        book: Book,
        chapterIndex: Int,
        storyboard: ChapterStoryboard
    ): List<BookTtsCastRole> {
        val dao = appDb.bookCharacterDao
        val profile = dao.getOrCreateProfile(book.name, book.author, book.bookUrl)
        val persistedCharacters = dao.getCharacters(profile.workKey)
        val persistedRoles = dao.getTtsCastRoles(profile.workKey)
        val cardRoleNames = canonicalCardRoleNames(persistedCharacters, persistedRoles.filter { it.isRoutableRole() })
        val blockedNames = blockedIdentityNames(persistedRoles) - cardRoleNames.keys
        val blockedRoles = persistedRoles.filter { it.ignored }
        val blockedRoleIds = blockedRoles.mapTo(mutableSetOf()) { it.id }
        val blockedCardIds = blockedRoles.mapNotNullTo(mutableSetOf()) { it.linkedCharacterId }
        val cardsById = persistedCharacters.filter { it.enabled }.associateBy { it.id }
        val cardsByName = buildMap {
            cardsById.values.forEach { put(normalizeIdentityName(it.name), it) }
            val aliases = cardsById.values.flatMap { card ->
                card.aliasesJson?.let { GSON.fromJsonObject<List<String>>(it).getOrNull() }
                    .orEmpty().map { normalizeIdentityName(it) to card }
            }.groupBy({ it.first }, { it.second })
            aliases.forEach { (name, cards) ->
                cards.distinctBy { it.id }.singleOrNull()?.let { putIfAbsent(name, it) }
            }
        }
        val castRolesById = persistedRoles.associateBy { it.id }
        val rolesForCards = mutableMapOf<Long, BookTtsCastRole?>()
        val bindings = dao.getTtsBindings(profile.workKey)
        val linkedRoleIds = applyExplicitIdentityLinks(profile.workKey, storyboard.identityLinks, bindings)
        val discovered = storyboard.scenes
            .flatMap { it.segments }
            .filter { it.type == StoryboardSegmentType.DIALOGUE || it.type == StoryboardSegmentType.THOUGHT }
            .mapNotNull { segment ->
                val name = segment.speakerName?.trim().orEmpty()
                val normalizedName = normalizeIdentityName(name)
                if (segment.castRoleId in blockedRoleIds ||
                    segment.speakerId in blockedCardIds
                ) return@mapNotNull null
                val resolvedRole = segment.castRoleId?.let(castRolesById::get)
                val cardById = segment.speakerId?.let(cardsById::get)
                if (resolvedRole == null && cardById == null && normalizedName in blockedNames) {
                    return@mapNotNull null
                }
                val card = if (resolvedRole == null &&
                    segment.identityType != StoryboardSegment.IdentityType.GUEST
                ) {
                    cardById ?: cardsByName[normalizedName]
                } else null
                val cardRole = card?.let {
                    rolesForCards.getOrPut(it.id) {
                        dao.addCharacterToCasting(it, BookTtsCastRole.Source.AI_STORYBOARD)
                    }
                }
                if (cardRole?.ignored == true) return@mapNotNull null
                val gender = (card?.gender ?: cardRole?.gender)?.takeIf {
                    it == BookCharacter.Gender.MALE || it == BookCharacter.Gender.FEMALE
                } ?: segment.speakerGender
                DiscoveredOccurrence(
                    name = cardRole?.name ?: name,
                    gender = gender,
                    ageBand = segment.speakerAgeBand,
                    text = segment.text.trim(),
                    castRoleId = cardRole?.id ?: segment.castRoleId,
                    identityType = if (cardRole != null) {
                        StoryboardSegment.IdentityType.CAST_ROLE
                    } else segment.identityType,
                    nameType = if (cardRole != null) {
                        StoryboardSegment.NameType.PROPER_NAME
                    } else segment.nameType,
                    identityEvidence = segment.identityEvidence,
                    genderEvidence = segment.genderEvidence,
                    mergeCastRoleIds = segment.mergeCastRoleIds,
                    evidence = segment.evidence.removePrefix("AI归因：").trim()
                )
            }
        discovered.filter { it.identityType == StoryboardSegment.IdentityType.GUEST }
            .groupBy { normalizeIdentityName(it.name) }
            .forEach { (normalizedName, occurrences) ->
                val old = roleNameIndex(dao.getTtsCastRoles(profile.workKey))[normalizedName]
                    ?: return@forEach
                if (old.isPinnedInRoster() || old.ignored || hasProtectedBinding(old.id, bindings)) {
                    return@forEach
                }
                if (!shouldDowngradeRoleToGuest(
                        old,
                        occurrences.any { it.identityEvidence == StoryboardSegment.Evidence.EXPLICIT }
                    )
                ) return@forEach
                old.identityState = BookTtsCastRole.IdentityState.GUEST
                old.updatedAt = System.currentTimeMillis()
                dao.updateTtsCastRole(old)
                dao.deleteTtsBindings(
                    old.workKey,
                    BookCharacterTtsBinding.TargetType.CAST_ROLE,
                    old.id
                )
            }

        val activeRoleIds = discovered.filter {
            it.identityType == StoryboardSegment.IdentityType.CAST_ROLE ||
                it.identityType == StoryboardSegment.IdentityType.STABLE_CANDIDATE ||
                it.identityType == StoryboardSegment.IdentityType.PENDING
        }.filter { it.name.isNotBlank() && (it.castRoleId != null || isStableCastName(it.name)) }
            .groupBy { occurrence ->
                occurrence.castRoleId?.takeIf { it > 0L }?.let { "id:$it" }
                    ?: "name:${normalizeIdentityName(occurrence.name)}"
            }
            .values
            .mapNotNull { occurrences ->
                upsertDiscoveredRole(
                    workKey = profile.workKey,
                    chapterIndex = chapterIndex,
                    cacheKey = storyboard.sourceCacheKey.ifBlank { "legacy:$chapterIndex" },
                    cacheRevision = storyboard.sourceCacheRevision.takeIf { it > 0L } ?: 1L,
                    occurrences = occurrences
                )
            }.toSet()
        val cacheKey = storyboard.sourceCacheKey.ifBlank { "legacy:$chapterIndex" }
        val cacheRevision = storyboard.sourceCacheRevision.takeIf { it > 0L } ?: 1L
        val previousRoleIds = dao.getTtsCastRoleContributions(profile.workKey, chapterIndex)
            .mapTo(mutableSetOf()) { it.roleId }
        dao.deleteStaleTtsCastRoleContributions(
            profile.workKey,
            chapterIndex,
            cacheKey,
            cacheRevision
        )
        (previousRoleIds + activeRoleIds + linkedRoleIds).forEach(::rebuildRoleFromContributions)

        return dao.getTtsCastRoles(profile.workKey)
    }

    private fun applyExplicitIdentityLinks(
        workKey: String,
        identityLinks: List<StoryboardIdentityLink>,
        bindings: List<BookCharacterTtsBinding>
    ): Set<Long> {
        if (identityLinks.isEmpty()) return emptySet()
        val dao = appDb.bookCharacterDao
        val affectedRoleIds = mutableSetOf<Long>()
        val blockedNames = blockedIdentityNames(dao.getTtsCastRoles(workKey))
        identityLinks.distinctBy { link ->
            Triple(normalizeIdentityName(link.aliasName), link.characterId, link.castRoleId)
        }.forEach { link ->
            val alias = link.aliasName.trim()
            val normalizedAlias = normalizeIdentityName(alias)
            if (!isStableCastName(alias) || normalizedAlias in blockedNames) return@forEach
            var target = (link.castRoleId?.let(dao::getTtsCastRole)
                ?: link.characterId?.let { dao.getTtsCastRoleLinkedToCharacter(workKey, it) })
                ?.takeIf { it.workKey == workKey && !it.ignored } ?: return@forEach
            if (normalizedAlias == normalizeIdentityName(target.name)) return@forEach
            val source = roleNameIndex(dao.getTtsCastRoles(workKey))[normalizedAlias]
            if (source != null && source.id != target.id) {
                if (source.isPinnedInRoster() || hasProtectedBinding(source.id, bindings)) return@forEach
                target = mergeRoles(target, source)
            }
            target.aliasesJson = GSON.toJson(
                (roleAliases(target) + alias)
                    .map(String::trim)
                    .filter { it.isNotBlank() && normalizeIdentityName(it) != normalizeIdentityName(target.name) }
                    .distinctBy(::normalizeIdentityName)
            )
            target.identityEvidence = BookTtsCastRole.Evidence.EXPLICIT
            target.identityEvidenceJson = GSON.toJson(
                (roleEvidence(target) + link.evidence.trim())
                    .filter(String::isNotBlank)
                    .distinct()
                    .takeLast(6)
            )
            target.updatedAt = System.currentTimeMillis()
            dao.updateTtsCastRole(target)
            affectedRoleIds += target.id
        }
        return affectedRoleIds
    }

    private fun upsertDiscoveredRole(
        workKey: String,
        chapterIndex: Int,
        cacheKey: String,
        cacheRevision: Long,
        occurrences: List<DiscoveredOccurrence>
    ): Long? {
        val dao = appDb.bookCharacterDao
        val currentRoles = dao.getTtsCastRoles(workKey)
        val byName = roleNameIndex(currentRoles)
        val explicitProperName = occurrences.firstOrNull {
            it.nameType == StoryboardSegment.NameType.PROPER_NAME &&
                it.identityEvidence == StoryboardSegment.Evidence.EXPLICIT
        }
        val preferred = explicitProperName ?: occurrences.maxByOrNull {
            evidenceRank(it.identityEvidence) * 10 + nameTypeRank(it.nameType)
        } ?: return null
        val preferredName = preferred.name.trim()
        val preferredNormalizedName = normalizeIdentityName(preferredName)
        val referenced = occurrences.asSequence()
            .mapNotNull { it.castRoleId?.takeIf { id -> id > 0L } }
            .mapNotNull(dao::getTtsCastRole)
            .firstOrNull { it.workKey == workKey && !it.ignored }
        val targetByName = byName[preferredNormalizedName]
        var target = referenced?.takeIf { it.isPinnedInRoster() } ?: targetByName ?: referenced
        val mergeIds = occurrences.flatMap { it.mergeCastRoleIds }.toMutableSet()
        if (target != null && referenced != null && target.id != referenced.id) mergeIds += referenced.id
        if (target == null) {
            val now = System.currentTimeMillis()
            val initialCounts = mapOf(chapterIndex.toString() to occurrences.size)
            val identityState = resolvedIdentityState(null, occurrences, preferred)
            val role = BookTtsCastRole(
                workKey = workKey,
                name = preferredName,
                gender = preferred.gender,
                aliasesJson = "[]",
                firstChapterIndex = chapterIndex,
                lastChapterIndex = chapterIndex,
                occurrenceCount = occurrences.size,
                representativeTextsJson = GSON.toJson(representativeTexts(emptyList(), occurrences)),
                identityState = identityState,
                nameType = preferred.nameType,
                identityEvidence = preferred.identityEvidence,
                genderEvidence = preferred.genderEvidence,
                chapterOccurrencesJson = GSON.toJson(initialCounts),
                identityEvidenceJson = GSON.toJson(identityEvidenceItems(emptyList(), occurrences)),
                createdAt = now,
                updatedAt = now
            )
            val newId = dao.upsertTtsCastRole(role)
            target = dao.getTtsCastRole(newId) ?: role.copy(id = newId)
        }
        var resolvedTarget: BookTtsCastRole = checkNotNull(target)

        mergeIds.filter { it > 0L && it != resolvedTarget.id }.distinct().forEach { sourceId ->
            val source = dao.getTtsCastRole(sourceId) ?: return@forEach
            if (source.workKey != workKey || source.ignored || source.isPinnedInRoster()) return@forEach
            if (hasProtectedBinding(source.id, dao.getTtsBindings(workKey))) return@forEach
            resolvedTarget = mergeRoles(resolvedTarget, source)
        }

        val aliases = roleAliases(resolvedTarget).toMutableList()
        if (!resolvedTarget.isPinnedInRoster() &&
            normalizeIdentityName(resolvedTarget.name) != preferredNormalizedName &&
            explicitProperName != null &&
            resolvedTarget.nameType != BookTtsCastRole.NameType.PROPER_NAME
        ) {
            aliases += resolvedTarget.name
            resolvedTarget.name = preferredName
        }
        occurrences.map { it.name.trim() }
            .filter { it.isNotBlank() && normalizeIdentityName(it) != normalizeIdentityName(resolvedTarget.name) }
            .forEach(aliases::add)
        resolvedTarget.aliasesJson = GSON.toJson(aliases.distinctBy(::normalizeIdentityName))

        val strongestGender = occurrences.maxByOrNull { evidenceRank(it.genderEvidence) }
        if (strongestGender != null &&
            evidenceRank(strongestGender.genderEvidence) > evidenceRank(resolvedTarget.genderEvidence)
        ) {
            resolvedTarget.gender = strongestGender.gender
            resolvedTarget.genderEvidence = strongestGender.genderEvidence
        }
        if (evidenceRank(preferred.identityEvidence) > evidenceRank(resolvedTarget.identityEvidence)) {
            resolvedTarget.identityEvidence = preferred.identityEvidence
        }
        if (nameTypeRank(preferred.nameType) > nameTypeRank(resolvedTarget.nameType)) {
            resolvedTarget.nameType = preferred.nameType
        }
        val nextIdentityState = resolvedIdentityState(resolvedTarget, occurrences, preferred)
        resolvedTarget.identityState = if (
            resolvedTarget.isPinnedInRoster() || nextIdentityState == BookTtsCastRole.IdentityState.PENDING &&
            hasProtectedBinding(resolvedTarget.id, dao.getTtsBindings(workKey))
        ) {
            BookTtsCastRole.IdentityState.STABLE
        } else {
            nextIdentityState
        }

        val chapterCounts = chapterCounts(resolvedTarget).toMutableMap()
        chapterCounts[chapterIndex.toString()] = occurrences.size
        resolvedTarget.chapterOccurrencesJson = GSON.toJson(chapterCounts)
        resolvedTarget.occurrenceCount = chapterCounts.values.sum()
        val chapterIndexes = chapterCounts.keys.mapNotNull(String::toIntOrNull)
        if (chapterIndexes.isNotEmpty()) {
            resolvedTarget.firstChapterIndex = chapterIndexes.min()
            resolvedTarget.lastChapterIndex = chapterIndexes.max()
        }
        resolvedTarget.representativeTextsJson = GSON.toJson(
            representativeTexts(roleSamples(resolvedTarget), occurrences)
        )
        resolvedTarget.identityEvidenceJson = GSON.toJson(
            identityEvidenceItems(roleEvidence(resolvedTarget), occurrences)
        )
        resolvedTarget.updatedAt = System.currentTimeMillis()
        dao.updateTtsCastRole(resolvedTarget)
        val contributionGender = occurrences.maxByOrNull { evidenceRank(it.genderEvidence) }
        val now = System.currentTimeMillis()
        dao.upsertTtsCastRoleContribution(
            BookTtsCastRoleContribution(
                workKey = workKey,
                chapterIndex = chapterIndex,
                roleId = resolvedTarget.id,
                cacheKey = cacheKey,
                cacheRevision = cacheRevision,
                namesJson = GSON.toJson(
                    (listOf(preferred.name.trim()) + occurrences.map { it.name.trim() })
                        .filter(String::isNotBlank)
                        .distinctBy(::normalizeIdentityName)
                ),
                gender = contributionGender?.gender ?: BookCharacter.Gender.UNKNOWN,
                ageBand = occurrences.mapNotNull { it.ageBand }.distinct().singleOrNull(),
                identityState = resolvedIdentityState(null, occurrences, preferred),
                nameType = preferred.nameType,
                identityEvidence = preferred.identityEvidence,
                genderEvidence = contributionGender?.genderEvidence ?: BookTtsCastRole.Evidence.UNKNOWN,
                occurrenceCount = occurrences.size,
                representativeTextsJson = GSON.toJson(representativeTexts(emptyList(), occurrences)),
                identityEvidenceJson = GSON.toJson(identityEvidenceItems(emptyList(), occurrences)),
                createdAt = now,
                updatedAt = now
            )
        )
        return resolvedTarget.id
    }

    private fun mergeRoles(target: BookTtsCastRole, source: BookTtsCastRole): BookTtsCastRole {
        val dao = appDb.bookCharacterDao
        mergeRoleContributions(target.id, source.id)
        val aliases = (roleAliases(target) + source.name + roleAliases(source))
            .filter { normalizeIdentityName(it) != normalizeIdentityName(target.name) }
            .distinctBy(::normalizeIdentityName)
        target.aliasesJson = GSON.toJson(aliases)
        target.representativeTextsJson = GSON.toJson(
            (roleSamples(target) + roleSamples(source)).filter { it.isNotBlank() }.distinct().take(4)
        )
        target.identityEvidenceJson = GSON.toJson(
            (roleEvidence(target) + roleEvidence(source)).filter { it.isNotBlank() }.distinct().take(6)
        )
        val counts = chapterCounts(target).toMutableMap()
        chapterCounts(source).forEach { (chapter, count) ->
            counts[chapter] = (counts[chapter] ?: 0) + count
        }
        target.chapterOccurrencesJson = GSON.toJson(counts)
        target.occurrenceCount = counts.values.sum()
        if (evidenceRank(source.genderEvidence) > evidenceRank(target.genderEvidence)) {
            target.gender = source.gender
            target.genderEvidence = source.genderEvidence
        }
        target.ageBand = listOfNotNull(target.ageBand, source.ageBand).distinct().singleOrNull()
        if (evidenceRank(source.identityEvidence) > evidenceRank(target.identityEvidence)) {
            target.identityEvidence = source.identityEvidence
        }
        if (nameTypeRank(source.nameType) > nameTypeRank(target.nameType)) target.nameType = source.nameType
        if (identityStateRank(source.identityState) > identityStateRank(target.identityState)) {
            target.identityState = source.identityState
        }
        target.firstChapterIndex = minOf(target.firstChapterIndex, source.firstChapterIndex)
        target.lastChapterIndex = maxOf(target.lastChapterIndex, source.lastChapterIndex)

        val bindings = dao.getTtsBindings(target.workKey)
        bindings.filter {
            it.targetType == BookCharacterTtsBinding.TargetType.CAST_ROLE && it.targetId == source.id
        }.forEach { sourceBinding ->
            val targetBinding = bindings.firstOrNull {
                it.targetType == BookCharacterTtsBinding.TargetType.CAST_ROLE &&
                    it.targetId == target.id &&
                    it.slot == sourceBinding.slot
            }
            if (targetBinding == null || bindingRank(sourceBinding.bindingMode) > bindingRank(targetBinding.bindingMode)) {
                dao.upsertTtsBinding(
                    sourceBinding.copy(targetId = target.id, updatedAt = System.currentTimeMillis())
                )
            }
            dao.deleteTtsBinding(
                sourceBinding.workKey,
                sourceBinding.targetType,
                sourceBinding.targetId,
                sourceBinding.engineId,
                sourceBinding.slot
            )
        }
        dao.moveVoiceEvents(source.id, target.id)
        dao.deleteTtsCastRole(source)
        return target
    }

    private fun mergeRoleContributions(targetRoleId: Long, sourceRoleId: Long) {
        val dao = appDb.bookCharacterDao
        val targetByChapter = dao.getTtsCastRoleContributions(targetRoleId)
            .associateBy { it.chapterIndex }
        dao.getTtsCastRoleContributions(sourceRoleId).forEach { source ->
            val target = targetByChapter[source.chapterIndex]
            val merged = if (target == null) {
                source.copy(roleId = targetRoleId, updatedAt = System.currentTimeMillis())
            } else {
                val primary = listOf(target, source).maxWithOrNull(
                    compareBy<BookTtsCastRoleContribution> { nameTypeRank(it.nameType) }
                        .thenBy { evidenceRank(it.identityEvidence) }
                        .thenBy { it.cacheRevision }
                ) ?: target
                target.copy(
                    cacheKey = primary.cacheKey,
                    cacheRevision = maxOf(target.cacheRevision, source.cacheRevision),
                    namesJson = GSON.toJson(
                        (contributionNames(primary) + contributionNames(target) + contributionNames(source))
                            .filter(String::isNotBlank)
                            .distinctBy(::normalizeIdentityName)
                    ),
                    gender = if (evidenceRank(source.genderEvidence) > evidenceRank(target.genderEvidence)) {
                        source.gender
                    } else {
                        target.gender
                    },
                    ageBand = listOfNotNull(target.ageBand, source.ageBand).distinct().singleOrNull(),
                    identityState = if (identityStateRank(source.identityState) > identityStateRank(target.identityState)) {
                        source.identityState
                    } else {
                        target.identityState
                    },
                    nameType = primary.nameType,
                    identityEvidence = primary.identityEvidence,
                    genderEvidence = listOf(target, source).maxByOrNull {
                        evidenceRank(it.genderEvidence)
                    }?.genderEvidence ?: target.genderEvidence,
                    occurrenceCount = target.occurrenceCount + source.occurrenceCount,
                    representativeTextsJson = GSON.toJson(
                        (contributionSamples(target) + contributionSamples(source))
                            .filter(String::isNotBlank).distinct().take(4)
                    ),
                    identityEvidenceJson = GSON.toJson(
                        (contributionEvidence(target) + contributionEvidence(source))
                            .filter(String::isNotBlank).distinct().take(6)
                    ),
                    updatedAt = System.currentTimeMillis()
                )
            }
            dao.upsertTtsCastRoleContribution(merged)
            dao.deleteTtsCastRoleContribution(source)
        }
    }

    private fun rebuildRoleFromContributions(roleId: Long) {
        val dao = appDb.bookCharacterDao
        val role = dao.getTtsCastRole(roleId) ?: return
        val contributions = dao.getTtsCastRoleContributions(roleId)
        if (contributions.isEmpty()) {
            if (role.ignored) return
            val bindings = dao.getTtsBindings(role.workKey)
            if (role.isPinnedInRoster() || hasProtectedBinding(role.id, bindings)) return
            bindings.filter {
                it.targetType == BookCharacterTtsBinding.TargetType.CAST_ROLE && it.targetId == role.id
            }.forEach {
                dao.deleteTtsBinding(it.workKey, it.targetType, it.targetId, it.engineId, it.slot)
            }
            dao.deleteTtsCastRole(role)
            return
        }
        val primary = contributions.maxWithOrNull(
            compareBy<BookTtsCastRoleContribution> { nameTypeRank(it.nameType) }
                .thenBy { evidenceRank(it.identityEvidence) }
                .thenBy { identityStateRank(it.identityState) }
                .thenBy { it.cacheRevision }
        ) ?: return
        val persistedNames = listOf(role.name) + roleAliases(role)
        val persistedIdentityEvidence = role.identityEvidence
        val persistedIdentityEvidenceItems = roleEvidence(role)
        val preferredName = contributionNames(primary).firstOrNull().orEmpty()
        val existingWithPreferredName = preferredName.takeIf(String::isNotBlank)
            ?.let { dao.getTtsCastRoleByName(role.workKey, it) }
        if (!role.isPinnedInRoster() && preferredName.isNotBlank() && (existingWithPreferredName == null || existingWithPreferredName.id == role.id)) {
            role.name = preferredName
        }
        val names = contributions.flatMap(::contributionNames)
        role.aliasesJson = GSON.toJson(
            persistentAliases(role.name, persistedNames + names)
        )
        val strongestGender = contributions.maxByOrNull { evidenceRank(it.genderEvidence) }
        if (strongestGender != null) {
            role.gender = strongestGender.gender
            role.genderEvidence = strongestGender.genderEvidence
        }
        role.ageBand = contributions.filter { it.ageBand != null }.maxByOrNull { it.chapterIndex }?.ageBand
        role.identityState = (listOf(role.identityState) + contributions.map { it.identityState })
            .maxByOrNull(::identityStateRank) ?: role.identityState
        role.nameType = primary.nameType
        role.identityEvidence = listOf(persistedIdentityEvidence, primary.identityEvidence)
            .maxByOrNull(::evidenceRank) ?: primary.identityEvidence
        val chapterCounts = contributions.associate { it.chapterIndex.toString() to it.occurrenceCount }
        role.chapterOccurrencesJson = GSON.toJson(chapterCounts)
        role.occurrenceCount = chapterCounts.values.sum()
        role.firstChapterIndex = contributions.minOf { it.chapterIndex }
        role.lastChapterIndex = contributions.maxOf { it.chapterIndex }
        role.representativeTextsJson = GSON.toJson(
            contributions.sortedByDescending { it.cacheRevision }
                .flatMap(::contributionSamples).filter(String::isNotBlank).distinct().take(4)
        )
        role.identityEvidenceJson = GSON.toJson(
            (persistedIdentityEvidenceItems + contributions.sortedByDescending { it.cacheRevision }
                .flatMap(::contributionEvidence))
                .filter(String::isNotBlank).distinct().takeLast(6)
        )
        role.updatedAt = System.currentTimeMillis()
        dao.updateTtsCastRole(role)
    }

    internal fun persistentAliases(canonicalName: String, names: List<String>): List<String> =
        names.map(String::trim)
            .filter { it.isNotBlank() && normalizeIdentityName(it) != normalizeIdentityName(canonicalName) }
            .distinctBy(::normalizeIdentityName)

    private fun resolvedIdentityState(
        old: BookTtsCastRole?,
        occurrences: List<DiscoveredOccurrence>,
        preferred: DiscoveredOccurrence
    ): String {
        if (old != null &&
            occurrences.all { it.identityType == StoryboardSegment.IdentityType.PENDING } &&
            canDowngradeLegacyStableRole(old)
        ) return BookTtsCastRole.IdentityState.PENDING
        if (old?.identityState == BookTtsCastRole.IdentityState.STABLE) return old.identityState
        if (occurrences.any { it.identityType == StoryboardSegment.IdentityType.STABLE_CANDIDATE }) {
            return BookTtsCastRole.IdentityState.STABLE
        }
        if (preferred.nameType == StoryboardSegment.NameType.PROPER_NAME &&
            preferred.identityEvidence == StoryboardSegment.Evidence.EXPLICIT
        ) return BookTtsCastRole.IdentityState.STABLE
        return BookTtsCastRole.IdentityState.PENDING
    }

    internal fun canDowngradeLegacyStableRole(role: BookTtsCastRole): Boolean =
        role.identityState == BookTtsCastRole.IdentityState.STABLE &&
            evidenceRank(role.identityEvidence) <= evidenceRank(BookTtsCastRole.Evidence.INFERRED) &&
            nameTypeRank(role.nameType) <= nameTypeRank(BookTtsCastRole.NameType.GENERIC_LABEL)

    internal fun shouldDowngradeRoleToGuest(
        role: BookTtsCastRole,
        hasExplicitGuestEvidence: Boolean
    ): Boolean = hasExplicitGuestEvidence &&
        role.identityState == BookTtsCastRole.IdentityState.PENDING &&
        role.firstChapterIndex == role.lastChapterIndex &&
        evidenceRank(role.identityEvidence) <= evidenceRank(BookTtsCastRole.Evidence.INFERRED) &&
        nameTypeRank(role.nameType) <= nameTypeRank(BookTtsCastRole.NameType.GENERIC_LABEL)

    internal fun roleNameIndex(roles: List<BookTtsCastRole>): Map<String, BookTtsCastRole> = buildMap {
        val active = roles.filterNot { it.ignored }
        active.forEach { role -> putIfAbsent(normalizeIdentityName(role.name), role) }
        val aliases = active.flatMap { role ->
            roleAliases(role).filter(String::isNotBlank).map { normalizeIdentityName(it) to role }
        }.groupBy({ it.first }, { it.second })
        aliases.forEach { (name, rolesForName) ->
            rolesForName.distinctBy { it.id }.singleOrNull()?.let { putIfAbsent(name, it) }
        }
    }

    internal fun canonicalCardRoleNames(
        characters: List<BookCharacter>,
        activeRoles: List<BookTtsCastRole>,
    ): Map<String, BookTtsCastRole> = buildMap {
        val byCardId = activeRoles.mapNotNull { role -> role.linkedCharacterId?.let { it to role } }.toMap()
        characters.filter { it.enabled && it.name.isNotBlank() }.forEach { card ->
            byCardId[card.id]?.let { putIfAbsent(normalizeIdentityName(card.name), it) }
        }
    }

    internal fun blockedIdentityNames(roles: List<BookTtsCastRole>): Set<String> = buildSet {
        roles.filter { it.ignored }.forEach { role ->
            (listOf(role.name) + roleAliases(role))
                .map(String::trim)
                .filter(String::isNotBlank)
                .mapTo(this, ::normalizeIdentityName)
        }
    }

    private fun roleAliases(role: BookTtsCastRole): List<String> =
        GSON.fromJsonObject<List<String>>(role.aliasesJson).getOrNull().orEmpty()

    private fun roleSamples(role: BookTtsCastRole): List<String> =
        GSON.fromJsonObject<List<String>>(role.representativeTextsJson).getOrNull().orEmpty()

    private fun roleEvidence(role: BookTtsCastRole): List<String> =
        GSON.fromJsonObject<List<String>>(role.identityEvidenceJson).getOrNull().orEmpty()

    private fun contributionNames(contribution: BookTtsCastRoleContribution): List<String> =
        GSON.fromJsonObject<List<String>>(contribution.namesJson).getOrNull().orEmpty()

    private fun contributionSamples(contribution: BookTtsCastRoleContribution): List<String> =
        GSON.fromJsonObject<List<String>>(contribution.representativeTextsJson).getOrNull().orEmpty()

    private fun contributionEvidence(contribution: BookTtsCastRoleContribution): List<String> =
        GSON.fromJsonObject<List<String>>(contribution.identityEvidenceJson).getOrNull().orEmpty()

    private fun chapterCounts(role: BookTtsCastRole): Map<String, Int> =
        GSON.fromJsonObject<Map<String, Int>>(role.chapterOccurrencesJson).getOrNull().orEmpty()
            .filterValues { it >= 0 }

    private fun representativeTexts(
        existing: List<String>,
        occurrences: List<DiscoveredOccurrence>
    ): List<String> = (existing + occurrences.map { it.text })
        .map { it.trim().take(120) }
        .filter { it.isNotBlank() }
        .distinct()
        .take(4)

    private fun identityEvidenceItems(
        existing: List<String>,
        occurrences: List<DiscoveredOccurrence>
    ): List<String> = (existing + occurrences.map { it.evidence })
        .map { it.trim().take(120) }
        .filter { it.isNotBlank() }
        .distinct()
        .take(6)

    private fun hasProtectedBinding(roleId: Long, bindings: List<BookCharacterTtsBinding>): Boolean =
        bindings.any {
            it.targetType == BookCharacterTtsBinding.TargetType.CAST_ROLE &&
                it.targetId == roleId &&
                (it.pending || it.bindingMode != BookCharacterTtsBinding.BindingMode.AUTO)
        }

    internal fun evidenceRank(value: String): Int = when (value) {
        BookTtsCastRole.Evidence.EXPLICIT -> 3
        BookTtsCastRole.Evidence.CONTEXTUAL -> 2
        BookTtsCastRole.Evidence.INFERRED -> 1
        else -> 0
    }

    internal fun nameTypeRank(value: String): Int = when (value) {
        BookTtsCastRole.NameType.PROPER_NAME -> 4
        BookTtsCastRole.NameType.ALIAS -> 3
        BookTtsCastRole.NameType.UNIQUE_TITLE -> 2
        BookTtsCastRole.NameType.GENERIC_LABEL -> 1
        else -> 0
    }

    private fun identityStateRank(value: String): Int = when (value) {
        BookTtsCastRole.IdentityState.STABLE -> 3
        BookTtsCastRole.IdentityState.PENDING -> 2
        else -> 1
    }

    private fun bindingRank(value: String?): Int = when (value) {
        BookCharacterTtsBinding.BindingMode.MANUAL -> 3
        BookCharacterTtsBinding.BindingMode.INHERIT -> 2
        BookCharacterTtsBinding.BindingMode.AUTO -> 1
        else -> 0
    }

    private fun relinkStoryboard(
        workKey: String,
        storyboard: ChapterStoryboard,
        castRoles: List<BookTtsCastRole>
    ): ChapterStoryboard {
        val activeRoles = castRoles.filter { it.isRoutableRole() }
        val roleIds = activeRoles.mapTo(mutableSetOf()) { it.id }
        val cards = appDb.bookCharacterDao.getCharacters(workKey)
        val cardRoleNames = canonicalCardRoleNames(cards, activeRoles)
        val names = roleNameIndex(activeRoles) + cardRoleNames
        val rolesByCardId = activeRoles.mapNotNull { role ->
            role.linkedCharacterId?.let { it to role.id }
        }.toMap()
        val blockedRoles = castRoles.filter { it.ignored }
        val blockedRoleIds = blockedRoles.mapTo(mutableSetOf()) { it.id }
        val blockedCardIds = blockedRoles.mapNotNullTo(mutableSetOf()) { it.linkedCharacterId }
        val blockedNames = blockedIdentityNames(castRoles) - cardRoleNames.keys
        val linked = storyboard.copy(
            scenes = storyboard.scenes.map { scene ->
                scene.copy(
                    segments = scene.segments.map { segment ->
                        if (segment.type != StoryboardSegmentType.DIALOGUE &&
                            segment.type != StoryboardSegmentType.THOUGHT
                        ) return@map segment
                        val linkedRoleId = segment.speakerId?.let(rolesByCardId::get)
                        if (linkedRoleId == null && segment.castRoleId in blockedRoleIds) return@map segment
                        if (segment.speakerId in blockedCardIds) return@map segment.copy(castRoleId = null, guestToken = null)
                        if (segment.identityType == StoryboardSegment.IdentityType.GUEST) {
                            val name = segment.speakerName?.let(::normalizeIdentityName)
                            val token = if (name != null && isStableCastName(name) && name !in blockedNames &&
                                storyboard.sourceCacheKey.isNotBlank()
                            ) "${storyboard.sourceCacheKey}:${storyboard.sourceCacheRevision}:$name" else null
                            return@map segment.copy(castRoleId = null, guestToken = token)
                        }
                        val roleId = linkedRoleId ?: segment.castRoleId?.takeIf { it in roleIds }
                            ?: segment.speakerName
                                ?.let(::normalizeIdentityName)
                                ?.takeUnless(blockedNames::contains)
                                ?.let { names[it]?.id }
                        segment.copy(castRoleId = roleId)
                    }
                )
            }
        )
        return linked
    }

    private suspend fun assignTargets(
        workKey: String,
        groups: Map<RoleVoiceKey, List<StoryboardSegment>>,
        replaceAuto: Boolean,
        roleId: Long? = null,
        onRequired: () -> Unit = {}
    ): Int {
        val dao = appDb.bookCharacterDao
        val engineId = ReadAloudVoices.settings(workKey).roleEngineId
        fun bindings() = dao.getTtsBindings(workKey).asSequence()
            .filter { it.appliesToRoleEngine(engineId) }.toList().roleBindings()
        fun currentGuests() = guests(workKey).filterValues { it.engineId == engineId }
        // 命中完整绑定的章节不等待其他章节的网络锁。
        val initial = bindings()
        val knownGuests = currentGuests()
        if (!replaceAuto && groups.keys.none { key ->
                if (key.isGuest) key.slot !in knownGuests else initial.needsAssignment(key)
            }) return 0
        onRequired()
        return assignmentMutex(workKey).withLock {
            val snapshot = bindings()
            val roles = dao.getTtsCastRoles(workKey).filter { it.isRoutableRole() }.associateBy { it.id }
            val activeStages = if (replaceAuto) dao.activeVoiceStages(workKey).toSet() else emptySet()
            val staged = BookTtsAutomationConfig.stagedVoicesEnabled(workKey)
            val keys = if (!replaceAuto) groups.keys else roles.values.filter {
                if (roleId != null) it.id == roleId else it.isVisibleTemporaryRole()
            }.flatMap { role ->
                val slots = snapshot.keys.filter { key ->
                    key.roleId == role.id && key.slot != Slot.ALL && snapshot[key]?.isActiveStage(staged, activeStages) == true
                }
                if (roleId != null) slots.filter { snapshot[it]?.pending == true }
                else slots.ifEmpty { listOf(RoleVoiceKey(role.id, Slot.BASE)) }
            }
            val cards = dao.getCharacters(workKey).associateBy { it.id }
            val cached = currentGuests()
            val pending = keys.mapNotNull { key ->
                val samples = groups[key].orEmpty()
                if (key.isGuest) {
                    if (key.slot in cached) return@mapNotNull null
                    val first = samples.first()
                    val guest = BookTtsCastRole(name = first.speakerName.orEmpty(), gender = first.speakerGender,
                        workKey = workKey, occurrenceCount = samples.size, ageBand = first.speakerAgeBand)
                    return@mapNotNull guest.toCastingTarget(cards, samples)?.let { key to it }
                }
                if (!snapshot.needsAssignment(key, replaceAuto)) return@mapNotNull null
                val role = roles[key.roleId] ?: return@mapNotNull null
                val target = role.toCastingTarget(cards, samples) ?: return@mapNotNull null
                val band = if (key.slot != Slot.BASE) key.slot else if (samples.isEmpty()) {
                    role.ageBand
                } else samples.firstNotNullOfOrNull { it.speakerAgeBand }
                key to target.copy(ageBand = band)
            }.toMap()
            if (pending.isEmpty()) return@withLock 0
            if (ReadAloudVoices.settings(workKey).roleEngineId != engineId) return@withLock 0
            val voices = TtsEngineStore.engine(engineId)?.castingVoices().orEmpty()
            check(voices.isNotEmpty()) { "多人朗读引擎没有可用的发音人" }
            val occupied = snapshot.filterKeys { it !in pending }.values
                .filterNot { it.pending }.mapNotNullTo(hashSetOf()) { it.voiceRef }
            val selected = requestAssignments(voices, pending, occupied)
            currentCoroutineContext().ensureActive()
            if (TtsEngineStore.engine(engineId)?.castingVoices() != voices) return@withLock 0
            // 每个短编号只对刚才的候选快照有效。晚到的结果不能覆盖手选、已忽略角色或新绑定。
            var saved = 0
            appDb.runInTransaction {
                if (ReadAloudVoices.settings(workKey).roleEngineId != engineId) return@runInTransaction
                val current = bindings()
                val active = dao.getTtsCastRoles(workKey).filter { it.isRoutableRole() }.associateBy { it.id }
                for ((key, choice) in selected) {
                    if (key.isGuest) {
                        rememberGuest(workKey, key.slot, choice.ref)
                        saved++
                        continue
                    }
                    val role = active[key.roleId] ?: continue
                    if (current[key] != snapshot[key] || !current.needsAssignment(key, replaceAuto)) continue
                    if (role.name != roles[key.roleId]?.name || role.gender != roles[key.roleId]?.gender) continue
                    if (choice.ref !in voices) continue
                    val now = System.currentTimeMillis()
                    val binding = current[key] ?: BookCharacterTtsBinding.castRole(workKey, key.roleId)
                    dao.upsertTtsBinding(binding.copy(
                        engineId = choice.ref.engineId, slot = key.slot, voiceId = choice.ref.voiceId, pending = false,
                        bindingMode = BookCharacterTtsBinding.BindingMode.AUTO,
                        autoConfidence = choice.confidence, autoEvidenceSignature = "", updatedAt = now
                    ))
                    saved++
                }
            }
            saved
        }
    }

    private suspend fun requestAssignments(
        voices: Map<VoiceRef, TtsVoice>,
        targets: Map<RoleVoiceKey, CastingTarget>,
        occupied: Set<VoiceRef>,
    ): Map<RoleVoiceKey, VoiceChoice> {
        val selection = AiConfig.requireReadAloudStoryboardModel()
        val model = resolveBuiltinTextModel(
            AiBuiltinFeature.READ_ALOUD, selection, requireReasoningOff = true
        ).requireModel()
        val payload = CastingPayload(
            voices = voices.values.mapIndexed { index, voice -> voiceRow(index + 1, voice) },
            occupied = voices.keys.mapIndexedNotNull { index, ref -> (index + 1).takeIf { ref in occupied } },
            targets = targets.values.mapIndexed { index, target -> target.copy(targetId = index + 1) }
        )
        val started = System.nanoTime()
        val result = AiManager.generateTextWithoutReasoning(
            model,
            listOf(
                AiMessage(AiMessage.Role.SYSTEM, appCtx.assets.open(PROMPT_ASSET).bufferedReader().use { it.readText() }),
                AiMessage(AiMessage.Role.USER, castingJson.toJson(payload))
            ),
            AiConfig.readAloudStoryboardParams(targets.size, largeUnitOutput = false)
                .copy(disableThinking = true, networkLogSource = "AI听书 · 批量选音")
        )
        if (BuildConfig.DEBUG) {
            Log.d("Legado", "AI听书 casting targets=${targets.size} voices=${voices.size} elapsedMs=${(System.nanoTime() - started) / 1_000_000}")
        }
        return parseAssignments(result.content, targets.keys.toList(), voices.keys.toList())
    }

    // 所选引擎的候选一次传完。固定列省去重复字段名，不按本地性别或年龄删候选。
    internal fun voiceRow(number: Int, voice: TtsVoice): List<Any?> {
        val details = castingMetadata(voice.extra)
        return listOf(
            number, voice.name, voice.language, voice.gender, voice.style, voice.tags,
            details?.remove("age_min"), details?.remove("age_max"), details?.remove("age_stage"),
            details?.takeIf { it.size() > 0 }
        )
    }

    // targetId 是本批次中的角色和声龄组合。voiceId 也只在本批次内有效。
    internal fun parseAssignments(
        content: String, targets: List<RoleVoiceKey>, voices: List<VoiceRef>
    ): Map<RoleVoiceKey, VoiceChoice> {
        val raw = content.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val rows = JsonParser.parseString(raw).asJsonObject.getAsJsonArray("a")
        val seen = hashSetOf<RoleVoiceKey>()
        return buildMap {
            for (entry in rows) {
                if (!entry.isJsonArray) continue
                val row = entry.asJsonArray
                if (row.size() != 3 || !row[0].isJsonPrimitive) continue
                val key = targets.getOrNull((row[0].asString.toIntOrNull() ?: continue) - 1) ?: continue
                if (!seen.add(key)) {
                    remove(key)
                    continue
                }
                if (!row[1].isJsonPrimitive || !row[2].isJsonPrimitive) continue
                val voice = voices.getOrNull((row[1].asString.toIntOrNull() ?: continue) - 1) ?: continue
                val confidence = row[2].asString.toFloatOrNull()?.takeIf { it in 0f..1f } ?: continue
                put(key, VoiceChoice(voice, confidence))
            }
        }
    }

    internal fun castingMetadata(extra: JsonObject?): JsonObject? {
        if (extra == null) return null
        val profile = JsonObject()
        voiceProfileKeys.forEach { key -> extra.get(key)?.let { profile.add(key, it) } }
        return profile.takeIf { it.size() > 0 }
    }

    internal fun BookTtsCastRole.isPinnedInRoster(): Boolean =
        linkedCharacterId != null || source == BookTtsCastRole.Source.CHARACTER_POOL

    private fun BookTtsCastRole.toCastingTarget(
        cards: Map<Long, BookCharacter>,
        segments: List<StoryboardSegment> = emptyList()
    ): CastingTarget? {
        val card = linkedCharacterId?.let(cards::get)?.takeIf { it.enabled && it.workKey == workKey }
        val samples = (if (segments.isEmpty()) roleSamples(this) else segments.map { it.text })
            .map { it.trim().take(120) }
            .filter { it.isNotBlank() }
            .distinct()
            .take(2)
        val availableSamples = samples.ifEmpty {
            if (isPinnedInRoster()) listOf(name).filter(String::isNotBlank) else emptyList()
        }
        if (availableSamples.isEmpty()) return null
        val knownGender = card?.gender?.takeIf { it == BookCharacter.Gender.MALE || it == BookCharacter.Gender.FEMALE } ?: gender
        return CastingTarget(
            name = name,
            gender = knownGender,
            voiceGenderHint = if (knownGender == BookCharacter.Gender.UNKNOWN) {
                segments.mapNotNull { it.voiceGenderHint }.distinct().singleOrNull()
            } else null,
            ageBand = ageBand,
            summary = card?.let(::castingSummary),
            occurrenceCount = occurrenceCount,
            representativeTexts = availableSamples,
            context = segments.flatMap { it.performanceContext }.distinct().take(2).map { it.take(80) }
        )
    }

    internal fun castingSummary(card: BookCharacter): String? =
        listOfNotNull(
            card.identity?.trim()?.take(48),
            (card.intro?.takeIf { it.isNotBlank() } ?: card.shortIntro)?.trim()?.take(160)
        ).filter(String::isNotBlank).distinct().joinToString(" · ").ifBlank { null }

    private data class CastingPayload(
        @SerializedName("voices") val voices: List<List<Any?>>,
        @SerializedName("occupied") val occupied: List<Int>,
        @SerializedName("targets") val targets: List<CastingTarget>
    )

    internal data class VoiceChoice(val ref: VoiceRef, val confidence: Float)

    private data class CastingTarget(
        @SerializedName("targetId") val targetId: Int = 0,
        @SerializedName("name") val name: String,
        @SerializedName("gender") val gender: String,
        @SerializedName("summary") val summary: String? = null,
        @SerializedName("occurrenceCount") val occurrenceCount: Int = 0,
        @SerializedName("representativeTexts") val representativeTexts: List<String>,
        @SerializedName("context") val context: List<String>,
        @SerializedName("ageBand") val ageBand: String? = null,
        @SerializedName("voiceGenderHint") val voiceGenderHint: String? = null
    )

    private data class DiscoveredOccurrence(
        val name: String,
        val gender: String,
        val ageBand: String?,
        val text: String,
        val castRoleId: Long?,
        val identityType: String,
        val nameType: String,
        val identityEvidence: String,
        val genderEvidence: String,
        val mergeCastRoleIds: List<Long>,
        val evidence: String
    )
}
