package io.legado.features.preload

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A single slot accessed on the supplied scope's dispatcher, including callbacks. */
class VideoPreloadHandoff<K : Any, R : Any, P : Any>(
    private val scope: CoroutineScope,
    private val policy: VideoPreloadPolicy = VideoPreloadPolicy(),
    private val expiresAt: (R) -> Long?,
    private val usable: (P) -> Boolean,
    private val release: (P) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    private val onFailure: (Exception) -> Unit = {},
) {
    private inner class Entry(val owner: Any, val key: K) {
        var token: Long? = null
        val offered = CompletableDeferred<Unit>()
        var validUntil = now() + policy.lifetimeMs
        var player: P? = null
        lateinit var result: Deferred<R?>
        var expiration: Job? = null

        fun close() {
            expiration?.cancel()
            offered.cancel()
            result.cancel()
            val unused = player
            player = null
            unused?.let(release)
        }
    }

    private data class Offer<K>(val owner: Any, val key: K, val token: Long)

    private var pending: Entry? = null
    private var lastOffer: Offer<K>? = null
    private var stopped: Offer<K>? = null
    private var nextToken = 0L

    fun start(owner: Any, key: K, resolve: suspend () -> R, prepare: (R) -> P?) {
        if (stopped?.let { it.owner === owner && it.key == key } == true) return
        val current = pending
        if (current != null && (current.token != null || current.owner === owner && current.key == key)) return
        clear()
        val entry = Entry(owner, key)
        entry.result = scope.async(start = CoroutineStart.LAZY) {
            try {
                withTimeoutOrNull(policy.debounceMs) { entry.offered.await() }
                val resource = withTimeoutOrNull(policy.resolveTimeoutMs) { resolve() } ?: return@async null
                ensureActive()
                entry.validUntil = minOf(entry.validUntil, expiresAt(resource)?.minus(policy.expiryMarginMs) ?: Long.MAX_VALUE)
                if (now() >= entry.validUntil) return@async null
                if (pending === entry) {
                    scheduleExpiry(entry)
                    if (entry.token == null) {
                        entry.player = try {
                            prepare(resource)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            onFailure(error)
                            null
                        }
                    }
                }
                resource
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                onFailure(error)
                null
            }
        }
        pending = entry
        scheduleExpiry(entry)
        entry.result.start()
    }

    fun offer(owner: Any, key: K): Long? {
        if (stopped?.let { it.owner === owner && it.key == key } == true) stopped = null
        val entry = pending ?: return null
        if (entry.owner !== owner || entry.key != key || now() >= entry.validUntil) return null
        return entry.token ?: (++nextToken).also {
            entry.token = it
            lastOffer = Offer(owner, key, it)
            entry.offered.complete(Unit)
        }
    }

    fun leave(owner: Any) {
        val entry = pending ?: return
        if (entry.owner === owner && entry.token == null) clear()
    }

    fun stopOffer(token: Long) {
        lastOffer?.takeIf { it.token == token }?.let { stopped = it }
        discardOffer(token)
    }

    fun discardOffer(token: Long) {
        if (pending?.token == token) clear()
    }

    /** The callback returns true when it takes ownership of the prepared player. */
    suspend fun consume(token: Long, key: K, use: (R, P?) -> Boolean): Boolean {
        val entry = pending?.takeIf { it.token == token } ?: return false
        pending = null
        entry.expiration?.cancel()
        try {
            if (entry.key != key || now() >= entry.validUntil) return false
            val resource = try {
                entry.result.await()
            } catch (_: CancellationException) {
                currentCoroutineContext().ensureActive()
                null
            } ?: return false
            currentCoroutineContext().ensureActive()
            if (now() >= entry.validUntil) return false
            val player = entry.player?.takeIf(usable)
            if (use(resource, player)) entry.player = null
            return true
        } finally {
            entry.close()
        }
    }

    fun clear() {
        val entry = pending
        pending = null
        entry?.close()
    }

    private fun scheduleExpiry(entry: Entry) {
        entry.expiration?.cancel()
        entry.expiration = scope.launch {
            delay((entry.validUntil - now()).coerceAtLeast(1))
            if (pending === entry) clear()
        }
    }
}
