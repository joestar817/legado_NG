package io.legado.app.ui.book.character

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.help.ai.AiBuiltinFeature
import io.legado.app.help.ai.AiChatClient
import io.legado.app.help.ai.AiModel
import io.legado.app.help.ai.AiModelInfo
import io.legado.app.help.ai.AiModelModality
import io.legado.app.help.ai.AiModelSelection
import io.legado.app.help.ai.AiModelValue
import io.legado.app.help.ai.AiProviderSetting
import io.legado.app.help.ai.AiProviderStore
import io.legado.app.help.ai.AiProviderType
import io.legado.app.help.ai.AiTextModel
import io.legado.app.help.ai.AiTextParams
import io.legado.app.help.ai.generateCharacterCardPortrait
import io.legado.app.help.ai.modelConfigurationKey
import io.legado.app.help.ai.saveBuiltinTextModel
import io.legado.app.help.ai.withFetchedModels
import io.legado.app.help.book.BookHelp
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.page.entities.TextChapter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CharacterPortraitReasoningIntegrationTest {
    @Test
    fun bothPortraitEntrypointsUseTheModelSwitchIndependentlyOfTheMainCardEffort() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>().also { it.injectAsAppCtx() }
        val book = Book(bookUrl = "fixture:portrait", name = "测试书", author = "作者")
        val chapter = BookChapter(bookUrl = book.bookUrl, url = "fixture:chapter", title = "初见", index = 0)
        val text = "阿雪穿着白衣。"
        val requests = LinkedBlockingQueue<JsonObject>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requests.add(JsonParser.parseString(exchange.requestBody.bufferedReader().use { it.readText() }).asJsonObject)
            val reply = """{"choices":[{"message":{"role":"assistant",
                "content":"{\"description\":\"白衣\",\"quotes\":[\"阿雪穿着白衣。\"]}"},"finish_reason":"stop"}]}""".encodeToByteArray()
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, reply.size.toLong())
            exchange.responseBody.use { it.write(reply) }
        }
        server.start()
        try {
            appDb.bookDao.insert(book)
            appDb.bookChapterDao.insert(chapter)
            BookHelp.saveText(book, chapter, text)
            ReadBook.book = book
            ReadBook.curTextChapter = TextChapter(chapter, 0, chapter.title, 1, false, listOf(text), false, false, null)
            val base = AiProviderSetting(id = "fixture", name = "Fixture", type = AiProviderType.OPENAI,
                builtIn = false, baseUrl = "http://127.0.0.1:${server.address.port}", apiKey = "fixture")
            fun select(canDisable: Boolean): AiTextModel {
                val efforts = if (canDisable) listOf("none", "high") else listOf("high")
                val model = AiModel("reader-model", inputModalities = listOf(AiModelModality.TEXT),
                    outputModalities = listOf(AiModelModality.TEXT), modelInfo = AiModelInfo(
                        endpoint = base.modelConfigurationKey(), toolCalling = AiModelValue(true), reasoning = AiModelValue(true),
                        effortLevels = AiModelValue(efforts), canDisableThinking = AiModelValue(canDisable),
                    ))
                val provider = base.withFetchedModels(listOf(model))
                AiProviderStore.saveProviders(listOf(provider))
                return saveBuiltinTextModel(AiBuiltinFeature.CHARACTER_CARD, AiModelSelection(provider.id, model.id)).requireModel()
            }
            val extract = CharacterPortraitChapter(BookCharacterProfile.workKey(book.name, book.author), book.bookUrl, 0)
                .extractor("阿雪", emptyList())
            val entry = JsonObject().apply {
                addProperty("book_url", book.bookUrl)
                addProperty("current_chapter_index", 0)
            }
            suspend fun prefill(target: AiTextModel) =
                generateCharacterCardPortrait(AiChatClient(), target, entry, "阿雪", emptyList())

            val model = select(canDisable = true)
            AiBuiltinFeature.CHARACTER_CARD.reasoningChoice = "high"
            assertEquals("白衣", extract(null).description)
            assertEquals("白衣", prefill(model)?.description)
            assertEquals(listOf("none", "none"), requests.map { it.get("reasoning_effort")?.asString })
            val main = model.withReasoning(AiBuiltinFeature.CHARACTER_CARD.reasoningChoice, AiTextParams())
            assertEquals("high", main.reasoningEffort)

            val mandatory = select(canDisable = false)
            val failure = runCatching { extract(null) }.exceptionOrNull()
            assertEquals(context.getString(R.string.album_extract_reasoning_required), failure?.message)
            assertNull(prefill(mandatory))
            assertEquals(2, requests.size)
        } finally {
            ReadBook.curTextChapter = null
            ReadBook.book = null
            server.stop(0)
        }
    }
}
