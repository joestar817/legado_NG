package io.legado.app.help.ai

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.ui.book.info.BookAiAssistantLauncher
import io.legado.app.ui.config.builtinDefaultModelSummary
import io.legado.app.ui.config.builtinFeatureModelSummary
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AiBuiltinTextEligibilityTest {
    @Test
    fun compactStoryboardUsesTheSameReasoningOffRequirementForListAndSavedSelection() {
        ApplicationProvider.getApplicationContext<Application>().injectAsAppCtx()
        val canTurnOff = AiModel("gpt-5.4")
        val cannotTurnOff = AiModel("gpt-6.2-sol")
        val provider = AiDefaultProviders.all().single { it.id == "openai" }
            .copy(apiKey = "fixture")
            .withFetchedModels(listOf(canTurnOff, cannotTurnOff))
        val readAloud = AiBuiltinFeature.READ_ALOUD
        assertEquals(listOf(canTurnOff.id), provider.builtinTextCandidates(readAloud, requireReasoningOff = true).map { it.id })
        val selection = AiModelSelection(provider.id, cannotTurnOff.id)
        assertEquals(
            AiTextModelResolution.Unavailable(R.string.ai_read_aloud_requires_reasoning_off),
            resolveBuiltinTextModel(readAloud, selection, listOf(provider), requireReasoningOff = true),
        )
        assertEquals(
            selection,
            resolveBuiltinTextModel(readAloud, selection, listOf(provider), requireReasoningOff = false).requireModel().selection,
        )
    }

    @Test
    fun missingAndRestoredKeyInChapterPurificationAndCharacterCards() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>().also { it.injectAsAppCtx() }
        val requests = LinkedBlockingQueue<Triple<String, String?, Boolean>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            val body = JsonParser.parseString(exchange.requestBody.bufferedReader().use { it.readText() }).asJsonObject
            val id = body.get("model").asString
            requests.add(Triple(id, exchange.requestHeaders.getFirst("Authorization"), (body.getAsJsonArray("tools")?.size() ?: 0) > 0))
            val content = if (id == "manual-text" && body.isPurifyReviewRequest()) {
                """{"additional":[]}"""
            } else if (id == "manual-text") {
                """{"rules":[{"type":"ad","id":2,"old":"本书由某小说群整理，请下载后删除。","new":""}]}"""
            } else {
                "| 姓名 | 人物介绍 |\n| --- | --- |\n| 阿雪 | 阿雪住在山脚。 |"
            }
            val message = JsonObject().apply { addProperty("role", "assistant"); addProperty("content", content) }
            val choice = JsonObject().apply { add("message", message); addProperty("finish_reason", "stop") }
            val response = JsonObject().apply {
                addProperty("model", id)
                add("choices", JsonArray().apply { add(choice) })
            }.toString().toByteArray()
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            verifyBuiltinTextRecovery(context, "http://127.0.0.1:${server.address.port}/v1")
            val chapter = Triple("manual-text", "Bearer fixture-key", false)
            val card = Triple("catalog-tools", "Bearer fixture-key", true)
            // 每次检查都包含章节初审、复核和角色卡生成。
            assertEquals(listOf(chapter, chapter, card, chapter, chapter, card), requests.toList())
        } finally {
            server.stop(0)
        }
    }
}

