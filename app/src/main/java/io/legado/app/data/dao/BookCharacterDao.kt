package io.legado.app.data.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.data.entities.BookTtsCastRoleContribution
import io.legado.app.data.entities.BookTtsVoiceChapter
import io.legado.app.data.entities.BookTtsVoiceEvent
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import kotlinx.coroutines.flow.Flow

@Dao
interface BookCharacterDao {

    @Query("select * from bookCharacterProfiles where workKey = :workKey")
    fun getProfile(workKey: String): BookCharacterProfile?

    @Query("select * from bookCharacterProfiles where workKey = :workKey")
    fun flowProfile(workKey: String): Flow<BookCharacterProfile?>

    @Query("select * from bookCharacterProfiles")
    fun getProfiles(): List<BookCharacterProfile>

    @Query("select * from bookCharacters where workKey = :workKey order by sortOrder asc, id asc")
    fun getCharacters(workKey: String): List<BookCharacter>

    @Query("select * from bookCharacters where workKey = :workKey order by sortOrder asc, id asc")
    fun flowCharacters(workKey: String): Flow<List<BookCharacter>>

    @Query("select * from bookCharacterTtsBindings where workKey = :workKey and archived = ''")
    fun getTtsBindings(workKey: String): List<BookCharacterTtsBinding>

    @Query("SELECT * FROM bookCharacterTtsBindings WHERE workKey = :workKey AND archived != '' AND targetType = 'cast_role'")
    fun previousTtsBindings(workKey: String): List<BookCharacterTtsBinding>

    @Query("select * from bookCharacterTtsBindings where workKey = :workKey and archived = ''")
    fun flowTtsBindings(workKey: String): Flow<List<BookCharacterTtsBinding>>

    @Query("SELECT * FROM bookTtsVoiceChapters WHERE bookUrl = :bookUrl AND chapterIndex = :index")
    fun voiceChapter(bookUrl: String, index: Int): BookTtsVoiceChapter?

    @Query("""
        SELECT * FROM bookTtsVoiceChapters WHERE bookUrl = :bookUrl AND chapterIndex < :index AND sourceHash LIKE 'facts2:%'
        ORDER BY chapterIndex DESC LIMIT 1
    """)
    fun precedingVoiceChapter(bookUrl: String, index: Int): BookTtsVoiceChapter?

    @Query("""
        SELECT e.* FROM bookTtsVoiceEvents e
        JOIN bookTtsVoiceChapters c ON c.bookUrl = e.bookUrl AND c.chapterIndex = e.chapterIndex
        WHERE e.bookUrl = :bookUrl AND e.chapterIndex < :index AND e.endParagraph IS NULL AND c.sourceHash LIKE 'facts2:%' AND e.chapterIndex = (
            SELECT MAX(prev.chapterIndex) FROM bookTtsVoiceEvents prev
            JOIN bookTtsVoiceChapters pc ON pc.bookUrl = prev.bookUrl AND pc.chapterIndex = prev.chapterIndex
            WHERE pc.sourceHash LIKE 'facts2:%' AND prev.bookUrl = :bookUrl AND prev.roleId = e.roleId
            AND prev.endParagraph IS NULL AND prev.chapterIndex < :index
        ) ORDER BY e.paragraph, e.startOffset
    """)
    fun precedingVoiceEvents(bookUrl: String, index: Int): List<BookTtsVoiceEvent>

    @Query("SELECT * FROM bookTtsVoiceEvents WHERE bookUrl = :bookUrl AND chapterIndex = :index ORDER BY paragraph, startOffset")
    fun voiceEvents(bookUrl: String, index: Int): List<BookTtsVoiceEvent>

    // 只在新旧阶段协议交界处恢复旧版提前关闭的复核，不跨书源、章节替换或断档。
    @Query("""
        SELECT c.* FROM bookTtsVoiceChapters c
        JOIN chapters b ON b.bookUrl = c.bookUrl AND b.url = c.chapterUrl AND b.[index] = c.chapterIndex
        WHERE c.bookUrl = :bookUrl AND c.workKey = :workKey AND c.chapterIndex < :before
          AND c.sourceHash LIKE 'facts2:maturity1:%'
        ORDER BY c.chapterIndex DESC
    """)
    fun legacyVoiceReviews(bookUrl: String, workKey: String, before: Int): List<BookTtsVoiceChapter>

