package io.legado.app.help.tts

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.JsonParser
import io.legado.app.constant.PreferKey
import io.legado.app.data.AppDatabase
import io.legado.app.data.DatabaseMigrations
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.TtsReadingProfile
import io.legado.app.ui.book.character.StoryboardSegment
import io.legado.app.ui.book.character.StoryboardSegmentType
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.appCtx
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = InterfaceFontTestApplication::class)
class BookVoiceRosterMigrationTest {
    private val book = Book(bookUrl = "migration-book", name = "测试书", author = "测试作者")
    private val workKey = BookCharacterProfile.workKey(book.name, book.author)
    private val engine = TtsEngineSetting(
        id = "legacy-engine",
        name = "旧引擎",
        type = TtsEngineType.SCRIPT,
        voices = listOf("default", "guard", "teacher", "blocked", "alternate").map { TtsVoice(it, it) },
    )

    @Test
    fun releaseUpgradeKeepsBookNarratorIndependentOfCharactersAndDefaults() = withMigratedDatabase(120, {
        card(101, "阿护")
        voice("character", 101, "guard")
        voice("narrator", 0, "teacher")
    }) { db ->
        val dao = db.ttsReadingProfileDao
        assertEquals(TtsReadingProfile(workKey, narratorEngine = engine.id, narratorVoice = "teacher"),
            dao.profile(workKey))
        assertNull(dao.profile(""))
        assertEquals(ReadingVoiceDefaults.narrator, ReadAloudVoices.choice("other", VoiceUse.NARRATOR))

        val global = VoiceSelection(engine.id, "alternate")
        ReadAloudVoices.choose("", VoiceUse.NARRATOR, global)
        assertEquals(global, ReadAloudVoices.choice("other", VoiceUse.NARRATOR))
        assertEquals(VoiceSelection(engine.id, "teacher"), ReadAloudVoices.choice(workKey, VoiceUse.NARRATOR))
        ReadAloudVoices.chooseRoleEngine(workKey, engine.id)
        assertEquals("teacher", ReadAloudVoices.playback(workKey, multi = true).engine?.activeVoiceId)
        assertEquals("guard", routedVoice("阿护", cardId = 101))

        ReadAloudVoices.choose(workKey, VoiceUse.NARRATOR, null)
        assertEquals(global, ReadAloudVoices.choice(workKey, VoiceUse.NARRATOR))
        assertEquals("guard", routedVoice("阿护", cardId = 101))
    }

    @Test
    fun onlyUnambiguousManualBookNarratorsBecomeOverrides() = withMigratedDatabase(126, {
        execSQL("INSERT INTO bookCharacterProfiles(workKey) VALUES (''),('tie'),('auto'),('blank'),('missing'),('other')")
        execSQL("""
            INSERT INTO bookCharacterTtsBindings
                (workKey, targetType, targetId, engineId, voiceId, bindingMode, updatedAt)
            VALUES ('', 'narrator', 0, 'A', 'global', 'manual', 1),
                   ('tie', 'narrator', 0, 'A', 'first', 'manual', 2),
                   ('tie', 'narrator', 0, 'B', 'second', 'manual', 2),
                   ('auto', 'narrator', 0, 'A', 'auto', 'auto', 3),
                   ('blank', 'narrator', 0, 'A', ' ', 'manual', 4),
                   ('missing', 'narrator', 0, 'A', NULL, 'manual', 4),
                   ('other', 'dialogue_male', 0, 'A', 'male', 'manual', 5),
                   ('other', 'narrator', 0, 'B', 'new', 'manual', 6),
                   ('other', 'narrator', 0, 'A', 'old', 'manual', 1)
        """.trimIndent())
    }) { db ->
        val dao = db.ttsReadingProfileDao
        listOf("", workKey, "tie", "auto", "blank", "missing").forEach { assertNull(dao.profile(it)) }
        assertEquals(TtsReadingProfile("other", narratorEngine = "B", narratorVoice = "new"), dao.profile("other"))
    }

    @Test
    fun sameNameOwnedByAnotherCardDoesNotMergeTheirManualVoices() = withMigratedDatabase(121, {
        card(101, "阿护")
        card(102, "先生")
        card(103, "阿护（2）")
        role(501, "阿护", cardId = 102)
        voice("character", 101, "guard", style = """{"angry":"low"}""")
        voice("character", 102, "teacher")
    }) { db ->
        ReadAloudVoices.chooseRoleEngine(workKey, engine.id)
        val dao = db.bookCharacterDao
        val guard = requireNotNull(dao.getTtsCastRoleLinkedToCharacter(workKey, 101))
        assertEquals("阿护（3）", guard.name)
        assertEquals(501L, dao.getTtsCastRoleLinkedToCharacter(workKey, 102)?.id)
        assertEquals("""{"angry":"low"}""", dao.getTtsBindings(workKey).single { it.targetId == guard.id }.emotionStyleMapJson)
        assertEquals("guard", routedVoice("阿护", cardId = 101))
        assertEquals("guard", routedVoice("阿护"))
        assertEquals("teacher", routedVoice("先生", cardId = 102))
        assertEquals("teacher", routedVoice("阿护", roleId = 501))
    }

