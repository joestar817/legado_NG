package io.legado.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.data.entities.BookTtsCastRoleContribution
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BookCharacterDaoTest {

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun creatingCardFromCastRoleKeepsExistingVoiceAndContributions() {
        val workKey = "测试书\n作者"
        val dao = db.bookCharacterDao
        dao.insertProfile(BookCharacterProfile(workKey = workKey))
        val characterId = dao.insertCharacter(BookCharacter(workKey = workKey, name = "沈言卿"))
        val roleId = dao.upsertTtsCastRole(BookTtsCastRole(workKey = workKey, name = "青青子衿"))
        val role = dao.getTtsCastRole(roleId)!!
        dao.upsertTtsCastRoleContribution(
            BookTtsCastRoleContribution(
                workKey = workKey,
                chapterIndex = 9,
                roleId = roleId,
                cacheKey = "chapter-9",
                cacheRevision = 1L
            )
        )
        dao.upsertTtsBinding(
            BookCharacterTtsBinding.castRole(workKey, roleId).apply {
                engineId = "engine"
                voiceId = "voice"
            }
        )

        dao.linkTtsCastRoleToCharacter(role, characterId)

        assertEquals(characterId, dao.getTtsCastRole(roleId)?.linkedCharacterId)
        assertEquals(
            listOf(9),
            dao.getTtsCastRoleContributions(roleId).map { it.chapterIndex }
        )
        assertEquals(
            Triple(BookCharacterTtsBinding.TargetType.CAST_ROLE, roleId, "voice"),
            dao.getTtsBindings(workKey).single().let { Triple(it.targetType, it.targetId, it.voiceId) }
        )
    }

    @Test
    fun deletingCharacterCardDetachesCastRoleAndPreservesEveryEngineBinding() {
        val workKey = "测试书\n作者"
        val dao = db.bookCharacterDao
        dao.insertProfile(BookCharacterProfile(workKey = workKey))
        val characterId = dao.insertCharacter(BookCharacter(workKey = workKey, name = "沈言卿"))
        val character = dao.getCharacter(characterId)!!
        dao.updateCharacterCount(workKey)
        val roleId = requireNotNull(dao.addCharacterToCasting(character)).id
        val voiceIds = mapOf("local" to "local-voice", "remote" to "remote-voice")
        val bindings = voiceIds.map { (engine, voice) ->
            BookCharacterTtsBinding.castRole(workKey, roleId).apply {
                engineId = engine
                voiceId = voice
            }
        }
        bindings.forEach { dao.upsertTtsBinding(it) }

        dao.deleteCharacterCard(character)

        assertNull(dao.getCharacter(characterId))
        assertNull(requireNotNull(dao.getTtsCastRole(roleId)).linkedCharacterId)
        assertEquals(0, dao.getProfile(workKey)?.characterCount)
        assertEquals(bindings.toSet(), dao.getTtsBindings(workKey).toSet())
    }
}