internal suspend fun verifyBuiltinTextRecovery(context: Context, endpoint: String) {
    val provider = AiProviderSetting(
        id = "builtin-text-fixture", name = "Fixture", type = AiProviderType.OPENAI,
        builtIn = false, apiKey = "fixture-key", baseUrl = endpoint,
    )
    val toolModel = AiModel("catalog-tools", displayName = "Card model", modelInfo = AiModelInfo(
        provider.modelConfigurationKey(), inputModalities = AiModelValue(listOf("text")),
        outputModalities = AiModelValue(listOf("text")), toolCalling = AiModelValue(true),
    ))
    val saved = AiProviderStore.saveProvider(provider.withFetchedModels(listOf(toolModel)).withManualModel("manual-text", AiModelType.CHAT))
    val plain = AiModelSelection(saved.id, "manual-text")
    val tools = AiModelSelection(saved.id, toolModel.id)
    val purify = AiBuiltinFeature.PURIFY
    val character = AiBuiltinFeature.CHARACTER_CARD
    check(saved.builtinTextCandidates(purify).map { it.id }.toSet() == setOf(plain.modelId, tools.modelId))
    check(saved.builtinTextCandidates(character).map { it.id } == listOf(tools.modelId))
    check(saved.builtinTextCandidates(null).map { it.id } == listOf(tools.modelId))
    check(saveBuiltinTextModel(null, tools) is AiTextModelResolution.Available)
    check(saveBuiltinTextModel(purify, plain) is AiTextModelResolution.Available)
    check(saveBuiltinTextModel(character, null) is AiTextModelResolution.Available)
    val needsTools = AiTextModelResolution.Unavailable(R.string.ai_builtin_tools_required)
    check(saveBuiltinTextModel(null, plain) == needsTools && aiBuiltinModels.defaultSelection() == tools)
    check(saveBuiltinTextModel(character, plain) == needsTools && aiBuiltinModels.overrideSelection(character) == null)

    AiConfig.internalMcpEnabled = true
    AiConfig.purifyChapterRetryCount = 0
    val chapter = listOf("第一章", "本书由某小说群整理，请下载后删除。")
    val entry = BookAiAssistantLauncher.characterCardSelection(Book(bookUrl = "fixture:book", name = "测试书"), "阿雪", 0, "第一章")
    val cardSession = AiCharacterCardSession(entry, tools, "auto")
    suspend fun generateChapter() = AiPurifyHelper.generateRuleCandidates(chapter, "第一章")
    suspend fun verifyGeneration() {
        check(generateChapter().rules.single().old == chapter.last())
        check(cardSession.generate {}.form?.name == "阿雪")
    }
    fun setKey(key: String) {
        val current = requireNotNull(AiProviderStore.provider(provider.id))
        AiProviderStore.saveProvider(current.copy(apiKey = key))
    }
    verifyGeneration()
    setKey("")
    val providers = AiProviderStore.providers()
    val missing = context.getString(R.string.ai_builtin_key_missing)
    val reason = AiTextModelResolution.Unavailable(R.string.ai_builtin_key_missing)
    val locked = providers.single { it.id == provider.id }
    check(locked.builtinTextCandidates(purify).isEmpty() && locked.builtinTextCandidates(character).isEmpty())
    check(locked.modelProviderIssue() == R.string.ai_builtin_key_missing)
    check(saveBuiltinTextModel(purify, tools) == reason && saveBuiltinTextModel(character, tools) == reason)
    check(aiBuiltinModels.selection(purify) == plain && aiBuiltinModels.selection(character) == tools)
    check(context.builtinFeatureModelSummary(purify, providers).let { plain.modelId in it && missing in it })
    check(context.builtinFeatureModelSummary(character, providers).let { "Card model" in it && missing in it })
    check(context.builtinDefaultModelSummary(providers).startsWith(missing))
    check(runCatching { generateChapter() }.exceptionOrNull()?.message == missing)
    check(runCatching { cardSession.generate {} }.exceptionOrNull()?.message == missing)

    setKey("fixture") // partial input while the provider form autosaves
    check(character.selectedTextModel() == AiTextModelResolution.Unavailable(R.string.ai_model_catalog_refresh_required))
    setKey("fixture-key")
    check(aiBuiltinModels.overrideSelection(purify) == plain && aiBuiltinModels.overrideSelection(character) == null)
    check(aiBuiltinModels.defaultSelection() == tools)
    check(missing !in context.builtinFeatureModelSummary(purify, AiProviderStore.providers()))
    check(context.builtinFeatureModelSummary(character, AiProviderStore.providers()) == context.getString(R.string.ai_builtin_follow_default))
    verifyGeneration()
}
