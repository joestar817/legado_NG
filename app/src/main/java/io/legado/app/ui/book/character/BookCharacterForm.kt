package io.legado.app.ui.book.character

import android.content.Context
import android.net.Uri
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.ui.book.read.CharacterCardSelection
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import java.io.File

data class BookCharacterFormValue(
    val name: String,
    val aliases: List<String>,
    val gender: String,
    val roleTag: String,
    val intro: String?,
    val imagePrompt: String? = null,
    val portraitUri: String? = null,
    val clearPortrait: Boolean = false,
    val album: CharacterPortraitAlbum? = null,
    val initialTitle: String? = null,
    val initialDescription: String? = null,
    val suggestedPortraitStyleId: String? = null,
    val avatarUri: String? = null,
) {
    internal fun changesPortrait(previousUri: String?): Boolean =
        if (portraitUri == null) clearPortrait && previousUri != null else portraitUri != previousUri
}

internal fun initialCharacterFormValue(
    character: BookCharacter?,
    castRole: BookTtsCastRole?
): BookCharacterFormValue {
    if (character != null) {
        return BookCharacterFormValue(
            name = character.name,
            aliases = character.aliases(),
            gender = character.gender.takeIf { it in BookCharacterLabels.genderValues }
                ?: BookCharacter.Gender.UNKNOWN,
            roleTag = character.roleTag,
            intro = character.displayIntro(),
            imagePrompt = character.imagePrompt,
            portraitUri = character.portraitUri,
            album = character.portraitAlbum(),
            initialTitle = character.initialPortraitTitle,
            initialDescription = character.initialPortraitDescription,
            suggestedPortraitStyleId = character.suggestedPortraitStyleId,
            avatarUri = character.avatarUri,
        )
    }
    if (castRole != null) {
        return BookCharacterFormValue(
            name = castRole.name,
            aliases = GSON.fromJsonObject<List<String>>(castRole.aliasesJson)
                .getOrNull()
                .orEmpty(),
            gender = castRole.gender.takeIf { it in BookCharacterLabels.genderValues }
                ?: BookCharacter.Gender.UNKNOWN,
            roleTag = BookCharacter.RoleTag.UNKNOWN,
            intro = null,
        )
    }
    return BookCharacterFormValue(
        name = "",
        aliases = emptyList(),
        gender = BookCharacter.Gender.UNKNOWN,
        roleTag = BookCharacter.RoleTag.UNKNOWN,
        intro = null,
    )
}

internal fun parseCharacterAliases(raw: String): List<String> = raw
    .split(",", "，", "/", "、")
    .map(String::trim)
    .filter(String::isNotEmpty)
    .distinct()

object BookCharacterEditor {
    internal suspend fun saveAlbum(context: Context, character: BookCharacter, next: CharacterPortraitAlbum): BookCharacter {
        val old = character.portraitAlbum()
        val prepared = PreparedPortraitAlbum.prepare(context, old, next)
        val dao = appDb.bookCharacterDao
        val saved = try {
            appDb.runInTransaction<BookCharacter> {
                val latest = checkNotNull(dao.getCharacter(character.id))
                check(latest.workKey == character.workKey && latest.portraitAlbum() == old) {
                    context.getString(R.string.ai_character_card_existing_changed)
                }
                latest.applyAlbum(prepared.album)
                latest.updatedAt = System.currentTimeMillis()
                dao.updateCharacter(latest)
                dao.updateCharacterCount(latest.workKey, latest.updatedAt)
                latest
            }
        } catch (failure: Exception) {
            prepared.rollback()
            throw failure
        }
        old.cleanRemoved(context, prepared.album)
        return saved
    }

