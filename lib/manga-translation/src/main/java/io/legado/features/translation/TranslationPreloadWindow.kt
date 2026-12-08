package io.legado.features.translation

import kotlinx.coroutines.*

/** Window ownership only: foreground subscribers keep their shared engine task on cancellation. */
class TranslationPreloadWindow<K> : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = linkedMapOf<K, Job>()
    private val completed = mutableSetOf<K>()
    private var desired = emptyList<K>()
    private var session: String? = null
    private var closed = false

    @Synchronized fun update(session: String, candidates: List<K>, count: Int,
        translate: suspend (K) -> Unit, failed: (K, Throwable) -> Unit = { _, _ -> }, retain: Set<K> = emptySet()) {
        check(!closed)
        if (this.session != session) { clear(); this.session = session }
        val limit = count.coerceIn(0, 24)
        desired = if (limit == 0) emptyList() else candidates.distinct().take(limit)
        val kept = desired.toSet() + if (limit > 0) retain else emptySet()
        completed.retainAll(kept)
        val obsolete = jobs.keys.filter { it !in kept }
        obsolete.forEach { jobs.remove(it)?.cancel() }
        startNext(translate, failed)
    }

    private fun startNext(translate: suspend (K) -> Unit, failed: (K, Throwable) -> Unit) {
        for (key in desired) {
            if (jobs.size == 2) break
            if (key in jobs || key in completed) continue
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try { translate(key) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { failed(key, e) }
            }
            jobs[key] = job
            job.invokeOnCompletion {
                synchronized(this) {
                    if (jobs.remove(key, job)) {
                        completed.add(key)
                        startNext(translate, failed)
                    }
                }
            }
            job.start()
        }
    }

    @Synchronized fun clear() {
        val cancelled = jobs.values.toList()
        jobs.clear()
        completed.clear()
        desired = emptyList()
        session = null
        cancelled.forEach { it.cancel() }
    }

    @Synchronized override fun close() { clear(); closed = true; scope.cancel() }
}
