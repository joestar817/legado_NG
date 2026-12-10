package io.legado.app.ui.book.character

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookTtsCastRole
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w340dp-h760dp-xhdpi", application = InterfaceFontTestApplication::class)
class BookVoiceRosterUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun rosterShowsThreeInlineVoicesAndOpensThePoolPickerAndBlacklist() {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val delegate = Class.forName("io.legado.app.data.AppDatabaseKt")
            .getDeclaredField("appDb\$delegate").apply { isAccessible = true }.get(null)
        val databaseValue = delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }
        val previousDatabase = databaseValue.get(delegate)
        databaseValue.set(delegate, db)
        try {
            val book = "配音测试书"
            val author = "测试作者"
            val profile = db.bookCharacterDao.getOrCreateProfile(book, author, null)
            val cardId = db.bookCharacterDao.insertCharacter(
                BookCharacter(workKey = profile.workKey, name = "角色池中的角色")
            )
            db.bookCharacterDao.upsertTtsCastRole(
                BookTtsCastRole(workKey = profile.workKey, name = "听书已拉黑的角色", ignored = true)
            )
            val intent = Intent(context, BookCharacterTtsActivity::class.java).apply {
                putExtra(BookCharacterActivity.EXTRA_WORK_KEY, profile.workKey)
                putExtra(BookCharacterActivity.EXTRA_BOOK_NAME, book)
                putExtra(BookCharacterActivity.EXTRA_BOOK_AUTHOR, author)
            }
            ActivityScenario.launch<BookCharacterTtsActivity>(intent).use {
                compose.onNodeWithText("配音名单").assertIsDisplayed()
                waitForText("女对白")
                listOf("旁白", "男对白", "女对白").forEach { label ->
                    compose.onNodeWithText(label).assertIsDisplayed()
                }

                compose.onNodeWithContentDescription("菜单").performClick()
                compose.onNodeWithText("从角色池选人").assertIsDisplayed().performClick()
                waitForText("角色池中的角色")
                compose.onNodeWithText("角色池中的角色").performClick()
                compose.waitUntil(10_000) {
                    db.bookCharacterDao.getTtsCastRoleLinkedToCharacter(profile.workKey, cardId) != null
                }
                assertEquals(
                    "角色池中的角色",
                    db.bookCharacterDao.getTtsCastRoleLinkedToCharacter(profile.workKey, cardId)?.name
                )

                compose.onNodeWithContentDescription("菜单").performClick()
                compose.onNodeWithText("黑名单（1）").assertIsDisplayed().performClick()
                compose.onNodeWithText("黑名单").assertIsDisplayed()
                compose.onNodeWithText("听书已拉黑的角色").assertIsDisplayed()
            }
        } finally {
            databaseValue.set(delegate, previousDatabase)
            db.close()
        }
    }

    private fun waitForText(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }
}
