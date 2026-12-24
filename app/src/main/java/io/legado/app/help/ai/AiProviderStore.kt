package io.legado.app.help.ai

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.legado.app.constant.PreferKey
import io.legado.app.utils.GSON
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import splitties.init.appCtx
import java.util.UUID

object AiProviderStore {

    @Synchronized
    fun providers(): List<AiProviderSetting> {
        val saved = readSavedProviders()
        if (saved.isEmpty()) {
            // 只在首次初始化时启用全部内置提供商，之后尊重用户手动禁用的状态。
            val migrated = enableBuiltInAiProviders(migrateLegacyConfig(AiDefaultProviders.all()))
            saveProviders(migrated)
            return migrated
        }
        val merged = mergeWithDefaults(saved).map { provider ->
            if (provider.catalogRefreshRequired) provider else provider.copy(
                models = enrichUnspecifiedAiModels(
                    provider.models,
                    provider.modelConfigurationKey(),
                ),
            )
        }
        if (merged != saved) {
            saveProviders(merged)
        }
        return merged
    }

    fun enabledProviders(): List<AiProviderSetting> {
        return providers().filter { it.enabled }
    }

    fun provider(id: String): AiProviderSetting? {
        return providers().firstOrNull { it.id == id }
    }

    @Synchronized
    internal fun selectChatGptAccount(
        clientId: String,
        refresh: Boolean = false,
        onlyIfSelected: Boolean = false,
        providerId: String = AiDefaultProviders.CHATGPT_ID,
    ) {
        val providers = providers()
        val current = providers.firstOrNull { it.id == providerId && it.isOpenAiAccountProvider() } ?: return
        val sameAccount = current.chatGptAccountId == clientId
        if (sameAccount && !refresh || onlyIfSelected && !sameAccount) return
        val updated = if (sameAccount) current else current.copy(
            chatGptAccountId = clientId,
            model = "",
            models = emptyList(),
            availableModelIds = emptyList(),
            availableModelSelectionInitialized = false,
            catalogLoaded = false,
            unlistedModelEdits = null,
        )
        saveProviders(providers.map {
            if (it.id == current.id) updated.copy(
                catalogRevision = UUID.randomUUID().toString(),
                catalogRefreshRequired = true,
            ) else it
        })
    }

    @Synchronized
    internal fun selectWorkBuddyAccount(accountId: String?, refresh: Boolean = false) {
        val current = provider(AiDefaultProviders.WORK_BUDDY_ID) ?: return
        if (current.workBuddyAccountId == accountId) {
            if (refresh) {
                saveProvider(current.copy(catalogRevision = UUID.randomUUID().toString(), catalogRefreshRequired = true))
                io.legado.app.help.tasks.ScheduledTasks.refresh()
            }
            return
        }
        saveProvider(current.copy(
            workBuddyAccountId = accountId,
            model = "",
            models = emptyList(),
            availableModelIds = emptyList(),
            availableModelSelectionInitialized = false,
            catalogLoaded = false,
            unlistedModelEdits = null,
        ))
        io.legado.app.help.tasks.ScheduledTasks.refresh()
    }

    @Synchronized
    fun saveProvider(provider: AiProviderSetting, useExistingKeyHere: Boolean = false): AiProviderSetting {
        val providers = providers()
        val previous = providers.firstOrNull { it.id == provider.id }
        val updated = normalize(provider).withRequestConfiguration(previous, useExistingKeyHere)
        if (previous != null) {
            saveProviders(providers.map { if (it.id == updated.id) updated else it })
        } else {
            saveProviders(providers + updated)
        }
        return updated
    }

