package io.legado.app.help.ai

import io.legado.app.R
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.ByteString.Companion.encodeUtf8
import java.util.UUID

internal fun AiProviderSetting.catalogFetchRequired(): Boolean =
    catalogRefreshRequired || (!catalogLoaded && models.none { it.manualModelEndpoint == null })

internal fun AiProviderSetting.apiKeyNeedsReentry(): Boolean =
    apiKey.isNotBlank() && apiKeyOrigin != null && apiKeyOrigin != baseOrigin()

internal fun AiProviderSetting.hasRequestCredentials(): Boolean {
    if (isWorkBuddyAccountProvider()) {
        return workBuddySessions.hasCredentials(workBuddyAccountId)
    }
    val sessions = accountSessions() ?: return apiKey.isNotBlank() && !apiKeyNeedsReentry()
    val account = sessions.account(chatGptAccountId) ?: return false
    return !account.needsReauthorization() && sessions.allowsPlan(account)
}

internal fun AiProviderSetting.modelProviderIssue(): Int? = when {
    !enabled -> R.string.ai_builtin_provider_disabled
    hasRequestCredentials() -> null
    usesAccountLogin() -> R.string.ai_builtin_account_required
    apiKeyNeedsReentry() -> R.string.ai_api_key_wrong_origin
    else -> R.string.ai_builtin_key_missing
}

internal fun AiProviderSetting.apiKeyForRequest(): String {
    if (apiKeyNeedsReentry()) throw AiEndpointException("Re-enter the API Key for the current Base URL")
    return apiKey
}

internal fun AiProviderSetting.withRequestConfiguration(
    previous: AiProviderSetting?,
    useExistingKeyHere: Boolean = false,
): AiProviderSetting {
    val switchedAgnesRoute = previous != null && baseUrl != previous.baseUrl &&
        agnesInternationalRoute() != null && previous.agnesInternationalRoute() != null
    val keyOrigin = when {
        apiKey.isBlank() -> null
        previous == null || apiKey != previous.apiKey || useExistingKeyHere -> baseOrigin().orEmpty()
        switchedAgnesRoute && !previous.apiKeyNeedsReentry() -> baseOrigin()
        else -> previous.apiKeyOrigin ?: previous.baseOrigin().orEmpty()
    }
    val sameSource = previous != null && hasSameCatalogSource(previous, equivalentRoute = switchedAgnesRoute)
    val keyChanged = previous != null && apiKey != previous.apiKey
    val changed = previous != null && (!sameSource || keyChanged)
    // Form edits can save intermediate key values. Only the key of the last verified catalog may restore it.
    val cachedKey = when {
        previous == null || !sameSource || usesAccountLogin() -> null
        previous.catalogRefreshRequired -> previous.pendingCatalogKeyFingerprint
        keyChanged && !previous.catalogFetchRequired() && previous.hasRequestCredentials() -> previous.catalogKeyFingerprint()
        else -> null
    }
    val restored = cachedKey != null && keyChanged && apiKey.isNotBlank() && cachedKey == catalogKeyFingerprint()
    val needsRefresh = (changed || catalogRefreshRequired) && !restored
    return copy(
        apiKeyOrigin = keyOrigin,
        catalogRevision = if (changed || switchedAgnesRoute || previous == null) UUID.randomUUID().toString()
            else previous.catalogRevision,
        catalogRefreshRequired = needsRefresh,
        pendingCatalogKeyFingerprint = cachedKey.takeIf { needsRefresh },
    ).reconcileManualModels()
}

internal fun AiProviderSetting.matchesCatalogRequest(requested: AiProviderSetting): Boolean =
    catalogRevision == requested.catalogRevision && apiKey == requested.apiKey && hasSameCatalogSource(requested)

private fun AiProviderSetting.catalogKeyFingerprint(): String =
    (modelConfigurationKey() + '\u0000' + apiKey).encodeUtf8().sha256().hex()

private fun AiProviderSetting.hasSameCatalogSource(
    other: AiProviderSetting, equivalentRoute: Boolean = false,
): Boolean =
    id == other.id && builtIn == other.builtIn && type == other.type &&
        chatGptAccountId == other.chatGptAccountId && workBuddyAccountId == other.workBuddyAccountId &&
        (baseUrl == other.baseUrl || equivalentRoute) && chatCompletionsPath == other.chatCompletionsPath &&
        useCustomModelsUrl == other.useCustomModelsUrl &&
        (!useCustomModelsUrl || modelsUrl == other.modelsUrl)

private fun AiProviderSetting.baseOrigin(): String? =
    baseUrl.trim().toHttpUrlOrNull()
        ?.takeUnless { it.hasUserInfo() || it.query != null || it.fragment != null }
        ?.newBuilder()?.encodedPath("/")?.build()?.toString()

internal fun HttpUrl.catalogSourceId(setting: AiProviderSetting? = null): String {
    val source = newBuilder().fragment(null)
    val route = setting?.agnesInternationalRoute()
    if (route != null && sameOriginAs(route.endpoint) && !hasUserInfo()) {
        source.host(AgnesInternationalApi.primary.endpoint.host)
    }
    return UUID.nameUUIDFromBytes(source.build().toString().toByteArray(Charsets.UTF_8)).toString()
}
