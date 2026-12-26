package io.legado.app.help.ai

import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import io.legado.app.BuildConfig
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookTtsVoiceChapter
import io.legado.app.data.entities.BookTtsVoiceEvent
import io.legado.app.help.tts.BookTtsAutomationConfig
import io.legado.app.help.tts.BookTtsCastingCoordinator
import io.legado.app.ui.book.character.ChapterStoryboard
import io.legado.app.ui.book.character.StoryboardSegmentType
import io.legado.app.utils.MD5Utils
import java.util.concurrent.Callable

/** 旧cue时间表不再参与路由；主分镜和已生成音频缓存继续使用。 */
internal class VoiceStageStore private constructor(
    private val workKey: String,
    private val bookUrl: String,
    private val index: Int,
    private val chapterUrl: String,
    private val sourceHash: String,
    private val seedReferences: Map<Long, String>,
    private val currentStages: Map<String, String?>,
    private val waitingNames: List<String>,
    private val previousChapter: BookTtsVoiceChapter?,
    pendingState: VoiceStageProtocol.State,
    legacyOrigin: BookTtsVoiceChapter?,
    openingStages: Map<Long, String>,
) {
    // 跨版本最多读一份身份缓存，延迟到数据库快照事务之外。
    private val previousState by lazy {
        if (legacyOrigin == null || pendingState.jumpText != null) pendingState
        else pendingState.copy(jumpText = legacyJumpText(legacyOrigin, AiTtsStoryboardHelper::readStageIdentity))
    }
    private val maturityPrefix by lazy {
        // 只按前序时间线失效，不因手动选音或画像变化而重复请求。
        val context = listOf(previousChapter?.chapterIndex, previousState.references.toSortedMap(),
            previousState.pending.sorted(), openingStages.toSortedMap(), previousState.jumpText)
        VoiceStageProtocol.MATURITY_PREFIX + MD5Utils.md5Encode(gson.toJson(context)) + ":"
    }

    fun promptContext(knownNames: Set<String>, speakers: Collection<String>): String = VoiceStageProtocol.reviewContext(
        knownNames, currentStages, waitingNames, previousState.jumpText, speakers,
    )

    fun matchesMaturityFacts(json: String?) = json?.startsWith(maturityPrefix) == true && readFacts(json) != null
    fun packMaturityFacts(facts: List<VoiceStageProtocol.Fact>): String = maturityPrefix + gson.toJson(facts)

    fun resolve(storyboard: ChapterStoryboard, factsJson: String?): ChapterStoryboard {
        val dao = appDb.bookCharacterDao
        // Old caches are playable without a model request and without trusting the old timeline.
        val maturity = matchesMaturityFacts(factsJson)
        val effectiveHash = if (maturity) VoiceStageProtocol.VERSION_PREFIX + maturityPrefix +
            sourceHash.removePrefix(VoiceStageProtocol.VERSION_PREFIX) else sourceHash
        val facts = when {
            maturity -> readFacts(factsJson)
            factsJson?.startsWith(VoiceStageProtocol.MATURITY_PREFIX) == true -> null
            factsJson?.startsWith(VoiceStageProtocol.LEGACY_MATURITY_PREFIX) == true -> null
            else -> readFacts(factsJson) // 兼容主分镜旧 W 区段
        }
        val state = previousState
        val timeline = appDb.runInTransaction(Callable {
            val latest = dao.voiceChapter(bookUrl, index)
            val previous = dao.precedingVoiceChapter(bookUrl, index)
            val opening = dao.precedingVoiceEvents(bookUrl, index).associate { it.roleId to it.band }
            // 旧阶段请求失败时，仍可使用同源同版的已落盘时间线。不能拿陈旧事实覆盖新章节。
            if (latest != null && latest.revision == storyboard.sourceCacheRevision &&
                latest.chapterUrl == chapterUrl && latest.workKey == workKey &&
                (latest.sourceHash == effectiveHash || facts == null && latest.sourceHash.startsWith(VoiceStageProtocol.VERSION_PREFIX) &&
                    latest.sourceHash.endsWith(sourceHash.removePrefix(VoiceStageProtocol.VERSION_PREFIX)))
            ) {
                return@Callable VoiceStageTimeline(opening, dao.voiceEvents(bookUrl, index))
            }
            // 若预取期间前序章节发生改变，本轮仅沿用最新起始声线，下次按新上下文复核。
            if (facts == null || previous != previousChapter ||
                appDb.bookChapterDao.getChapter(bookUrl, index)?.url.orEmpty() != chapterUrl
            ) {
                return@Callable VoiceStageTimeline(opening, emptyList())
            }
            val roles = dao.getTtsCastRoles(workKey).filter { it.isRoutableRole() }
            val names = BookTtsCastingCoordinator.roleNameIndex(roles)
            val validIds = roles.map { it.id }.toSet()
            val seeded = state.copy(
                references = (seedReferences + state.references).filterKeys { it in validIds },
                pending = state.pending.filter { it in validIds }.toSet(),
            )
            val segments = storyboard.scenes.flatMap { it.segments }.filter { it.type != StoryboardSegmentType.NARRATION }
                .associateBy { Triple(it.paragraphIndex, it.start, it.end) }
            val result = VoiceStageProtocol.resolve(bookUrl, index, facts, seeded, opening,
                roleId = { name -> names[BookTtsCastingCoordinator.normalizeIdentityName(name)]?.id },
                actualSpeaker = { fact, id -> segments[Triple(fact.paragraph, fact.start, fact.end)]?.castRoleId == id },
                contiguous = previous?.chapterIndex == index - 1)
            dao.invalidateVoiceChapters(bookUrl, index)
            dao.insertVoiceChapter(BookTtsVoiceChapter(workKey, bookUrl, index, chapterUrl, effectiveHash,
                storyboard.sourceCacheRevision, gson.toJson(result.state)))
            dao.insertVoiceEvents(result.events)
            if (BuildConfig.DEBUG) Log.d("Legado", "AI听书 ageFacts chapter=$index facts=${facts.size} durable=${result.events.count { it.endParagraph == null }} temporary=${result.events.count { it.endParagraph != null }} pending=${result.state.pending.size}")
            VoiceStageTimeline(opening, result.events)
        })
        return timeline.applyTo(storyboard)
    }

    companion object {
        private val gson = Gson()
        private val factType = object : TypeToken<List<VoiceStageProtocol.Fact>>() {}.type
        internal fun readFacts(json: String?): List<VoiceStageProtocol.Fact>? = json?.let {
            val body = if (it.startsWith(VoiceStageProtocol.MATURITY_PREFIX) ||
                it.startsWith(VoiceStageProtocol.LEGACY_MATURITY_PREFIX)
            ) it.substringAfter(':').substringAfter(':') else it
            runCatching {
                gson.fromJson<List<VoiceStageProtocol.Fact>>(body, factType)?.takeIf { rows ->
                    rows.all { row -> row.kind in setOf("j", "g", "a", "u") && row.paragraph >= 0 &&
                        (row.kind == "j" || row.speaker.isNotBlank()) }
                }
            }.getOrNull()
        }
        private fun readState(json: String?): VoiceStageProtocol.State = json?.let {
            runCatching { gson.fromJson(it, VoiceStageProtocol.State::class.java).also { state -> state.references.size; state.pending.size } }.getOrNull()
        } ?: VoiceStageProtocol.State()

        /** 只还原同一书源、同一版本分镜中实际标记的主线跳时首段。缺件时保留待确认，不推算年份。 */
        internal fun legacyJumpText(
            record: BookTtsVoiceChapter,
            load: (String) -> AiTtsStoryboardHelper.StoryboardCache?,
        ): String? {
            val hash = record.sourceHash.removePrefix(VoiceStageProtocol.VERSION_PREFIX)
            if (!hash.startsWith(VoiceStageProtocol.LEGACY_MATURITY_PREFIX)) return null
            val key = hash.substringAfterLast(':')
            val cache = load(key) ?: return null
            if (cache.identityCacheKey != key || cache.bookUrl != record.bookUrl ||
                cache.generatedAt != record.revision || cache.chapterIndex != record.chapterIndex ||
                cache.voiceFactsJson?.startsWith(hash.removeSuffix(key)) != true
            ) return null
            val start = readFacts(cache.voiceFactsJson)?.filter { it.kind == "j" }?.maxOfOrNull { it.paragraph }
                ?: return null
            return cache.paragraphs.singleOrNull { it.paragraphIndex == start }?.text?.trim()
                ?.takeIf { it.length in 1..80 }
        }

        /** 旧版的一次同档观察会抹掉待确认标记。只恢复连续旧章节有凭据且之后未换声的角色。 */
        internal fun priorState(
            previous: BookTtsVoiceChapter?,
            index: Int,
            opening: List<BookTtsVoiceEvent>,
            onOrigin: (BookTtsVoiceChapter) -> Unit = {},
            legacy: () -> List<BookTtsVoiceChapter>,
        ): VoiceStageProtocol.State {
            val state = readState(previous?.memo)
            if (previous == null || previous.chapterIndex != index - 1) {
                return state.copy(pending = emptySet(), jumpText = null)
            }
            if (!previous.sourceHash.startsWith(VoiceStageProtocol.VERSION_PREFIX + VoiceStageProtocol.LEGACY_MATURITY_PREFIX)) {
                return state
            }
            val pending = state.pending.toMutableSet()
            val lastChange = opening.associate { it.roleId to it.chapterIndex }
            var expected = previous.chapterIndex - 1
            var origin: BookTtsVoiceChapter = previous
            var foundStart = false
            for (record in legacy()) {
                if (record.chapterIndex != expected) break
                expected--
                val earlier = readState(record.memo).pending.filterTo(mutableSetOf()) { id ->
                    id in state.references && (lastChange[id] ?: -1) <= record.chapterIndex
                }
                // 逆序找到最近一次新增待复核人物的章节。个人变形等非全局跳时不会被当作时间证据。
                if (!foundStart) {
                    if (earlier.containsAll(pending)) origin = record else foundStart = true
                }
                pending.addAll(earlier)
            }
            if (pending.isNotEmpty()) onOrigin(origin)
            return state.copy(pending = pending)
        }

        /** 仅供界面描述原声阶段。不同书源的已知参考冲突时保持未知，不改变任何时间线。 */
        fun originalReferenceBands(memos: List<String>): Map<Long, String> =
            memos.flatMap { readState(it).references.entries }
                .filter { it.value in VoiceStageProtocol.labels }
                .groupBy({ it.key }, { it.value })
                .mapNotNull { (roleId, bands) -> bands.distinct().singleOrNull()?.let { roleId to it } }
                .toMap()

        fun snapshot(book: Book, index: Int, sourceHash: String): VoiceStageStore? {
            val workKey = BookCharacterProfile.workKey(book.name, book.author)
            if (!BookTtsAutomationConfig.stagedVoicesEnabled(workKey)) return null
            val url = book.bookUrl
            val dao = appDb.bookCharacterDao
            return appDb.runInTransaction(Callable {
                val chapterUrl = appDb.bookChapterDao.getChapter(url, index)?.url.orEmpty()
                val prior = dao.precedingVoiceChapter(url, index)
                if (prior != null && (prior.workKey != workKey || prior.chapterUrl != appDb.bookChapterDao.getChapter(url, prior.chapterIndex)?.url.orEmpty())) {
                    dao.invalidateVoiceChapters(url, prior.chapterIndex)
                }
                val previous = dao.precedingVoiceChapter(url, index)
                val precedingEvents = dao.precedingVoiceEvents(url, index)
                var legacyOrigin: BookTtsVoiceChapter? = null
                val state = priorState(previous, index, precedingEvents, { legacyOrigin = it }) {
                    dao.legacyVoiceReviews(url, workKey, index - 1)
                }
                val roles = dao.getTtsCastRoles(workKey).filter { it.isRoutableRole() }
                // 在角色贡献/画像更新前取基准；已登记的未知年龄也不可被后来画像自动改写。
                val seed = roles.associate { it.id to it.ageBand.orEmpty().takeIf { age -> age in VoiceStageProtocol.labels }.orEmpty() }
                // 同章旧记录的基准声龄比后续累积画像可靠；只读取原声参考，不继承本章结尾的待确认状态。
                val local = dao.voiceChapter(url, index)?.takeIf {
                    it.workKey == workKey && it.chapterUrl == chapterUrl &&
                        it.sourceHash.startsWith(VoiceStageProtocol.VERSION_PREFIX) && it.sourceHash.endsWith(sourceHash)
                }
                val refs = seed + readState(local?.memo).references + state.references
                val opening = precedingEvents.associate { it.roleId to it.band }
                val codes = VoiceStageProtocol.maturityCodes.entries.associate { it.value to it.key }
                val names = roles.associate { role ->
                    role.name to (opening[role.id].takeUnless { it == VoiceStageProtocol.BASE } ?: refs[role.id])?.let(codes::get)
                }
                val waiting = roles.filter { it.id in state.pending && previous?.chapterIndex == index - 1 }.map { it.name }
                VoiceStageStore(workKey, url, index, chapterUrl, VoiceStageProtocol.VERSION_PREFIX + sourceHash,
                    refs, names, waiting, previous, state, legacyOrigin, opening)
            })
        }

        /** 详情只查新版本已落盘时间表，不触发模型或重建绑定。 */
        fun forPreview(book: Book, storyboard: ChapterStoryboard): ChapterStoryboard {
            val index = storyboard.sourceChapterIndex
            val workKey = BookCharacterProfile.workKey(book.name, book.author)
            // 缓存不保存客串令牌。即使关闭阶段配音，也要像播放一样恢复角色和客串身份。
            val linked = BookTtsCastingCoordinator.relinkForPreview(workKey, storyboard)
            if (index < 0 || !BookTtsAutomationConfig.stagedVoicesEnabled(workKey)) return linked
            val dao = appDb.bookCharacterDao
            val url = book.bookUrl
            val cached = dao.voiceChapter(url, index)
            val valid = cached != null && cached.sourceHash.startsWith(VoiceStageProtocol.VERSION_PREFIX) && cached.workKey == workKey &&
                cached.revision == storyboard.sourceCacheRevision && cached.chapterUrl == appDb.bookChapterDao.getChapter(url, index)?.url.orEmpty()
            return VoiceStageTimeline(dao.precedingVoiceEvents(url, index).associate { it.roleId to it.band },
                if (valid) dao.voiceEvents(url, index) else emptyList()).applyTo(linked)
        }
    }
}
