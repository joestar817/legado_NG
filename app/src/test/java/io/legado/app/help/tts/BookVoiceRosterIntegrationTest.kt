package io.legado.app.help.tts

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import io.legado.app.constant.PreferKey
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.help.ai.AiBuiltinFeature
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.AiModel
import io.legado.app.help.ai.AiModelInfo
import io.legado.app.help.ai.AiModelValue
import io.legado.app.help.ai.AiProviderSetting
import io.legado.app.help.ai.AiProviderStore
import io.legado.app.help.ai.AiProviderType
import io.legado.app.help.ai.AiTtsStoryboardHelper
import io.legado.app.help.ai.modelConfigurationKey
import io.legado.app.help.ai.withFetchedModels
import io.legado.app.ui.book.character.StoryboardSegment
import io.legado.app.ui.book.character.StoryboardSegmentType
import io.legado.app.ui.book.read.CharacterNameMarks
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.appCtx
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class BookVoiceRosterIntegrationTest {
    private fun withVoiceDatabase(test: (AppDatabase) -> Unit) {
        val delegate = Class.forName("io.legado.app.data.AppDatabaseKt")
            .getDeclaredField("appDb\$delegate").apply { isAccessible = true }.get(null)
        val databaseValue = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
        val previousDatabase = databaseValue.get(delegate)
        val previousEngineConfig = appCtx.getPrefString(PreferKey.ttsEngineV2SettingsJson)
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        databaseValue.set(delegate, db)
        try {
            test(db)
        } finally {
            TtsEngineStore.saveEngines(emptyList())
            appCtx.putPrefString(PreferKey.ttsEngineV2SettingsJson, previousEngineConfig)
            databaseValue.set(delegate, previousDatabase)
            db.close()
        }
    }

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
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            val body = JsonParser.parseString(exchange.requestBody.bufferedReader().use { it.readText() }).asJsonObject
            val model = body.get("model").asString
            requests.add(model to body.get("reasoning_effort")?.asString)
            val scenes = """{"scenes":[{"sceneId":"s1","title":"雨后","startParagraphIndex":0,"endParagraphIndex":0}]}"""
            val response = """{"model":"$model","choices":[{"finish_reason":"stop","message":
                {"role":"assistant","content":${com.google.gson.JsonPrimitive(scenes)}}}]}""".toByteArray()
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            val provider = AiProviderSetting(
                id = "storyboard-fixture", name = "Fixture", type = AiProviderType.OPENAI,
                builtIn = false, apiKey = "fixture", baseUrl = "http://127.0.0.1:${server.address.port}/v1",
            )
            val info = AiModelInfo(
                provider.modelConfigurationKey(), reasoning = AiModelValue(true),
                inputModalities = AiModelValue(listOf("text")), outputModalities = AiModelValue(listOf("text")),
                effortLevels = AiModelValue(listOf("none", "high")),
            )
            AiProviderStore.saveProvider(provider.withFetchedModels(
                listOf(AiModel("first", modelInfo = info), AiModel("second", modelInfo = info))
            ))
            AiConfig.saveReadAloudStoryboardModel(provider.id, "first")
            AiBuiltinFeature.READ_ALOUD.reasoningChoice = "high"
            fun read(onCold: () -> Unit = {}) = runBlocking {
                AiTtsStoryboardHelper.getOrGenerate(book, 0, "雨后", "雨停了。", emptyList(), onCold)
            }
            read { AiConfig.saveReadAloudStoryboardModel(provider.id, "second") }
            read()
            AiConfig.saveReadAloudStoryboardModel(provider.id, "first")
            read { error("原模型的分镜应命中缓存") }
            assertEquals(listOf("first" to "none", "second" to "none"), requests.toList())
        } finally {
            server.stop(0)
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
