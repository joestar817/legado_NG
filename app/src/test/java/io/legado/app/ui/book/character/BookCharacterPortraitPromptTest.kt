package io.legado.app.ui.book.character

import android.app.Application
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import io.legado.app.R
import io.legado.app.data.entities.BookCharacter.Gender
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [35])
class BookCharacterPortraitPromptTest {
    private val app = RuntimeEnvironment.getApplication()
    private val context = object : ContextWrapper(app) {
        private val testResources = object : Resources(app.assets, app.resources.displayMetrics, app.resources.configuration) {
            override fun getString(id: Int): String = when (id) {
                R.string.ai_character_portrait_gender_female -> "Female character"
                R.string.ai_character_portrait_gender_male -> "Male character"
                R.string.ai_character_portrait_direction_composition -> "Composition instruction"
                R.string.album_reference_direction -> "Reference instruction"
                else -> error("Unexpected resource $id")
            }
        }

        override fun getResources(): Resources = testResources
    }

    @Test
    fun putsCardGenderBeforeAppearanceStyleAndReference() {
        val description = "A silver-haired swordsman."
        val style = "Crisp linework."

        val prompt = buildCharacterPortraitPrompt(context, Gender.FEMALE, description, style, hasReference = true)

        assertEquals(
            listOf("Female character", description, style, "Composition instruction", "Reference instruction"),
            prompt.split("\n\n"),
        )
    }

    @Test
    fun specifiesFemaleAppearanceWhileKeepingMenswearInTheLocalizedPrompt() {
        val chineseContext = app.createConfigurationContext(Configuration(app.resources.configuration).apply {
            setLocale(Locale.SIMPLIFIED_CHINESE)
        })
        val description = "容貌出众，气质英气凛然；着男装时如“玉面神剑小白龙”，又帅又飒，带几分浪子不羁。"
        val prompt = buildCharacterPortraitPrompt(chineseContext, Gender.FEMALE, description, null, hasReference = false)
        val paragraphs = prompt.split("\n\n")
        assertTrue(paragraphs.first().startsWith("画一位女性"))
        assertTrue("保留该装束" in paragraphs.first())
        assertEquals(description, paragraphs[1])
    }

    @Test
    fun sendsMaleGenderWithoutRequiringAStyleOrReference() {
        val prompt = buildCharacterPortraitPrompt(context, Gender.MALE, "Appearance details", null, hasReference = false)

        assertEquals("Male character\n\nAppearance details\n\nComposition instruction", prompt)
    }

    @Test
    fun omitsGenderDirectionForUnspecifiedOrMissingCardGender() {
        for (gender in listOf(Gender.UNKNOWN, "")) {
            val prompt = buildCharacterPortraitPrompt(context, gender, "Appearance details", null, hasReference = false)

            assertEquals("Appearance details\n\nComposition instruction", prompt)
        }
    }

    @Test
    fun startsFromTheSelectedPortraitPromptWhenPresent() {
        val prompt = prefillCharacterPortraitPrompt(" Blue cloak ", "White robe", "Black robe")

        assertEquals("Blue cloak", prompt)
    }

    @Test
    fun startsFromTheCompleteFirstPortraitPromptWithoutAppendingTheGeneralPrompt() {
        val prompt = prefillCharacterPortraitPrompt(null, "White hair pinned up, white robe", "White hair worn loose")

        assertEquals("White hair pinned up, white robe", prompt)
    }

    @Test
    fun usesGeneralPromptWhenThereIsNoSelectedOrFirstPortraitPrompt() {
        val prompt = prefillCharacterPortraitPrompt(" ", "\n", "  White hair, blue eyes.  ")

        assertEquals("White hair, blue eyes.", prompt)
    }
}