    @Synchronized
    internal fun addManualModel(
        providerId: String,
        modelId: String,
        type: AiModelType,
        expectedModelConfigurationKey: String? = null,
    ): AiManualModelAddResult {
        val id = modelId.trim()
        if (id.isEmpty()) return AiManualModelAddResult.UNAVAILABLE
        val current = provider(providerId) ?: return AiManualModelAddResult.UNAVAILABLE
        if (current.usesAccountLogin()) return AiManualModelAddResult.UNAVAILABLE
        val source = current.modelConfigurationKey()
        if (expectedModelConfigurationKey != null && expectedModelConfigurationKey != source) {
            return AiManualModelAddResult.UNAVAILABLE
        }
        if (current.models.any { model ->
                model.id == id && (model.manualModelEndpoint == source ||
                    (model.manualModelEndpoint == null && !current.catalogRefreshRequired))
            }
        ) return AiManualModelAddResult.DUPLICATE
        saveProvider(current.withManualModel(id, type))
        return AiManualModelAddResult.ADDED
    }

    @Synchronized
    internal fun removeManualModel(
        providerId: String,
        modelId: String,
        expectedModelConfigurationKey: String? = null,
    ): Boolean {
        val id = modelId.trim()
        if (id.isEmpty()) return false
        val current = provider(providerId) ?: return false
        val source = current.modelConfigurationKey()
        if (expectedModelConfigurationKey != null && expectedModelConfigurationKey != source) return false
        if (current.models.none { it.id == id && it.manualModelEndpoint == source }) return false

        val unlisted = current.unlistedModelEdits.orEmpty().filterNot { model ->
            model.id == id && (model.manualModelEndpoint == source || model.modelSettingsFor(source) != null)
        }
        saveProvider(current.copy(
            model = current.model.takeUnless { it == id }.orEmpty(),
            models = current.models.filterNot { it.id == id },
            availableModelIds = current.availableModelIds.filterNot { it == id },
            unlistedModelEdits = unlisted.takeIf { it.isNotEmpty() },
        ))
        return true
    }

    @Synchronized
    fun createCustomProvider(type: AiProviderType): AiProviderSetting {
        val provider = defaultCustomProvider(type).copy(id = nextCustomProviderId(type))
        saveProvider(provider)
        return provider
    }

    /**
     * 将提供商配置恢复为初始状态。保留 API Key、启用状态、模型列表和已选模型，
     * 避免为了修正 Base URL 而重新填写密钥或丢失模型选择。
     */
    @Synchronized
    fun resetProvider(id: String): AiProviderSetting? {
        val current = provider(id) ?: return null
        val defaults = if (current.builtIn) {
            AiDefaultProviders.all().firstOrNull { it.id == id }
        } else {
            defaultCustomProvider(current.type).copy(id = id)
        } ?: return null
        val autoName = !current.builtIn && current.name == aiProviderHost(current.baseUrl)
        val reset = defaults.copy(
            name = if (current.builtIn || autoName) defaults.name else current.name,
            apiKey = current.apiKey,
            chatGptAccountId = current.chatGptAccountId,
            enabled = current.enabled,
            model = current.model,
            models = current.models,
            availableModelIds = current.availableModelIds,
            availableModelSelectionInitialized = current.availableModelSelectionInitialized,
            catalogRefreshRequired = current.catalogRefreshRequired,
            catalogLoaded = current.catalogLoaded,
            unlistedModelEdits = current.unlistedModelEdits,
        )
        return saveProvider(reset)
    }

    @Synchronized
    fun deleteCustomProvider(id: String): Boolean {
        val providers = providers()
        val provider = providers.firstOrNull { it.id == id } ?: return false
        if (provider.builtIn) {
            return false
        }
        val wasActive = appCtx.getPrefString(PreferKey.aiActiveProviderId) == id
        val remaining = providers.filterNot { it.id == id }
        saveProviders(remaining)
        if (wasActive) {
            val nextActive = remaining.firstOrNull { it.enabled } ?: remaining.firstOrNull()
            if (nextActive != null) {
                setActiveProvider(nextActive.id)
            }
        }
        return true
    }

    @Synchronized
    internal fun saveInitialFetchedModels(
        requested: AiProviderSetting,
        models: List<AiModel>,
    ): AiProviderSetting? {
        val providers = providers()
        val current = providers.firstOrNull { it.id == requested.id } ?: return null
        val updated = initialFetchedModelsUpdate(requested, current, models) ?: return null
        if (updated != current) {
            saveProviders(providers.map { if (it.id == current.id) updated else it })
        }
        return updated
    }

