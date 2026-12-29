package io.legado.app.ui.book.read.aloud

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.ai.AiTtsStoryboardHelper
import io.legado.app.help.ai.StoryboardCatalogIndex
import io.legado.app.help.tts.ReadAloudTaskLog
import io.legado.app.help.tts.ReadAloudTaskLog.Stage
import io.legado.app.help.tts.readAloudTaskLog
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.CatalogChapterActions
import io.legado.app.ui.book.read.CatalogDrawerDialog
import io.legado.app.ui.design.components.compose.NgRefreshRing
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.utils.toastOnUi

/** TTS 播放器的目录宿主；列表、搜索、排序和滚动全部复用共享目录内容。 */
internal class ReadAloudCatalogDialog : CatalogDrawerDialog() {

    override fun catalogBook(): Book? = ReadBook.book

    override fun currentChapterIndex(): Int = ReadBook.durChapterIndex

    override fun showCacheState(): Boolean = true

    override fun isLocalBook(): Boolean = ReadBook.isLocalBook

    override fun catalogPaneBounds() =
        (activity as? ReadAloudPlayerActivity)?.listeningPaneBounds(music = false)

    @Composable
    override fun chapterActions(book: Book): CatalogChapterActions {
        val url = book.bookUrl
        val index = AiTtsStoryboardHelper.catalogIndex
        val cached by remember(url) { index.cached(url) }.collectAsStateWithLifecycle(emptyMap())
        val generating by remember(url) { index.generating(url) }.collectAsStateWithLifecycle(emptySet())
        val log by readAloudTaskLog.state.collectAsStateWithLifecycle()
        var failureId by rememberSaveable(url) { mutableStateOf<Long?>(null) }
        val target = failureId
        fun open(entry: StoryboardCatalogIndex.CachedChapter? = null) {
            if (catalogBook()?.bookUrl == url) {
                (activity as? ReadAloudPlayerActivity)?.openStoryboardResult(entry)
            }
        }
        return remember(url, target) {
            CatalogChapterActions(
                header = {
                    Text(
                        "分镜",
                        modifier = Modifier.clickable(role = Role.Button) { open() }.padding(vertical = 8.dp),
                        color = Color(NgTheme.colors.primary),
                        fontSize = 14.sp,
                        maxLines = 1,
                    )
                },
                chapter = { chapter ->
                    val number = chapter.index
                    val state = log.forBook(url)
                    val busy = number in generating || state.generatingStoryboard(number)
                    val entry = cached[number]?.takeUnless { busy }
                    val status = state.chapterStatus(number, busy, entry != null)
                    if (status != null) {
                        val action = status.clickAction(
                            openStoryboard = entry?.let { { open(it) } },
                            openFailure = { failureId = it },
                        )
                        ListeningChapterStatus(status, action)
                    } else {
                        Spacer(Modifier.width(10.dp))
                    }
                },
                subpage = if (target == null) null else {
                    {
                        BackHandler { failureId = null }
                        ReadAloudTaskLogSheetContent(failureEventId = target, onBack = { failureId = null })
                    }
                },
            )
        }
    }

    override fun onChapterSelected(chapter: BookChapter) {
        (activity as? ReadAloudPlayerActivity)?.openChapterFromCatalog(chapter.index)
        dismissAllowingStateLoss()
    }
}

internal fun ReadAloudTaskLog.Snapshot.generatingStoryboard(index: Int): Boolean =
    current?.takeIf { it.index == index }?.stage == Stage.GENERATING ||
        next?.takeIf { it.index == index }?.stage == Stage.GENERATING

internal enum class ChapterIcon { STORYBOARD, GENERATING, CASTING, WAITING, AUDIO, ERROR }

