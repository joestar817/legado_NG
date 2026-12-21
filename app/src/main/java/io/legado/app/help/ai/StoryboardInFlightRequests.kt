package io.legado.app.help.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Request lookup and registration use the same lock as the storyboard cache. */
internal class StoryboardInFlightRequests<T : Any>(private val cacheMutex: Mutex) {
    private val requests = hashMapOf<String, CompletableDeferred<T?>>()

    operator fun get(key: String): CompletableDeferred<T?>? = requests[key]

    fun start(key: String): CompletableDeferred<T?> =
        CompletableDeferred<T?>().also { requests[key] = it }

    suspend fun complete(key: String, request: CompletableDeferred<T?>, value: T) {
        finish(key, request, Result.success(value))
    }

    suspend fun fail(key: String, request: CompletableDeferred<T?>, error: Throwable) {
        // A cancelled producer leaves an active waiter free to claim the request.
        // A failure in a still-active producer remains a failure for all waiters.
        val abandoned = error is CancellationException && !currentCoroutineContext().isActive
        val result = if (abandoned) Result.success(null) else Result.failure(error)
        finish(key, request, result)
    }

    private suspend fun finish(
        key: String,
        request: CompletableDeferred<T?>,
        result: Result<T?>,
    ) = withContext(NonCancellable) {
        cacheMutex.withLock {
            if (requests[key] === request) requests.remove(key)
            result.fold(
                onSuccess = { request.complete(it) },
                onFailure = { request.completeExceptionally(it) },
            )
        }
    }
}