    @Synchronized
    fun saveProviders(providers: List<AiProviderSetting>) {
        appCtx.putPrefString(
            PreferKey.aiProvidersJson,
            GSON.toJson(providers.map { normalize(it) })
        )
    }

    fun activeProviderId(): String {
        val current = appCtx.getPrefString(PreferKey.aiActiveProviderId)
        val providers = providers()
        return providers.firstOrNull { it.id == current }?.id
            ?: providers.firstOrNull { it.enabled }?.id
            ?: providers.first().id
    }

    fun setActiveProvider(id: String) {
        appCtx.putPrefString(PreferKey.aiActiveProviderId, id)
    }

    fun activeProvider(): AiProviderSetting {
        return provider(activeProviderId()) ?: providers().first()
    }

    private fun readSavedProviders(): List<AiProviderSetting> {
        val json = appCtx.getPrefString(PreferKey.aiProvidersJson).orEmpty()
        if (json.isBlank()) {
            return emptyList()
        }
        return runCatching {
            GSON.fromJson(json, JsonArray::class.java)
                ?.mapNotNull { parseProvider(it) }
                ?: emptyList()
        }.getOrDefault(emptyList())
            .mapNotNull { sanitize(it) }
            .filter { it.id.isNotBlank() && it.baseUrl.isNotBlank() }
    }

    private fun parseProvider(element: JsonElement): AiProviderSetting? {
        return runCatching {
            GSON.fromJson(element, AiProviderSetting::class.java)
        }.getOrNull()
    }

    private fun mergeWithDefaults(saved: List<AiProviderSetting>): List<AiProviderSetting> {
        val defaults = AiDefaultProviders.all()
        val defaultsById = defaults.associateBy { it.id }
        val savedIds = saved.map { it.id }.toSet()
        val mergedSaved = saved.map { savedProvider ->
            val default = defaultsById[savedProvider.id]
            if (default == null) {
                savedProvider
            } else {
                mergeProvider(default, savedProvider)
            }
        }
        val missingDefaults = defaults.filter { it.id !in savedIds }
        return mergedSaved + missingDefaults
    }

    private fun mergeProvider(
        default: AiProviderSetting,
        savedProvider: AiProviderSetting
    ): AiProviderSetting {
        if (default.usesAccountLogin()) return default.copy(
            enabled = savedProvider.enabled,
            chatGptAccountId = savedProvider.chatGptAccountId,
            workBuddyAccountId = savedProvider.workBuddyAccountId,
            catalogRevision = savedProvider.catalogRevision,
            catalogRefreshRequired = savedProvider.catalogRefreshRequired,
            catalogLoaded = savedProvider.catalogLoaded,
            model = savedProvider.model,
            models = savedProvider.models,
            availableModelIds = savedProvider.availableModelIds,
            availableModelSelectionInitialized = savedProvider.availableModelSelectionInitialized,
            unlistedModelEdits = savedProvider.unlistedModelEdits,
        )
        val baseUrl = savedProvider.baseUrl.ifBlank { default.baseUrl }
        val name = savedProvider.name.takeUnless {
            it.isBlank() || (default.id == AiDefaultProviders.OPENCODE_ID && it == "OpenCode")
        } ?: default.name
        return default.copy(
            enabled = savedProvider.enabled,
            name = name,
            apiKey = savedProvider.apiKey,
            apiKeyOrigin = savedProvider.apiKeyOrigin,
            pendingCatalogKeyFingerprint = savedProvider.pendingCatalogKeyFingerprint,
            catalogRevision = savedProvider.catalogRevision,
            catalogRefreshRequired = savedProvider.catalogRefreshRequired,
            catalogLoaded = savedProvider.catalogLoaded,
            unlistedModelEdits = savedProvider.unlistedModelEdits,
            baseUrl = baseUrl,
            model = savedProvider.model.ifBlank { default.model },
            models = normalizeModels(if (savedProvider.catalogLoaded) savedProvider.models
                else savedProvider.models.ifEmpty { default.models }),
            availableModelIds = normalizeModelIds(savedProvider.availableModelIds),
            availableModelSelectionInitialized =
                savedProvider.availableModelSelectionInitialized,
            timeoutSeconds = mergeTimeoutSeconds(default, savedProvider),
            chatCompletionsPath = savedProvider.chatCompletionsPath.ifBlank {
                default.chatCompletionsPath
            },
            useResponsesApi = savedProvider.useResponsesApi,
            responsesApiPath = default.responsesApiPath,
            modelsUrl = normalizeAiApiPath(
                baseUrl,
                savedProvider.modelsUrl.ifBlank { default.modelsUrl }
            ),
            useCustomModelsUrl = savedProvider.useCustomModelsUrl,
            balanceUrl = normalizeAiApiPath(
                baseUrl,
                savedProvider.balanceUrl.ifBlank { default.balanceUrl }
            ),
            balanceJsonPath = savedProvider.balanceJsonPath.ifBlank { default.balanceJsonPath },
            useCustomBalanceUrl = savedProvider.useCustomBalanceUrl,
            streamResponseEnabled = savedProvider.streamResponseEnabled
        )
    }

