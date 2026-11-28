package io.legado.app.help.ai

internal data class ChapterExtractionLimits(val window: Int, val initial: Int, val retry: Int)

internal fun AiCharacterCardModel.chapterExtractionLimits(): ChapterExtractionLimits {
    val window = capAssistantContextWindow(AiConfig.assistantContextWindowTokens, provider.assistantContextWindowLimit(model))
    val requested = minOf(8192, (window / 2).coerceAtLeast(1))
    val retry = provider.resolveTextOutputTokens(model, requested) ?: requested
    val reasoning = provider.isWorkBuddyAccountProvider() || AiModelAbility.REASONING in model.safeAbilities()
    return ChapterExtractionLimits(window, minOf(retry, if (reasoning) 4096 else 1600), retry)
}

internal suspend fun requestChapterExtractionText(
    initialBudget: Int,
    retryBudget: Int,
    request: suspend (Int) -> AiTextResult,
): AiTextResult {
    suspend fun complete(budget: Int): AiTextResult {
        val result = request(budget)
        assistantReplyEndReason(result.finishReason, streamEnded = true, refused = false)?.let {
            throw AiAssistantReplyEndException(it)
        }
        return result
    }
    return try {
        complete(initialBudget)
    } catch (error: AiAssistantReplyEndException) {
        if (error.reason != AiAssistantReplyEndReason.TRUNCATED || retryBudget <= initialBudget) throw error
        complete(retryBudget)
    }
}
