package io.legado.app.ui.book.character

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.view.allViews
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.help.ai.AiConfig
import io.legado.app.help.ai.AiDefaultProviders
import io.legado.app.help.ai.AiBuiltinImageFeature
import io.legado.app.help.ai.AiImageGenerationClient
import io.legado.app.help.ai.AiImageGenerationTarget
import io.legado.app.help.ai.AiImageOutputSize
import io.legado.app.help.ai.AiImageReference
import io.legado.app.help.ai.AiModel
import io.legado.app.help.ai.AiModelRegistry
import io.legado.app.help.ai.AiModelSelection
import io.legado.app.help.ai.AiProviderStore
import io.legado.app.help.ai.withFetchedModels
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.utils.GSON
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSystemClock

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w340dp-h760dp-xhdpi", application = InterfaceFontTestApplication::class)
class BookCharacterPortraitUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Before fun useIsolatedDatabase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val delegate = Class.forName("io.legado.app.data.AppDatabaseKt")
            .getDeclaredField("appDb\$delegate").apply { isAccessible = true }.get(null)
        delegate.javaClass.getDeclaredField("_value").apply { isAccessible = true }.set(delegate, database)
    }

    @After fun closeDatabase() { appDb.close() }

    @Test
    @OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
    fun croppedAvatarPersistsOnEditorSaveAndKeepsThePortrait() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File.createTempFile("avatar-source-", ".png", context.cacheDir)
        val sample = Bitmap.createBitmap(96, 144, Bitmap.Config.ARGB_8888)
        try {
            sample.eraseColor(android.graphics.Color.BLUE)
            source.outputStream().use { sample.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            sample.recycle()
        }
        val portraitUri = Uri.fromFile(source).toString()
        val character = BookCharacter(name = "陆行舟", portraitUri = portraitUri, initialPortraitTitle = "白衣立绘")
        val dao = appDb.bookCharacterDao
        var avatarFile: File? = null
        try {
            open(context, character).use {
                // 编辑抽屉有独立窗口。让它自己完成布局，不等待背景页的持续重绘。
                compose.mainClock.autoAdvance = false
                compose.onNodeWithText(context.getString(R.string.edit)).performClick()
                fun awaitEditor(matcher: SemanticsMatcher, click: Boolean = false) {
                    compose.waitUntil(10_000) {
                        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(25))
                        compose.mainClock.advanceTimeBy(100)
                        val sheet = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing } ?: return@waitUntil false
                        val root = sheet.window!!.decorView.allViews.filterIsInstance<ViewRootForTest>()
                            .singleOrNull() ?: return@waitUntil false
                        root.measureAndLayoutForTest()
                        val node = root.semanticsOwner.getAllSemanticsNodes(true)
                            .singleOrNull(matcher::matches) ?: return@waitUntil false
                        if (node.boundsInRoot.isEmpty) {
                            val scroll = generateSequence(node.parent) { it.parent }
                                .firstOrNull { SemanticsActions.ScrollBy in it.config } ?: return@waitUntil false
                            scroll.config[SemanticsActions.ScrollBy].action!!.invoke(0f, node.positionInRoot.y - scroll.positionInRoot.y)
                            return@waitUntil false
                        }
                        if (click) check(node.config[SemanticsActions.OnClick].action!!.invoke())
                        true
                    }
                }
                awaitEditor(hasContentDescription(context.getString(R.string.character_avatar)), click = true)
                awaitEditor(hasText(context.getString(R.string.character_avatar_choose_portrait)))
                awaitEditor(hasContentDescription("白衣立绘"), click = true)
                awaitEditor(hasText(context.getString(R.string.confirm)) and isEnabled(), click = true)
                awaitEditor(hasText(context.getString(R.string.edit_character)))
                assertEquals(null, dao.getCharacters(character.name).single().avatarUri)
                awaitEditor(hasText(context.getString(R.string.save)) and isEnabled(), click = true)
                compose.waitUntil(10_000) {
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(25))
                    dao.getCharacters(character.name).single().avatarUri != null
                }

                val saved = dao.getCharacters(character.name).single()
                assertEquals(portraitUri, saved.portraitUri)
                assertTrue(saved.avatarUri != portraitUri)
                val file = File(checkNotNull(Uri.parse(saved.avatarUri).path))
                avatarFile = file
                val imageBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, imageBounds)
                assertTrue(imageBounds.outWidth > 0)
                assertEquals(imageBounds.outWidth, imageBounds.outHeight)
            }
        } finally {
            compose.mainClock.autoAdvance = true
            avatarFile?.delete()
            source.delete()
        }
    }

    @Test
    fun aliasesHaveTheirOwnFullWidthAboveTheVoiceActionAndWrapInTheEditor() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val names = listOf("杨姐姐", "暴龙仙子", "大姑娘", "一个需要换行才能看全的称呼")
        val character = BookCharacter(name = "杨君雪", gender = BookCharacter.Gender.FEMALE, aliasesJson = GSON.toJson(names))
        open(context, character).use {
            val pendingVoice = pendingVoiceLabel(context)
            val label = context.getString(R.string.character_detail_aliases, names.joinToString(" · "))
            val layout = mutableListOf<TextLayoutResult>()
            val aliasText = compose.onNodeWithText(label, useUnmergedTree = true)
            aliasText.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action -> action(layout) }
            assertTrue(layout.single().lineCount > 1)
            assertFalse(layout.single().hasVisualOverflow)
            val lastLine = layout.single().lineCount - 1
            assertEquals(label.length, layout.single().getLineEnd(lastLine))
            val voiceRow = compose.onNodeWithTag("character_detail_voice").assertIsDisplayed().assertHasClickAction()
            val aliasBounds = aliasText.fetchSemanticsNode().boundsInWindow
            val voiceBounds = voiceRow.fetchSemanticsNode().boundsInWindow
            assertTrue(voiceBounds.top >= aliasBounds.bottom)
            assertEquals(aliasBounds.left, voiceBounds.left, 1f)
            assertTrue(voiceBounds.right < aliasBounds.right)
            layout.clear()
            val voiceText = compose.onNodeWithText(pendingVoice, useUnmergedTree = true)
            voiceText.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action -> action(layout) }
            val voiceLayout = layout.single()
            assertEquals(1, voiceLayout.lineCount)
            assertEquals(pendingVoice.length, voiceLayout.getLineEnd(0, visibleEnd = true))
            assertFalse(voiceLayout.didOverflowHeight)
            val arrowBounds = compose.onNodeWithTag("character_detail_voice_arrow", useUnmergedTree = true)
                .assertIsDisplayed().fetchSemanticsNode().boundsInWindow
            val voiceTextBounds = voiceText.fetchSemanticsNode().boundsInWindow
            assertEquals(6f * context.resources.displayMetrics.density, arrowBounds.left - voiceTextBounds.right, 1f)
            assertEquals(voiceTextBounds.left, voiceBounds.left, 1f)
            assertEquals(arrowBounds.right, voiceBounds.right, 1f)
        }
        ActivityScenario.launch(ComponentActivity::class.java).use { editor ->
            editor.onActivity { activity ->
                activity.setContent {
                    NgAppTheme(updateSystemBars = false) {
                        BookCharacterEditDialogContent(
                            workKey = character.name,
                            title = "编辑角色", confirmText = "保存", initialValue = initialCharacterFormValue(character, null),
                            saving = false, showPortraitOptions = true, allowPortraitGeneration = true,
                            automaticSilhouetteStyle = BookCharacterSilhouetteStyle.MODERN,
                            onConfirm = { _, _ -> }, onPortraitDraft = {},
                        )
                    }
                }
            }
            val field = compose.onNodeWithContentDescription(context.getString(R.string.character_aliases_label))
            val edited = names.joinToString(", ") + ", " + names.last()
            field.performTextReplacement(edited)
            val layout = mutableListOf<TextLayoutResult>()
            field.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action -> action(layout) }
            assertTrue(layout.single().lineCount > 1)
            assertFalse(layout.single().hasVisualOverflow)
            assertEquals(edited, layout.single().layoutInput.text.text)
        }
    }

    @Test
    fun leadBadgesUseTheGenderSymbolColorsInAShortRoundedRectangle() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for ((tag, color) in listOf(
            BookCharacter.RoleTag.FEMALE_LEAD to R.color.ng_tts_gender_female,
            BookCharacter.RoleTag.MALE_LEAD to R.color.ng_tts_gender_male,
        )) {
            open(context, BookCharacter(name = tag, roleTag = tag)).use { scenario ->
                val badge = compose.onNodeWithText(BookCharacterLabels.roleLabel(context, tag), useUnmergedTree = true)
                val bounds = badge.fetchSemanticsNode().boundsInWindow
                val expected = context.getColor(color)
                scenario.onActivity { activity ->
                    val view = activity.window.decorView
                    val frame = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                    view.draw(Canvas(frame))
                    val density = view.resources.displayMetrics.density
                    val left = (bounds.left - 8 * density).toInt().coerceAtLeast(0)
                    val right = (bounds.right + 8 * density).toInt().coerceAtMost(frame.width)
                    val top = (bounds.top - 4 * density).toInt().coerceAtLeast(0)
                    val bottom = (bounds.bottom + 4 * density).toInt().coerceAtMost(frame.height)
                    val coloredWidths = (top until bottom).map { y ->
                        (left until right).count { x -> frame.getPixel(x, y) == expected }
                    }.filter { it > 0 }
                    assertTrue("Badge height: ${coloredWidths.size / density} dp", coloredWidths.size / density in 13f..18f)
                    assertTrue("The badge should have a flat top edge", coloredWidths.first() >= coloredWidths.max() * 0.75f)
                }
            }
        }
    }

    @Test
    fun emptyDraftOpensGenerationDirectlyAndKeepsTheEditedPromptWhenReturning() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val initialPrompt = "十八岁的少年，个子高大。"
        val editedPrompt = "十八岁的少年，穿深色校服。"
        var saves = 0
        var accentColor: Color? = null
        openDraft(initialCharacterFormValue(BookCharacter(name = "陈升"), null).copy(
            imagePrompt = "基础外貌描述",
            initialDescription = initialPrompt,
        ), onAccentColor = { accentColor = it }) { saves++ }.use {
            val generate = context.getString(R.string.album_go_generate)
            val silhouette = context.getString(R.string.character_silhouette_style)
            val generationTitle = context.getString(R.string.ai_character_portrait_generate_title)
            compose.onAllNodesWithText(generate).assertCountEquals(1)
            compose.onNodeWithText(context.getString(R.string.ai_image_generate)).assertDoesNotExist()
            compose.onNodeWithText(silhouette).assertIsDisplayed()
            val actionLayout = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(generate, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action -> action(actionLayout) }
            assertEquals(checkNotNull(accentColor), actionLayout.single().layoutInput.style.color)

            compose.onNodeWithText(generate).performClick()
            compose.onNodeWithText(generationTitle).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.import_str)).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.album_empty)).assertDoesNotExist()
            compose.onNodeWithText(silhouette).assertDoesNotExist()
            compose.onNodeWithText(initialPrompt).assertIsDisplayed().performTextReplacement(editedPrompt)

            compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
            compose.onNodeWithText("编辑草稿").assertIsDisplayed()
            compose.onNodeWithText(silhouette).assertIsDisplayed()
            compose.onNodeWithText(generate).performClick()
            compose.onNodeWithText(editedPrompt).assertIsDisplayed()
            compose.runOnIdle { assertEquals(0, saves) }
        }
    }

    @Test
    fun draftWithAPortraitStillOpensTheAlbum() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val imageFile = context.cacheDir.resolve("draft-portrait.png")
        imageFile.outputStream().use {
            Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val portrait = CharacterPortrait(imageFile.absolutePath, "校园形象", "齐耳短发，身穿浅色校服。")
        val promptLabel = context.getString(R.string.character_image_prompt)
        openDraft(initialCharacterFormValue(BookCharacter(name = "陈升"), null).copy(
            album = CharacterPortraitAlbum(listOf(portrait)),
        )).use {
            compose.onNodeWithText(context.getString(R.string.album_go_generate)).assertDoesNotExist()
            compose.onNodeWithText(context.getString(R.string.album_count, 1)).performClick()
            compose.onNodeWithText(context.getString(R.string.portrait_album)).assertIsDisplayed()
            compose.onNodeWithContentDescription(portrait.title).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.ai_character_portrait_generate_title)).assertDoesNotExist()
            compose.onNodeWithText(context.getString(R.string.character_silhouette_style)).assertDoesNotExist()
            compose.onNodeWithText(promptLabel).assertDoesNotExist()

            compose.onNodeWithText(context.getString(R.string.ai_image_generate)).performClick()
            compose.onNodeWithText(context.getString(R.string.ai_character_portrait_generate_title)).assertIsDisplayed()
            compose.onNodeWithText(promptLabel).assertIsDisplayed()
            compose.onNodeWithText(portrait.description).assertIsDisplayed()
        }
    }

    @Test
    @Config(shadows = [PortraitImageClientShadow::class, PortraitDraftFilesShadow::class])
    fun draftPreviewTimerAndSpacing() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        openDraft(initialCharacterFormValue(BookCharacter(name = "测试角色"), null).copy(
            imagePrompt = "黑色短发，穿深色外套。",
        )).use {
            val start = context.getString(R.string.ai_character_portrait_start_generation)
            val previewTitle = context.getString(R.string.ai_character_portrait_preview)
            val elapsedLabel = context.getString(R.string.ai_character_card_elapsed_time, "").trim()
            val timer = compose.onNodeWithContentDescription(elapsedLabel, substring = true)
            val zero = compose.onNodeWithContentDescription(context.getString(R.string.ai_character_card_elapsed_time, "00:00"))
            val response = CompletableDeferred<ByteArray>()
            PortraitImageClientShadow.response = response
            compose.onNodeWithText(context.getString(R.string.album_go_generate)).performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasText(start) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            timer.assertDoesNotExist()

            compose.onNodeWithText(start).performClick()
            zero.assertIsDisplayed()
            val titleBounds = compose.onNodeWithText(previewTitle).getUnclippedBoundsInRoot()
            assertTrue(timer.getUnclippedBoundsInRoot().left > titleBounds.right)
            ShadowSystemClock.advanceBy(2, TimeUnit.SECONDS)
            compose.mainClock.advanceTimeBy(1_000)
            zero.assertDoesNotExist()
            timer.assertIsDisplayed()

            val png = ByteArrayOutputStream().also { bytes ->
                val bitmap = Bitmap.createBitmap(4, 6, Bitmap.Config.ARGB_8888)
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes))
                bitmap.recycle()
            }.toByteArray()
            response.complete(png)

            val regenerateLabel = context.getString(R.string.ai_character_portrait_regenerate)
            compose.waitUntil(10_000) { compose.onAllNodesWithText(regenerateLabel).fetchSemanticsNodes().isNotEmpty() }
            timer.assertDoesNotExist()
            val regenerate = compose.onNodeWithText(regenerateLabel)
            val titleField = compose.onNodeWithContentDescription(context.getString(R.string.album_title))
            val fieldBottom = titleField.getUnclippedBoundsInRoot().bottom
            assertEquals(22f, (regenerate.getUnclippedBoundsInRoot().top - fieldBottom).value, 1f)

            PortraitImageClientShadow.response = CompletableDeferred()
            regenerate.performClick()
            zero.assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.cancel)).performClick()
            timer.assertDoesNotExist()
            regenerate.assertIsDisplayed()
        }
    }

    @Implements(value = AiImageGenerationClient::class, isInAndroidSdk = false)
    internal class PortraitImageClientShadow {
        @Implementation
        fun targetFor(feature: AiBuiltinImageFeature) = AiImageGenerationTarget(
            feature = feature,
            selection = AiModelSelection("fixture", "fixture"),
            modelSource = "fixture",
            modelName = "Fixture",
            sizes = listOf(AiImageOutputSize("2:3", "1024x1536", 1024, 1536)),
            supportsReference = false,
        )

        @Implementation
        @Suppress("UNUSED_PARAMETER")
        suspend fun generate(
            target: AiImageGenerationTarget,
            prompt: String,
            size: AiImageOutputSize,
            reference: AiImageReference?,
            onRequestStarted: () -> Unit,
        ): ByteArray {
            onRequestStarted()
            return response.await()
        }

        companion object {
            lateinit var response: CompletableDeferred<ByteArray>
        }
    }

    @Implements(value = BookCharacterPortraitDraftFiles::class, isInAndroidSdk = false)
    internal class PortraitDraftFilesShadow {
        @Implementation
        fun stage(context: Context, bytes: ByteArray): BookCharacterPortraitCandidate {
            val file = File.createTempFile("fixture-portrait-", ".png", context.cacheDir)
            file.writeBytes(bytes)
            return BookCharacterPortraitCandidate(file, 4, 6)
        }
    }

    @Test
    fun extractingTwiceWithAReferenceNeverSubmitsThePreviousPrompt() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val model = AiModelRegistry.enrich(AiModel("gpt-image-2"))
        val provider = AiDefaultProviders.all().first { it.id == "openai" }.copy(enabled = true, apiKey = "fixture")
        AiProviderStore.saveProviders(listOf(provider.withFetchedModels(listOf(model))))
        assertTrue(AiConfig.saveImageGenerationModel(null, AiModelSelection(provider.id, model.id)))
        val imageFile = context.cacheDir.resolve("reference.png")
        imageFile.outputStream().use {
            Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val image = CharacterPortrait(imageFile.absolutePath, "容貌样图", "上一张的校服和旧发型")
        val outfit = "橙色长款卫衣搭白裙"
        val submitted = mutableListOf<String?>()
        ActivityScenario.launch(ComponentActivity::class.java).use { screen ->
            screen.onActivity { activity ->
                activity.setContent {
                    NgAppTheme(updateSystemBars = false) {
                        BookCharacterPortraitGenerationContent(
                            workKey = "portrait-test",
                            imagePrompt = "建卡时的外貌", characterGender = BookCharacter.Gender.FEMALE,
                            initialTitle = "", initialDescription = "", currentImage = image,
                            album = CharacterPortraitAlbum(listOf(image)),
                            onExtract = { old ->
                                submitted += old
                                ChapterPortraitAppearance(outfit, null)
                            },
                            onAdopt = {}, onClose = {}, accentHeaderActions = false,
                        )
                    }
                }
            }
            compose.waitUntil(10_000) { compose.onAllNodesWithText(image.title).fetchSemanticsNodes().isNotEmpty() }
            val modelName = checkNotNull(AiImageGenerationClient.targetFor(AiBuiltinImageFeature.CHARACTER_CARD)).modelName
            compose.waitUntil(10_000) { compose.onAllNodesWithText(modelName).fetchSemanticsNodes().isNotEmpty() }
            val extract = compose.onNodeWithText(context.getString(R.string.album_extract))
            repeat(2) {
                extract.performClick()
                compose.onNodeWithText(outfit).assertExists()
            }
            compose.onNodeWithText(context.getString(R.string.album_reference)).performClick()
            compose.onNodeWithText(context.getString(R.string.album_reference_none)).performClick()
            extract.performClick()
            compose.runOnIdle { assertEquals(listOf(null, null, outfit), submitted) }
        }
    }

    private fun openDraft(
        value: BookCharacterFormValue,
        onAccentColor: ((Color) -> Unit)? = null,
        onSave: () -> Unit = {},
    ): ActivityScenario<ComponentActivity> = ActivityScenario.launch(ComponentActivity::class.java).also { scenario ->
        scenario.onActivity { activity ->
            activity.setContent {
                NgAppTheme(updateSystemBars = false) {
                    BookCharacterEditDialogContent(
                        workKey = value.name,
                        title = "编辑草稿",
                        confirmText = "保存",
                        initialValue = value,
                        saving = false,
                        showPortraitOptions = true,
                        allowPortraitGeneration = true,
                        automaticSilhouetteStyle = BookCharacterSilhouetteStyle.MODERN,
                        drawerVariant = BookCharacterDrawerVariant.READER_AI,
                        onConfirm = { _, _ -> onSave() },
                        onPortraitDraft = {},
                        extraContent = if (onAccentColor != null) {
                            {
                                val accent = readerCharacterHeaderAccentColor()
                                SideEffect { onAccentColor(accent) }
                            }
                        } else null,
                    )
                }
            }
        }
    }

    private fun pendingVoiceLabel(context: Context) = context.getString(
        R.string.character_tts_speaker_summary, context.getString(R.string.character_tts_pending_generic)
    )

    private fun open(context: Context, character: BookCharacter): ActivityScenario<BookCharacterDetailActivity> {
        val profile = BookCharacterProfile(workKey = character.name)
        val dao = appDb.bookCharacterDao
        dao.insertProfile(profile)
        val id = dao.insertCharacter(character.copy(workKey = profile.workKey))
        val intent = Intent(context, BookCharacterDetailActivity::class.java).apply {
            putExtra(BookCharacterActivity.EXTRA_WORK_KEY, profile.workKey)
            putExtra(BookCharacterActivity.EXTRA_CHARACTER_ID, id)
        }
        val scenario = ActivityScenario.launch<BookCharacterDetailActivity>(intent)
        // 目录异步载入后，发音人一行才从加载提示变成实际宽度。
        val pendingVoice = pendingVoiceLabel(context)
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(character.name).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText(pendingVoice).fetchSemanticsNodes().isNotEmpty()
        }
        return scenario
    }
}
