package io.legado.app.ui.book.info

import android.content.Context
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacter
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.utils.defaultSharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h891dp-xxhdpi", application = InterfaceFontTestApplication::class)
class BookInfoCharacterCarouselTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun previewUpdatesWhenCharactersAreAddedReorderedAndRemoved() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        BookInfoCarouselPreferences(autoPlay = false).save(context.defaultSharedPreferences)
        val first = character(1, "First")
        val second = character(2, "Second")
        val third = character(3, "Third")
        val book = Book(bookUrl = "local-carousel-test", name = "Carousel")
        var characters by mutableStateOf(listOf(first, second))
        var opened: Long? = null
        compose.setContent {
            NgAppTheme(updateSystemBars = false) {
                BookInfoScreen(
                    state = BookInfoUiState(
                        book = book,
                        charactersVisible = true,
                        characters = characters,
                        characterCount = characters.size,
                    ),
                    introView = remember { View(context) },
                    layoutPreview = BookInfoLayout(order = listOf(BookInfoSection.CHARACTERS)),
                    onEvent = { if (it is BookInfoUiEvent.OpenCharacterDetail) opened = it.characterId },
                )
            }
        }
        val pager = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange))
        compose.onNodeWithText(first.name).assertIsDisplayed()
        compose.runOnIdle { characters = listOf(first, second, third) }
        pager.performScrollToIndex(2)
        compose.onNodeWithText(third.name).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(third.id, opened) }

        compose.runOnIdle { characters = listOf(third, first, second) }
        compose.onNodeWithText(third.name).assertIsDisplayed()
        pager.performScrollToIndex(2)
        compose.runOnIdle { characters = listOf(third, first) }
        compose.onNodeWithText(first.name).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(first.id, opened) }

        compose.runOnIdle { characters = emptyList() }
        compose.onNodeWithText(context.getString(R.string.book_info_characters_empty)).assertIsDisplayed()
        compose.runOnIdle { characters = listOf(second) }
        compose.onNodeWithText(second.name).assertIsDisplayed()
    }

    private fun character(id: Long, name: String) = BookInfoCharacterUiItem(
        id = id,
        name = name,
        gender = BookCharacter.Gender.UNKNOWN,
        roleTag = BookCharacter.RoleTag.UNKNOWN,
        intro = null,
        portraitUri = null,
    )
}