    @Test
    fun nameAndLinkedBlacklistConflictsKeepManualVoicesAndBlockedRoleIds() = withMigratedDatabase(122, {
        card(101, "阿护")
        card(102, "先生")
        card(103, "路人", enabled = false)
        role(501, "阿护", ignored = true)
        role(502, "先生的别称", cardId = 102, ignored = true)
        role(503, "路人", cardId = 103)
        voice("character", 101, "guard")
        voice("character", 102, "teacher")
        voice("character", 103, "alternate")
        voice("cast_role", 501, "blocked")
        voice("cast_role", 502, "blocked")
    }) { db ->
        ReadAloudVoices.chooseRoleEngine(workKey, engine.id)
        val dao = db.bookCharacterDao
        assertTrue(dao.getTtsCastRole(501)!!.ignored)
        assertTrue(dao.getTtsCastRole(502)!!.ignored)
        assertNull(dao.getTtsCastRole(502)!!.linkedCharacterId)
        assertTrue(dao.getCharacter(103)!!.enabled)
        assertTrue(dao.getTtsCastRole(503)!!.ignored)
        assertFalse(dao.getTtsCastRoleLinkedToCharacter(workKey, 101)!!.ignored)
        assertFalse(dao.getTtsCastRoleLinkedToCharacter(workKey, 102)!!.ignored)
        assertEquals("guard", routedVoice("阿护"))
        assertEquals("guard", routedVoice("阿护", cardId = 101, roleId = 501))
        assertEquals("teacher", routedVoice("先生", cardId = 102, roleId = 502))
        assertEquals("default", routedVoice("阿护", roleId = 501))
        assertEquals("default", routedVoice("先生的别称", roleId = 502))
        assertEquals("default", routedVoice("路人", cardId = 103))
        assertEquals(listOf("alternate", "blocked", "blocked", "guard", "teacher"),
            dao.getTtsBindings(workKey).mapNotNull { it.voiceId }.sorted())
    }

    @Test
    fun conflictingExplicitChoicesStayAddressableAndManualChoiceBeatsAutomatic() = withMigratedDatabase(122, {
        card(101, "阿护")
        card(102, "先生")
        role(501, "阿护", cardId = 101)
        role(502, "先生")
        voice("character", 101, "guard")
        voice("cast_role", 501, "alternate")
        voice("character", 102, "teacher", mode = "auto")
        voice("cast_role", 502, null, mode = "inherit")
    }) { db ->
        ReadAloudVoices.chooseRoleEngine(workKey, engine.id)
        val dao = db.bookCharacterDao
        assertNull(dao.getTtsCastRole(501)!!.linkedCharacterId)
        assertEquals("guard", routedVoice("阿护", cardId = 101))
        assertEquals("alternate", routedVoice("阿护", roleId = 501))
        assertEquals(502L, dao.getTtsCastRoleLinkedToCharacter(workKey, 102)?.id)
        val inheritance = dao.previousTtsBindings(workKey).single { it.targetId == 502L }
        assertTrue(dao.getTtsBindings(workKey).single { it.targetId == 502L }.pending)
        assertEquals("inherit", inheritance.bindingMode)
        assertNull(inheritance.voiceId)
    }

    private fun routedVoice(name: String, cardId: Long? = null, roleId: Long? = null): String? =
        requireNotNull(ReadAloudTtsRouter.create(book)).route(
            StoryboardSegment(
                type = StoryboardSegmentType.DIALOGUE,
                paragraphIndex = 0,
                text = "好。",
                speakerName = name,
                speakerId = cardId,
                castRoleId = roleId,
                evidence = "",
                speakerGender = StoryboardSegment.SpeakerGender.FEMALE,
            ),
            engine.copy(activeVoiceId = "default"),
        ).takeUnless { it.bindingUnavailable }?.voiceId

