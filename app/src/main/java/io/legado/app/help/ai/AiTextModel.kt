package io.legado.app.help.ai

/** A selected text model and the provider through which this request will reach it. */
internal data class AiTextModel(val provider: AiProviderSetting, val model: AiModel) {
    val selection: AiModelSelection get() = AiModelSelection(provider.id, model.id)

    fun outputBudget(standard: Int, withReasoning: Int = standard): Int {
        // WorkBuddy uses the larger allowance even when its catalog omits reasoning support.
        val reserveForReasoning = provider.isWorkBuddyAccountProvider() || AiModelAbility.REASONING in model.safeAbilities()
        val requested = if (reserveForReasoning) withReasoning else standard
        return provider.resolveTextOutputTokens(model, requested) ?: requested
    }

    fun withReasoning(choice: String, params: AiTextParams): AiTextParams =
        provider.modelReasoning(model).resolveChoice(choice).applyTo(params)

    /** A task requiring off must not silently fall back to the provider default. */
    fun withoutReasoning(params: AiTextParams): AiTextParams? {
        if (provider.isWorkBuddyAccountProvider() &&
            workBuddyModelPreset(model.id)?.reasoningProtocol == AiReasoningProtocol.THINKING
        ) {
            // The account catalog may omit the switch even when the WorkBuddy gateway accepts it.
            return params.copy(
                enableThinking = false,
                disableThinking = true,
                reasoningEffort = null,
                assistantReasoningProtocol = AiReasoningProtocol.THINKING,
                assistantReasoningMaxTokens = null,
            )
        }
        val capability = provider.modelReasoning(model, useReasoningOverride = false)
        val choice = when {
            capability.nonReasoningModel -> DEFAULT_REASONING_CHOICE
            capability.canDisable -> DISABLE_REASONING_CHOICE
            else -> return null
        }
        return capability.resolveChoice(choice).applyTo(params)
    }
}

internal class AiReasoningNotDisabledException : IllegalStateException("Model reasoning could not be disabled")

/** Some providers accept an off switch but still return reasoning, including on interrupted streams. */
internal suspend fun AiTextModel.generateWithoutReasoning(
    client: AiChatClient,
    messages: List<AiMessage>,
    params: AiTextParams,
): AiTextResult {
    val request = withoutReasoning(params) ?: throw AiReasoningNotDisabledException()
    fun checkReasoning(reasoning: String?) {
        if (!reasoning.isNullOrBlank()) throw AiReasoningNotDisabledException()
    }
    return try {
        client.generateText(provider, model, messages, request) { checkReasoning(it.reasoning) }
            .also { checkReasoning(it.reasoning) }
    } catch (end: AiAssistantReplyEndException) {
        checkReasoning(end.partialReasoning)
        throw end
    }
}
