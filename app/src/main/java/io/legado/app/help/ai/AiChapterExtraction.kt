package io.legado.app.help.ai

internal data class ChapterExtractionLimits(val window: Int, val initial: Int, val retry: Int)

internal fun AiTextModel.chapterExtractionLimits(): ChapterExtractionLimits {
    val window = capAssistantContextWindow(AiConfig.assistantContextWindowTokens, provider.assistantContextWindowLimit(model))
    val requested = minOf(8192, (window / 2).coerceAtLeast(1))
    val retry = outputBudget(requested)
    return ChapterExtractionLimits(window, minOf(retry, outputBudget(standard = 1600, withReasoning = 4096)), retry)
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