internal data class ChapterStatus(
    val icon: ChapterIcon,
    val label: String,
    val synthesizing: Boolean = false,
    val failureEventId: Long? = null,
) {
    fun clickAction(openStoryboard: (() -> Unit)?, openFailure: (Long) -> Unit): (() -> Unit)? {
        if (icon != ChapterIcon.ERROR) return openStoryboard
        val id = failureEventId ?: return null
        return { openFailure(id) }
    }
}

internal fun ReadAloudTaskLog.Snapshot.chapterStatus(
    index: Int,
    generating: Boolean,
    cached: Boolean = false,
): ChapterStatus? {
    if (generating) return ChapterStatus(ChapterIcon.GENERATING, "分镜中")
    val upcoming = next?.index == index
    val progress = if (upcoming) next else current?.takeIf { it.index == index }
    return when (progress?.stage) {
        Stage.STORYBOARD -> ChapterStatus(ChapterIcon.GENERATING, "读取分镜")
        Stage.GENERATING -> ChapterStatus(ChapterIcon.GENERATING, "分镜中")
        Stage.CASTING -> ChapterStatus(ChapterIcon.CASTING, "选音中")
        Stage.WAIT_AUDIO -> ChapterStatus(ChapterIcon.WAITING, "等待预合成")
        Stage.AUDIO -> {
            val active = progress.active.isNotEmpty()
            if (!active && progress.casting) return ChapterStatus(ChapterIcon.CASTING, "选音中")
            val action = when {
                !active -> "准备音频"
                upcoming -> "预合成中"
                else -> "合成中"
            }
            ChapterStatus(ChapterIcon.AUDIO, "$action ${progress.ready}/${progress.total}", active)
        }
        Stage.READY -> ChapterStatus(
            if (cached) ChapterIcon.STORYBOARD else ChapterIcon.AUDIO,
            if (upcoming) "预合成完成 · ${progress.ready} 个片段" else "音频已就绪",
        )
        Stage.STORYBOARD_FAILED, Stage.CASTING_FAILED, Stage.AUDIO_FAILED ->
            ChapterStatus(ChapterIcon.ERROR, progress.stage.label, failureEventId = progress.failureEventId)
        else -> if (cached) ChapterStatus(ChapterIcon.STORYBOARD, "已分镜") else null
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListeningChapterStatus(status: ChapterStatus, open: (() -> Unit)?) {
    val context = LocalContext.current
    val accent = Color(NgTheme.colors.primary)
    val showStatus = { context.toastOnUi(status.label) }
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .semantics { contentDescription = status.label }
            .combinedClickable(
                role = Role.Button,
                onClickLabel = when {
                    status.icon == ChapterIcon.ERROR -> "查看失败日志"
                    open != null -> "查看分镜"
                    else -> "查看进度"
                },
                onClick = open ?: showStatus,
                onLongClickLabel = if (open != null) "查看进度" else null,
                onLongClick = if (open != null) showStatus else null,
            ),
        contentAlignment = Alignment.Center,
    ) {
        when (status.icon) {
            ChapterIcon.STORYBOARD -> Icon(Icons.Rounded.Movie, null, Modifier.size(20.dp), tint = accent.copy(alpha = .74f))
            ChapterIcon.GENERATING, ChapterIcon.CASTING -> {
                NgRefreshRing(Modifier.size(32.dp))
                if (status.icon == ChapterIcon.CASTING) {
                    Icon(painterResource(R.drawable.ic_character_voice_outline), null, Modifier.size(17.dp), tint = accent)
                } else {
                    Icon(Icons.Rounded.Movie, null, Modifier.size(16.dp), tint = accent)
                }
            }
            ChapterIcon.WAITING -> Icon(painterResource(R.drawable.ic_menu_tabler_clock), null, Modifier.size(21.dp), tint = accent)
            ChapterIcon.AUDIO -> ChapterIndicator(playing = status.synthesizing, tint = accent)
            ChapterIcon.ERROR -> Icon(painterResource(R.drawable.ic_book_update_error), null, Modifier.size(20.dp), tint = Color(NgTheme.colors.error))
        }
    }
}
