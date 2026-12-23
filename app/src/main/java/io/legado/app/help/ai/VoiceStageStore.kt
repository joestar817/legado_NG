package io.legado.app.help.ai

import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import io.legado.app.BuildConfig
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookTtsVoiceChapter
import io.legado.app.help.tts.BookTtsAutomationConfig
import io.legado.app.help.tts.BookTtsCastingCoordinator
import io.legado.app.ui.book.character.ChapterStoryboard
import io.legado.app.ui.book.character.StoryboardSegmentType
import java.util.concurrent.Callable

/** 旧cue时间表不再参与路由；主分镜和已生成音频缓存继续使用。 */
internal class VoiceStageStore private constructor(
    private val workKey: String,
    private val bookUrl: String,
    private val index: Int,
    private val chapterUrl: String,
    private val sourceHash: String,
    private val seedReferences: Map<Long, String>,
    private val context: String,
) {
    fun promptContext() = context

    fun resolve(storyboard: ChapterStoryboard, factsJson: String?): ChapterStoryboard {
        val dao = appDb.bookCharacterDao
        // Old caches are playable without a model request and without trusting the old timeline.
        val facts = readFacts(factsJson)
        val timeline = appDb.runInTransaction(Callable {
            val latest = dao.voiceChapter(bookUrl, index)
            val previous = dao.precedingVoiceChapter(bookUrl, index)
            val opening = dao.precedingVoiceEvents(bookUrl, index).associate { it.roleId to it.band }
            if (latest?.sourceHash == sourceHash && latest.revision == storyboard.sourceCacheRevision && latest.chapterUrl == chapterUrl && latest.workKey == workKey) {
                return@Callable VoiceStageTimeline(opening, dao.voiceEvents(bookUrl, index))
            }
            if (facts == null || appDb.bookChapterDao.getChapter(bookUrl, index)?.url.orEmpty() != chapterUrl) {
                return@Callable VoiceStageTimeline(opening, emptyList())
            }
            // Recompute against committed state, including any earlier chapter finished during prefetch.
            val roles = dao.getTtsCastRoles(workKey).filter { it.isRoutableRole() }
            val names = BookTtsCastingCoordinator.roleNameIndex(roles)
            val state = readState(previous?.memo)
            val seeded = state.copy(references = seedReferences + state.references)
            val segments = storyboard.scenes.flatMap { it.segments }.filter { it.type != StoryboardSegmentType.NARRATION }
                .associateBy { Triple(it.paragraphIndex, it.start, it.end) }
            val result = VoiceStageProtocol.resolve(bookUrl, index, facts, seeded, opening,
                roleId = { name -> names[BookTtsCastingCoordinator.normalizeIdentityName(name)]?.id },
                actualSpeaker = { fact, id -> segments[Triple(fact.paragraph, fact.start, fact.end)]?.castRoleId == id },
                contiguous = previous?.chapterIndex == index - 1)
            dao.invalidateVoiceChapters(bookUrl, index)
            dao.insertVoiceChapter(BookTtsVoiceChapter(workKey, bookUrl, index, chapterUrl, sourceHash,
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
        private fun readFacts(json: String?): List<VoiceStageProtocol.Fact>? = json?.let {
            runCatching { gson.fromJson<List<VoiceStageProtocol.Fact>>(it, factType) }.getOrNull()
        }
        private fun readState(json: String?): VoiceStageProtocol.State = json?.let {
            runCatching { gson.fromJson(it, VoiceStageProtocol.State::class.java).also { state -> state.references.size; state.pending.size } }.getOrNull()
        } ?: VoiceStageProtocol.State()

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
                val state = readState(previous?.memo)
                val roles = dao.getTtsCastRoles(workKey).filter { it.isRoutableRole() }
                // 在角色贡献/画像更新前取基准；已登记的未知年龄也不可被后来画像自动改写。
                val seed = roles.associate { it.id to it.ageBand.orEmpty().takeIf { age -> age in VoiceStageProtocol.labels }.orEmpty() }
                val refs = seed + state.references
                val opening = dao.precedingVoiceEvents(url, index).associate { it.roleId to it.band }
                val names = roles.associate { role -> role.name to (VoiceStageProtocol.labels[opening[role.id]] ?: VoiceStageProtocol.labels[refs[role.id]] ?: "?") }
                val waiting = roles.filter { it.id in state.pending && previous?.chapterIndex == index - 1 }.map { it.name }
                val context = "已确认当下身体年龄区间（?未知，不代表需要换声） ${gson.toJson(names)}\n前一相邻章节真实主线变化待确认新年龄 ${gson.toJson(waiting)}"
                VoiceStageStore(workKey, url, index, chapterUrl, VoiceStageProtocol.VERSION_PREFIX + sourceHash, seed, context)
            })
        }

        /** 详情只查新版本已落盘时间表，不触发模型或重建绑定。 */
        fun forPreview(book: Book, storyboard: ChapterStoryboard): ChapterStoryboard {
            val index = storyboard.sourceChapterIndex
            val workKey = BookCharacterProfile.workKey(book.name, book.author)
            if (index < 0 || !BookTtsAutomationConfig.stagedVoicesEnabled(workKey)) return storyboard
            val dao = appDb.bookCharacterDao
            val url = book.bookUrl
            val linked = BookTtsCastingCoordinator.relinkForPreview(workKey, storyboard)
            val cached = dao.voiceChapter(url, index)
            val valid = cached != null && cached.sourceHash.startsWith(VoiceStageProtocol.VERSION_PREFIX) && cached.workKey == workKey &&
                cached.revision == storyboard.sourceCacheRevision && cached.chapterUrl == appDb.bookChapterDao.getChapter(url, index)?.url.orEmpty()
            return VoiceStageTimeline(dao.precedingVoiceEvents(url, index).associate { it.roleId to it.band },
                if (valid) dao.voiceEvents(url, index) else emptyList()).applyTo(linked)
        }
    }
}