    private fun migrateLegacyConfig(defaults: List<AiProviderSetting>): List<AiProviderSetting> {
        val type = AiProviderType.from(appCtx.getPrefString(PreferKey.aiProviderType))
        val name = appCtx.getPrefString(PreferKey.aiProviderName).orEmpty()
        val targetId = when {
            name.equals("DeepSeek", ignoreCase = true) -> "deepseek"
            name.equals("Gemini", ignoreCase = true) || type == AiProviderType.GOOGLE -> "gemini"
            name.equals("Claude", ignoreCase = true) || type == AiProviderType.CLAUDE -> "claude"
            else -> "openai"
        }
        val apiKey = appCtx.getPrefString(PreferKey.aiApiKey).orEmpty()
        val baseUrl = appCtx.getPrefString(PreferKey.aiBaseUrl).orEmpty()
        val model = appCtx.getPrefString(PreferKey.aiModel).orEmpty()
        val timeoutSeconds = appCtx.getPrefInt(
            PreferKey.aiTimeoutSeconds,
            AI_PROVIDER_DEFAULT_TIMEOUT_SECONDS
        ).coerceIn(5, 600)
        val enabled = appCtx.getPrefBoolean(PreferKey.aiEnabled, true)
        return defaults.map { provider ->
            if (provider.id != targetId) {
                provider
            } else {
                provider.copy(
                    enabled = enabled,
                    apiKey = apiKey,
                    baseUrl = baseUrl.ifBlank { provider.baseUrl },
                    model = model.ifBlank { provider.model },
                    timeoutSeconds = timeoutSeconds,
                    chatCompletionsPath = appCtx.getPrefString(PreferKey.aiChatCompletionsPath)
                        .orEmpty()
                        .ifBlank { provider.chatCompletionsPath }
                )
            }
        }.also {
            appCtx.putPrefString(PreferKey.aiActiveProviderId, targetId)
        }
    }

    private fun normalize(provider: AiProviderSetting): AiProviderSetting {
        val isSubscription = provider.isOpenAiAccountProvider()
        return provider.copy(
            timeoutSeconds = provider.timeoutSeconds.coerceIn(5, 600),
            models = normalizeModels(provider.models, sort = !isSubscription),
            availableModelIds = normalizeModelIds(provider.availableModelIds),
            modelsUrl = normalizeAiApiPath(provider.baseUrl, provider.modelsUrl),
            balanceUrl = normalizeAiApiPath(provider.baseUrl, provider.balanceUrl)
        )
    }

