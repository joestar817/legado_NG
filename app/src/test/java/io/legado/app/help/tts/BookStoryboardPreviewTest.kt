package io.legado.app.help.tts

import android.content.Intent
import android.os.Looper
import android.widget.TextView
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import fi.iki.elonen.NanoHTTPD
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.help.ai.AiTtsStoryboardHelper
import io.legado.app.help.config.AppConfig
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.character.BookCharacterActivity
import io.legado.app.ui.book.character.BookStoryboardActivity
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import splitties.init.appCtx
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35], qualifiers = "zh-rCN-w372dp-h826dp-xxhdpi", application = InterfaceFontTestApplication::class,
    shadows = [ReadAloudCastingPlaybackTest.Defaults::class]
)
class BookStoryboardPreviewTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun switchEngineAndPreviewGuestWithoutStageVoices() = preview(staged = false, failOnce = false)

    @Test
    fun switchEngineAndRetryOnlyTheTappedRoleAfterRejection() = preview(staged = true, failOnce = true)

    @Test
    fun manualChoiceDuringSynthesisDiscardsLateAudio() = preview(staged = true, failOnce = false, manual = true)

    @Test
    fun basicCacheCannotProvideMandatoryActorInstructions() = withVoiceDatabase { db ->
        val book = Book(bookUrl = "fixture:mandatory", name = "表演指令")
        val key = book.voiceWorkKey
        db.bookCharacterDao.insertProfile(BookCharacterProfile(workKey = key))
        BookTtsAutomationConfig.setStagedVoices(key, false)
        val basic = testEngine(key)
        val actor = basic.copy(id = "actor", script = "// @capabilities performance_instruction\n")
        TtsEngineStore.saveEngines(listOf(basic, actor))
        val calls = LinkedBlockingQueue<String>()
        withTestModel({
            val engine = ReadAloudVoices.settings(key).roleEngineId
            calls.add(engine)
            val line = if (engine == actor.id) "D1|R1|轻声道谢" else "D1|R1"
            val scene = if (engine == actor.id) "\nS [[\"P1\",\"两人在屋里交谈。\"]]" else ""
            200 to "R [[\"R1\",\"时承义\"]]\nA\n$line\nP []\nT []\nV []$scene"
        }) {
            fun board() = runBlocking { AiTtsStoryboardHelper.getOrGenerate(book, 0, "看房", "“谢谢您。”", emptyList()) }
            val original = board()
            ReadAloudVoices.chooseRoleEngine(key, actor.id)
            val enriched = board()
            assertTrue(enriched.scenes.flatMap { it.segments }.any { it.performanceInstruction == "轻声道谢" })
            assertEquals(enriched, board())
            ReadAloudVoices.chooseRoleEngine(key, basic.id)
            assertEquals(original, board())
            assertEquals(listOf(basic.id, actor.id), calls.toList())
        }
    }

    private fun preview(staged: Boolean, failOnce: Boolean, manual: Boolean = false) = withVoiceDatabase { db ->
        val book = Book(bookUrl = "fixture:preview-$staged-$manual", name = "换引擎$staged-$manual")
        val key = book.voiceWorkKey
        val text = "“可以随便用。”\n“谢谢您。”"
        val calls = LinkedBlockingQueue<String>()
        val reject = AtomicBoolean()
        val release = CountDownLatch(1)
        val audio = PreviewAudio()
        val previousMode = AppConfig.readAloudScenarioMode
        audio.start()
        try {
            withTestModel({ body ->
                val input = body["messages"].asJsonArray.last().asJsonObject["content"].asString
                when {
                    input.startsWith("{") -> {
                        val targets = castingPayload(body)["targets"].asJsonArray
                        calls.add(targets.joinToString { it.asJsonObject["name"].asString })
                        val rows = targets.joinToString { "[" + it.asJsonObject["targetId"] + ",1,0.95]" }
                        if (reject.getAndSet(false)) {
                            check(release.await(15, TimeUnit.SECONDS))
                            400 to ""
                        } else 200 to """{"a":[$rows]}"""
                    }
                    "已知角色及当前声龄" in input -> {
                        calls.add("阶段")
                        200 to """{"j":[],"g":[],"a":[],"u":[]}"""
                    }
                    else -> {
                        calls.add("分镜")
                        val roles = """R [["R1","临时：女房东"],["R2","时承义"]]"""
                        val lines = if (staged) "D1|R1|自然地说\nD2|R2|轻声道谢" else "D1|R1\nD2|R2"
                        val scene = if (staged) "\nS [[\"P1\",\"两人在屋里交谈。\"]]" else ""
                        200 to "$roles\nA\n$lines\nP []\nT []\nV []$scene"
                    }
                }
            }) {
                ReadBook.book = book
                ReadBook.chapterSize = 1
                ReadBook.durChapterIndex = 0
                AppConfig.readAloudScenarioMode = 1
                BookTtsAutomationConfig.setStagedVoices(key, staged)
                db.bookCharacterDao.insertProfile(BookCharacterProfile(workKey = key))
                val role = db.bookCharacterDao.upsertTtsCastRole(BookTtsCastRole(workKey = key, name = "时承义"))
                // 阶段开启的用例还会从演员引擎换到基础引擎，原分镜已具备所需字段。
                val script = if (staged) "// @capabilities performance_instruction\n" + audio.script else audio.script
                val old = testEngine(key).copy(script = script, voices = listOf(TtsVoice("v1", "旧声音")))
                val next = old.copy(
                    id = "next-engine", name = "新引擎", script = audio.script, voices = listOf(TtsVoice("v2", "新声音"))
                )
                TtsEngineStore.saveEngines(listOf(old, next))
                ReadAloudVoices.choose(key, VoiceUse.NARRATOR, VoiceSelection(old.id, "v1"))
                fun board() = runBlocking {
                    AiTtsStoryboardHelper.getOrGenerate(book, 0, "看房", text, emptyList())
                }
                val original = board()
                assertEquals(2, runBlocking { BookTtsCastingCoordinator.assignMissingRolesForPlayback(key, original) })
                ReadAloudVoices.chooseRoleEngine(key, next.id)
                calls.clear()
                reject.set(failOnce)
                val intent = Intent(appCtx, BookStoryboardActivity::class.java)
                    .putExtra(BookCharacterActivity.EXTRA_WORK_KEY, key)
                    .putExtra(BookCharacterActivity.EXTRA_BOOK_NAME, book.name)
                ActivityScenario.launch<BookStoryboardActivity>(intent).use {
                    fun count(label: String) = compose.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().size
                    fun tap(index: Int) = compose.onAllNodesWithContentDescription("试听")[index].performClick()
                    waitFor { count("看房") == 1 }
                    compose.onNodeWithText("看房", substring = true).performClick()
                    waitFor { count("待分配发音人") == 2 }
                    assertTrue(calls.isEmpty())
                    val first = if (staged) 1 else 0
                    val expected = if (staged) listOf("时承义", "女房东") else listOf("女房东", "时承义")
                    if (manual) {
                        val fixed = BookCharacterTtsBinding.castRole(key, role).copy(engineId = old.id, voiceId = "v1")
                        audio.beforeReply = { db.bookCharacterDao.upsertTtsBinding(fixed) }
                        tap(1)
                        waitFor { previewFailed() && count("旧声音") == 1 }
                        assertTrue(db.bookCharacterDao.getTtsBindings(key).contains(fixed))
                        audio.beforeReply = null
                        tap(1)
                        waitFor { audio.requests.size == 2 }
                        assertEquals(listOf("/v2:谢谢您。", "/v1:谢谢您。"), audio.requests.toList())
                        assertEquals(listOf("时承义"), calls.toList())
                        return@use
                    }
                    if (failOnce) {
                        tap(first)
                        waitFor { calls.isNotEmpty() }
                        tap(first) // 同一片段的第一次请求仍在途中。
                        release.countDown()
                        waitFor { previewFailed() }
                        assertEquals(listOf(expected.first()), calls.toList())
                        assertTrue(audio.requests.isEmpty())
                        assertEquals(2, count("待分配发音人"))
                        calls.clear()
                    }
                    tap(first)
                    waitFor { count("新声音") == 1 && audio.requests.size == 1 }
                    assertEquals(listOf(expected.first()), calls.toList())
                    assertEquals(1, count("待分配发音人"))
                    tap(1 - first)
                    waitFor { count("新声音") == 2 && audio.requests.size == 2 }
                    tap(first)
                    waitFor { audio.requests.size == 3 }
                    val lines = listOf("可以随便用。", "谢谢您。")
                    assertEquals(listOf(first, 1 - first, first).map { "/v2:" + lines[it] }, audio.requests.toList())
                    val replay = board()
                    assertEquals(original, replay)
                    assertEquals(0, runBlocking { BookTtsCastingCoordinator.assignMissingRolesForPlayback(key, replay) })
                    assertEquals(expected, calls.toList())
                }
            }
        } finally {
            release.countDown()
            audio.stop()
            ReadBook.book = null
            ReadBook.chapterSize = 0
            AppConfig.readAloudScenarioMode = previousMode
        }
    }

    @Suppress("DEPRECATION")
    private fun previewFailed() = ShadowToast.getLatestToast()?.view
        ?.findViewById<TextView>(R.id.tv_text)?.text?.startsWith("片段试听失败") == true

    private fun waitFor(done: () -> Boolean) {
        compose.waitUntil(15_000) {
            shadowOf(Looper.getMainLooper()).idle()
            done()
        }
        compose.waitForIdle()
    }

    // 记录脚本真正收到的音色和台词，返回 100 ms 静音，不连接语音服务。
    private class PreviewAudio : NanoHTTPD("127.0.0.1", 0) {
        val requests = LinkedBlockingQueue<String>()
        @Volatile var beforeReply: (() -> Unit)? = null
        val script get() = "function synthesize(text, voice) {" +
            "return 'http://127.0.0.1:$listeningPort/' + voice.id + '?t=' + encodeURIComponent(text);}"

        override fun serve(session: IHTTPSession): Response {
            requests.add(session.uri + ":" + session.parameters["t"]?.firstOrNull())
            beforeReply?.invoke()
            val wav = ByteBuffer.allocate(3244).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(3236).put("WAVEfmt ".toByteArray()).putInt(16)
                .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
                .put("data".toByteArray()).putInt(3200).array()
            return newFixedLengthResponse(Response.Status.OK, "audio/x-wav", wav.inputStream(), wav.size.toLong())
        }
    }
}
