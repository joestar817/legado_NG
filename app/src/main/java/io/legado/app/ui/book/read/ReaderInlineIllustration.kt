package io.legado.app.ui.book.read

import android.os.SystemClock
import androidx.activity.ComponentDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.ai.AiImageGenerationHttpException
import io.legado.app.help.ai.AiImageOutputSize
import io.legado.app.help.ai.AiSceneIllustration
import io.legado.app.help.ai.PreparedScenePicture
import io.legado.app.help.ai.SceneIllustrationException
import io.legado.app.help.ai.ScenePictureOptions
import io.legado.app.help.ai.ScenePictureOutput
import io.legado.app.help.book.ReaderSceneDraft
import io.legado.app.help.book.ReaderSceneDrafts
import io.legado.app.help.book.ReaderSceneIllustrations
import io.legado.app.help.book.ReaderScenePreferences
import io.legado.app.help.book.SceneDraftAction
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.config.showReadActionConfirmation
import io.legado.app.ui.book.read.config.showReadComposeDialog
import io.legado.app.ui.book.read.config.showReadConfirmDialog
import io.legado.app.ui.book.read.page.api.IllustrationParagraph
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/** Owns active reader drafts independently of drawers and of the visible page. */
internal class ReaderInlineIllustration(
    private val activity: ReadBookActivity,
    private val relayout: (ReaderSceneDraft) -> Unit,
    private val onStarted: (ReaderSceneDraft) -> Unit,
    private val redraw: () -> Unit,
) {
    private data class Candidate(val image: ReaderSceneIllustrations.Image, val options: ScenePictureOptions)
    private class Entry(
        val draft: ReaderSceneDraft,
        val title: String,
        val excerpt: ReaderSceneExcerpt,
        val paragraphs: List<String>,
        val service: AiSceneIllustration,
        var picture: PreparedScenePicture?,
        var prepare: (suspend () -> PreparedScenePicture)?,
    ) {
        val startedWithConfirmation = picture != null
        val candidates = mutableListOf<Candidate>()
        var selected = 0
        val candidate get() = candidates.getOrNull(selected)
        var attemptedOptions: ScenePictureOptions? = null
        var task: Job? = null
    }

    private val entries = linkedMapOf<String, Entry>()
    private var dialog: ComponentDialog? = null

    fun start(
        anchor: IllustrationParagraph,
        title: String,
        excerpt: ReaderSceneExcerpt,
        service: AiSceneIllustration,
        output: ScenePictureOutput,
        prepare: suspend () -> PreparedScenePicture,
    ) = start(anchor, title, excerpt, service, output.size, null, null, prepare)

    fun startPrepared(
        anchor: IllustrationParagraph,
        title: String,
        excerpt: ReaderSceneExcerpt,
        service: AiSceneIllustration,
        picture: PreparedScenePicture,
        options: ScenePictureOptions,
    ) = start(anchor, title, excerpt, service, options.size, picture, options, null)

    private fun start(
        anchor: IllustrationParagraph,
        title: String,
        excerpt: ReaderSceneExcerpt,
        service: AiSceneIllustration,
        size: AiImageOutputSize,
        picture: PreparedScenePicture?,
        options: ScenePictureOptions?,
        prepare: (suspend () -> PreparedScenePicture)?,
    ) {
        val chapter = anchor.chapter.chapter
        val source = anchor.chapter.sourceParagraphs[anchor.index]
        if (ReadBook.book?.bookUrl != chapter.bookUrl) return
        if (entries.values.any { it.draft.chapter.bookUrl == chapter.bookUrl &&
                it.draft.chapter.url == chapter.url && it.draft.paragraph == anchor.index && it.draft.source == source }
        ) return
        // Reserve the usual portrait frame until a model-default image supplies its own dimensions.
        val draft = if (size == AiImageOutputSize.ModelDefault) {
            ReaderSceneDraft(chapter, anchor.index, source, 768, 1024)
        } else ReaderSceneDraft(chapter, anchor.index, source, size.width, size.height)
        val entry = Entry(draft, title, excerpt, anchor.chapter.sourceParagraphs, service, picture, prepare)
        entries[draft.id] = entry
        ReaderSceneDrafts.add(draft)
        run(entry, options)
        onStarted(draft)
        relayout(draft)
    }

    fun action(id: String, action: SceneDraftAction) {
        val entry = entries[id]?.takeIf { ReadBook.book?.bookUrl == it.draft.chapter.bookUrl } ?: return
        if (entry.task?.isActive == true) return
        when (entry.draft.frame) {
            is ReaderSceneDraft.Frame.Picture -> when (action) {
                SceneDraftAction.PREVIEW -> entry.candidate?.image?.file?.let { showPreview(it) }
                SceneDraftAction.REDRAW -> openEditor(entry)
                SceneDraftAction.CONFIRM -> confirm(entry)
                SceneDraftAction.DISCARD -> discard(entry)
                else -> Unit
            }
            is ReaderSceneDraft.Frame.Failed -> when (action) {
                SceneDraftAction.RETRY -> run(entry, entry.attemptedOptions)
                SceneDraftAction.RESTORE -> selectCandidate(entry, entry.selected)
                SceneDraftAction.DISCARD -> discard(entry)
                else -> Unit
            }
            else -> Unit
        }
    }

    fun dispose() {
        dialog?.dismiss()
        entries.values.toList().forEach(::remove)
    }

    fun previewSaved(saved: ReaderSceneIllustrations.Saved, onDeleted: () -> Unit) {
        if (ReadBook.book?.bookUrl != saved.chapter.bookUrl) return
        showPreview(saved.image.file) {
            showReadActionConfirmation(
                context = activity,
                title = activity.getString(R.string.read_scene_delete),
                message = activity.getString(R.string.ng_delete_picture),
                onConfirm = {
                    activity.lifecycleScope.launch {
                        if (withContext(IO) { ReaderSceneIllustrations.remove(saved) }) {
                            activity.refreshSavedSceneIllustration(saved)
                            onDeleted()
                        } else {
                            activity.toastOnUi(R.string.read_scene_delete_failed)
                        }
                    }
                },
            )
        }
    }

    private fun publish(entry: Entry, frame: ReaderSceneDraft.Frame?, size: AiImageOutputSize? = null) {
        val resized = when {
            size == AiImageOutputSize.ModelDefault && frame is ReaderSceneDraft.Frame.Picture ->
                entry.draft.resize(frame.image.width, frame.image.height)
            size != null && size != AiImageOutputSize.ModelDefault -> entry.draft.resize(size.width, size.height)
            else -> false
        }
        entry.draft.frame = frame
        if (resized) relayout(entry.draft) else redraw()
    }

    private fun run(entry: Entry, edited: ScenePictureOptions? = null) {
        val started = SystemClock.elapsedRealtime()
        if (entry.picture == null) publish(entry, ReaderSceneDraft.Frame.Waiting(
            activity.getString(R.string.reader_scene_inline_preparing), started))
        entry.task = activity.lifecycleScope.launch {
            try {
                val picture = entry.picture ?: checkNotNull(entry.prepare).invoke().also {
                    entry.picture = it
                    entry.prepare = null
                }
                val options = edited ?: picture.options
                entry.attemptedOptions = options
                publish(entry, ReaderSceneDraft.Frame.Waiting(
                    activity.getString(R.string.reader_scene_inline_drawing), started,
                ), options.size)
                val file = entry.service.drawSelection(picture, options)
                try {
                    val image = withContext(IO) { ReaderSceneIllustrations.readImage(file) }
                        ?: error("Unsupported illustration image")
                    if (!entry.startedWithConfirmation) {
                        entry.candidates.forEach { it.image.file.delete() }
                        entry.candidates.clear()
                    }
                    entry.candidates.add(Candidate(image, options))
                    selectCandidate(entry, entry.candidates.lastIndex)
                } finally {
                    if (entry.candidate?.image?.file != file) file.delete()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (failure: Exception) {
                val message = if (entry.startedWithConfirmation) when (failure) {
                    is SceneIllustrationException -> failure.message
                    is AiImageGenerationHttpException -> activity.getString(
                        R.string.ai_character_portrait_http_error, failure.statusCode,
                    )
                    else -> null
                } else null
                publish(entry, ReaderSceneDraft.Frame.Failed(
                    message ?: activity.getString(R.string.reader_scene_inline_failed), entry.candidate != null,
                ))
            }
        }
    }

    private fun selectCandidate(entry: Entry, index: Int) {
        val candidate = entry.candidates.getOrNull(index) ?: return
        entry.selected = index
        entry.attemptedOptions = candidate.options
        publish(entry, ReaderSceneDraft.Frame.Picture(candidate.image), candidate.options.size)
    }

    private fun openEditor(entry: Entry) {
        val picture = entry.picture ?: return
        if (entry.candidate == null) return
        showDialog { dismiss ->
            val versions = remember { entry.candidates.map { it.image.file } }
            var selected by remember { mutableIntStateOf(entry.selected) }
            ReaderScenePictureEditor(
                entry.title, picture, entry.candidates[selected].options, entry.excerpt,
                redraw = true, onBack = dismiss, versions = versions, selectedVersion = selected,
                onVersion = { index ->
                    selectCandidate(entry, index)
                    selected = index
                },
            ) { options ->
                dismiss()
                run(entry, options)
            }
        }
    }

    private fun showPreview(file: File, onDelete: (() -> Unit)? = null) {
        showDialog(fullScreen = true) { dismiss ->
            ReaderSceneImagePreview(file, onBack = dismiss, onDelete = onDelete?.let { delete ->
                { dismiss(); delete() }
            })
        }
    }

    private fun showDialog(fullScreen: Boolean = false, content: @androidx.compose.runtime.Composable (() -> Unit) -> Unit) {
        if (dialog != null) return
        dialog = showReadComposeDialog(activity, marginDp = 0, bottomAligned = !fullScreen,
            fullScreen = fullScreen, cancelOnTouchOutside = false,
            onDismiss = { dialog = null; activity.bottomDialog = (activity.bottomDialog - 1).coerceAtLeast(0) },
            content = content)
        activity.bottomDialog++
    }

    private fun confirm(entry: Entry) {
        val candidate = entry.candidate ?: return
        entry.task = activity.lifecycleScope.launch {
            try {
                val draft = entry.draft
                val inserted = insert(draft.chapter, draft.paragraph, entry.paragraphs, candidate.image.file) ?: return@launch
                val preferences = ReaderScenePreferences.load(draft.chapter.bookUrl)
                if (entry.startedWithConfirmation) runCatching {
                    ReaderScenePreferences.save(draft.chapter.bookUrl,
                        preferences.copy(lastStandardStyleId = candidate.options.style?.id.orEmpty()))
                }.onFailure(Throwable::printOnDebug)
                detach(entry)
                val frame = if (preferences.hideSavedInText) null
                    else ReaderSceneDraft.Frame.Picture(inserted.image, confirmed = true)
                publish(entry, frame)
                activity.refreshSavedSceneIllustration(inserted)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                activity.toastOnUi(R.string.reader_scene_insert_failed)
            }
        }
    }

    private fun discard(entry: Entry) {
        remove(entry)
        relayout(entry.draft)
    }

    private fun remove(entry: Entry) {
        entry.task?.cancel()
        detach(entry)
        entry.draft.frame = null
    }

    private fun detach(entry: Entry) {
        ReaderSceneDrafts.remove(entry.draft)
        entries.remove(entry.draft.id)
        entry.candidates.forEach { it.image.file.delete() }
    }

    private suspend fun insert(
        chapter: BookChapter,
        paragraph: Int,
        paragraphs: List<String>,
        file: File,
    ): ReaderSceneIllustrations.Saved? {
        val expected = withContext(IO) { ReaderSceneIllustrations.load(chapter, paragraphs)[paragraph] }
        if (ReadBook.book?.bookUrl != chapter.bookUrl) return null
        if (expected != null && !confirmReplacement()) return null
        if (ReadBook.book?.bookUrl != chapter.bookUrl) return null
        return withContext(IO) {
            currentCoroutineContext().ensureActive()
            ReaderSceneIllustrations.insert(chapter, paragraph, paragraphs, file, expected)
        }
    }

    private suspend fun confirmReplacement(): Boolean = suspendCancellableCoroutine { continuation ->
        val cancel: () -> Unit = { if (continuation.isActive) continuation.resume(false) }
        val confirmation = showReadConfirmDialog(
            activity,
            title = activity.getString(R.string.reader_scene_replace_title),
            message = activity.getString(R.string.reader_scene_replace_message),
            confirmLabel = activity.getString(R.string.replace),
            cancelLabel = activity.getString(R.string.cancel),
            onConfirm = { if (continuation.isActive) continuation.resume(true) },
            onCancel = cancel,
            onOutsideDismiss = cancel,
        )
        continuation.invokeOnCancellation { activity.runOnUiThread { confirmation.dismiss() } }
    }
}