    private fun mergeTimeoutSeconds(
        default: AiProviderSetting,
        savedProvider: AiProviderSetting
    ): Int {
        val savedTimeout = savedProvider.timeoutSeconds.coerceIn(5, 600)
        return if (
            default.builtIn &&
            savedProvider.builtIn &&
            savedTimeout == AI_PROVIDER_LEGACY_DEFAULT_TIMEOUT_SECONDS
        ) {
            default.timeoutSeconds.coerceIn(5, 600)
        } else {
            savedTimeout
        }
    }

    private fun sanitize(provider: AiProviderSetting): AiProviderSetting? {
        return runCatching {
            val id = nullableString(provider.id)
            val type = nullableType(provider.type)
            val name = nullableString(provider.name)
            val baseUrl = nullableString(provider.baseUrl)
            provider.copy(
                id = id,
                type = type,
                name = name.ifBlank { id },
                apiKey = nullableString(provider.apiKey),
                baseUrl = baseUrl,
                model = nullableString(provider.model),
                models = normalizeModels(nullableModels(provider.models), sort = id != AiDefaultProviders.CHATGPT_ID),
                availableModelIds = normalizeModelIds(provider.availableModelIds),
                availableModelSelectionInitialized =
                    provider.availableModelSelectionInitialized,
                timeoutSeconds = provider.timeoutSeconds.coerceIn(5, 600),
                chatCompletionsPath = nullableString(provider.chatCompletionsPath)
                    .ifBlank { "/chat/completions" },
                modelsUrl = normalizeAiApiPath(baseUrl, nullableString(provider.modelsUrl)),
                thinkingParam = nullableString(provider.thinkingParam),
                effortParam = nullableString(provider.effortParam),
                disableEffortValue = nullableString(provider.disableEffortValue),
                reasoningOutputField = nullableString(provider.reasoningOutputField),
                balanceUrl = normalizeAiApiPath(baseUrl, nullableString(provider.balanceUrl)),
                balanceJsonPath = nullableString(provider.balanceJsonPath),
                streamResponseEnabled = provider.streamResponseEnabled,
                supportsStreamUsage = provider.supportsStreamUsage
            )
        }.getOrNull()
    }

    private fun defaultCustomProvider(type: AiProviderType): AiProviderSetting {
        val baseUrl = when (type) {
            AiProviderType.CLAUDE -> "https://api.anthropic.com/v1"
            AiProviderType.GOOGLE -> "https://generativelanguage.googleapis.com/v1beta"
            AiProviderType.OPENAI -> "https://api.openai.com/v1"
        }
        return AiProviderSetting(
            id = "",
            type = type,
            builtIn = false,
            name = aiProviderHost(baseUrl),
            baseUrl = baseUrl,
            modelsUrl = "/models",
            enabled = true
        )
    }

    private fun nextCustomProviderId(type: AiProviderType): String {
        val prefix = when (type) {
            AiProviderType.CLAUDE -> "custom_anthropic"
            AiProviderType.GOOGLE -> "custom_google"
            AiProviderType.OPENAI -> "custom_openai"
        }
        return "${prefix}_${UUID.randomUUID()}"
    }

    private fun nullableString(value: String?): String {
        return value.orEmpty()
    }

    private fun nullableType(value: AiProviderType?): AiProviderType {
        return value ?: AiProviderType.OPENAI
    }

    private fun nullableModels(value: List<*>?): List<*> {
        return value ?: emptyList<Any>()
    }

    private fun normalizeModelIds(ids: List<String>?): List<String> {
        return ids.orEmpty().map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
    }

    private fun normalizeModels(models: List<*>, sort: Boolean = true): List<AiModel> {
        val normalized = models.mapNotNull { model ->
            when (model) {
                is AiModel -> model.normalizedModel()
                is Map<*, *> -> model.toAiModel()
                is JsonObject -> model.toAiModel()
                is String -> AiModelRegistry.enrich(AiModel(id = model))
                else -> null
            }
        }.filter { it.id.isNotBlank() }
            .map { it.withClearedCapabilitiesIfNeeded() }
            .distinctBy { it.id }
        return if (sort) normalized.sortedBy { it.id.lowercase() } else normalized
    }

