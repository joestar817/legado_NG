package io.legado.features.translation

import io.legado.features.api.host.*
import io.legado.features.api.manga.*
import kotlinx.coroutines.Dispatchers
import android.os.SystemClock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds

class MangaTranslationEngine(private val host: TranslationPlatform) : AutoCloseable {
    private val PAGE_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(3)
    private val imageStages = MangaTranslationQueue(parallelism = 1)
    private val aiTextStages = MangaTranslationQueue(parallelism = 2)
    private val translator = MangaPublicTranslator(host.client.newBuilder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS).build())
    private val tasks = TranslationCoordinator(
        prioritizeStages = { key ->
            imageStages.prioritize(key)
            aiTextStages.prioritize(key)
            translator.prioritize(key)
        },
        forgetStagePriority = { key ->
            imageStages.forgetPriority(key)
            aiTextStages.forgetPriority(key)
            translator.forgetPriority(key)
        },
    )
    private fun hash(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun identity(request: TranslationRequest, settings: TranslationSettings, aiIdentity: String): String =
        hash(request.image.bookId) + ":" + hash(request.toString() + settings.copy(preloadCount = 0) + aiIdentity)
    suspend fun resolve(request: TranslationRequest, settings: TranslationSettings, priority: ResourcePriority, force: Boolean = false,
        onNeedsTranslation: (suspend () -> Unit)? = null, retryPartial: Boolean = false,
        original: suspend () -> FileLease): TranslationFileLease {
        var acquired: TranslationFileLease? = null
        try { return withContext(Dispatchers.IO) {
            val capturedHost = object : TranslationPlatform by host { override val ai = host.ai }
            val key = identity(request, settings, capturedHost.ai?.identity.orEmpty())
            tasks.resolve(key, priority, force, onNeedsTranslation) { publish, translate ->
                withTimeoutOrNull(PAGE_TIMEOUT_MS.milliseconds) {
                    val started = SystemClock.elapsedRealtime()
                    original().use { lease ->
                        val pipeline = TranslationPipeline(capturedHost, settings, translator, aiTextStages, publish)
                        val page = pipeline.prepare(request, lease.file)
                        val cached = pipeline.cached(page, force)
                        val inputMs = SystemClock.elapsedRealtime() - started
                        cached?.takeUnless { retryPartial && it.status == TranslationPageStatus.PARTIAL } ?: translate {
                            val queueMs = SystemClock.elapsedRealtime() - started - inputMs
                            pipeline.translate(page, key, imageStages, inputMs, queueMs)
                        }
                    }
                } ?: error("漫画翻译超时")
            }.also { acquired = it }
        } } catch (e: Throwable) { acquired?.close(); throw e }
    }
    fun invalidateBook(bookId: String) = tasks.invalidate { it.startsWith(hash(bookId) + ":") }
    fun clear() = tasks.clear(File(host.filesDirectory, "manga-translation"))
    override fun close() = tasks.close()
}
