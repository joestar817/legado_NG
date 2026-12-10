package io.legado.app.ui.config

import android.app.Application
import android.content.pm.ProviderInfo
import android.provider.MediaStore
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.help.ai.AiImageWorksTest.TestAlbumProvider
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import okio.ByteString.Companion.decodeBase64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowToast

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h780dp", application = InterfaceFontTestApplication::class)
class AiChatImageAlbumActionTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()

    @Test
    fun onlyTheManualActionExportsTheOriginalWithOrWithoutAnEditAction() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val media = TestAlbumProvider(files.newFolder())
        media.attachInfo(context, ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media", media)
        val bytes = checkNotNull(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aV4sAAAAASUVORK5CYII=".decodeBase64()
        ).toByteArray()
        val file = files.newFile("legacy-chat.image").apply { writeBytes(bytes) }
        val canEdit = mutableStateOf(false)
        compose.setContent {
            NgAppTheme(updateSystemBars = false) {
                AiChatImageResult(file, onPreview = {}, onEdit = if (canEdit.value) ({}) else null)
            }
        }

        val more = compose.onNodeWithContentDescription(context.getString(R.string.more))
        val save = compose.onNodeWithText("存入相册")
        val edit = compose.onNodeWithText(context.getString(R.string.ai_image_continue))
        more.performClick()
        save.assertIsDisplayed().assertWidthIsEqualTo(120.dp)
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("存入相册", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(1, layouts.single().lineCount)
        edit.assertDoesNotExist()
        assertEquals(0, media.inserted)

        save.performClick()
        val savedMessage = context.getString(R.string.ai_image_album_saved, 1)
        compose.waitUntil(10_000) { ShadowToast.getTextOfLatestToast() == savedMessage }
        val saved = media.images.values.single()
        assertEquals("Pictures/阅读 NG", saved.values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
        assertEquals("image/png", saved.values.getAsString(MediaStore.MediaColumns.MIME_TYPE))
        assertEquals(0, saved.values.getAsInteger(MediaStore.MediaColumns.IS_PENDING))
        assertArrayEquals(bytes, saved.file.readBytes())
        assertArrayEquals(bytes, file.readBytes())

        compose.runOnIdle { canEdit.value = true }
        more.performClick()
        edit.assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.action_download)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.share)).assertIsDisplayed()
        save.performClick() // The test media provider rejects this write.
        compose.waitUntil(10_000) {
            ShadowToast.getTextOfLatestToast() == context.getString(R.string.ai_image_save_failed)
        }
        assertEquals(1, media.images.size)
        assertArrayEquals(bytes, file.readBytes())
    }
}
