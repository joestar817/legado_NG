package io.legado.app.help.tts

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.help.ai.AiBuiltinFeature
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.AiTtsStoryboardHelper
import io.legado.app.ui.book.character.ChapterStoryboard
import io.legado.app.ui.book.character.StoryboardScene
import io.legado.app.ui.book.character.StoryboardSegment
import io.legado.app.ui.book.character.StoryboardSegmentType
import io.legado.app.ui.book.read.CharacterNameMarks
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class BookVoiceRosterIntegrationTest {
    @Test
    fun firstSingleReadLoadsTheBundledCatalogWithoutCreatingAnOverride() = withVoiceDatabase { db ->
        TtsEngineStore.saveEngines(emptyList())
        val key = "first-book"
        assertNull(db.ttsReadingProfileDao.profile(key))
        assertTrue(TtsEngineStore.voices(TtsEngineStore.NEXT_EDGE_PROXY_ID).isEmpty())
        runBlocking { ReadAloudVoices.prepare(key, multi = false) }
        val selected = ReadAloudVoices.playback(key, multi = false)
        assertNull(selected.error, selected.error)
        assertEquals("云希", selected.engine?.activeVoice()?.name)
        assertNull(db.ttsReadingProfileDao.profile(key))
        assertNull(db.ttsReadingProfileDao.profile(""))
    }

    @Test
    fun fishIsReadyForCastingOnFirstUseWithoutAnImportOrAStoredKey() = withVoiceDatabase { db ->
        TtsEngineStore.saveEngines(emptyList())
        val id = TtsEngineStore.FISH_AUDIO_ID
        val key = "first-multi-book"
        val initial = TtsEngineStore.engines().single { it.id == id }
        assertEquals("Fish Audio", initial.name)
        assertTrue(initial.enabled)
        assertTrue(!initial.resourceManaged)
        assertTrue(initial.optionValues["apiKey"].isNullOrBlank())
        assertTrue(initial.effectiveVoices().isEmpty())
        runBlocking { ReadAloudVoices.prepare(key, multi = true) }
        val fish = requireNotNull(ReadAloudVoices.roleEngine(key))
        assertEquals(id, fish.id)
        assertEquals(638, fish.castingVoices().size)
        assertEquals(638, TtsEngineStore.voices(id).map { it.id }.distinct().size)
        assertEquals("说书先生", fish.activeVoice()?.name)
        val catalog = fish.effectiveVoices().associateBy { it.id }
        assertEquals(638, catalog.values.map { it.name }.distinct().size)
        assertEquals(638, catalog.values.map { TtsScriptEngineClient.sampleText(fish, it) }.distinct().size)
        assertNull(catalog["14e0881eed034c2e9fa5f3a1ddf4f181"]) // 已淘汰的早熟男孩
        val grandma = catalog.getValue("0d210b6186d2490fa556793dab8a001a")
        assertEquals("慈和奶奶", grandma.name)
        assertEquals("female", grandma.gender)
        assertEquals("来，奶奶教你怎么把鱼线绕好。", TtsScriptEngineClient.sampleText(fish, grandma))
        assertEquals("慈和奶奶", grandma.extra?.get("role_hints")?.asString)
        assertEquals("深沉公子", catalog.getValue("766a03ce0b7d4c6f8078616d040fe8f1").name)
        assertTrue((1..5).all { it == fish.effectiveMaxConcurrency(it) })
        val playback = ReadAloudVoices.playback(key, true)
        assertEquals(TtsEngineStore.FISH_NARRATOR_ID, playback.engine?.activeVoiceId)
        assertNull(db.ttsReadingProfileDao.profile(key))
        assertNull(db.ttsReadingProfileDao.profile(""))
        assertTrue(TtsEngineStore.voices(TtsEngineStore.NEXT_EDGE_PROXY_ID).isEmpty())
        val noKey = runCatching { TtsScriptEngineClient.buildSynthesisRequest(fish, "测试") }
        assertTrue(noKey.exceptionOrNull()?.message.orEmpty().contains("Fish API Key"))

        // 只构造请求，不联网。更改密钥后必须立即可以使用原有角色和音色。
        val updated = fish.copy(optionValues = mapOf("apiKey" to "test-only"))
        TtsEngineStore.saveEngine(updated, restartReadAloud = false)
        val reloaded = requireNotNull(ReadAloudVoices.playback(key, true).engine)
        assertEquals(638, reloaded.effectiveVoices().size)
        assertEquals(fish.lastVoiceUpdateTime, reloaded.lastVoiceUpdateTime)
        val request = TtsScriptEngineClient.buildSynthesisRequest(
            reloaded, "且慢。",
            synthesisContext = TtsSynthesisContext(
                mode = TtsSynthesisContext.Mode.PERFORMANCE,
                performanceInstruction = "低声"
            )
        )
        assertEquals("https://api.fish.audio/v1/tts", request.url)
        assertEquals("Bearer test-only", request.headers["Authorization"])
        assertEquals("s3-pro-free", request.headers["model"])
        val body = JsonParser.parseString(request.body).asJsonObject
        assertEquals("[低声]且慢。", body["text"].asString)
        assertEquals(TtsEngineStore.FISH_NARRATOR_ID, body["reference_id"].asString)
        assertEquals("mp3", body["format"].asString)
    }

    @Test
    fun expressiveStoryboardKeepsTheModelOfItsCacheKeyAndDisablesReasoning() = withVoiceDatabase {
        val book = Book(bookUrl = "fixture:fish", name = "分镜模型切换")
        TtsEngineStore.saveEngines(emptyList())
        BookTtsAutomationConfig.setStagedVoices(book.voiceWorkKey, false)
        val requests = LinkedBlockingQueue<Pair<String, String?>>()
        withTestModel({ body ->
            requests.add(body["model"].asString to body.get("reasoning_effort")?.asString)
            200 to """
                R []
                A
                S [["P1","雨后"]]
                P []
                T []
                V []
            """.trimIndent()
        }) { provider ->
            AiBuiltinFeature.READ_ALOUD.reasoningChoice = "high"
            fun read(onCold: () -> Unit = {}) = runBlocking {
                AiTtsStoryboardHelper.getOrGenerate(book, 0, "雨后", "雨停了。", emptyList(), onCold)
            }
            read { AiConfig.saveReadAloudStoryboardModel(provider, "second") }
            read()
            AiConfig.saveReadAloudStoryboardModel(provider, "first")
            read { error("原模型的分镜应命中缓存") }
            assertEquals(listOf("first" to "none", "second" to "none"), requests.toList())
        }
    }

    @Test
    fun castingFailureIsSharedByPreloadAndPlaybackUntilUserRetry() = withVoiceDatabase { db ->
        val key = "casting-failure"
        val dao = db.bookCharacterDao
        dao.insertProfile(BookCharacterProfile(workKey = key))
        val role = dao.upsertTtsCastRole(BookTtsCastRole(workKey = key, name = "林风", gender = "male"))
        val other = dao.upsertTtsCastRole(BookTtsCastRole(workKey = key, name = "林雨", gender = "female"))
        val line = StoryboardSegment(StoryboardSegmentType.DIALOGUE, 0, "你先回去。", "林风", "",
            castRoleId = role, voiceStage = "teen", speakerGender = "male")
        val old = line.copy(voiceStage = null)
        val partner = line.copy(speakerName = "林雨", speakerGender = "female", castRoleId = other)
        val chapter = ChapterStoryboard("归家", listOf(StoryboardScene(0, "", "", emptyList(), listOf(line, old, partner))))
        val engine = testEngine(key)
        val manual = BookCharacterTtsBinding.castRole(key, other).copy(engineId = engine.id, voiceId = "v3")
        val original = BookCharacterTtsBinding.castRole(key, role).copy(engineId = engine.id, voiceId = "v1",
            slot = "base", bindingMode = "auto")
        dao.upsertTtsBinding(manual)
        dao.upsertTtsBinding(original)
        val requests = LinkedBlockingQueue<JsonObject>()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        withTestModel({ body ->
            requests.add(castingPayload(body))
            entered.countDown()
            if (requests.size == 1) {
                release.await(5, TimeUnit.SECONDS)
                400 to ""
            } else 200 to """{"a":[[1,2,0.9]]}"""
        }) {
            runBlocking {
                val preload = async(Dispatchers.IO) {
                    runCatching { BookTtsCastingCoordinator.assignMissingRolesForPlayback(key, chapter) }
                }
                assertTrue(entered.await(5, TimeUnit.SECONDS))
                val foreground = async(start = CoroutineStart.UNDISPATCHED) {
                    runCatching { BookTtsCastingCoordinator.assignMissingVoices(key, sequenceOf(line, line)) }
                }
                release.countDown()
                assertTrue(preload.await().isFailure)
                assertTrue(foreground.await().isFailure)
                repeat(3) {
                    assertTrue(runCatching {
                        BookTtsCastingCoordinator.assignMissingRolesForPlayback(key, chapter)
                    }.isFailure)
                }
                assertEquals(1, requests.size)
                assertEquals(1, BookTtsCastingCoordinator.assignMissingVoices(key, sequenceOf(line), retryFailed = true))
                assertEquals(0, BookTtsCastingCoordinator.assignMissingRolesForPlayback(key, chapter))
            }
            assertEquals(2, requests.size)
            for (request in requests) {
                val target = request["targets"].asJsonArray.single().asJsonObject
                assertEquals("林风", target["name"].asString)
                assertEquals("teen", target["ageBand"].asString)
                assertEquals("[1]", request["occupied"].toString())
            }
            val router = ReadAloudTtsRouter.create(key)
            assertEquals("v2", router.route(line, engine).voiceId)
            assertEquals("v1", router.route(old, engine).voiceId)
            assertEquals("v3", router.route(partner, engine).voiceId)
            assertTrue(dao.getTtsBindings(key).containsAll(listOf(original, manual)))
        }
    }

    @Test
    fun unifiedChapterStageAndVoiceCachesAreIndependentOnBacktracking() = withVoiceDatabase { db ->
        val book = Book(bookUrl = "fixture:growth", name = "成长")
        val key = book.voiceWorkKey
        val engine = testEngine(key)
        BookTtsAutomationConfig.setStagedVoices(key, true)
        val dao = db.bookCharacterDao
        dao.insertProfile(BookCharacterProfile(workKey = key))
        val role = dao.upsertTtsCastRole(BookTtsCastRole(workKey = key, name = "林风", gender = "male", ageBand = "child"))
        val calls = LinkedBlockingQueue<String>()
        withTestModel({ body ->
            val input = body["messages"].asJsonArray.last().asJsonObject["content"].asString
            val reply = when {
                input.startsWith("{") -> {
                    val target = castingPayload(body)["targets"].asJsonArray.single().asJsonObject
                    val stage = target["ageBand"]?.asString
                    calls.add("casting:$stage")
                    val number = if (stage == "teen") 2 else 1
                    """{"a":[[1,$number,0.92]]}"""
                }
                "已知角色及当前声龄" in input -> {
                    calls.add("stage")
                    if ("五年之后" in input) {
                        """{"j":[],"g":[["林风","growth","P1","P1","五年之后","t"]],"a":[],"u":[]}"""
                    } else """{"j":[],"g":[],"a":[["林风","c","P1","八岁的林风"]],"u":[]}"""
                }
                else -> {
                    calls.add("storyboard")
                    val profile = if ("五年之后" in input) "[]" else """[["R1","m","c","~","八岁的林风"]]"""
                    "R [[\"R1\",\"林风\"]]\nA\nD1|R1\nP $profile\nT []\nV []"
                }
            }
            200 to reply
        }) {
            runBlocking {
                suspend fun read(index: Int): StoryboardSegment {
                    val text = if (index == 0) "八岁的林风说：“我会再来的。”" else "五年之后，林风说：“我回来了。”"
                    val board = AiTtsStoryboardHelper.getOrGenerate(book, index, "归来$index", text, emptyList())
                    BookTtsCastingCoordinator.assignMissingRolesForPlayback(key, board)
                    return board.scenes.flatMap { it.segments }.single { it.type == StoryboardSegmentType.DIALOGUE }
                }
                for (index in listOf(0, 1, 0, 1)) {
                    val segment = read(index)
                    assertEquals(role, segment.castRoleId)
                    assertEquals(if (index == 0) null else "teen", segment.voiceStage)
                    assertEquals(if (index == 0) "v1" else "v2", ReadAloudTtsRouter.create(key).route(segment, engine).voiceId)
                }
                val fixed = BookCharacterTtsBinding.castRole(key, role).copy(engineId = engine.id, voiceId = "v3")
                dao.upsertTtsBinding(fixed)
                for (index in listOf(1, 0)) assertEquals("v3", ReadAloudTtsRouter.create(key).route(read(index), engine).voiceId)
                assertEquals(setOf("base", "teen", "all"), dao.getTtsBindings(key).map { it.slot }.toSet())
                assertEquals(listOf("storyboard", "stage", "casting:child", "storyboard", "stage", "casting:teen"), calls.toList())
            }
        }
    }

    @Test
    fun partialReplyDoesNotRepeatBoundOrRefusedTargetsAcrossChapters() = withVoiceDatabase { db ->
        val key = "casting-partial"
        val engine = testEngine(key)
        val dao = db.bookCharacterDao
        dao.insertProfile(BookCharacterProfile(workKey = key))
        fun role(name: String): StoryboardSegment {
            val id = dao.upsertTtsCastRole(BookTtsCastRole(workKey = key, name = name, gender = "male"))
            return StoryboardSegment(StoryboardSegmentType.DIALOGUE, 0, "你跟我走。", name, "", castRoleId = id)
        }
        val a = role("小风")
        val b = role("小舟")
        val c = role("小雨")
        val asked = LinkedBlockingQueue<List<String>>()
        withTestModel({ body ->
            asked.add(castingPayload(body)["targets"].asJsonArray.map { it.asJsonObject["name"].asString })
            200 to if (asked.size == 1) """{"a":[[1,1,0.8],[2,null,0.2]]}""" else """{"a":[[1,2,0.9]]}"""
        }) {
            runBlocking {
                suspend fun read(vararg lines: StoryboardSegment) =
                    BookTtsCastingCoordinator.assignMissingVoices(key, lines.asSequence())
                assertEquals(1, read(a, a, b))
                assertTrue(runCatching { read(a, b) }.isFailure)
                assertEquals(1, read(a, b, c))
                assertTrue(ReadAloudTtsRouter.create(key).route(b, engine).needsAssignment)
                assertEquals(1, BookTtsCastingCoordinator.assignMissingVoices(key, sequenceOf(a, b, c), retryFailed = true))
                assertEquals(0, read(a, b, c))
            }
            assertEquals(listOf(listOf("小风", "小舟"), listOf("小雨"), listOf("小舟")), asked.toList())
            assertEquals("v1", ReadAloudTtsRouter.create(key).route(a, engine).voiceId)
        }
    }

    @Test
    fun cancellationEngineSwitchAndLateManualChoiceDiscardStaleAnswers() = withVoiceDatabase { db ->
        val key = "casting-cancel"
        val engine = testEngine(key)
        val other = engine.copy(id = "another", voices = listOf(TtsVoice("new", "新男声", "zh-CN", "male")))
        TtsEngineStore.saveEngines(listOf(engine, other))
        val dao = db.bookCharacterDao
        dao.insertProfile(BookCharacterProfile(workKey = key))
        val id = dao.upsertTtsCastRole(BookTtsCastRole(workKey = key, name = "小舟", gender = "male"))
        val line = StoryboardSegment(StoryboardSegmentType.DIALOGUE, 0, "你跟我走。", "小舟", "", castRoleId = id)
        val calls = LinkedBlockingQueue<JsonObject>()
        val waiting = LinkedBlockingQueue<CountDownLatch>()
        withTestModel({ body ->
            calls.add(castingPayload(body))
            if (calls.size <= 3) {
                val latch = CountDownLatch(1)
                waiting.add(latch)
                latch.await(10, TimeUnit.SECONDS)
            }
            200 to """{"a":[[1,1,0.9]]}"""
        }) {
            runBlocking {
                fun start() = async(Dispatchers.IO) {
                    BookTtsCastingCoordinator.assignMissingVoices(key, sequenceOf(line))
                }
                fun next() = checkNotNull(waiting.poll(8, TimeUnit.SECONDS))
                val cancelled = start()
                next().run {
                    cancelled.cancel()
                    countDown()
                }
                cancelled.join()
                assertTrue(cancelled.isCancelled)
                assertTrue(dao.getTtsBindings(key).isEmpty())
                val stale = start()
                next().run {
                    ReadAloudVoices.chooseRoleEngine(key, other.id)
                    countDown()
                }
                assertEquals(0, stale.await())
                assertTrue(dao.getTtsBindings(key).isEmpty())
                val manual = BookCharacterTtsBinding.castRole(key, id).copy(engineId = engine.id, voiceId = "v2")
                val overridden = start()
                next().run {
                    dao.upsertTtsBinding(manual)
                    countDown()
                }
                assertEquals(0, overridden.await())
                assertEquals(0, start().await())
                assertEquals(manual, dao.getTtsBindings(key).single())
                assertEquals("v2", ReadAloudTtsRouter.create(key).route(line, other).voiceId)
                dao.deleteTtsBindings(key, manual.targetType, id)
                assertEquals(1, start().await())
                assertEquals("new", ReadAloudTtsRouter.create(key).route(line, other).voiceId)
                assertEquals(0, start().await())
                assertEquals(4, calls.size)
                assertTrue(calls.last().toString().contains("新男声"))
                assertTrue(!calls.last().toString().contains("小男孩"))
            }
        }
    }

    @Test
    fun preparingFishRespectsDisabledAndUserEditedEngines() = withVoiceDatabase {
        val fish = requireNotNull(TtsEngineStore.scriptEngineFromAsset("fish_audio.js"))
        TtsEngineStore.saveEngines(listOf(fish.copy(enabled = false)))
        runBlocking { ReadAloudVoices.prepare("book", multi = true) }
        assertTrue(TtsEngineStore.voices(fish.id).isEmpty())
        assertNull(ReadAloudVoices.roleEngine("book"))
        val custom = fish.copy(name = "我的音色", script = fish.script + "\n// user edit")
        TtsEngineStore.saveEngines(listOf(custom))
        runBlocking { ReadAloudVoices.prepare("book", multi = true) }
        assertEquals("我的音色", TtsEngineStore.engines().single { it.id == fish.id }.name)
        assertTrue(TtsEngineStore.voices(fish.id).isEmpty())
    }

    @Test
    fun clearingOneChoiceRestoresTheCurrentDefaultWithoutOverwritingOtherBooks() = withVoiceDatabase { db ->
        val a = TtsEngineSetting(id = "A", name = "甲", type = TtsEngineType.SCRIPT,
            voices = listOf(TtsVoice("v", "小明"), TtsVoice("w", "小红")))
        val b = a.copy(id = "B", name = "乙")
        TtsEngineStore.saveEngines(listOf(a, b))
        ReadAloudVoices.choose("", VoiceUse.SINGLE, VoiceSelection(a.id, "v"))
        ReadAloudVoices.choose("", VoiceUse.NARRATOR, VoiceSelection(b.id, "w"))
        ReadAloudVoices.chooseRoleEngine("", a.id)
        val first = "first"
        val second = "second"
        ReadAloudVoices.choose(first, VoiceUse.NARRATOR, VoiceSelection(a.id, "v"))
        ReadAloudVoices.choose(first, VoiceUse.SINGLE, VoiceSelection(a.id, "v"))
        ReadAloudVoices.chooseRoleEngine(first, b.id)
        ReadAloudVoices.choose("", VoiceUse.SINGLE, VoiceSelection(a.id, "w"))
        assertEquals("v", ReadAloudVoices.playback(first, false).engine?.activeVoiceId)
        assertEquals("w", ReadAloudVoices.playback(second, false).engine?.activeVoiceId)
        ReadAloudVoices.choose(first, VoiceUse.SINGLE, null)
        assertEquals("w", ReadAloudVoices.playback(first, false).engine?.activeVoiceId)
        assertEquals("v", ReadAloudVoices.playback(first, true).engine?.activeVoiceId)
        ReadAloudVoices.choose(first, VoiceUse.NARRATOR, null)
        assertEquals("w", ReadAloudVoices.playback(first, true).engine?.activeVoiceId)
        assertEquals(b.id, ReadAloudVoices.roleEngine(first)?.id)
        ReadAloudVoices.chooseRoleEngine(first, null)
        assertEquals(a.id, ReadAloudVoices.roleEngine(first)?.id)
        assertNull(db.ttsReadingProfileDao.profile(second))
        ReadAloudVoices.choose("", VoiceUse.SINGLE, null)
        ReadAloudVoices.choose("", VoiceUse.NARRATOR, null)
        ReadAloudVoices.chooseRoleEngine("", null)
        assertEquals(ReadingVoiceDefaults.single, ReadAloudVoices.choice(first, VoiceUse.SINGLE))
        assertEquals(ReadingVoiceDefaults.narrator, ReadAloudVoices.choice(second, VoiceUse.NARRATOR))
        assertEquals(TtsEngineStore.FISH_AUDIO_ID, ReadAloudVoices.settings(first).roleEngineId)
    }

    @Test
    fun rosterControlsVoiceIndependentlyOfTheCharacterCard() = withVoiceDatabase { db ->
        val engine = TtsEngineSetting(
            id = "roster-test",
            name = "测试引擎",
            type = TtsEngineType.SCRIPT,
            voices = listOf(TtsVoice("shared", "女对白"), TtsVoice("dedicated", "专属音色"))
        )
        TtsEngineStore.saveEngines(listOf(engine))
        val book = Book(bookUrl = "roster-test-book", name = "测试书", author = "测试作者")
        val workKey = BookCharacterProfile.workKey(book.name, book.author)
        ReadAloudVoices.chooseRoleEngine(workKey, engine.id)
        val dao = db.bookCharacterDao
        dao.insertProfile(BookCharacterProfile(workKey = workKey))
        val characterId = dao.insertCharacter(
            BookCharacter(
                workKey = workKey,
                name = "沈言卿",
                gender = BookCharacter.Gender.FEMALE,
                aliasesJson = """["青青子衿"]"""
            )
        )
        val card = requireNotNull(dao.getCharacter(characterId))
        val observedRoleId = dao.upsertTtsCastRole(
            BookTtsCastRole(workKey = workKey, name = "青青子衿", gender = card.gender)
        )
        val role = requireNotNull(dao.addCharacterToCasting(card))
        assertEquals(observedRoleId, role.id)
        assertEquals(listOf(role.id), dao.getTtsCastRoles(workKey).map { it.id })
        dao.upsertTtsBinding(
            BookCharacterTtsBinding.castRole(workKey, role.id).apply {
                engineId = engine.id
                voiceId = "dedicated"
            }
        )
        val cachedDialogue = StoryboardSegment(
            type = StoryboardSegmentType.DIALOGUE,
            paragraphIndex = 0,
            text = "好。",
            speakerName = "沈言卿",
            evidence = "",
            speakerId = characterId,
            speakerGender = StoryboardSegment.SpeakerGender.FEMALE
        )
        fun route(segment: StoryboardSegment = cachedDialogue): ReadAloudTtsRouter.Route =
            requireNotNull(ReadAloudTtsRouter.create(book)).route(segment, engine.copy(activeVoiceId = "shared"))

        assertEquals("dedicated", route().voiceId)
        dao.ignoreTtsCastRole(role)
        assertTrue(requireNotNull(dao.addCharacterToCasting(card)).ignored)
        assertEquals(card, dao.getCharacter(characterId))
        assertEquals(
            listOf(characterId, characterId),
            CharacterNameMarks.from(book.bookUrl, dao.getCharacters(workKey))
                .find("沈言卿（青青子衿）").map { it.characterId }
        )
        assertTrue(route().byNarrator)
        assertEquals("shared", route().voiceId)

        dao.restoreTtsCastRole(role.id)
        dao.deleteCharacterCard(card)
        assertNull(dao.getCharacter(characterId))
        assertNull(dao.addCharacterToCasting(card))
        assertEquals("dedicated", route().voiceId)
        val aliasRoute = route(cachedDialogue.copy(speakerName = "青青子衿"))
        assertEquals(role.id, aliasRoute.roleId)
        assertEquals("dedicated", aliasRoute.voiceId)

        // 更换角色引擎只改变自动分配范围，手选与旁白各自独立。
        val other = engine.copy(id = "other", voices = listOf(TtsVoice("dedicated", "另一个同名发音人")))
        TtsEngineStore.saveEngines(listOf(engine, other))
        ReadAloudVoices.choose("", VoiceUse.NARRATOR, VoiceSelection(engine.id, "shared"))
        ReadAloudVoices.chooseRoleEngine("", other.id)
        assertEquals(engine.id, ReadAloudVoices.roleEngine(workKey)?.id)
        val manual = dao.getTtsBindings(workKey).single { it.slot == "all" }
        val staged = manual.copy(slot = "child", bindingMode = BookCharacterTtsBinding.BindingMode.AUTO)
        dao.upsertTtsBinding(staged)
        val child = cachedDialogue.copy(voiceStage = "child")
        ReadAloudVoices.chooseRoleEngine(workKey, null)
        assertEquals(other.id, ReadAloudVoices.roleEngine(workKey)?.id)
        assertEquals(engine.id, route(child).engine.id)
        assertEquals("dedicated", route(child).voiceId)
        assertEquals("shared", ReadAloudVoices.playback(workKey, multi = true).engine?.activeVoiceId)
        dao.deleteTtsBinding(workKey, manual.targetType, role.id, manual.engineId)
        assertTrue(route(child).needsAssignment)
        assertEquals(staged, dao.getTtsBindings(workKey).single())
        ReadAloudVoices.chooseRoleEngine(workKey, engine.id)
        assertEquals("dedicated", route(child).voiceId)
    }
}
