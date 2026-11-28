package io.legado.app.ui.book.character

import io.legado.app.data.entities.BookCharacter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CharacterPortraitAlbumTest {
    @Test fun clearingTheCoverKeepsSavedImagesAndDoesNotPickAReference() {
        val card = BookCharacter(name = "陈升", portraitUri = "old")
        val other = CharacterPortrait("content://gallery/new", "新立绘")
        val album = card.portraitAlbum().add(other)
        card.applyAlbum(album)

        repeat(2) { card.setPortraitCover("") }

        assertNull(card.portraitUri)
        assertNull(card.portraitAlbum().cover)
        assertEquals(album.images, card.portraitAlbum().images)
        card.setPortraitCover(other.uri)
        assertEquals(other, card.portraitAlbum().cover)
        assertEquals(other.uri, card.portraitUri)
        assertEquals(album.images, card.portraitAlbum().images)
    }

    @Test fun legacyBlankUriAndAnExplicitClearCannotCreateAReference() {
        val card = BookCharacter(portraitUri = " ")
        assertEquals(emptyList<CharacterPortrait>(), card.portraitAlbum().images)
        card.applyAlbum(CharacterPortraitAlbum().add(CharacterPortrait("", "")))
        card.setPortraitCover(" ")
        assertNull(card.portraitUri)
        assertEquals(emptyList<CharacterPortrait>(), card.portraitAlbum().images)
    }

    @Test fun existingPortraitBecomesCoverAndSurvivesAppendingAndReordering() {
        val card = BookCharacter(name = "陈升", portraitUri = "old")
        val legacy = card.portraitAlbum()
        val college = CharacterPortrait("new", "大学报到", "白色短袖")
        val album = legacy.add(college).move(college.id, -1)
        assertEquals("old", album.cover?.uri)
        card.applyAlbum(album.copy(coverId = college.id))
        assertEquals("new", card.portraitUri)
        assertEquals(college, card.portraitAlbum().cover)
        assertEquals("old", card.portraitAlbum().remove(college.id).cover?.uri)
        assertNull(legacy.remove(legacy.images.single().id).cover)
    }
}
