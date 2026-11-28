package io.legado.app.help.tts

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.constant.PreferKey
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.character.StoryboardSegment
import io.legado.app.ui.book.character.StoryboardSegmentType
import io.legado.app.ui.book.read.CharacterNameMarks
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.appCtx

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class BookVoiceRosterIntegrationTest {
    @Test
    fun rosterControlsVoiceIndependentlyOfTheCharacterCard() {
        val delegate = Class.forName("io.legado.app.data.AppDatabaseKt")
            .getDeclaredField("appDb\$delegate").apply { isAccessible = true }.get(null)
        val databaseValue = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
        val previousDatabase = databaseValue.get(delegate)
        val previousEngineId = AppConfig.multiRoleTtsEngineId
        val previousFemaleVoiceId = AppConfig.defaultDialogueFemaleTtsVoiceId
        val previousEngineConfig = appCtx.getPrefString(PreferKey.ttsEngineV2SettingsJson)
        val engine = TtsEngineSetting(
            id = "roster-test",
            name = "测试引擎",
            type = TtsEngineType.SCRIPT,
            voices = listOf(TtsVoice("shared", "女对白"), TtsVoice("dedicated", "专属音色"))
        )
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        databaseValue.set(delegate, db)
        try {
            AppConfig.multiRoleTtsEngineId = engine.id
            AppConfig.defaultDialogueFemaleTtsVoiceId = "shared"
            TtsEngineStore.saveEngines(listOf(engine))
            val book = Book(bookUrl = "roster-test-book", name = "测试书", author = "测试作者")
            val workKey = BookCharacterProfile.workKey(book.name, book.author)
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
                requireNotNull(ReadAloudTtsRouter.create(book)).route(segment, engine)

            assertEquals("dedicated", route().voiceId)
            dao.ignoreTtsCastRole(role)
            assertTrue(requireNotNull(dao.addCharacterToCasting(card)).ignored)
            assertEquals(card, dao.getCharacter(characterId))
            assertEquals(
                listOf(characterId, characterId),
                CharacterNameMarks.from(book.bookUrl, dao.getCharacters(workKey))
                    .find("沈言卿（青青子衿）").map { it.characterId }
            )
            assertEquals(ReadAloudTtsRouter.RouteKind.DIALOGUE_FALLBACK, route().kind)
            assertEquals("shared", route().voiceId)

            dao.restoreTtsCastRole(role.id)
            dao.deleteCharacterCard(card)
            assertNull(dao.getCharacter(characterId))
            assertNull(dao.addCharacterToCasting(card))
            assertEquals("dedicated", route().voiceId)
            val aliasRoute = route(cachedDialogue.copy(speakerName = "青青子衿"))
            assertEquals(ReadAloudTtsRouter.RouteKind.CAST_ROLE, aliasRoute.kind)
            assertEquals("dedicated", aliasRoute.voiceId)
        } finally {
            TtsEngineStore.saveEngines(emptyList())
            appCtx.putPrefString(PreferKey.ttsEngineV2SettingsJson, previousEngineConfig)
            AppConfig.multiRoleTtsEngineId = previousEngineId
            AppConfig.defaultDialogueFemaleTtsVoiceId = previousFemaleVoiceId
            databaseValue.set(delegate, previousDatabase)
            db.close()
        }
    }
}