    private fun AiModel.withClearedCapabilitiesIfNeeded(): AiModel {
        return if (AiModelRegistry.shouldClearDeclaredCapabilities(id)) {
            copy(
                inputModalities = emptyList(),
                outputModalities = emptyList(),
                abilities = emptyList()
            )
        } else {
            this
        }
    }

    private fun AiModel.normalizedModel(): AiModel? {
        val id = runCatching { id }.getOrNull().orEmpty().trim()
        if (id.isBlank()) {
            return null
        }
        return copy(
            id = id,
            name = runCatching { name }.getOrNull().orEmpty().ifBlank { id },
            displayName = runCatching { displayName }.getOrNull().orEmpty(),
            ownedBy = runCatching { ownedBy }.getOrNull().orEmpty(),
            type = runCatching { type }.getOrNull() ?: AiModelType.CHAT,
            inputModalities = runCatching { inputModalities }.getOrNull().orEmpty(),
            outputModalities = runCatching { outputModalities }.getOrNull().orEmpty(),
            abilities = runCatching { abilities }.getOrNull().orEmpty()
        )
    }

    private fun Map<*, *>.toAiModel(): AiModel {
        val id = stringValue("id")
        return AiModel(
            id = id,
            name = stringValue("name").ifBlank { id },
            displayName = stringValue("displayName"),
            ownedBy = stringValue("ownedBy").ifBlank { stringValue("owned_by") },
            type = aiModelTypeValue(),
            inputModalities = aiModelModalitiesValue("inputModalities", "d"),
            outputModalities = aiModelModalitiesValue("outputModalities", "e"),
            abilities = aiModelAbilitiesValue()
        )
    }

    private fun JsonObject.toAiModel(): AiModel {
        val id = stringValue("id")
        return AiModel(
            id = id,
            name = stringValue("name").ifBlank { id },
            displayName = stringValue("displayName"),
            ownedBy = stringValue("ownedBy").ifBlank { stringValue("owned_by") },
            type = aiModelTypeValue(),
            inputModalities = aiModelModalitiesValue("inputModalities", "d"),
            outputModalities = aiModelModalitiesValue("outputModalities", "e"),
            abilities = aiModelAbilitiesValue()
        )
    }

    private fun Map<*, *>.stringValue(key: String): String {
        return this[key]?.toString().orEmpty()
    }

    private fun JsonObject.stringValue(key: String): String {
        return get(key)?.takeIf { !it.isJsonNull }?.asString.orEmpty()
    }

    private fun Map<*, *>.aiModelTypeValue(): AiModelType {
        return parseAiModelType(stringValue("type").ifBlank { stringValue("modelType") })
    }

    private fun JsonObject.aiModelTypeValue(): AiModelType {
        return parseAiModelType(stringValue("type").ifBlank { stringValue("modelType") })
    }

    private fun Map<*, *>.aiModelModalitiesValue(
        stableKey: String,
        obfuscatedKey: String
    ): List<AiModelModality> {
        return parseAiModelModalities(this[stableKey] ?: this[obfuscatedKey])
    }

    private fun JsonObject.aiModelModalitiesValue(
        stableKey: String,
        obfuscatedKey: String
    ): List<AiModelModality> {
        return parseAiModelModalities(get(stableKey) ?: get(obfuscatedKey))
    }

    private fun Map<*, *>.aiModelAbilitiesValue(): List<AiModelAbility> {
        return parseAiModelAbilities(this["abilities"] ?: this["f"])
    }

    private fun JsonObject.aiModelAbilitiesValue(): List<AiModelAbility> {
        return parseAiModelAbilities(get("abilities") ?: get("f"))
    }

    private fun parseAiModelType(value: String): AiModelType {
        return when (value.lowercase()) {
            "image" -> AiModelType.IMAGE
            "embedding" -> AiModelType.EMBEDDING
            "video" -> AiModelType.VIDEO
            "asr", "speech_to_text", "stt" -> AiModelType.ASR
            "tts", "text_to_speech", "voice" -> AiModelType.TTS
            "ocr" -> AiModelType.OCR
            "other" -> AiModelType.OTHER
            else -> AiModelType.CHAT
        }
    }

