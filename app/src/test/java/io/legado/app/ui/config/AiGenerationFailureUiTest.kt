package io.legado.app.ui.config

import android.app.Application
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import io.legado.app.R
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.AiModel
import io.legado.app.help.ai.AiModelModality
import io.legado.app.help.ai.AiProviderSetting
import io.legado.app.help.ai.AiProviderStore
import io.legado.app.help.ai.AiProviderType
import io.legado.app.help.ai.AiPurifyHelper
import io.legado.app.help.ai.generationFailureMessage
import io.legado.app.help.ai.withFetchedModels
import io.legado.app.ui.book.read.config.AiPurifyChapterReviewDrawer
import io.legado.app.ui.book.read.config.AiPurifyProgressDrawer
import io.legado.app.ui.book.read.config.AiPurifyResultUi
import io.legado.app.ui.book.read.config.AiPurifyRuleUi
import io.legado.app.ui.book.read.config.AiPurifyRunUi
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h780dp", application = InterfaceFontTestApplication::class)
class AiGenerationFailureUiTest {
    @get:Rule val compose = createComposeRule()
    private val theme = NgThemeResolver.resolve(NgLegacyThemeInput(
        primaryColor = 0xFFFFFFFF.toInt(), accentColor = 0xFF38608B.toInt(),
        backgroundColor = 0xFFFFFFFF.toInt(), bottomBackground = 0xFFFFFFFF.toInt(),
        errorColor = 0xFFB3261E.toInt(), isDark = false, isEInk = false,
    ))

    @Test
    fun modelListDialogShowsTheFinalChapterErrorAndAllowsManualRetry() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val calls = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.requestBody.use { it.readBytes() }
            calls.incrementAndGet()
            val body = """{"error":{"message":"当前工作区尚未启用此模型"}}""".toByteArray()
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(403, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val model = AiModel("selected", inputModalities = listOf(AiModelModality.TEXT),
                outputModalities = listOf(AiModelModality.TEXT))
            val provider = AiProviderSetting(
                id = "fixture", name = "Fixture", builtIn = false, type = AiProviderType.OPENAI,
                baseUrl = "http://127.0.0.1:${server.address.port}", apiKey = "fixture", streamResponseEnabled = false,
            ).withFetchedModels(listOf(model))
            AiProviderStore.saveProviders(listOf(provider))
            AiConfig.savePurifyModel(provider.id, model.id)
            AiConfig.purifyChapterRetryCount = 1
            val chapterError = runBlocking {
                runCatching { AiPurifyHelper.generateRuleCandidates(listOf("书中正文。")) }.exceptionOrNull()!!
            }.generationFailureMessage(context)
            assertEquals(2, calls.get())
            val run = AiPurifyRunUi("章节净化", "第1章", 0L, R.string.ai_purify, elapsedMs = 300L, error = chapterError)
            var testingModel by mutableStateOf(true)
            compose.setContent {
                NgAppTheme(snapshot = theme, updateSystemBars = false) {
                    if (testingModel) AiModelGenerationTestDialog(provider, model) { testingModel = false }
                    else AiPurifyProgressDrawer(run, onClose = {}, onDetails = {}, onRetry = {})
                }
            }
            for (button in listOf(R.string.test, R.string.retry)) {
                val before = calls.get()
                compose.onNodeWithText(context.getString(button)).performClick()
                compose.waitUntil(10_000) {
                    calls.get() > before && compose.onAllNodesWithText(chapterError).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText(chapterError).performScrollTo().assertIsDisplayed()
                assertEquals(before + 1, calls.get())
            }
            compose.onNodeWithText(context.getString(R.string.close)).performClick()
            compose.onNodeWithText(chapterError).assertIsDisplayed()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun chapterReviewShowsTheFailedChapterAndCanApplyTheSuccessfulRule() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val report = "HTTP 429 · 每日额度已用尽\n失败章节 · 第2章"
        val rule = AiPurifyRuleUi("one", "replace", "删除水印", "水印", "", emptyList())
        val result = AiPurifyResultUi("selected", 40, 38, rules = listOf(rule), chapterFailureMessage = report, apply = {})
        val run = AiPurifyRunUi("章节净化", "第1–2章", 0L, R.string.ai_purify, elapsedMs = 300L, result = result)
        var applied = false
        compose.setContent {
            NgAppTheme(snapshot = theme, updateSystemBars = false) {
                AiPurifyChapterReviewDrawer(
                    run, result.ruleKeys, rememberLazyListState(), onSelectionChange = {}, onRule = {},
                    onRetry = {}, onApply = { applied = true },
                )
            }
        }
        compose.onNodeWithText(report).assertExists()
        compose.onNodeWithContentDescription(context.getString(R.string.ai_purify_apply)).performClick()
        compose.runOnIdle { assertEquals(true, applied) }
    }
}