    suspend fun save(
        context: Context,
        workKey: String,
        current: BookCharacter?,
        castRole: BookTtsCastRole?,
        value: BookCharacterFormValue,
        generatedFor: Book? = null,
    ): Long {
        val oldAlbum = current?.portraitAlbum() ?: CharacterPortraitAlbum()
        val nextAlbum = value.album ?: when {
            !value.changesPortrait(current?.portraitUri) -> oldAlbum
            value.portraitUri != null -> oldAlbum.add(CharacterPortrait(value.portraitUri, value.initialTitle.orEmpty()))
            else -> oldAlbum.cover?.let { oldAlbum.remove(it.id) } ?: oldAlbum
        }
        val prepared = if (oldAlbum == nextAlbum) null else PreparedPortraitAlbum.prepare(context, oldAlbum, nextAlbum)
        val now = System.currentTimeMillis()
        val mergedAliases = mergePromotedAliases(value.name, value.aliases, castRole)
        val dao = appDb.bookCharacterDao
        var avatarFile: File? = null
        val savedId = try {
            val nextAvatarUri = value.avatarUri?.takeIf { it != current?.avatarUri }?.let { selection ->
                checkNotNull(BookCharacterPortraitDraftFiles.stagedFile(context, selection))
                val file = BookCharacterPortraits.copyFrom(context, selection)
                avatarFile = file
                Uri.fromFile(file).toString()
            }
            appDb.runInTransaction<Long> {
                val stored = current?.let {
                    val character = dao.getCharacter(it.id)
                    if (generatedFor != null && character != it) {
                        error(context.getString(R.string.ai_character_card_existing_changed))
                    }
                    checkNotNull(character).also { check(it.workKey == workKey) }
                }
                if (prepared != null && stored != null && stored.portraitAlbum() != oldAlbum) {
                    error(context.getString(R.string.ai_character_card_existing_changed))
                }
                if (nextAvatarUri != null && stored?.avatarUri != current?.avatarUri) {
                    error(context.getString(R.string.ai_character_card_existing_changed))
                }
                if (generatedFor != null) {
                    check(BookCharacterProfile.workKey(generatedFor.name, generatedFor.author) == workKey)
                    val conflict = CharacterCardSelection.generatedSaveConflict(
                        name = value.name,
                        aliases = mergedAliases,
                        existing = stored,
                        characters = dao.getCharacters(workKey),
                    )
                    check(conflict == null) {
                        context.getString(R.string.ai_character_card_name_conflict, conflict?.name)
                    }
                    dao.getOrCreateProfile(generatedFor.name, generatedFor.author, generatedFor.bookUrl)
                }
                val item = (stored?.copy() ?: BookCharacter(
                    workKey = workKey,
                    createdAt = now,
                    source = if (generatedFor == null) BookCharacter.Source.MANUAL else BookCharacter.Source.AI,
                )).apply {
                    name = value.name
                    gender = value.gender
                    roleTag = value.roleTag
                    identity = null
                    aliasesJson = mergedAliases.takeIf { it.isNotEmpty() }?.let(GSON::toJson)
                    intro = value.intro
                    imagePrompt = value.imagePrompt?.trim()?.ifBlank { null }
                    initialPortraitTitle = value.initialTitle
                    initialPortraitDescription = value.initialDescription
                    suggestedPortraitStyleId = value.suggestedPortraitStyleId
                    if (nextAvatarUri != null) avatarUri = nextAvatarUri
                    prepared?.let { applyAlbum(it.album) }
                    shortIntro = null
                    updatedAt = now
                }
                val id = when {
                    item.id > 0L -> {
                        dao.updateCharacter(item)
                        item.id
                    }
                    else -> dao.insertManualCharacter(item)
                }
                castRole?.let { dao.linkTtsCastRoleToCharacter(it, id) }
                dao.updateCharacterCount(workKey, now)
                id
            }
        } catch (error: Exception) {
            prepared?.rollback()
            avatarFile?.delete()
            throw error
        }
        prepared?.let { oldAlbum.cleanRemoved(context, it.album) }
        if (avatarFile != null) {
            runCatching { BookCharacterPortraits.discardIfUnreferenced(context, current?.avatarUri) }
        }
        return savedId
    }
}

internal fun mergePromotedAliases(
    canonicalName: String,
    formAliases: List<String>,
    castRole: BookTtsCastRole?
): List<String> = buildList {
    addAll(formAliases)
    castRole?.let { role ->
        add(role.name)
        addAll(
            GSON.fromJsonObject<List<String>>(role.aliasesJson)
                .getOrNull()
                .orEmpty()
        )
    }
}.map(String::trim)
    .filter { it.isNotBlank() && !it.equals(canonicalName.trim(), ignoreCase = true) }
    .distinctBy { it.lowercase() }

internal fun BookCharacter.aliases(): List<String> {
    return aliasesJson?.let { GSON.fromJsonObject<List<String?>>(it).getOrNull() }
        ?.filterNotNull().orEmpty()
}
