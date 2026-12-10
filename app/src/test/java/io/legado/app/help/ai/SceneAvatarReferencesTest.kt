package io.legado.app.help.ai

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import com.google.gson.Gson
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacter
import io.legado.app.help.book.ReaderScenePreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import splitties.init.injectAsAppCtx
import java.io.File

class SceneAvatarReferencesTest {
    @Test
    fun takesOnlyGroundedCastWithAvatarsAndDeduplicatesAliases() {
        val cards = listOf(
            BookCharacter(id = 1, name = "陆行舟", avatarUri = "lu"),
            BookCharacter(id = 2, name = "阿糯", avatarUri = "anuo", aliasesJson = """["小道童"]"""),
            BookCharacter(id = 3, name = "沈棠", portraitUri = "portrait"),
            BookCharacter(id = 4, name = "盛元瑶", avatarUri = "sheng"),
            BookCharacter(id = 5, name = "清漓", avatarUri = "qingli"),
        )

        assertEquals(
            listOf(SceneAvatar("小道童", "anuo"), SceneAvatar("陆行舟", "lu")),
            selectSceneAvatars(
                listOf("小道童", "沈棠", "陆行舟", "阿糯", "盛元瑶"),
                listOf("小道童把沈棠的椅子转向陆行舟。清漓在上一段出现。"),
                cards,
            ),
        )
    }

    @Test
    fun exactNameWithoutAnAvatarCannotBorrowAnotherCharacterAvatar() {
        val named = BookCharacter(id = 1, name = "沈棠", portraitUri = "old-portrait")
        val alias = BookCharacter(id = 2, name = "其他人", avatarUri = "other-avatar", aliasesJson = """["沈棠"]""")

        assertTrue(selectSceneAvatars(listOf("沈棠"), listOf("沈棠推门。"), listOf(alias, named)).isEmpty())
        assertTrue(selectSceneAvatars(listOf("沈棠"), listOf("沈棠推门。"), listOf(alias, named.copy(enabled = false))).isEmpty())
    }

    @Test
    fun ambiguousAliasesAreSkipped() {
        val cards = listOf(
            BookCharacter(id = 1, name = "陆行舟", avatarUri = "lu", aliasesJson = """["丹师"]"""),
            BookCharacter(id = 2, name = "其他人", avatarUri = "other", aliasesJson = """["丹师"]"""),
        )

        assertTrue(selectSceneAvatars(listOf("丹师"), listOf("丹师推门。"), cards).isEmpty())
    }

    @Test
    fun preferenceDefaultsOffAndLegacyPortraitDoesNotEnableIt() {
        val gson = Gson()
        val previous = gson.fromJson(
            """{"characterId":10,"portraitId":"old","style":"INK","simple":true}""",
            ReaderScenePreferences::class.java,
        )
        assertFalse(previous.avatarReference)
        assertEquals("INK", previous.styleId)
        assertTrue(previous.simple)
        val enabled = previous.copy(avatarReference = true)
        assertEquals(enabled, gson.fromJson(gson.toJson(enabled), ReaderScenePreferences::class.java))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SceneAvatarSheetBitmapTest {
    private val context = RuntimeEnvironment.getApplication()
    private val directory = File(context.filesDir, "character-portraits").apply { mkdirs() }

    @Test
    fun savesTheSwitchPerBookAndCarriesItAcrossASourceChange() {
        context.injectAsAppCtx()
        val current = Book(bookUrl = "first-source")
        val switched = current.copy(bookUrl = "second-source")
        val other = Book(bookUrl = "other-book")
        val preferences = ReaderScenePreferences(avatarReference = true, styleId = "INK", simple = true,
            imageSizeKey = "3:2/1536x1024", heightPercent = 35, hideSavedInText = true)
        ReaderScenePreferences.save(current.bookUrl, preferences)

        assertEquals(preferences, ReaderScenePreferences.load(current.bookUrl))
        val defaults = ReaderScenePreferences.load(other.bookUrl)
        assertFalse(defaults.avatarReference)
        assertFalse(defaults.hideSavedInText)
        assertEquals(.65f, defaults.heightFraction, 0f)
        ReaderScenePreferences.inherit(current, switched)
        assertEquals(preferences, ReaderScenePreferences.load(switched.bookUrl))
    }

    @Test
    fun composesAvailableAvatarsIntoOnePngAndKeepsTheirOrder() = runBlocking {
        val missing = avatar("阿糯", File(directory, "portrait-missing.image"))
        val first = avatar("陆行舟", saveAvatar(directory, Color.RED))
        val second = avatar("沈棠", saveAvatar(directory, Color.BLUE))
        val sheet = requireNotNull(composeSceneAvatarSheet(context, listOf(first, missing, second)))
        assertEquals(listOf("陆行舟", "沈棠"), sheet.names)
        assertEquals("image/png", sheet.image.mimeType)
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(sheet.image.bytes, 0, sheet.image.bytes.size))
        try {
            assertEquals(806, bitmap.width)
            assertEquals(450, bitmap.height)
            assertEquals(Color.RED, bitmap.getPixel(100, 100))
            assertEquals(Color.BLUE, bitmap.getPixel(500, 100))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun noReadableSavedAvatarProducesNoAttachment() = runBlocking {
        val outside = avatar("外部图片", saveAvatar(context.cacheDir, Color.GREEN))
        val invalid = avatar("损坏头像", File(directory, "portrait-invalid.image").apply { writeText("invalid") })
        assertNull(composeSceneAvatarSheet(context, emptyList()))
        assertNull(composeSceneAvatarSheet(context, listOf(outside, invalid)))
    }

    private fun avatar(name: String, file: File) = SceneAvatar(name, Uri.fromFile(file).toString())

    private fun saveAvatar(folder: File, color: Int): File {
        val file = File.createTempFile("portrait-", ".image", folder)
        val image = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(color)
            file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            image.recycle()
        }
        return file
    }
}
