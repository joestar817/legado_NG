package io.legado.app.ui.book.character

import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookTtsCastRole
import org.junit.Assert.assertEquals
import org.junit.Test

class BookCharacterFormTest {

    @Test
    fun editingExistingCharacterKeepsPortraitInTheDraft() {
        val uri = "file:///character-portraits/portrait-test.image"
        val character = BookCharacter(name = "比比东", portraitUri = uri)
        assertEquals(uri, initialCharacterFormValue(character, null).portraitUri)
    }

    @Test
    fun editingIntroPreservesAnUnclassifiedLegacyRoleTag() {
        val original = BookCharacter(name = "陈升", roleTag = "male_support", intro = "旧介绍")
        val draft = initialCharacterFormValue(original, null).copy(intro = "新介绍")

        assertEquals("male_support", draft.roleTag)
        assertEquals(null, BookCharacter.RoleTag.assigned(draft.roleTag))
    }

    @Test
    fun missingPortraitInFormOnlyClearsSavedImageOnExplicitRemoval() {
        val previous = "file:///character-portraits/portrait-test.image"
        val draft = initialCharacterFormValue(BookCharacter(portraitUri = previous), null)
        assertEquals(false, draft.changesPortrait(previous))
        assertEquals(false, draft.copy(portraitUri = null).changesPortrait(previous))
        assertEquals(true, draft.copy(portraitUri = null, clearPortrait = true).changesPortrait(previous))
        assertEquals(true, draft.copy(portraitUri = "content://gallery/new").changesPortrait(previous))
    }

    @Test
    fun cardCreatedFromCastingKeepsGenderAndStartsWithoutRoleTag() {
        val castRole = BookTtsCastRole(name = "沈言卿", gender = BookCharacter.Gender.FEMALE)

        val draft = initialCharacterFormValue(null, castRole)

        assertEquals(BookCharacter.Gender.FEMALE, draft.gender)
        assertEquals(BookCharacter.RoleTag.UNKNOWN, draft.roleTag)
    }

    @Test
    fun promotionAbsorbsTemporaryNameAndAliases() {
        assertEquals(
            listOf("青青子衿", "言卿"),
            mergePromotedAliases(
                canonicalName = "沈言卿",
                formAliases = listOf("青青子衿"),
                castRole = BookTtsCastRole(
                    name = "青青子衿",
                    aliasesJson = "[\"言卿\",\"沈言卿\"]"
                )
            )
        )
    }
}
