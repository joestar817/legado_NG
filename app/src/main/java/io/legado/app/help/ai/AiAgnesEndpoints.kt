package io.legado.app.help.ai

import androidx.annotation.StringRes
import io.legado.app.R
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class AiProviderBaseUrlOption(@StringRes val labelRes: Int, val baseUrl: String) {
    internal val endpoint = baseUrl.toHttpUrl()
}

internal object AgnesInternationalApi {
    val primary = AiProviderBaseUrlOption(R.string.ai_api_route_international_primary, "https://apihub.agnes-ai.com/v1")
    val backup = AiProviderBaseUrlOption(R.string.ai_api_route_international_backup, "https://apihub.agnes-ai.cn/v1")
    val routes = listOf(primary, backup)
}

internal fun List<AiProviderBaseUrlOption>.optionForBaseUrl(baseUrl: String): AiProviderBaseUrlOption? {
    if (isEmpty()) return null
    val url = baseUrl.trim().removeSuffix("/").toHttpUrlOrNull() ?: return null
    return firstOrNull { it.endpoint == url }
}

internal fun AiProviderSetting.baseUrlOptions(): List<AiProviderBaseUrlOption> =
    if (builtIn && id == AiDefaultProviders.AGNES_ID && type == AiProviderType.OPENAI) AgnesInternationalApi.routes
    else emptyList()

internal fun AiProviderSetting.agnesInternationalRoute(): AiProviderBaseUrlOption? =
    if (id == AiDefaultProviders.AGNES_ID) baseUrlOptions().optionForBaseUrl(baseUrl) else null