    // 每个书源只取得最新可信的原声参考快照，不读取整本书所有阶段时间线。
    @Query("""
        SELECT c.memo FROM bookTtsVoiceChapters c
        JOIN (
            SELECT bookUrl, MAX(chapterIndex) AS latestIndex FROM bookTtsVoiceChapters
            WHERE workKey = :workKey AND sourceHash LIKE 'facts2:%'
            GROUP BY bookUrl
        ) latest ON latest.bookUrl = c.bookUrl AND latest.latestIndex = c.chapterIndex
        WHERE c.workKey = :workKey AND c.sourceHash LIKE 'facts2:%'
    """)
    fun flowOriginalVoiceMemos(workKey: String): Flow<List<String>>

    data class ActiveVoiceStage(val roleId: Long, val band: String)

    // Only stages referenced by the current trustworthy timeline are active. Legacy binding rows remain for reuse.
    @Query("""
        SELECT DISTINCT e.roleId, e.band FROM bookTtsVoiceEvents e
        JOIN bookTtsVoiceChapters c ON c.bookUrl = e.bookUrl AND c.chapterIndex = e.chapterIndex
        WHERE c.workKey = :workKey AND c.sourceHash LIKE 'facts2:%' AND e.band != 'base'
    """)
    fun activeVoiceStages(workKey: String): List<ActiveVoiceStage>

    @Query("""
        SELECT DISTINCT e.roleId, e.band FROM bookTtsVoiceEvents e
        JOIN bookTtsVoiceChapters c ON c.bookUrl = e.bookUrl AND c.chapterIndex = e.chapterIndex
        WHERE c.workKey = :workKey AND c.sourceHash LIKE 'facts2:%' AND e.band != 'base'
    """)
    fun flowActiveVoiceStages(workKey: String): Flow<List<ActiveVoiceStage>>

    @Insert
    fun insertVoiceChapter(chapter: BookTtsVoiceChapter)

    @Insert
    fun insertVoiceEvents(events: List<BookTtsVoiceEvent>)

    @Query("DELETE FROM bookTtsVoiceChapters WHERE bookUrl = :bookUrl AND chapterIndex >= :fromChapter")
    fun invalidateVoiceChapters(bookUrl: String, fromChapter: Int)

    @Query("UPDATE OR IGNORE bookTtsVoiceEvents SET roleId = :targetId WHERE roleId = :sourceId")
    fun moveVoiceEvents(sourceId: Long, targetId: Long)

    @Query("select * from bookTtsCastRoles where workKey = :workKey order by occurrenceCount desc, id asc")
    fun getTtsCastRoles(workKey: String): List<BookTtsCastRole>

    @Query("select * from bookTtsCastRoles where workKey = :workKey order by occurrenceCount desc, id asc")
    fun flowTtsCastRoles(workKey: String): Flow<List<BookTtsCastRole>>

    @Query("select * from bookTtsCastRoles where workKey = :workKey and name = :name limit 1")
    fun getTtsCastRoleByName(workKey: String, name: String): BookTtsCastRole?

    @Query("select * from bookTtsCastRoles where id = :id")
    fun getTtsCastRole(id: Long): BookTtsCastRole?

    @Query("select * from bookTtsCastRoles where workKey = :workKey and linkedCharacterId = :characterId order by id limit 1")
    fun getTtsCastRoleLinkedToCharacter(workKey: String, characterId: Long): BookTtsCastRole?

    @Query("select * from bookCharacters where id = :id")
    fun getCharacter(id: Long): BookCharacter?

    @Query("select exists(select 1 from bookCharacters where portraitUri = :uri or avatarUri = :uri)")
    fun hasCharacterImageReference(uri: String): Boolean

    @Query("select portraitAlbumJson from bookCharacters where portraitAlbumJson is not null and instr(portraitAlbumJson, :uri) > 0")
    fun albumsMentioningPortrait(uri: String): List<String>

    @Upsert
    fun insertProfile(profile: BookCharacterProfile)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertCharacter(character: BookCharacter): Long

    @Insert
    fun insertManualCharacter(character: BookCharacter): Long

    @Update
    fun updateProfile(profile: BookCharacterProfile)

    @Update
    fun updateCharacter(character: BookCharacter)

    @Update
    fun updateCharacters(vararg characters: BookCharacter)

    @Upsert
    fun upsertTtsBinding(binding: BookCharacterTtsBinding)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertTtsCastRole(role: BookTtsCastRole): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertTtsCastRoleIfMissing(role: BookTtsCastRole): Long

    @Update
    fun updateTtsCastRole(role: BookTtsCastRole)

    @Query("select * from bookTtsCastRoleContributions where workKey = :workKey")
    fun getTtsCastRoleContributions(workKey: String): List<BookTtsCastRoleContribution>

