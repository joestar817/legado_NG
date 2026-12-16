package io.legado.app.help.ai

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.legado.app.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AiModelGenerationTest {
    @Before
    fun setUpAppContext() {
        ApplicationProvider.getApplicationContext<Application>().injectAsAppCtx()
    }

    @Test
    fun aTestCanUseEitherProtocolWithoutChangingTheProviderDefault() = runBlocking {
        val requests = LinkedBlockingQueue<Pair<String, JsonObject>>()
        withServer({ exchange ->
            val path = exchange.requestURI.path
            requests.add(path to exchange.readJson())
            if (path == "/v1/custom-generation") {
                val completion = """{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"OK"}]}]}"""
                exchange.respond(
                    "data: {\"type\":\"response.completed\",\"response\":$completion}\n\n",
                    contentType = "text/event-stream",
                )
            } else {
                exchange.respond(
                    """{"choices":[{"message":{"role":"assistant","content":"OK"},"finish_reason":"stop"}]}""",
                )
            }
        }) { source ->
            val provider = source.copy(builtIn = false, responsesApiPath = "/custom-generation")
            val model = AiModel("selected-model")
            val client = AiChatClient()
            assertEquals(
                AiModelGenerationTestResult.Success("OK"),
                client.testModelGeneration(provider, model, true, AiModelGenerationTestProtocol.RESPONSES),
            )
            assertEquals(
                AiModelGenerationTestResult.Success("OK"),
                client.testModelGeneration(provider, model, false),
            )
            val (responsesPath, responses) = requests.remove()
            assertEquals("/v1/custom-generation", responsesPath)
            assertTrue(responses.has("input"))
            assertFalse(responses.has("messages"))
            assertTrue(responses.get("stream").asBoolean)
            val (chatPath, chat) = requests.remove()
            assertEquals("/v1/chat/completions", chatPath)
            assertTrue(chat.has("messages"))
            assertFalse(chat.has("input"))
            assertFalse(chat.get("stream").asBoolean)
            assertTrue(requests.isEmpty())
        }
    }

    @Test
    fun presetsResolveTheirOwnResponsesEndpointAndKeepTheirCatalog() {
        val presets = AiDefaultProviders.all().associateBy(AiProviderSetting::id)
        val paths = mapOf(
            "deepseek" to "https://api.deepseek.com/responses",
            "openai" to "https://api.openai.com/v1/responses",
            "opencode" to "https://opencode.ai/inference/go/openai/v1/responses",
            "zhipu" to "https://open.bigmodel.cn/api/v1/responses",
        )
        paths.forEach { (id, expectedUrl) ->
            val provider = presets.getValue(id)
            val enabled = provider.copy(useResponsesApi = true)
            assertEquals(AiModelGenerationTestProtocol.CHAT_COMPLETIONS, provider.modelGenerationTestProtocol())
            assertEquals(AiModelGenerationTestProtocol.RESPONSES, enabled.modelGenerationTestProtocol())
            assertEquals(provider.chatCompletionsPath, enabled.chatCompletionsPath)
            assertEquals(provider.modelConfigurationKey(), enabled.modelConfigurationKey())
            val responsePath = requireNotNull(enabled.generationApiPath(AiModelGenerationTestProtocol.RESPONSES))
            assertEquals(expectedUrl, buildAiApiEndpoint(enabled.baseUrl, responsePath))
        }
        val changedHost = presets.getValue("deepseek").copy(baseUrl = "https://custom.example")
        assertEquals(listOf(AiModelGenerationTestProtocol.CHAT_COMPLETIONS), changedHost.modelGenerationTestProtocols())
    }

    @Test
    fun previouslyConfiguredResponsesAddressCanSwitchBackToChatCompletions() {
        val custom = AiProviderSetting(
            id = "custom",
            type = AiProviderType.OPENAI,
            builtIn = false,
            name = "Custom",
            baseUrl = "https://custom.example/v1",
            chatCompletionsPath = "/previous/responses",
        )
        assertEquals(AiModelGenerationTestProtocol.RESPONSES, custom.modelGenerationTestProtocol())
        val switched = custom.copy(useResponsesApi = false)
        assertEquals(AiModelGenerationTestProtocol.CHAT_COMPLETIONS, switched.modelGenerationTestProtocol())
        assertEquals("/chat/completions", switched.generationApiPath(AiModelGenerationTestProtocol.CHAT_COMPLETIONS))
        assertEquals(custom.chatCompletionsPath, switched.generationApiPath(AiModelGenerationTestProtocol.RESPONSES))
        assertEquals(custom.modelConfigurationKey(), switched.modelConfigurationKey())
    }

    @Test
    fun selectedModeModelAndProviderTimeoutAreUsedForEachRequest() = runBlocking {
        val requests = LinkedBlockingQueue<JsonObject>()
        val readTimeouts = LinkedBlockingQueue<Int>()
        withServer({ exchange ->
            val request = exchange.readJson()
            requests.add(request)
            if (request.get("stream").asBoolean) {
                exchange.respond(
                    listOf(
                        """data: {"choices":[{"delta":{"role":"assistant","content":"好的"},"finish_reason":null}]}""",
                        """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""",
                        "data: [DONE]",
                        "",
                    ).joinToString("\n\n"),
                    contentType = "text/event-stream",
                )
            } else {
                exchange.respond(
                    """{"choices":[{"message":{"role":"assistant","content":"OK。"},"finish_reason":"stop"}]}""",
                )
            }
        }) { setting ->
            val client = AiChatClient { seconds ->
                aiHttpClient(seconds).newBuilder().addInterceptor { chain ->
                    readTimeouts.add(chain.readTimeoutMillis())
                    chain.proceed(chain.request())
                }.build()
            }
            val model = AiModel("selected-model")
            val slowProvider = setting.copy(timeoutSeconds = 45)
            assertEquals(AiModelGenerationTestResult.Success("好的"), client.testModelGeneration(slowProvider, model, true))
            assertEquals(AiModelGenerationTestResult.Success("OK。"), client.testModelGeneration(setting, model, false))
            assertEquals(listOf(45_000, 5_000), readTimeouts.toList())
            assertEquals(listOf(true, false), requests.map { it.get("stream").asBoolean })
            requests.forEach { request ->
                assertEquals(model.id, request.stringOrNull("model"))
                val messages = request.getAsJsonArray("messages")
                assertEquals(1, messages.size())
                assertEquals("user", messages[0].asJsonObject.stringOrNull("role"))
                assertEquals("请只回复 OK。", messages[0].asJsonObject.stringOrNull("content"))
                for (field in listOf("tools", "thinking", "reasoning_effort", "temperature", "max_tokens")) {
                    assertFalse(request.has(field))
                }
            }
            assertFalse(setting.streamResponseEnabled)
        }
    }

    @Test
    fun subscriptionGenerationKeepsProviderTimeoutsAndConnectionRestrictions() {
        for (seconds in listOf(5, 45)) {
            val client = chatGptHttpClient(aiHttpClient(seconds))
            assertEquals(seconds * 1_000, client.callTimeoutMillis)
            assertEquals(seconds * 1_000, client.readTimeoutMillis)
            assertFalse(client.followRedirects)
            assertFalse(client.followSslRedirects)
            assertFalse(client.retryOnConnectionFailure)
        }
    }

    @Test
    fun interruptedStreamRetainsOnlyVisibleReply() = runBlocking {
        withServer({ exchange ->
            exchange.readJson()
            exchange.respond(
                """data: {"choices":[{"delta":{"content":"O","reasoning_content":"private"},"finish_reason":null}]}""",
                contentType = "text/event-stream",
            )
        }) { setting ->
            assertEquals(
                AiModelGenerationTestResult.Failure(AiGenerationFailureReason.INTERRUPTED, "O"),
                AiChatClient().testModelGeneration(setting, AiModel("selected"), true),
            )
        }
    }

    @Test
    fun completedStreamDoesNotWaitForDoneOrSocketClose() = runBlocking {
        val terminalFrames = mapOf(
            AiProviderType.OPENAI to """{"choices":[{"delta":{"content":"OK"},"finish_reason":"stop"}]}""",
            AiProviderType.GOOGLE to """{"candidates":[{"content":{"parts":[{"text":"OK"}]},"finishReason":"STOP"}]}""",
        )
        for ((type, frame) in terminalFrames) {
            val closeStream = CountDownLatch(1)
            withServer({ exchange ->
                exchange.readJson()
                exchange.respondStreaming { body ->
                    body.write("data: $frame\n\n".encodeToByteArray())
                    body.flush()
                    closeStream.await(15, TimeUnit.SECONDS)
                }
            }) { setting ->
                try {
                    val result = withTimeout(10_000) {
                        AiChatClient().testModelGeneration(
                            setting.copy(type = type, timeoutSeconds = 45), AiModel("selected"), true,
                        )
                    }
                    assertEquals(AiModelGenerationTestResult.Success("OK"), result)
                } finally {
                    closeStream.countDown()
                }
            }
        }
    }

    @Test
    fun streamKeepAlivesDoNotExtendRequestDeadline() = runBlocking {
        val closeStream = CountDownLatch(1)
        withServer({ exchange ->
            exchange.readJson()
            try {
                exchange.respondStreaming { body ->
                    body.write(
                        ("""data: {"choices":[{"delta":{"content":"O"},"finish_reason":null}]}""" +
                            "\n\n").encodeToByteArray(),
                    )
                    body.flush()
                    val keepAlive = ": keep-alive\n\n".encodeToByteArray()
                    while (!closeStream.await(100, TimeUnit.MILLISECONDS)) {
                        body.write(keepAlive)
                        body.flush()
                    }
                }
            } catch (_: IOException) {
                // The client closes the socket on its deadline.
            }
        }) { setting ->
            try {
                val result = withTimeout(12_000) {
                    AiChatClient().testModelGeneration(setting, AiModel("selected"), true)
                }
                assertEquals(
                    AiModelGenerationTestResult.Failure(AiGenerationFailureReason.TIMEOUT, "O"),
                    result,
                )
            } finally {
                closeStream.countDown()
            }
        }
    }

    @Test
    fun sendsOneTestRequestAndShowsOnlySafeDiagnosticFieldsInEitherMode() = runBlocking {
        val requests = AtomicInteger()
        withServer({ exchange ->
            requests.incrementAndGet()
            exchange.readJson()
            exchange.respond("""{"error":{"message":"Rejected key fixture","private":"do not display"}}""", code = 401)
        }) { setting ->
            for (stream in listOf(false, true)) {
                val result = AiChatClient().testModelGeneration(setting, AiModel("selected"), stream)
                    as AiModelGenerationTestResult.Failure
                assertEquals(401, result.failure.httpStatus)
                assertEquals("Rejected key [redacted]", result.failure.detail)
                assertEquals("Fixture · selected", result.failure.target)
            }
            assertEquals(2, requests.get())
        }
    }

    @Test
    fun finalChapterFailureAndOneModelTestShowTheSameCause() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        for (status in listOf(401, 403, 429, 503)) {
            val requests = AtomicInteger()
            withServer({ exchange ->
                val first = requests.incrementAndGet() == 1
                exchange.readJson()
                if (status == 429) exchange.responseHeaders.set("Retry-After", "60")
                val message = if (first) "first attempt" else "final reason"
                exchange.respond("""{"error":{"message":"$message"}}""", code = status)
            }) { setting ->
                val provider = setting.selectForPurification()
                AiConfig.purifyChapterRetryCount = 2
                val error = runCatching { AiPurifyHelper.generateRuleCandidates(listOf("正文。")) }.exceptionOrNull()!!
                assertEquals(3, requests.get())
                val result = AiChatClient().testModelGeneration(provider, provider.models.single(), false)
                    as AiModelGenerationTestResult.Failure
                assertEquals(4, requests.get())
                val message = result.failure.message(context)
                assertEquals(error.generationFailureMessage(context), message)
                assertEquals("final reason", result.failure.detail)
                assertTrue(message.contains("HTTP $status"))
                assertFalse(message.contains("first attempt"))
                assertEquals(if (status == 429) 60L else null, result.failure.retryAfterSeconds)
                if (status == 429) assertTrue(message.contains(context.getString(R.string.ai_generation_retry_after, 60L)))
            }
        }
    }

    @Test
    fun zeroChapterRetriesStopsImmediatelyAndARetryCanRecover() = runBlocking {
        val requests = AtomicInteger()
        val reviews = AtomicInteger()
        withServer({ exchange ->
            if (exchange.readJson().isPurifyReviewRequest()) {
                reviews.incrementAndGet()
                exchange.respond("""{"choices":[{"message":{"role":"assistant","content":"{\"additional\":[]}"},"finish_reason":"stop"}]}""")
            } else if (requests.incrementAndGet() < 3) {
                exchange.respond("gateway is down", code = 502, contentType = "text/plain")
            } else {
                exchange.respond("""{"choices":[{"message":{"role":"assistant","content":"{\"rules\":[]}"},"finish_reason":"stop"}]}""")
            }
        }) { setting ->
            setting.selectForPurification()
            AiConfig.purifyChapterRetryCount = 0
            val error = runCatching { AiPurifyHelper.generateRuleCandidates(listOf("正文。")) }.exceptionOrNull()!!
            assertEquals("gateway is down", error.generationFailure()?.detail)
            assertEquals(1, requests.get())
            assertEquals(0, reviews.get())
            AiConfig.purifyChapterRetryCount = 3
            assertTrue(AiPurifyHelper.generateRuleCandidates(listOf("正文。")).rules.isEmpty())
            assertEquals(3, requests.get())
            assertEquals(1, reviews.get())
        }
    }

    @Test
    fun quotaAndGatewayHtmlAreHandledWithoutGuessingTheCause() = runBlocking {
        withServer({ exchange ->
            exchange.readJson()
            if (exchange.requestURI.path.endsWith("custom-generation")) {
                exchange.respond("<html>private gateway dump</html>", code = 403, contentType = "text/html")
            } else {
                exchange.respond("""{"error":{"code":"insufficient_quota","message":"Monthly quota exhausted"}}""", code = 429)
            }
        }) { setting ->
            val provider = setting.copy(builtIn = false, responsesApiPath = "/custom-generation")
            val client = AiChatClient()
            val model = AiModel("selected")
            val quota = client.testModelGeneration(provider, model, false) as AiModelGenerationTestResult.Failure
            assertEquals("Monthly quota exhausted (insufficient_quota)", quota.failure.detail)
            assertEquals(null, quota.failure.retryAfterSeconds)
            val html = client.testModelGeneration(provider, model, true, AiModelGenerationTestProtocol.RESPONSES)
                as AiModelGenerationTestResult.Failure
            assertEquals(403, html.failure.httpStatus)
            assertEquals(R.string.ai_generation_forbidden, html.failure.hint)
            assertEquals(null, html.failure.detail)
        }
    }

    @Test
    fun aProviderErrorAfterPartialOutputKeepsTheVisibleTextAndHasNoHttpFailureCode() = runBlocking {
        withServer({ exchange ->
            exchange.readJson()
            exchange.respond(
                """data: {"choices":[{"delta":{"content":"一段"},"finish_reason":null}]}
                    |
                    |data: {"error":{"message":"provider stopped the stream"}}
                    |
                """.trimMargin(),
                contentType = "text/event-stream",
            )
        }) { setting ->
            val result = AiChatClient().testModelGeneration(setting, AiModel("selected"), true)
                as AiModelGenerationTestResult.Failure
            assertEquals("一段", result.reply)
            assertEquals(AiGenerationFailureReason.INTERRUPTED, result.failure.reason)
            assertEquals("provider stopped the stream", result.failure.detail)
            assertEquals(null, result.failure.httpStatus)
        }
    }

    @Test
    fun anHttpDateForRetryAfterIsOnlyDisplayedAndAnInvalidHeaderIsIgnored() = runBlocking {
        val calls = AtomicInteger()
        withServer({ exchange ->
            exchange.readJson()
            val header = if (calls.incrementAndGet() == 1) {
                java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC).plusMinutes(5)
                    .format(java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
            } else "eventually"
            exchange.responseHeaders.set("Retry-After", header)
            exchange.respond("""{"detail":"too many requests"}""", code = 429)
        }) { setting ->
            val client = AiChatClient()
            suspend fun attempt() = (client.testModelGeneration(setting, AiModel("selected"), false)
                as AiModelGenerationTestResult.Failure).failure
            assertTrue((attempt().retryAfterSeconds ?: -1L) in 290L..300L)
            assertEquals(null, attempt().retryAfterSeconds)
            assertEquals(2, calls.get())
        }
    }

    @Test
    fun failuresBeforeAnHttpResponseHaveNoStatusCode() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val cases = listOf(
            java.net.UnknownHostException() to R.string.ai_generation_unknown_host,
            javax.net.ssl.SSLHandshakeException("handshake") to R.string.ai_generation_tls_error,
            java.net.SocketTimeoutException() to R.string.ai_model_test_timeout,
        )
        for ((error, hint) in cases) {
            assertEquals(null, error.generationFailure()?.httpStatus)
            assertEquals(context.getString(hint), error.generationFailureMessage(context))
        }
    }

    @Test
    fun cancellingChapterGenerationDoesNotConsumeRemainingRetries() = runBlocking {
        val requests = AtomicInteger()
        val started = CompletableDeferred<Unit>()
        val finish = CountDownLatch(1)
        withServer({ exchange ->
            requests.incrementAndGet()
            exchange.readJson()
            started.complete(Unit)
            finish.await(5, TimeUnit.SECONDS)
            runCatching { exchange.respond("cancelled", code = 503) }
        }) { setting ->
            setting.selectForPurification()
            AiConfig.purifyChapterRetryCount = 3
            try {
                val job = launch { AiPurifyHelper.generateRuleCandidates(listOf("正文。")) }
                withTimeout(5_000) {
                    started.await()
                    job.cancelAndJoin()
                }
                assertTrue(job.isCancelled)
                assertEquals(1, requests.get())
            } finally {
                finish.countDown()
            }
        }
    }

    @Test
    fun cancelStopsReadingNonStreamingBody() = runBlocking {
        val bodyStarted = CompletableDeferred<Unit>()
        val finishResponse = CountDownLatch(1)
        withServer({ exchange ->
            exchange.readJson()
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { body ->
                body.write('{'.code)
                body.flush()
                bodyStarted.complete(Unit)
                finishResponse.await(5, TimeUnit.SECONDS)
            }
        }) { setting ->
            val test = launch {
                AiChatClient().testModelGeneration(setting, AiModel("selected"), false)
            }
            try {
                withTimeout(5_000) { bodyStarted.await() }
                withTimeout(2_000) { test.cancelAndJoin() }
                assertTrue(test.isCancelled)
            } finally {
                finishResponse.countDown()
            }
        }
    }

    @Test
    fun finishReasonsAndNonTextRepliesDoNotCountAsSuccess() {
        assertEquals(
            AiModelGenerationTestResult.Failure(AiGenerationFailureReason.TRUNCATED, "partial"),
            evaluateModelGenerationTestReply("partial", "length", true, false, false),
        )
        assertEquals(
            AiModelGenerationTestResult.Failure(AiGenerationFailureReason.REFUSED),
            evaluateModelGenerationTestReply("", "stop", true, false, true),
        )
        assertEquals(
            AiModelGenerationTestResult.Failure(AiGenerationFailureReason.TOOL_CALL),
            evaluateModelGenerationTestReply("", "stop", true, true, false),
        )
        assertEquals(
            AiModelGenerationTestResult.Failure(AiGenerationFailureReason.EMPTY_REPLY),
            evaluateModelGenerationTestReply("", "stop", true, false, false),
        )
    }

    private fun AiProviderSetting.selectForPurification(): AiProviderSetting {
        val model = AiModel("selected", inputModalities = listOf(AiModelModality.TEXT),
            outputModalities = listOf(AiModelModality.TEXT))
        val provider = copy(builtIn = false, streamResponseEnabled = false).withFetchedModels(listOf(model))
        AiProviderStore.saveProviders(listOf(provider))
        AiConfig.savePurifyModel(provider.id, model.id)
        return provider
    }

    private suspend fun withServer(
        handler: (HttpExchange) -> Unit,
        verify: suspend (AiProviderSetting) -> Unit,
    ) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange -> handler(exchange) }
        server.createContext("/v1/custom-generation") { exchange -> handler(exchange) }
        server.createContext("/v1/models/selected:streamGenerateContent") { exchange -> handler(exchange) }
        server.start()
        try {
            verify(
                AiProviderSetting(
                    id = "fixture",
                    type = AiProviderType.OPENAI,
                    name = "Fixture",
                    apiKey = "fixture",
                    baseUrl = "http://127.0.0.1:${server.address.port}/v1",
                    timeoutSeconds = 5,
                    model = "provider-default",
                ),
            )
        } finally {
            server.stop(0)
        }
    }

    private fun HttpExchange.readJson(): JsonObject =
        requestBody.use { JsonParser.parseString(it.readBytes().decodeToString()).asJsonObject }

    private fun HttpExchange.respondStreaming(write: (OutputStream) -> Unit) {
        responseHeaders.set("Content-Type", "text/event-stream; charset=utf-8")
        sendResponseHeaders(200, 0)
        responseBody.use(write)
    }

    private fun HttpExchange.respond(
        text: String,
        code: Int = 200,
        contentType: String = "application/json",
    ) {
        val body = text.encodeToByteArray()
        responseHeaders.set("Content-Type", "$contentType; charset=utf-8")
        sendResponseHeaders(code, body.size.toLong())
        responseBody.use { it.write(body) }
    }
}
