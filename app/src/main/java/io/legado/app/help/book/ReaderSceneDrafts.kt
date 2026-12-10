package io.legado.app.help.book

import io.legado.app.data.entities.BookChapter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal enum class SceneDraftAction { REDRAW, DISCARD, CONFIRM, RETRY, RESTORE, PREVIEW }

/** Shared transient state for the native and reflowable EPUB illustration renderers. */
internal class ReaderSceneDraft(
    val chapter: BookChapter,
    val paragraph: Int,
    val source: String,
    width: Int,
    height: Int,
) {
    val id = UUID.randomUUID().toString().replace("-", "")

    @Volatile var dimensions = width to height
        private set

    fun resize(width: Int, height: Int): Boolean {
        val (currentWidth, currentHeight) = dimensions
        if (currentWidth.toLong() * height == currentHeight.toLong() * width) return false
        dimensions = width to height
        return true
    }

    sealed interface Frame {
        data class Waiting(val label: String, val startedAt: Long) : Frame
        data class Failed(val label: String, val canRestore: Boolean) : Frame
        data class Picture(val image: ReaderSceneIllustrations.Image, val confirmed: Boolean = false) : Frame
    }

    @Volatile var frame: Frame? = null
}

internal object ReaderSceneDrafts {
    private val entries = ConcurrentHashMap<String, ReaderSceneDraft>()

    fun add(draft: ReaderSceneDraft) { entries[draft.id] = draft }

    fun remove(draft: ReaderSceneDraft) { entries.remove(draft.id, draft) }

    fun forChapter(chapter: BookChapter, paragraphs: List<String>): Map<Int, ReaderSceneDraft> =
        entries.values.filter {
            it.chapter.bookUrl == chapter.bookUrl && it.chapter.url == chapter.url &&
                paragraphs.getOrNull(it.paragraph) == it.source
        }.associateBy { it.paragraph }
}