    @Query("select * from bookTtsCastRoleContributions where workKey = :workKey and chapterIndex = :chapterIndex")
    fun getTtsCastRoleContributions(
        workKey: String,
        chapterIndex: Int
    ): List<BookTtsCastRoleContribution>

    @Query("select * from bookTtsCastRoleContributions where roleId = :roleId")
    fun getTtsCastRoleContributions(roleId: Long): List<BookTtsCastRoleContribution>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertTtsCastRoleContribution(contribution: BookTtsCastRoleContribution)

    @Delete
    fun deleteTtsCastRoleContribution(contribution: BookTtsCastRoleContribution)

    @Query("delete from bookTtsCastRoleContributions where workKey = :workKey and chapterIndex = :chapterIndex")
    fun deleteTtsCastRoleContributions(workKey: String, chapterIndex: Int)

    @Query(
        "delete from bookTtsCastRoleContributions " +
            "where workKey = :workKey and chapterIndex = :chapterIndex " +
            "and (cacheKey != :cacheKey or cacheRevision != :cacheRevision)"
    )
    fun deleteStaleTtsCastRoleContributions(
        workKey: String,
        chapterIndex: Int,
        cacheKey: String,
        cacheRevision: Long
    )

    @Delete
    fun deleteCharacter(character: BookCharacter)

    @Delete
    fun deleteTtsCastRole(role: BookTtsCastRole)

    @Query("""
        DELETE FROM bookCharacterTtsBindings WHERE workKey = :workKey AND targetType = :targetType
        AND targetId = :targetId AND engineId = :engineId AND slot = :slot AND archived = ''
    """)
    fun deleteTtsBinding(
        workKey: String, targetType: String, targetId: Long, engineId: String,
        slot: String = BookCharacterTtsBinding.Slot.ALL
    )

    @Query("delete from bookCharacterTtsBindings where workKey = :workKey and targetType = :targetType and targetId = :targetId and archived = ''")
    fun deleteTtsBindings(workKey: String, targetType: String, targetId: Long)

    @Query("update bookTtsCastRoles set ignored = 1, updatedAt = :updatedAt where id = :roleId")
    fun markTtsCastRoleIgnored(roleId: Long, updatedAt: Long = System.currentTimeMillis())

    @Query("update bookTtsCastRoles set ignored = 0, updatedAt = :updatedAt where id = :roleId")
    fun restoreTtsCastRole(roleId: Long, updatedAt: Long = System.currentTimeMillis())

    @Query("delete from bookTtsCastRoles where id = :roleId and ignored = 1")
    fun deleteIgnoredTtsCastRole(roleId: Long): Int

    @Transaction
    fun ignoreTtsCastRole(role: BookTtsCastRole) {
        markTtsCastRoleIgnored(role.id)
    }

    @Transaction
    fun deleteTtsCastRoleWithTts(role: BookTtsCastRole) {
        deleteTtsBindings(
            role.workKey,
            BookCharacterTtsBinding.TargetType.CAST_ROLE,
            role.id
        )
        deleteTtsCastRole(role)
    }

    @Transaction
    fun permanentlyDeleteIgnoredTtsCastRole(roleId: Long): Boolean {
        val role = getTtsCastRole(roleId) ?: return false
        if (!role.ignored) return false
        deleteTtsBindings(
            role.workKey,
            BookCharacterTtsBinding.TargetType.CAST_ROLE,
            role.id
        )
        return deleteIgnoredTtsCastRole(role.id) > 0
    }

    @Transaction
    fun addCharacterToCasting(
        character: BookCharacter,
        source: String = BookTtsCastRole.Source.CHARACTER_POOL
    ): BookTtsCastRole? {
        val card = getCharacter(character.id)?.takeIf { it.workKey == character.workKey }
            ?: return null
        val cardAliases = card.aliasesJson?.let { GSON.fromJsonObject<List<String>>(it).getOrNull() }.orEmpty()
        val roles = getTtsCastRoles(card.workKey)
        val existing = roles.firstOrNull { it.linkedCharacterId == card.id }
            ?: roles.firstOrNull { it.name.equals(card.name, ignoreCase = true) }
            ?: roles.filter { role ->
                role.linkedCharacterId == null && (
                    cardAliases.any { it.equals(role.name, ignoreCase = true) } ||
                        GSON.fromJsonObject<List<String>>(role.aliasesJson).getOrNull().orEmpty()
                            .any { it.equals(card.name, ignoreCase = true) }
                    )
            }.singleOrNull()
        if (existing != null) {
            if (existing.linkedCharacterId != null && existing.linkedCharacterId != card.id) return null
            val updated = existing.withCardAliases(card).copy(
                linkedCharacterId = card.id,
                source = if (source == BookTtsCastRole.Source.CHARACTER_POOL) source else existing.source,
                identityState = BookTtsCastRole.IdentityState.STABLE
            )
            if (updated == existing) return existing
            return updated.copy(updatedAt = System.currentTimeMillis()).also(::updateTtsCastRole)
        }
        val role = BookTtsCastRole(
            workKey = card.workKey,
            name = card.name,
            gender = card.gender,
            aliasesJson = GSON.toJson(cardAliases),
            linkedCharacterId = card.id,
            source = source,
            nameType = BookTtsCastRole.NameType.PROPER_NAME,
            identityEvidence = BookTtsCastRole.Evidence.EXPLICIT,
            genderEvidence = BookTtsCastRole.Evidence.EXPLICIT,
            updatedAt = System.currentTimeMillis()
        )
        val id = insertTtsCastRoleIfMissing(role)
        return if (id > 0) role.copy(id = id) else getTtsCastRoleByName(card.workKey, card.name)
    }

