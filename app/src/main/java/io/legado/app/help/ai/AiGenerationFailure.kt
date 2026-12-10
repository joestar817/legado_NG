package io.legado.app.help.ai

import android.content.Context
import androidx.annotation.StringRes
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import io.legado.app.R
import io.legado.app.help.http.NetworkLog
import okhttp3.Request
import okhttp3.Response
import splitties.init.appCtx
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

internal enum class AiGenerationFailureReason(@StringRes val hint: Int) {
    MISSING_API_KEY(R.string.ai_api_key_required),
    INVALID_ENDPOINT(R.string.ai_model_test_invalid_endpoint),
    UNSUPPORTED_PROTOCOL(R.string.ai_model_interface_unsupported),
    STREAMING_REQUIRED(R.string.ai_model_streaming_required),
    HTTP(R.string.ai_generation_request_failed),
    PROVIDER(R.string.ai_generation_request_failed),
    NETWORK(R.string.ai_model_test_network_error),
    TIMEOUT(R.string.ai_model_test_timeout),
    INTERRUPTED(R.string.ai_model_test_interrupted),
    TRUNCATED(R.string.ai_model_test_truncated),
    REFUSED(R.string.ai_model_test_refused),
    TOOL_CALL(R.string.ai_model_test_tool_call),
    EMPTY_REPLY(R.string.ai_model_test_empty_reply),
    INVALID_RESPONSE(R.string.ai_model_test_invalid_response),
}

internal data class AiGenerationFailure(
    val reason: AiGenerationFailureReason,
    val httpStatus: Int? = null,
    val detail: String? = null,
    val retryAfterSeconds: Long? = null,
    val target: String? = null,
    @StringRes val hint: Int = reason.hint,
) {
    fun message(context: Context): String = buildList {
        val description = context.getString(hint)
        add(if (httpStatus == null) description else "HTTP $httpStatus · $description")
        detail?.let(::add)
        retryAfterSeconds?.let { add(context.getString(R.string.ai_generation_retry_after, it)) }
        target?.let(::add)
    }.joinToString("\n")
}

internal class AiGenerationException(val failure: AiGenerationFailure) : IllegalStateException(
    listOfNotNull(failure.httpStatus?.let { "HTTP $it" }, failure.detail).joinToString(" · ")
        .ifEmpty { "Provider request failed" },
) {
    override fun getLocalizedMessage(): String = failure.message(appCtx)
}

private const val MAX_ERROR_BODY_BYTES = 16_384L
private val errorWhitespace = Regex("""[\s\p{Cc}]+""")

internal fun Response.generationHttpFailure(target: String, @StringRes accountHint: Int? = null): AiGenerationFailure {
    // Keep the status even when the proxy disconnects while sending the error body.
    val raw = try {
        peekBody(MAX_ERROR_BODY_BYTES).string().trim()
    } catch (_: IOException) {
        ""
    }
    val detail = when {
        raw.startsWith('{') || raw.startsWith('[') ->
            runCatching { JsonParser.parseString(raw).generationErrorDetail() }.getOrNull()
        raw.isEmpty() || raw.startsWith('<') || body.contentType()?.type != "text" -> null
        else -> raw
    }?.safeGenerationDetail(request)
    val hint = accountHint ?: when (code) {
        400, 422 -> R.string.ai_generation_invalid_request
        401 -> R.string.ai_generation_unauthorized
        402 -> R.string.ai_generation_payment_required
        403 -> R.string.ai_generation_forbidden
        404 -> R.string.ai_generation_not_found
        408, 504 -> R.string.ai_generation_server_timeout
        429 -> R.string.ai_generation_limited
        in 500..599 -> R.string.ai_generation_server_error
        else -> R.string.ai_generation_request_failed
    }
    return AiGenerationFailure(
        AiGenerationFailureReason.HTTP, code, detail,
        retryAfterSeconds = if (code == 429) retryAfterSeconds() else null,
        target = target, hint = hint,
    )
}

private fun Response.retryAfterSeconds(): Long? {
    val value = header("Retry-After")?.trim() ?: return null
    if (value.isNotEmpty() && value.all { it in '0'..'9' }) return value.toLongOrNull()
    val date = headers.getDate("Retry-After") ?: return null
    return ((date.time - System.currentTimeMillis()).coerceAtLeast(0L) + 999) / 1000
}

