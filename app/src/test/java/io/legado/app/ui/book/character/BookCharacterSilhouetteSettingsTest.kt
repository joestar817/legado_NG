package io.legado.app.ui.book.character

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.legado.app.R
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.data.entities.BookCharacter.Gender
import io.legado.app.data.entities.BookCharacter.RoleTag
import io.legado.app.ui.book.character.BookCharacterSilhouetteStyle.ANCIENT
import io.legado.app.ui.book.character.BookCharacterSilhouetteStyle.AUTO
import io.legado.app.ui.book.character.BookCharacterSilhouetteStyle.FANTASY
import io.legado.app.ui.book.character.BookCharacterSilhouetteStyle.GENERIC
import io.legado.app.ui.book.character.BookCharacterSilhouetteStyle.MODERN
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, manifest = Config.NONE)
class BookCharacterSilhouetteSettingsTest {

    @Test
    fun eachBookObservesItsOwnSelectionAndAutomaticResetsOnlyThatBook() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fantasyBook = BookCharacterProfile.workKey("同名书", "作者甲")
        val modernBook = BookCharacterProfile.workKey("同名书", "作者乙")
        val observations = Channel<BookCharacterSilhouetteStyle>(Channel.UNLIMITED)
        val otherObservations = Channel<BookCharacterSilhouetteStyle>(Channel.UNLIMITED)
        val observer = launch {
            BookCharacterSilhouetteSettings.changes(context, fantasyBook).collect { observations.send(it) }
        }
        val otherObserver = launch {
            BookCharacterSilhouetteSettings.changes(context, modernBook).collect { otherObservations.send(it) }
        }
        try {
            assertEquals(AUTO, withTimeout(2_000) { observations.receive() })
            assertEquals(AUTO, withTimeout(2_000) { otherObservations.receive() })
            BookCharacterSilhouetteSettings.set(context, fantasyBook, ANCIENT)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(ANCIENT, withTimeout(2_000) { observations.receive() })
            assertTrue(otherObservations.tryReceive().isFailure)
            assertEquals(MODERN, BookCharacterSilhouetteSettings.get(context, modernBook).resolve(MODERN))

            BookCharacterSilhouetteSettings.set(context, modernBook, GENERIC)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(GENERIC, withTimeout(2_000) { otherObservations.receive() })
            assertEquals(ANCIENT, BookCharacterSilhouetteSettings.get(context, fantasyBook))

            BookCharacterSilhouetteSettings.set(context, fantasyBook, AUTO)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(AUTO, withTimeout(2_000) { observations.receive() })
            assertEquals(FANTASY, BookCharacterSilhouetteSettings.get(context, fantasyBook).resolve(FANTASY))
            assertEquals(GENERIC, BookCharacterSilhouetteSettings.get(context, modernBook).resolve(MODERN))
        } finally {
            observer.cancelAndJoin()
            otherObserver.cancelAndJoin()
        }
    }

    @Test
    fun oldGlobalStyleIsNotAppliedToNewBookSettings() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.getSharedPreferences("book-character-silhouette-style", Context.MODE_PRIVATE)
        preferences.edit().putString("globalStyle", FANTASY.key).apply()
        assertEquals(AUTO, BookCharacterSilhouetteSettings.get(context, BookCharacterProfile.workKey("新书", "作者")))
    }

    @Test
    fun supportingSilhouetteUsesGenderForBothImportanceLevels() {
        for (role in listOf(RoleTag.IMPORTANT_SUPPORT, RoleTag.GENERAL_SUPPORT)) {
            assertEquals(R.drawable.book_character_silhouette_modern_male_support, MODERN.forRole(role, Gender.MALE).drawable)
            assertEquals(R.drawable.book_character_silhouette_modern_female_support, MODERN.forRole(role, Gender.FEMALE).drawable)
            assertEquals(R.drawable.book_character_silhouette_neutral, MODERN.forRole(role, Gender.UNKNOWN).drawable)
        }
    }

    @Test
    fun styleChangesOnlyAlterUnassignedPortraitArtwork() {
        assertNotEquals(ANCIENT.forRole(RoleTag.MALE_LEAD), MODERN.forRole(RoleTag.MALE_LEAD))
        assertNotEquals(ANCIENT.forRole(RoleTag.IMPORTANT_SUPPORT, Gender.FEMALE), MODERN.forRole(RoleTag.IMPORTANT_SUPPORT, Gender.FEMALE))

        listOf(RoleTag.MALE_LEAD, RoleTag.IMPORTANT_SUPPORT, RoleTag.GENERAL_SUPPORT).forEach { roleTag ->
            val importedFallback = GENERIC.forRole(roleTag, Gender.FEMALE, hasPortrait = true)
            BookCharacterSilhouetteStyle.entries.forEach { style ->
                assertEquals(importedFallback, style.forRole(roleTag, Gender.FEMALE, hasPortrait = true))
            }
        }
    }
}