    private fun parseAiModelModalities(value: Any?): List<AiModelModality> {
        val values = modelValueList(value)
        return buildList {
            if (values.any { it.equals("text", ignoreCase = true) }) {
                add(AiModelModality.TEXT)
            }
            if (values.any { it.equals("image", ignoreCase = true) }) {
                add(AiModelModality.IMAGE)
            }
            if (values.any { it.equals("audio", ignoreCase = true) }) {
                add(AiModelModality.AUDIO)
            }
            if (values.any { it.equals("video", ignoreCase = true) }) {
                add(AiModelModality.VIDEO)
            }
            if (values.any { it.equals("file", ignoreCase = true) }) {
                add(AiModelModality.FILE)
            }
        }
    }

    private fun parseAiModelAbilities(value: Any?): List<AiModelAbility> {
        val values = modelValueList(value)
        return buildList {
            if (values.any { it.equals("asr", ignoreCase = true) }) {
                add(AiModelAbility.ASR)
            }
            if (values.any { it.equals("tts", ignoreCase = true) }) {
                add(AiModelAbility.TTS)
            }
            if (values.any { it.equals("tool", ignoreCase = true) }) {
                add(AiModelAbility.TOOL)
            }
            if (values.any { it.equals("reasoning", ignoreCase = true) }) {
                add(AiModelAbility.REASONING)
            }
        }
    }

    private fun modelValueList(value: Any?): List<String> {
        return when (value) {
            is JsonArray -> value.mapNotNull { element ->
                element.takeIf { !it.isJsonNull }?.asString
            }
            is Iterable<*> -> value.mapNotNull { it?.toString() }
            is Array<*> -> value.mapNotNull { it?.toString() }
            is String -> value.split(',', '|').map { it.trim() }.filter { it.isNotBlank() }
            else -> emptyList()
        }
    }

}

internal fun enableBuiltInAiProviders(providers: List<AiProviderSetting>): List<AiProviderSetting> {
    val builtInIds = AiDefaultProviders.all().map { it.id }.toSet()
    return providers.map { provider ->
        if (provider.builtIn && provider.id in builtInIds) {
            provider.copy(enabled = true)
        } else {
            provider
        }
    }
}

internal fun enrichUnspecifiedAiModels(
    models: List<AiModel>,
    modelConfiguration: String? = null,
): List<AiModel> {
    return models.map { model ->
        if (model.manualModelEndpoint != null) return@map model
        val hasNoCapabilities = model.inputModalities.isEmpty() &&
            model.outputModalities.isEmpty() && model.abilities.isEmpty()
        val possibleWrongType = model.type == AiModelType.CHAT &&
            (model.id.contains("asr", ignoreCase = true) ||
                model.id.contains("seedance", ignoreCase = true) ||
                AiModelRegistry.isOpenAiEmbedding(model.id))
        val hasWrongType = possibleWrongType &&
            AiModelRegistry.capabilities(model.id).type?.let { it != AiModelType.CHAT } == true
        val hasWrongOcrType = model.type != AiModelType.OCR && AiModelRegistry.isOcrModel(model.id)
        val nonChatWithChatAbilities = model.type != AiModelType.CHAT &&
            (AiModelAbility.TOOL in model.abilities || AiModelAbility.REASONING in model.abilities) &&
            AiModelRegistry.capabilities(model.id).type?.let { it != AiModelType.CHAT } == true
        if (hasNoCapabilities || hasWrongType || hasWrongOcrType || nonChatWithChatAbilities) {
            val detected = AiModelRegistry.enrich(model)
                .withCatalogCapabilities(model.modelInfo?.takeIf { it.endpoint == modelConfiguration })
            val settings = model.modelSettingsFor(modelConfiguration)
            if (settings == null) detected else detected.withCapabilityOverrides(model, settings)
        } else {
            model
        }
    }
}
