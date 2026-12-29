package io.legado.app.help.http

import io.legado.app.help.config.AppConfig
import okhttp3.Headers
import okhttp3.Request
import okhttp3.Response
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

object NetworkLog {

    const val MAX_LOG_SIZE = 500
    const val BODY_PREVIEW_SIZE = 512L * 1024L
    private const val MAX_RETAINED_TEXT_BYTES = 16L * 1024L * 1024L
    private const val DEFAULT_SOURCE = "全局"
    private const val REDACTED = "[已脱敏]"
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT)
    private val nextId = AtomicLong(0)
    private val items = arrayListOf<Entry>()
    private var retainedTextBytes = 0L
    private val sensitiveHeaderNames = setOf(
        "authorization",
        "proxy-authorization",
        "cookie",
        "set-cookie",
        "x-api-key",
        "api-key",
        "x-goog-api-key",
        "x-auth-token",
        "x-access-token",
        "x-refresh-token",
        "x-user-id",
        "x-enterprise-id",
        "chatgpt-account-id",
        "x-csrf-token",
        "csrf-token",
        "x-xsrf-token",
        "xsrf-token"
    )
    private val credentialQueryPattern = Regex(
        "([?&](?:access[_-]?token|refresh[_-]?token|id[_-]?token|api[_-]?key|apikey|auth|authorization|[_-]?(?:csrf|xsrf)[_-]?token|token|secret|password|passwd|pwd|session(?:id)?)=)[^&#\\s]*",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val opaqueKeyQueryPattern = Regex(
        "([?&]key=)[^&#\\s]{32,}",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val quotedCredentialPattern = Regex(
        "(\"(?:access[_-]?token|refresh[_-]?token|id[_-]?token|api[_-]?key|apikey|auth|authorization|[_-]?(?:csrf|xsrf)[_-]?token|token|secret|password|passwd|pwd|session(?:id)?|cookie|set[_-]?cookie)\"\\s*:\\s*\")(?:\\\\.|[^\"\\\\])*+(\"|\\\\?\\z)",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val formCredentialPattern = Regex(
        "((?:^|[&\\s])(?:access[_-]?token|refresh[_-]?token|id[_-]?token|api[_-]?key|apikey|auth|authorization|[_-]?(?:csrf|xsrf)[_-]?token|token|secret|password|passwd|pwd|session(?:id)?|cookie|set[_-]?cookie)=)[^&\\s]*",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val bearerCredentialPattern = Regex(
        "\\b(Bearer\\s+)[A-Za-z0-9._~+/=-]+",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val basicCredentialPattern = Regex(
        "\\b(Basic\\s+)[A-Za-z0-9._~+/=-]+",
        setOf(RegexOption.IGNORE_CASE)
    )

    val isEnabled: Boolean
        get() = AppConfig.recordNetworkLog

    val logs: List<Entry>
        @Synchronized get() = items.toList()

    @Synchronized
    fun find(id: Long): Entry? {
        return items.firstOrNull { it.id == id }
    }

    @Synchronized
    fun clear() {
        items.clear()
        retainedTextBytes = 0L
    }

    fun recordOkHttp(
        request: Request,
        response: Response?,
        tookMs: Long,
        error: Throwable? = null
    ) {
        if (!isEnabled) return
        add(okHttpEntry(request, response, tookMs, error, aiRequest = false))
    }

    internal fun recordAiHttp(
        request: Request,
        response: Response?,
        tookMs: Long,
        error: Throwable? = null
    ): Response? {
        if (!isEnabled) return response
        val entry = okHttpEntry(request, response, tookMs, error, aiRequest = true)
        addAiEntry(request, entry)
        if (response == null || request.networkLogSource() == null) return response
        val mediaType = response.body.contentType()
        if (mediaType != null && mediaType.type != "text" &&
            mediaType.subtype != "json" && !mediaType.subtype.endsWith("+json")
        ) return response
        return response.captureNetworkLogBody { body ->
            if (isEnabled) updateResponseBody(entry.id, body.redactedForNetworkLog())
        }
    }

    internal fun okHttpEntry(
        request: Request,
        response: Response?,
        tookMs: Long,
        error: Throwable?,
        aiRequest: Boolean
    ): Entry {
        val source = request.networkLogSource()
        val captureDetails = !aiRequest || source != null
        val url = if (aiRequest) {
            request.url.newBuilder().username("").password("").query(null).fragment(null).build()
        } else {
            request.url
        }
        return Entry(
            id = nextId.incrementAndGet(),
            time = System.currentTimeMillis(),
            source = displaySource(source ?: "AI".takeIf { aiRequest }),
            type = "OkHttp",
            method = request.method,
            url = redactUrlForLog(url.toString()),
            statusCode = response?.code,
            tookMs = tookMs,
            requestHeaders = if (captureDetails) formatHeaders(request.headers) else null,
            requestBody = if (captureDetails) requestBodyText(request) else null,
            responseHeaders = if (captureDetails) response?.headers?.let(::formatHeaders) else null,
            responseBody = if (aiRequest) null else response?.previewBodyText(),
            error = error?.let {
                if (aiRequest) it.javaClass.simpleName else redactThrowableForLog(it).stackTraceToString()
            }
        )
    }

    fun recordEvent(
        type: String,
        method: String,
        url: String,
        requestHeaders: String? = null,
        requestBody: String? = null,
        statusCode: Int? = null,
        tookMs: Long? = null,
        responseHeaders: String? = null,
        responseBody: String? = null,
        error: Throwable? = null,
        source: String? = null
    ) {
        if (!isEnabled) return
        add(
            Entry(
                id = nextId.incrementAndGet(),
                time = System.currentTimeMillis(),
                source = displaySource(source),
                type = type,
                method = method,
                url = redactUrlForLog(url),
                statusCode = statusCode,
                tookMs = tookMs,
                requestHeaders = requestHeaders?.redactHeaderBlockCredentials(),
                requestBody = requestBody?.limitPreview()?.redactedForNetworkLog(),
                responseHeaders = responseHeaders?.redactHeaderBlockCredentials(),
                responseBody = responseBody?.limitPreview()?.redactedForNetworkLog(),
                error = error?.let { redactThrowableForLog(it).stackTraceToString() }
            )
        )
    }

    @Synchronized
    private fun add(entry: Entry) {
        items.add(0, entry)
        retainedTextBytes += entry.detailBytes()
        trim()
    }

    private fun trim() {
        while (items.size > MAX_LOG_SIZE || retainedTextBytes > MAX_RETAINED_TEXT_BYTES) {
            retainedTextBytes -= items.removeAt(items.lastIndex).detailBytes()
        }
    }

    @Synchronized
    private fun updateResponseBody(id: Long, body: String) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) {
            retainedTextBytes -= items[index].detailBytes()
            items[index] = items[index].copy(responseBody = body)
            retainedTextBytes += items[index].detailBytes()
            trim()
        }
    }

    @Synchronized
    internal fun addAiEntry(request: Request, entry: Entry) {
        val trace = request.tag(GenerationTrace::class.java)
        trace?.entryId = entry.id
        add(entry.copy(generation = trace?.result))
    }

    @Synchronized
    internal fun finishGeneration(request: Request, state: GenerationState, finishReason: String? = null) {
        val trace = request.tag(GenerationTrace::class.java) ?: return
        val result = GenerationResult(
            state,
            (System.nanoTime() - trace.startedAtNanos) / 1_000_000,
            finishReason?.takeIf(generationReasonPattern::matches),
        )
        trace.result = result
        val index = items.indexOfFirst { it.id == trace.entryId }
        if (index >= 0) items[index] = items[index].copy(generation = result)
    }

    internal class GenerationTrace {
        val startedAtNanos = System.nanoTime()
        var entryId: Long? = null
        var result: GenerationResult? = null
    }

    enum class GenerationState { COMPLETED, TRUNCATED, INTERRUPTED, REFUSED, CANCELLED, FAILED }

    data class GenerationResult(val state: GenerationState, val elapsedMs: Long, val finishReason: String?)

    private val generationReasonPattern = Regex("[a-zA-Z0-9_.-]{1,64}")

    internal fun displaySource(source: String?): String {
        return source?.takeIf { it.isNotBlank() } ?: DEFAULT_SOURCE
    }

    data class SourceLabel(val value: String)

    fun sourceLabel(value: String?): SourceLabel? {
        return value?.takeIf { it.isNotBlank() }?.let { SourceLabel(it) }
    }

    private fun Request.networkLogSource(): String? {
        return tag(SourceLabel::class.java)?.value?.takeIf { it.isNotBlank() }
    }

    fun formatHeaders(headers: Headers): String = buildString {
        for (index in 0 until headers.size) {
            val headerName = headers.name(index)
            val headerValue = if (headerName.isSensitiveHeaderName()) {
                REDACTED
            } else {
                headers.value(index).redactedForNetworkLog()
            }
            append(headerName).append(": ").append(headerValue).append('\n')
        }
    }.trimEnd()

    fun formatHeaders(headers: Map<String, String>): String {
        return headers.entries.joinToString("\n") { (name, value) ->
            val headerValue = if (name.isSensitiveHeaderName()) {
                REDACTED
            } else {
                value.redactedForNetworkLog()
            }
            "$name: $headerValue"
        }
    }

    fun redactCredentialsForLog(text: String): String {
        return text
            .replace(quotedCredentialPattern) { match ->
                match.groupValues[1] + REDACTED + match.groupValues[2]
            }
            .replace(formCredentialPattern) { match ->
                match.groupValues[1] + REDACTED
            }
            .replace(bearerCredentialPattern) { match ->
                match.groupValues[1] + REDACTED
            }
            .replace(basicCredentialPattern) { match ->
                match.groupValues[1] + REDACTED
            }
    }

    private fun String.redactedForNetworkLog(): String {
        return redactCredentialsForLog(this)
    }

    private fun String.isSensitiveHeaderName(): Boolean {
        return trim().lowercase(Locale.ROOT) in sensitiveHeaderNames
    }

    private fun String.redactHeaderBlockCredentials(): String {
        return lineSequence().joinToString("\n") { line ->
            val delimiterIndex = line.indexOf(':')
            if (delimiterIndex <= 0) {
                line.redactedForNetworkLog()
            } else {
                val name = line.substring(0, delimiterIndex)
                if (name.isSensitiveHeaderName()) {
                    "$name: $REDACTED"
                } else {
                    name + line.substring(delimiterIndex).redactedForNetworkLog()
                }
            }
        }
    }

    fun redactUrlForLog(url: String): String {
        val redacted = url
            .replace(credentialQueryPattern) { match ->
                match.groupValues[1] + REDACTED
            }
        return redacted.replace(opaqueKeyQueryPattern) { match ->
            match.groupValues[1] + REDACTED
        }
    }

    fun redactFreeTextForLog(text: String): String = text.redactedForNetworkLog()

    fun redactThrowableForLog(error: Throwable): Throwable {
        val safeMessage = redactUrlForLog(
            redactFreeTextForLog(error.localizedMessage.orEmpty())
        )
        return IllegalStateException(
            "${error.javaClass.simpleName}: $safeMessage"
        ).apply {
            stackTrace = error.stackTrace
        }
    }

    private fun requestBodyText(request: Request): String? {
        val body = request.body ?: return null
        if (body.isOneShot() || body.isDuplex()) return null
        return runCatching {
            val type = request.header("Content-Type") ?: body.contentType()?.toString()
            if (isBinaryLogMediaType(type)) return null
            val (head, truncated) = body.readNetworkLogPreview()
            if (head.looksBinaryForLog()) return null
            val text = head.redactedForNetworkLog().limitPreview()
            if (truncated) "$text\n[truncated at $BODY_PREVIEW_SIZE bytes]" else text
        }.getOrElse {
            "[request body unavailable: ${it.javaClass.simpleName}]"
        }
    }

    private fun Response.previewBodyText(): String? {
        return runCatching {
            val type = header("Content-Type") ?: body.contentType()?.toString()
            if (isBinaryLogMediaType(type)) return null
            val sample = peekBody(NETWORK_LOG_SAMPLE_SIZE.toLong())
            val prefix = sample.string()
            if (prefix.looksBinaryForLog()) return null
            val text = if (sample.contentLength() < NETWORK_LOG_SAMPLE_SIZE) {
                prefix
            } else {
                peekBody(BODY_PREVIEW_SIZE).string()
            }
            val redactedText = text.redactedForNetworkLog()
            if (body.contentLength() > BODY_PREVIEW_SIZE) {
                "$redactedText\n[truncated at ${BODY_PREVIEW_SIZE} bytes]"
            } else {
                redactedText
            }
        }.getOrElse {
            "[response body unavailable: ${it.localizedMessage}]"
        }
    }

    private fun String.limitPreview(): String {
        val maxChars = BODY_PREVIEW_SIZE.toInt()
        return if (length > maxChars) {
            take(maxChars) + "\n[truncated at $BODY_PREVIEW_SIZE chars]"
        } else {
            this
        }
    }

    data class Entry(
        val id: Long,
        val time: Long,
        val source: String,
        val type: String,
        val method: String,
        val url: String,
        val statusCode: Int?,
        val tookMs: Long?,
        val requestHeaders: String?,
        val requestBody: String?,
        val responseHeaders: String?,
        val responseBody: String?,
        val error: String?,
        val generation: GenerationResult? = null,
    ) {
        val summary: String
            get() = buildString {
                append('[').append(timeFormat.format(Date(time))).append("] ")
                append(type).append(' ')
                append(method).append(' ')
                statusCode?.let { append(it).append(' ') }
                tookMs?.let { append(it).append("ms ") }
                append(url)
                if (error != null) append("\nERROR: ").append(error.lineSequence().firstOrNull())
                append("\n").append(source)
            }

        val detail: String
            get() = buildString {
                append(summary)
                appendSection("Request headers", requestHeaders)
                appendSection("Request body", requestBody)
                appendSection("Response headers", responseHeaders)
                appendSection("Response body", responseBody)
                appendSection("Error", error)
            }

        private fun StringBuilder.appendSection(title: String, value: String?) {
            if (value.isNullOrEmpty()) return
            append("\n\n== ").append(title).append(" ==\n")
            append(value)
        }
    }

    private fun Entry.detailBytes(): Long = 2L * (
        requestHeaders.orEmpty().length + requestBody.orEmpty().length +
            responseHeaders.orEmpty().length + responseBody.orEmpty().length + error.orEmpty().length
        )
}
