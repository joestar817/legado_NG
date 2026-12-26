package io.legado.app.help.tts

import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.constant.IntentAction
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.help.DefaultData
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadHighlightRule
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.service.HttpReadAloudService
import io.legado.app.ui.book.read.aloud.ReadAloudPlayerActivity
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextPage
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import splitties.init.appCtx
import java.util.concurrent.LinkedBlockingQueue

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35], qualifiers = "zh-rCN-w372dp-h826dp-xxhdpi", application = InterfaceFontTestApplication::class,
    shadows = [ReadAloudCastingPlaybackTest.Defaults::class]
)
class ReadAloudCastingPlaybackTest {
    // Windows 上宿主 JVM 的文件分隔符与 Android 资源路径不同。
    @Implements(DefaultData::class, isInAndroidSdk = false)
    class Defaults {
        @Implementation
        fun getReadConfigs(): List<ReadBookConfig.Config> = appCtx.assets.open("defaultData/readConfig.json")
            .bufferedReader().use { GSON.fromJsonArray<ReadBookConfig.Config>(it.readText()).getOrThrow() }

        @Implementation
        fun getReadHighlightRules(): List<ReadHighlightRule> = emptyList()
    }

    private val compose = createAndroidComposeRule<ReadAloudPlayerActivity>()
    private val database = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() = withVoiceDatabase { base.evaluate() }
        }
    }
    @get:Rule val rules: TestRule = RuleChain.outerRule(database).around(compose)

    @Test
    fun failureBeforeFirstAudioWaitsForAnotherTapAndReusesBothStoryboardLayers() {
        val book = Book(bookUrl = "fixture:playback", name = "归途")
        val key = book.voiceWorkKey
        val text = "“我会再来的。”"
        val chapter = TextChapter(
            BookChapter(url = "fixture:one", title = "归来", bookUrl = book.bookUrl),
            0, "归来", 1, false, listOf(text), false, false, null
        )
        val line = TextLine(text = text, paragraphNum = 1, isParagraphEnd = true)
        val page = TextPage(text = text, title = chapter.title, textLines = arrayListOf(line), chapterSize = 1)
        page.textChapter = chapter
        page.isCompleted = true
        (chapter.pages as MutableList<TextPage>).add(page)
        chapter.onLayoutCompleted()

        val calls = LinkedBlockingQueue<String>()
        withTestModel({ body ->
            val input = body["messages"].asJsonArray.last().asJsonObject["content"].asString
            when {
                input.startsWith("{") -> {
                    val target = castingPayload(body)["targets"].asJsonArray.single().asJsonObject
                    calls.add("选音-" + target["name"].asString)
                    400 to ""
                }
                "已知角色及当前声龄" in input -> {
                    calls.add("阶段")
                    200 to """{"j":[],"g":[],"a":[],"u":[]}"""
                }
                else -> {
                    calls.add("分镜")
                    200 to "R [[\"R1\",\"林风\"]]\nA\nD1|R1\nP []\nT []\nV []"
                }
            }
        }) {
            ReadBook.book = book
            ReadBook.chapterSize = 1
            ReadBook.curTextChapter = chapter
            ReadBook.durChapterIndex = 0
            AppConfig.readAloudScenarioMode = 1
            BookTtsAutomationConfig.setStagedVoices(key, true)
            val dao = appDb.bookCharacterDao
            dao.insertProfile(BookCharacterProfile(workKey = key))
            dao.upsertTtsCastRole(BookTtsCastRole(workKey = key, name = "林风", gender = "male", ageBand = "teen"))
            val engine = testEngine(key)
            ReadAloudVoices.choose(key, VoiceUse.NARRATOR, VoiceSelection(engine.id, "v1"))
            assertNull(ReadAloud.refreshReadAloudClass())
            val app = shadowOf(RuntimeEnvironment.getApplication())
            fun resumes() = generateSequence { app.nextStartedService }.filter { it.action == IntentAction.resume }.toList()
            val controller = Robolectric.buildService(HttpReadAloudService::class.java).create()
            val service = controller.get()
            try {
                compose.runOnIdle {
                    service.pauseReadAloud()
                    service.onStartCommand(Intent(IntentAction.play).putExtra("play", false)
                        .putExtra("contentPosition", 0), 0, 1)
                }
                waitForService { BaseReadAloudService.activeBookUrl == book.bookUrl }
                assertTrue(resumes().isEmpty())
                repeat(2) { trial ->
                    compose.onNodeWithContentDescription("播放").performClick()
                    compose.waitForIdle()
                    // Robolectric 记录启动命令但不会自动交给服务。只传递用户点击发出的命令。
                    val intent = resumes().single()
                    assertEquals(HttpReadAloudService::class.java.name, intent.component?.className)
                    compose.runOnIdle { service.onStartCommand(intent, 0, trial + 2) }
                    waitForService { BaseReadAloudService.isPausedAfterFailure() }
                    assertTrue(resumes().isEmpty())
                    assertFalse(compose.activity.wantsPlayback())
                    assertEquals(listOf("分镜", "阶段") + List(trial + 1) { "选音-林风" }, calls.toList())
                    assertTrue(dao.getTtsBindings(key).isEmpty())
                }
            } finally {
                controller.destroy()
                ReadBook.book = null
                ReadBook.curTextChapter = null
                ReadBook.chapterSize = 0
                AppConfig.readAloudScenarioMode = 0
            }
        }
    }

    private fun waitForService(done: () -> Boolean) {
        compose.waitUntil(15_000) {
            shadowOf(Looper.getMainLooper()).idle()
            done()
        }
        compose.waitForIdle()
    }
}
