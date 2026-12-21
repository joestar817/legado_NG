package io.legado.app.help.ai

import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookTtsVoiceChapter
import io.legado.app.help.tts.BookTtsAutomationConfig
import io.legado.app.help.tts.BookTtsCastingCoordinator
import io.legado.app.ui.book.character.ChapterStoryboard
import java.util.concurrent.Callable

/** 快照只用于一次分镜。模型调用期间不占用数据库事务。 */
internal class VoiceStageStore private constructor(
    private val workKey: String,
    private val bookUrl: String,
    private val index: Int,
    private val chapterUrl: String,
    private val sourceHash: String,
    private val previous: BookTtsVoiceChapter?,
    private val current: BookTtsVoiceChapter?,
    val opening: Map<Long, String>,
) {
    val memo get() = previous?.memo.orEmpty()

    fun matches(revision: Long?): Boolean = current != null &&
        current.revision == revision && current.sourceHash == sourceHash &&
        current.workKey == workKey && current.chapterUrl == chapterUrl

    fun resolve(
        storyboard: ChapterStoryboard,
        reply: VoiceStageProtocol.Reply?,
        paragraphCount: Int,
    ): ChapterStoryboard {
        val dao = appDb.bookCharacterDao
        val timeline = appDb.runInTransaction(Callable {
            val latest = dao.voiceChapter(bookUrl, index)
            val preceding = dao.precedingVoiceChapter(bookUrl, index)
            val sameInput = latest == current && preceding == previous &&
                appDb.bookChapterDao.getChapter(bookUrl, index)?.url.orEmpty() == chapterUrl
            if (!sameInput) {
                // 预取期间前章被重建。作废旧输入，仍按最近已提交的版本回听。
                val valid = latest?.takeIf { it.workKey == workKey && it.sourceHash == sourceHash &&
                    it.revision == storyboard.sourceCacheRevision && it.chapterUrl == chapterUrl }
                return@Callable VoiceStageTimeline(
                    dao.precedingVoiceEvents(bookUrl, index).associate { it.roleId to it.band },
                    if (valid == null) emptyList() else dao.voiceEvents(bookUrl, index)
                )
            }
            val revision = storyboard.sourceCacheRevision
            val events = when {
                reply != null -> {
                    val roles = dao.getTtsCastRoles(workKey).filter { it.isRoutableRole() }
                    val names = BookTtsCastingCoordinator.roleNameIndex(roles)
                    val changes = reply.events(bookUrl, index, paragraphCount) { name ->
                        names[BookTtsCastingCoordinator.normalizeIdentityName(name)]?.id
                    }
                    // 插入缺失的前章也会改变后章的承接。只撤销时间表，不重做对白和选音。
                    dao.invalidateVoiceChapters(bookUrl, index)
                    dao.insertVoiceChapter(BookTtsVoiceChapter(
                        workKey, bookUrl, index, chapterUrl, sourceHash, revision, reply.memo
                    ))
                    dao.insertVoiceEvents(changes)
                    changes
                }
                matches(revision) -> dao.voiceEvents(bookUrl, index)
                else -> {
                    if (latest != null) dao.invalidateVoiceChapters(bookUrl, index)
                    emptyList()
                }
            }
            VoiceStageTimeline(opening, events)
        })
        return timeline.applyTo(storyboard)
    }

    companion object {
        fun snapshot(book: Book, index: Int, sourceHash: String): VoiceStageStore? {
            val workKey = BookCharacterProfile.workKey(book.name, book.author)
            if (!BookTtsAutomationConfig.stagedVoicesEnabled(workKey)) return null
            val url = book.bookUrl
            val dao = appDb.bookCharacterDao
            return appDb.runInTransaction(Callable {
                val chapterUrl = appDb.bookChapterDao.getChapter(url, index)?.url.orEmpty()
                val previous = dao.precedingVoiceChapter(url, index)
                if (previous != null && (previous.workKey != workKey ||
                        previous.chapterUrl != appDb.bookChapterDao.getChapter(url, previous.chapterIndex)?.url.orEmpty())
                ) {
                    dao.invalidateVoiceChapters(url, previous.chapterIndex)
                }
                VoiceStageStore(
                    workKey, url, index, chapterUrl, sourceHash,
                    dao.precedingVoiceChapter(url, index), dao.voiceChapter(url, index),
                    dao.precedingVoiceEvents(url, index).associate { it.roleId to it.band }
                )
            })
        }

        /** 详情页只查已落盘结果，不因查看历史分镜发起网络请求或重建角色。 */
        fun forPreview(book: Book, storyboard: ChapterStoryboard): ChapterStoryboard {
            val index = storyboard.sourceChapterIndex
            val workKey = BookCharacterProfile.workKey(book.name, book.author)
            if (index < 0 || !BookTtsAutomationConfig.stagedVoicesEnabled(workKey)) return storyboard
            val dao = appDb.bookCharacterDao
            val url = book.bookUrl
            val linked = BookTtsCastingCoordinator.relinkForPreview(workKey, storyboard)
            val cached = dao.voiceChapter(url, index)
            if (cached == null || cached.workKey != workKey || cached.revision != storyboard.sourceCacheRevision ||
                cached.chapterUrl != appDb.bookChapterDao.getChapter(url, index)?.url.orEmpty()
            ) return linked
            return VoiceStageTimeline(
                dao.precedingVoiceEvents(url, index).associate { it.roleId to it.band },
                dao.voiceEvents(url, index)
            ).applyTo(linked)
        }
    }
}