// Accept only diagnostic fields. Other fields often contain inputs, tokens or a gateway page.
internal fun JsonElement.generationErrorDetail(depth: Int = 0): String? {
    if (depth > 5) return null
    if (isJsonPrimitive) return asString.trim().takeIf(String::isNotEmpty)
    if (isJsonArray) return asJsonArray.firstNotNullOfOrNull { it.generationErrorDetail(depth + 1) }
    if (!isJsonObject) return null
    val obj = asJsonObject
    val error = obj["error"]
    val message = error?.takeUnless { it.isJsonPrimitive }?.generationErrorDetail(depth + 1)
        ?: listOf("message", "detail", "msg", "error_description", "description")
            .firstNotNullOfOrNull { obj[it]?.generationErrorDetail(depth + 1) }
    val code = listOf(obj["code"], error, obj["status"], obj["type"]).firstNotNullOfOrNull { field ->
        field?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeUnless { it.isEmpty() || it == "error" }
    }
    return when {
        message == null -> code
        code == null || code == message -> message
        else -> "$message ($code)"
    }
}

internal fun String.safeGenerationDetail(request: Request?): String? {
    var safe = this
    for (name in listOf("Authorization", "x-api-key", "x-goog-api-key", "X-Access-Token")) {
        val credential = request?.header(name)?.substringAfter(' ')?.takeIf(String::isNotBlank) ?: continue
        safe = safe.replace(credential, "[redacted]")
    }
    return NetworkLog.redactUrlForLog(NetworkLog.redactCredentialsForLog(safe)).replace(errorWhitespace, " ").trim()
        .takeUnless { it.isEmpty() || it.startsWith('<') }?.take(360)
}

internal fun Throwable.generationFailure(hasPartialReply: Boolean = false): AiGenerationFailure? {
    when (this) {
        is AiGenerationException -> return if (hasPartialReply && failure.reason == AiGenerationFailureReason.PROVIDER) {
            failure.copy(reason = AiGenerationFailureReason.INTERRUPTED, hint = R.string.ai_model_test_interrupted)
        } else failure
        is AiChatGptException -> return httpFailure ?: AiGenerationFailure(
            AiGenerationFailureReason.INVALID_RESPONSE, hint = messageRes,
        )
        is AiWorkBuddyException -> return httpFailure ?: AiGenerationFailure(
            if (status == null) AiGenerationFailureReason.INVALID_RESPONSE else AiGenerationFailureReason.HTTP,
            status, detail = providerCode?.let { "#$it" }, hint = messageRes,
        )
    }
    val reason = when {
        this is AiEndpointException -> AiGenerationFailureReason.INVALID_ENDPOINT
        this is InterruptedIOException -> AiGenerationFailureReason.TIMEOUT
        this is AiAssistantReplyEndException -> when (this.reason) {
            AiAssistantReplyEndReason.TRUNCATED -> AiGenerationFailureReason.TRUNCATED
            AiAssistantReplyEndReason.REFUSED -> AiGenerationFailureReason.REFUSED
            AiAssistantReplyEndReason.INTERRUPTED -> AiGenerationFailureReason.INTERRUPTED
        }
        this is AiChatIncompleteStreamException || hasPartialReply -> AiGenerationFailureReason.INTERRUPTED
        this is AiChatStreamResponseException -> AiGenerationFailureReason.PROVIDER
        this is IOException -> AiGenerationFailureReason.NETWORK
        else -> return null
    }
    if (this is AiChatStreamResponseException) {
        return AiGenerationFailure(reason, detail = message)
    }
    val hint = when {
        reason != AiGenerationFailureReason.NETWORK -> reason.hint
        this is UnknownHostException -> R.string.ai_generation_unknown_host
        this is SSLException -> R.string.ai_generation_tls_error
        else -> reason.hint
    }
    return AiGenerationFailure(reason, hint = hint)
}

internal fun Throwable.generationFailureMessage(context: Context): String =
    generationFailure()?.message(context) ?: localizedMessage?.takeIf(String::isNotBlank)
    ?: context.getString(R.string.ai_generation_request_failed)