    @Transaction
    fun linkTtsCastRoleToCharacter(role: BookTtsCastRole, characterId: Long) {
        val card = getCharacter(characterId)?.takeIf { it.workKey == role.workKey } ?: return
        val current = getTtsCastRole(role.id)?.takeIf { it.workKey == card.workKey } ?: return
        val linked = getTtsCastRoleLinkedToCharacter(card.workKey, card.id)
        if (linked != null && linked.id != current.id) return
        updateTtsCastRole(current.withCardAliases(card).copy(
            linkedCharacterId = card.id,
            source = BookTtsCastRole.Source.CHARACTER_POOL,
            identityState = BookTtsCastRole.IdentityState.STABLE,
            updatedAt = System.currentTimeMillis()
        ))
    }

    @Query(
        "update bookTtsCastRoles set linkedCharacterId = null, source = 'character_pool' " +
            "where workKey = :workKey and linkedCharacterId = :characterId"
    )
    fun detachTtsCastRoles(workKey: String, characterId: Long)

    @Transaction
    fun deleteCharacterCard(character: BookCharacter) {
        val card = getCharacter(character.id)?.takeIf { it.workKey == character.workKey } ?: return
        getTtsCastRoleLinkedToCharacter(card.workKey, card.id)?.let { role ->
            val updated = role.withCardAliases(card)
            if (role != updated) updateTtsCastRole(updated)
        }
        detachTtsCastRoles(card.workKey, card.id)
        deleteCharacter(card)
        updateCharacterCount(card.workKey)
    }

    private fun BookTtsCastRole.withCardAliases(card: BookCharacter): BookTtsCastRole {
        val roleAliases = GSON.fromJsonObject<List<String>>(aliasesJson).getOrNull().orEmpty()
        val cardAliases = card.aliasesJson?.let { GSON.fromJsonObject<List<String>>(it).getOrNull() }.orEmpty()
        val aliases = (roleAliases + card.name + cardAliases)
            .map(String::trim)
            .filter { it.isNotBlank() && !it.equals(name, ignoreCase = true) }
            .distinctBy { it.lowercase() }
        return copy(aliasesJson = GSON.toJson(aliases))
    }

    @Query("delete from bookCharacterProfiles where workKey = :workKey")
    fun deleteProfile(workKey: String)

    @Query("update bookCharacterProfiles set characterCount = (select count(*) from bookCharacters where workKey = :workKey), updatedAt = :updatedAt where workKey = :workKey")
    fun updateCharacterCount(workKey: String, updatedAt: Long = System.currentTimeMillis())

    @Transaction
    fun getOrCreateProfile(bookName: String, bookAuthor: String, bookUrl: String?): BookCharacterProfile {
        val workKey = BookCharacterProfile.workKey(bookName, bookAuthor)
        val now = System.currentTimeMillis()
        val oldProfile = getProfile(workKey)
        if (oldProfile != null) {
            if (oldProfile.latestBookUrl != bookUrl || oldProfile.bookName != bookName || oldProfile.bookAuthor != bookAuthor) {
                oldProfile.bookName = bookName
                oldProfile.bookAuthor = bookAuthor
                oldProfile.latestBookUrl = bookUrl
                oldProfile.updatedAt = now
                updateProfile(oldProfile)
            }
            return oldProfile
        }
        val profile = BookCharacterProfile(
            workKey = workKey,
            bookName = bookName,
            bookAuthor = bookAuthor,
            latestBookUrl = bookUrl,
            createdAt = now,
            updatedAt = now
        )
        insertProfile(profile)
        return profile
    }
}
