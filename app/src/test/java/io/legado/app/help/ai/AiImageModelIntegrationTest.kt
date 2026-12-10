package io.legado.app.help.ai

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AiImageModelIntegrationTest {
    @Test
    fun portraitAndSceneUseTheSelectedProtocolAndRejectChangedSourcesBeforeSending() = runBlocking {
        ApplicationProvider.getApplicationContext<Application>().injectAsAppCtx()
        val calls = LinkedBlockingQueue<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            calls.add(path)
            exchange.requestBody.use { it.readBytes() }
            val body = if (path.startsWith("/google/")) {
                """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"AQID"}}]}}]}"""
            } else """{"data":[{"b64_json":"AQID"}]}"""
            val bytes = body.encodeToByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val origin = "http://127.0.0.1:${server.address.port}"
            val model = AiModel("local-image", type = AiModelType.IMAGE,
                inputModalities = listOf(AiModelModality.TEXT, AiModelModality.IMAGE),
                outputModalities = listOf(AiModelModality.IMAGE))
            val studio = AiProviderSetting(id = "studio", name = "Studio", builtIn = false,
                type = AiProviderType.OPENAI, apiKey = "fixture", baseUrl = "$origin/studio")
                .withFetchedModels(listOf(model))
            val google = studio.copy(id = "google-fixture", type = AiProviderType.GOOGLE, baseUrl = "$origin/google")
                .withFetchedModels(listOf(model))
            AiProviderStore.saveProviders(listOf(studio, google))
            val portrait = AiBuiltinImageFeature.CHARACTER_CARD
            val scene = AiBuiltinImageFeature.SCENE_ILLUSTRATION
            assertTrue(AiConfig.saveImageGenerationModel(null, AiModelSelection(google.id, model.id)))
            assertTrue(AiConfig.saveImageGenerationModel(portrait, AiModelSelection(studio.id, model.id)))
            val portraitTarget = requireNotNull(AiImageGenerationClient.targetFor(portrait))
            val sceneTarget = requireNotNull(AiImageGenerationClient.targetFor(scene))
            val reference = AiImageReference(byteArrayOf(4, 5), "image/png")
            for (target in listOf(portraitTarget, sceneTarget)) {
                assertEquals(model.id, target.selection.modelId)
                assertTrue(target.supportsReference)
                val size = target.sizes.single()
                assertEquals(AiImageOutputSize.ModelDefault, size)
                for (guide in listOf(null, reference)) {
                    assertArrayEquals(byteArrayOf(1, 2, 3), AiImageGenerationClient.generate(target, "draw", size, guide))
                }
            }
            assertEquals(listOf("/studio/images/generations", "/studio/images/edits",
                "/google/models/local-image:generateContent", "/google/models/local-image:generateContent"), calls.toList())

            // Same provider and model IDs, new origin/path. A form opened before the change must be reopened.
            val moved = studio.copy(baseUrl = "$origin/other").withFetchedModels(listOf(model))
            AiProviderStore.saveProviders(listOf(moved, google))
            assertNotNull(AiImageGenerationClient.targetFor(portrait))
            val failed = runCatching {
                AiImageGenerationClient.generate(portraitTarget, "draw", portraitTarget.sizes.single(), reference)
            }.exceptionOrNull()
            assertTrue(failed is IOException)
            assertEquals(4, calls.size)

            val disabled = moved.copy(availableModelIds = emptyList())
            AiProviderStore.saveProviders(listOf(disabled, google))
            assertNull(AiImageGenerationClient.targetFor(portrait))
            assertFalse(AiConfig.saveImageGenerationModel(portrait, AiModelSelection(disabled.id, model.id)))
        } finally {
            server.stop(0)
        }
    }
}
