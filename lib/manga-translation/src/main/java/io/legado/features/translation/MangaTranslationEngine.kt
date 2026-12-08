package io.legado.features.translation

import io.legado.features.api.host.*
import io.legado.features.api.manga.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds

class MangaTranslationEngine(private val host: TranslationPlatform) : AutoCloseable {
    private val PAGE_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(3)
    private val tasks = TranslationCoordinator()
    // Bounds full-page bitmaps/native OCR memory; network/text providers have their own quotas.
    private val pixels = Semaphore(1)
    private val translator = MangaPublicTranslator(host.client.newBuilder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS).build())
    private fun hash(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun identity(request: TranslationRequest, settings: TranslationSettings, aiIdentity: String): String =
        hash(request.image.bookId) + ":" + hash(request.toString() + settings.toString() + aiIdentity)
    suspend fun resolve(request: TranslationRequest, settings: TranslationSettings, priority: ResourcePriority, force: Boolean = false,
        onNeedsTranslation: (suspend () -> Unit)? = null, original: suspend () -> FileLease): TranslationFileLease {
        var acquired: TranslationFileLease? = null
        try { return withContext(Dispatchers.IO) {
            val capturedHost = object : TranslationPlatform by host { override val ai = host.ai }
            val key = identity(request, settings, capturedHost.ai?.identity.orEmpty())
            tasks.resolve(key, priority, force, onNeedsTranslation) { publish, translate ->
                withTimeout(PAGE_TIMEOUT_MS.milliseconds) {
                    original().use { lease ->
                        val pipeline = TranslationPipeline(capturedHost, settings, translator, publish)
                        val page = pipeline.prepare(request, lease.file)
                        pipeline.cached(page, force) ?: translate {
                            pixels.withPermit {
                                currentCoroutineContext().ensureActive()
                                pipeline.translate(page)
                            }
                        }
                    }
                }
            }.also { acquired = it }
        } } catch (e: Throwable) { acquired?.close(); throw e }
    }
    fun invalidateBook(bookId: String) = tasks.invalidate { it.startsWith(hash(bookId) + ":") }
    fun clear() = tasks.clear(File(host.filesDirectory, "manga-translation"))
    override fun close() = tasks.close()
}