    @Test
    fun confirmedSingleSourcePreservesItsEngineAndIndependentVoices() = withMigratedDatabase(127, {
        execSQL("INSERT INTO ttsVoicePools VALUES ('p','一',0),('q','二',1)")
        execSQL("INSERT INTO ttsPoolMembers VALUES ('p','A','v',0),('q','B','v',0)")
        execSQL("INSERT INTO ttsReadingProfiles(workKey,confirmed,singleEngine,singleVoice,singleRemoved," +
            "narratorEngine,narratorVoice,narratorRemoved) VALUES ('',1,'N','v',0,NULL,NULL,0)," +
            "('one',1,NULL,NULL,0,'N','v',0),('both',1,NULL,NULL,0,NULL,NULL,0)")
        execSQL("INSERT INTO ttsSelectedPools VALUES ('','p'),('one','p'),('both','p'),('both','q')")
    }) { db ->
        val dao = db.ttsReadingProfileDao
        assertEquals("A", dao.profile("one")?.roleEngine)
        assertEquals("N", dao.profile("one")?.narratorEngine)
        assertEquals("v", dao.profile("one")?.narratorVoice)
        assertEquals("N", dao.profile("")?.singleEngine)
        assertNull(dao.profile("")?.roleEngine)
        assertNull(dao.profile("both")?.roleEngine)
        db.openHelper.readableDatabase.query(
            "SELECT name FROM sqlite_master WHERE name IN ('ttsVoicePools','ttsPoolMembers','ttsSelectedPools')"
        ).use { assertFalse(it.moveToFirst()) }
    }

    private fun withMigratedDatabase(
        version: Int,
        seed: SupportSQLiteDatabase.() -> Unit,
        check: (AppDatabase) -> Unit,
    ) {
        val context = RuntimeEnvironment.getApplication()
        val dbName = "casting-migration-$version.db"
        context.deleteDatabase(dbName)
        val schema = "schemas/io.legado.app.data.AppDatabase/$version.json"
        val schemaFile = File(schema).takeIf(File::isFile) ?: File("app/$schema")
        val database = JsonParser.parseString(schemaFile.readText()).asJsonObject.getAsJsonObject("database")
        FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        database.getAsJsonArray("entities").forEach { item ->
                            val entity = item.asJsonObject
                            val table = entity.get("tableName").asString
                            db.execSQL(entity.get("createSql").asString.replace("\${TABLE_NAME}", table))
                            entity.getAsJsonArray("indices")?.forEach { index ->
                                db.execSQL(index.asJsonObject.get("createSql").asString.replace("\${TABLE_NAME}", table))
                            }
                        }
                        database.getAsJsonArray("views").forEach { item ->
                            val view = item.asJsonObject
                            val name = view.get("viewName").asString
                            db.execSQL(view.get("createSql").asString.replace("\${VIEW_NAME}", name))
                        }
                        database.getAsJsonArray("setupQueries").forEach { db.execSQL(it.asString) }
                        db.execSQL("INSERT INTO bookCharacterProfiles(workKey) VALUES (?)", arrayOf(workKey))
                        db.seed()
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                        error("Legacy fixture should only create its own version")
                }).build(),
        ).use { it.writableDatabase }
        val delegate = Class.forName("io.legado.app.data.AppDatabaseKt")
            .getDeclaredField("appDb\$delegate").apply { isAccessible = true }.get(null)
        val field = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
        val previousDatabase = field.get(delegate)
        val previousEngines = appCtx.getPrefString(PreferKey.ttsEngineV2SettingsJson)
        val migrated = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*DatabaseMigrations.migrations).allowMainThreadQueries().build()
        field.set(delegate, migrated)
        try {
            TtsEngineStore.saveEngines(listOf(engine))
            assertEquals(128, migrated.openHelper.writableDatabase.version)
            migrated.openHelper.writableDatabase.query("PRAGMA foreign_key_check").use {
                assertFalse(it.moveToFirst())
            }
            check(migrated)
        } finally {
            TtsEngineStore.saveEngines(emptyList())
            appCtx.putPrefString(PreferKey.ttsEngineV2SettingsJson, previousEngines)
            field.set(delegate, previousDatabase)
            migrated.close()
            context.deleteDatabase(dbName)
        }
    }

    private fun SupportSQLiteDatabase.card(id: Long, name: String, enabled: Boolean = true) {
        execSQL("INSERT INTO bookCharacters(id, workKey, name, gender, enabled) VALUES (?, ?, ?, 'female', ?)",
            arrayOf<Any>(id, workKey, name, if (enabled) 1 else 0))
    }

    private fun SupportSQLiteDatabase.role(id: Long, name: String, cardId: Long? = null, ignored: Boolean = false) {
        execSQL("INSERT INTO bookTtsCastRoles(id, workKey, name, linkedCharacterId, ignored) VALUES (?, ?, ?, ?, ?)",
            arrayOf<Any?>(id, workKey, name, cardId, if (ignored) 1 else 0))
    }

    private fun SupportSQLiteDatabase.voice(type: String, id: Long, voice: String?, mode: String = "manual", style: String = "{}") {
        execSQL("INSERT INTO bookCharacterTtsBindings(workKey, targetType, targetId, engineId, voiceId, bindingMode, emotionStyleMapJson) VALUES (?, ?, ?, ?, ?, ?, ?)",
            arrayOf<Any?>(workKey, type, id, engine.id, voice, mode, style))
    }
}
