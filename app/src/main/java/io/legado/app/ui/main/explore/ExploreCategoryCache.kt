package io.legado.app.ui.main.explore

import androidx.compose.runtime.mutableStateMapOf
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.entities.rule.ExploreKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Owned by the discovery page. All state transitions run on the UI thread. */
internal class ExploreCategoryCache(
    private val read: suspend (BookSourcePart) -> List<ExploreKind>,
    private val clear: suspend (BookSourcePart) -> Unit,
    private val onError: (Throwable) -> Unit,
) {
    private val revisions = mutableMapOf<String, Long>()
    private val dirty = mutableSetOf<String>()
    private val entries = mutableStateMapOf<String, List<ExploreKind>>()
    private val jobs = mutableStateMapOf<String, Job>()
    val kinds: Map<String, List<ExploreKind>> get() = entries
    val loading: Set<String> get() = jobs.keys.toSet()

    /** Filtering is not removal. Remember cached revisions even when their rows are hidden. */
    fun reconcile(
        scope: CoroutineScope,
        sources: List<BookSourcePart>,
        expandedUrl: String?,
        unfiltered: Boolean,
    ) {
        if (unfiltered && revisions.isNotEmpty()) {
            val present = sources.mapTo(hashSetOf()) { it.bookSourceUrl }
            for (url in revisions.keys - present) {
                invalidate(url)
                dirty.remove(url)
                revisions.remove(url)
            }
        }
        for (source in sources) {
            val url = source.bookSourceUrl
            if (url in revisions && revisions[url] != source.lastUpdateTime) {
                invalidate(url)
                revisions[url] = source.lastUpdateTime
                dirty.add(url)
            }
            if (url == expandedUrl && url !in entries && url !in jobs) {
                load(scope, source)
            }
        }
    }

    fun load(
        scope: CoroutineScope,
        source: BookSourcePart,
        onLoaded: ((List<ExploreKind>) -> Unit)? = null,
    ) {
        val url = source.bookSourceUrl
        entries[url]?.let {
            onLoaded?.invoke(it)
            return
        }
        if (url !in jobs) start(scope, source, { true }, onLoaded)
    }

    fun refresh(scope: CoroutineScope, source: BookSourcePart, isExpanded: () -> Boolean) {
        invalidate(source.bookSourceUrl)
        dirty.add(source.bookSourceUrl)
        start(scope, source, isExpanded, null)
    }

    private fun invalidate(url: String) {
        jobs.remove(url)?.cancel()
        entries.remove(url)
    }

    private fun start(
        scope: CoroutineScope,
        source: BookSourcePart,
        shouldRead: () -> Boolean,
        onLoaded: ((List<ExploreKind>) -> Unit)?,
    ) {
        val url = source.bookSourceUrl
        revisions[url] = source.lastUpdateTime
        // Register before launching: a memory hit can complete inline on Main.immediate.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val request = coroutineContext[Job]
            try {
                if (url in dirty) {
                    clear(source)
                    ensureActive()
                    dirty.remove(url)
                }
                if (!shouldRead()) return@launch
                val result = read(source)
                ensureActive()
                entries[url] = result
                onLoaded?.invoke(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                onError(failure)
            } finally {
                if (jobs[url] === request) jobs.remove(url)
            }
        }
        jobs[url] = job
        job.start()
    }

    fun cancelLoads() {
        val pending = jobs.values.toList()
        jobs.clear()
        pending.forEach { it.cancel() }
    }
}
