package io.legado.app.help.ai

import android.content.Context
import android.graphics.BitmapFactory
import android.util.AtomicFile
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookCharacterProfile
import io.legado.app.help.book.ReaderScenePreferences
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.ui.book.character.aliases
import io.legado.app.ui.book.character.portraitAlbum
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import java.io.IOException

internal class SceneIllustrationException(message: String, cause: Throwable? = null) : IOException(message, cause)

internal data class AiSceneStoryboard(
    val scenes: List<AiIllustrationScene>,
    val images: Map<AiIllustrationShot, File>,
)

internal data class ScenePictureOptions(
    val prompt: String,
    val style: AiImageStyle?,
    val size: AiImageOutputSize,
)

internal data class ScenePictureOutput(val target: AiImageGenerationTarget, val size: AiImageOutputSize)

internal data class PreparedScenePicture(
    val anchor: Int,
    val output: ScenePictureOutput,
    val options: ScenePictureOptions,
    val avatarReferenceEnabled: Boolean,
    val avatarSheet: SceneAvatarSheet?,
    val styles: List<AiImageStyle>,
    val suggestedStyleId: String?,
)

internal class AiSceneIllustration(
    context: Context,
    private val book: Book,
    private val chapterUrl: String,
    private val chapter: SceneImageSourceChapter,
) {
    private val appContext = context.applicationContext
    private val input by lazy { sceneStoryboardInput(chapter.title, chapter.paragraphs) }
    private val directory by lazy {
        val key = cacheKey("v1\u0000${book.bookUrl}\u0000$chapterUrl\u0000$input")
        File(appContext.cacheDir, "scene-illustrations/$key")
    }

    suspend fun storyboard(): AiSceneStoryboard = withContext(IO) {
        val skillId = AiSkillRegistry.SKILL_SCENE_STORYBOARD
        val skill = AiSkillPackageRegistry.systemPackage(skillId) ?: fail(R.string.reader_scene_invalid_storyboard)
        val manifest = File(directory, "storyboard-v2-${skill.contentHash}.json")
        val cached = if (manifest.isFile) {
            runCatching { AtomicFile(manifest).readFully().toString(Charsets.UTF_8) }
                .getOrNull()?.let { parseSceneStoryboard(it, chapter.paragraphs.size) }
        } else {
            null
        }
        val scenes = cached ?: run {
            val model = requireTextModel()
            val resolved = buildSceneStoryboard(chapter) { stage, stageInput ->
                val instructions = AiSkillPackageRegistry.readText(skillId, stage.file, skill.contentHash).content.trim()
                val stageModel = if (stage == SceneStoryboardStage.REVIEW) {
                    model
                } else {
                    model.copy(level = AiReasoningLevel.OFF)
                }
                requestStoryboardStage(stageModel, instructions, stageInput, stage)
            } ?: fail(R.string.reader_scene_invalid_storyboard)
            currentCoroutineContext().ensureActive()
            runCatching { writeSceneCacheFile(manifest, encodeSceneStoryboard(resolved).toByteArray(Charsets.UTF_8)) }
            resolved.filter { it.shots.isNotEmpty() }
        }
        val images = scenes.flatMap { it.shots }.mapNotNull { shot ->
            imageFile(shot).takeIf { it.isFile && it.length() > 0 }?.let { shot to it }
        }.toMap()
        AiSceneStoryboard(scenes, images)
    }

    private data class SceneTextModel(
        val selection: AiModelSelection,
        val window: Int?,
        val level: AiReasoningLevel,
        val promptOutputBudget: Int,
        val outputLimit: Int,
    )

    private fun requireTextModel(): SceneTextModel {
        val selection = aiBuiltinModels.selection(AiBuiltinFeature.SCENE_ILLUSTRATION)
            ?: fail(R.string.reader_scene_select_model)
        val provider = AiProviderStore.provider(selection.providerId)?.takeIf { it.enabled }
            ?: fail(R.string.reader_scene_select_model)
        val model = provider.availableCatalogModel(selection.modelId)
            ?.let(provider::effectiveModelCapabilities)?.takeIf { it.isTextChatModel() }
            ?: fail(R.string.reader_scene_select_model)
        val level = AiConfig.sceneIllustrationReasoningLevel
            .takeIf { AiModelAbility.REASONING in model.safeAbilities() } ?: AiReasoningLevel.OFF
        val requested = if (level == AiReasoningLevel.OFF) 1600 else 4096
        return SceneTextModel(
            selection,
            provider.assistantContextWindowLimit(model),
            level,
            provider.resolveTextOutputTokens(model, requested) ?: requested,
            provider.resolveTextOutputTokens(model, Int.MAX_VALUE) ?: Int.MAX_VALUE,
        )
    }

    private suspend fun requestStoryboardStage(
        model: SceneTextModel,
        instructions: String,
        input: String,
        stage: SceneStoryboardStage,
    ): String {
        currentCoroutineContext().ensureActive()
        val estimatedInput = AiChatContextManager.estimateTextTokens(input) +
            AiChatContextManager.estimateTextTokens(instructions)
        val available = model.window?.let { it - estimatedInput - 256 } ?: Int.MAX_VALUE
        val outputBudget = minOf(available, model.outputLimit, stage.outputTokens)
        if (outputBudget < 512) fail(R.string.reader_scene_chapter_too_long)

        val result = try {
            requestText(model, instructions, input, outputBudget, "AI场景插图")
        } catch (error: AiAssistantReplyEndException) {
            if (error.reason == AiAssistantReplyEndReason.TRUNCATED) fail(R.string.reader_scene_truncated)
            throw error
        }
        when (assistantReplyEndReason(result.finishReason, streamEnded = true, refused = false)) {
            AiAssistantReplyEndReason.TRUNCATED -> fail(R.string.reader_scene_truncated)
            null -> Unit
            else -> fail(R.string.reader_scene_invalid_storyboard)
        }
        return result.content
    }

    private suspend fun requestText(
        model: SceneTextModel,
        instructions: String,
        input: String,
        outputBudget: Int,
        logSource: String,
    ): AiTextResult = AiManager.generateText(
        messages = listOf(AiMessage(AiMessage.Role.SYSTEM, instructions), AiMessage(AiMessage.Role.USER, input)),
        params = AiTextParams(
            maxTokens = outputBudget,
            enableThinking = model.level != AiReasoningLevel.OFF && model.level != AiReasoningLevel.AUTO,
            disableThinking = model.level == AiReasoningLevel.OFF,
            reasoningEffort = model.level.reasoningEffort,
            jsonResponse = true,
            networkLogSource = logSource,
        ),
        providerId = model.selection.providerId,
        modelId = model.selection.modelId,
    )

    suspend fun generate(
        scene: AiIllustrationScene,
        shot: AiIllustrationShot,
        onDrawing: suspend () -> Unit,
    ): File = withContext(IO) {
        val settings = ReaderScenePreferences.load(book.bookUrl)
        val (target, size) = manualOutput(settings.imageSizeKey)
        val skillId = AiSkillRegistry.SKILL_SCENE_IMAGE_PROMPT
        val skill = AiSkillPackageRegistry.systemPackage(skillId) ?: fail(R.string.reader_scene_prompt_failed)
        val instructions = AiSkillPackageRegistry.readText(skillId, null, skill.contentHash).content.trim()
        val styles = ScenePictureStyleStore.available(appContext)
        val style = ScenePictureStyleStore.resolve(styles, settings.styleId)
        val prompt = compilePrompt(scene, shot, size.ratio, instructions)
        drawImage(target, size, sceneImagePromptWithStyle(prompt, style), null, imageFile(shot), onDrawing)
    }

    suspend fun splitSelection(selected: List<String>): List<ManualSceneRange> = withContext(IO) {
        require(selected.isNotEmpty())
        if (selected.size == 1) return@withContext listOf(ManualSceneRange(chapter.title, 0..0))
        val id = AiSkillRegistry.SKILL_SCENE_STORYBOARD
        val skill = AiSkillPackageRegistry.systemPackage(id) ?: fail(R.string.reader_scene_invalid_storyboard)
        val stage = SceneStoryboardStage.BOUNDARIES
        val instructions = AiSkillPackageRegistry.readText(id, stage.file, skill.contentHash).content
            .replace("整章正文", "用户所选的连续正文").replace("章末", "选区末尾")
        val reply = requestStoryboardStage(requireTextModel().copy(level = AiReasoningLevel.OFF),
            instructions, sceneStoryboardInput(chapter.title, selected), stage)
        parseManualSceneRanges(reply, selected) ?: fail(R.string.reader_scene_invalid_storyboard)
    }

    fun manualOutput(selectedSizeKey: String?): ScenePictureOutput {
        val target = AiImageGenerationClient.targetFor(AiBuiltinImageFeature.SCENE_ILLUSTRATION)
            ?: fail(R.string.reader_scene_select_image_model)
        val size = checkNotNull(target.sizes.preferredSceneSize(selectedSizeKey))
        return ScenePictureOutput(target, size)
    }

    suspend fun prepareSelection(
        selected: List<String>,
        selectedSourceParagraphs: List<String>,
        nearby: List<String>,
        chapterNumber: Int,
        output: ScenePictureOutput,
        settings: ReaderScenePreferences = ReaderScenePreferences(),
    ): PreparedScenePicture = withContext(IO) {
        val id = AiSkillRegistry.SKILL_SCENE_IMAGE_PROMPT
        val skill = AiSkillPackageRegistry.systemPackage(id) ?: fail(R.string.reader_scene_prompt_failed)
        val instructions = AiSkillPackageRegistry.readText(id, "manual.md", skill.contentHash).content.trim()
        val selectionId = cacheKey(selected.joinToString("\u0000"))
        val model = requireTextModel()
        val budget = (model.window ?: 32_000) - model.promptOutputBudget - 256 -
            AiChatContextManager.estimateTextTokens(instructions)
        val cancellation = currentCoroutineContext()
        val previous = (chapterNumber - 1 downTo maxOf(1, chapterNumber - 3)).asSequence().flatMap { number ->
            cancellation.ensureActive()
            readEarlierChapter(number)?.paragraphs.orEmpty().asSequence()
        }
        val work = BookCharacterProfile.workKey(book.name, book.author)
        val cards = appDb.bookCharacterDao.getCharacters(work)
        val enabledCards = cards.filter { it.enabled }
        val appearances = enabledCards.asSequence().filter { card ->
            (listOf(card.name) + card.aliases()).any { name ->
                name.length >= 2 && (selected.any { name in it } || nearby.any { name in it })
            }
        }.take(4).mapNotNull { card ->
            val description = card.initialPortraitDescription?.takeIf(String::isNotBlank)
                ?: runCatching { card.portraitAlbum().cover?.description }.getOrNull()?.takeIf(String::isNotBlank)
            description?.let { card.name to manualSceneText(it).take(400) }
        }.toMap()
        val styles = ScenePictureStyleStore.available(appContext)
        val input = buildManualScenePrompt(selectionId, selected, nearby.asSequence() + previous, output.size.ratio,
            budget, AiChatContextManager::estimateTextTokens, appearances, styles)
            ?: fail(R.string.reader_scene_prompt_context_small)
        val reply = requestText(model, instructions, input.toString(), model.promptOutputBudget, "AI场景插图 · 选区提示词")
        if (assistantReplyEndReason(reply.finishReason, streamEnded = true, refused = false) != null)
            fail(R.string.reader_scene_prompt_failed)
        val offeredStyleIds = input.getAsJsonArray("scene_styles")
            ?.mapTo(hashSetOf()) { it.asJsonObject["id"].asString }.orEmpty()
        val compiled = parseManualScenePrompt(reply.content, selectionId, selected, offeredStyleIds,
            selectedSourceParagraphs)
            ?: fail(R.string.reader_scene_prompt_failed)
        val avatarSheet = if (settings.avatarReference && output.target.supportsReference) {
            composeSceneAvatarSheet(appContext, selectSceneAvatars(compiled.characters, selected + nearby, cards))
        } else null
        val style = if (settings.simple) {
            ScenePictureStyleStore.resolve(styles, settings.styleId)
        } else {
            ScenePictureStyleStore.resolveStandard(styles, settings.styleId, settings.lastStandardStyleId)
        }
        val options = ScenePictureOptions(compiled.prompt, style, output.size)
        PreparedScenePicture(compiled.anchor, output, options,
            settings.avatarReference, avatarSheet, styles, compiled.suggestedStyleId)
    }

    suspend fun drawSelection(prepared: PreparedScenePicture, options: ScenePictureOptions): File = withContext(IO) {
        val avatars = prepared.avatarSheet
        val prompt = buildString {
            append(sceneImagePromptWithStyle(options.prompt.trim(), options.style))
            if (avatars != null) {
                append("\n\n参考图只用于脸型、眉眼及发型。保持本场文字约定的人物、服饰、道具、动作、站位和环境。")
                append(" 以头像下方的姓名对应人物，保持本场原有的机位、视线和脸部朝向。参考头像：")
                append(avatars.names.joinToString("、"))
            }
            if (options.size.ratio != prepared.output.size.ratio) {
                append("\n\n本次出图使用 ${options.size.ratio} 画幅，按该画幅安排画面中的人物、动作和环境。")
            }
        }
        val folder = File(appContext.cacheDir, "manual-scene-previews").apply { check(mkdirs() || isDirectory) }
        val preview = File(folder, "${java.util.UUID.randomUUID()}.image")
        drawImage(prepared.output.target, options.size, prompt, avatars?.image, preview) {}
    }

    private suspend fun drawImage(
        target: AiImageGenerationTarget,
        size: AiImageOutputSize,
        prompt: String,
        reference: AiImageReference?,
        destination: File,
        onDrawing: suspend () -> Unit,
    ): File {
        currentCoroutineContext().ensureActive()
        onDrawing()
        val bytes = AiImageGenerationClient.generate(target, prompt, size, reference)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            fail(R.string.reader_scene_image_failed)
        }
        currentCoroutineContext().ensureActive()
        return destination.also { writeSceneCacheFile(it, bytes) }
    }

    private suspend fun compilePrompt(
        scene: AiIllustrationScene,
        shot: AiIllustrationShot,
        aspectRatio: String,
        instructions: String,
    ): String {
        val model = requireTextModel()
        val inputLimit = (model.window ?: 32_000) - model.promptOutputBudget - 256 -
            AiChatContextManager.estimateTextTokens(instructions)
        val context = currentCoroutineContext()
        val previousChapters = (chapter.number - 1 downTo maxOf(1, chapter.number - 3)).asSequence()
            .mapNotNull { number ->
                context.ensureActive()
                readEarlierChapter(number)
            }
        val request = buildSceneImagePromptInput(
            chapter, scene, shot, aspectRatio, previousChapters, inputLimit, AiChatContextManager::estimateTextTokens,
        ) ?: fail(R.string.reader_scene_prompt_context_small)
        val result = try {
            requestText(model, instructions, request.json, model.promptOutputBudget, "AI场景插图 · 提示词整理")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            throw SceneIllustrationException(appContext.getString(R.string.reader_scene_prompt_failed), error)
        }
        if (assistantReplyEndReason(result.finishReason, streamEnded = true, refused = false) != null) {
            fail(R.string.reader_scene_prompt_failed)
        }
        return parseSceneImagePrompt(result.content, request.shotId) ?: fail(R.string.reader_scene_prompt_failed)
    }

    private fun readEarlierChapter(number: Int): SceneImageSourceChapter? {
        val earlier = appDb.bookChapterDao.getChapter(book.bookUrl, number - 1)?.takeUnless { it.isVolume } ?: return null
        return try {
            val content = BookHelp.getContent(book, earlier) ?: return null
            val paragraphs = ContentProcessor.get(book).getContent(book, earlier, content, includeTitle = false).textList
            SceneImageSourceChapter(number, earlier.title, paragraphs)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    private fun imageFile(shot: AiIllustrationShot): File =
        File(directory, "${cacheKey("${shot.paragraphs}\u0000${shot.title}\u0000${shot.prompt}")}.image")

    private fun cacheKey(text: String): String = text.encodeUtf8().sha256().hex()

    private fun fail(message: Int): Nothing = throw SceneIllustrationException(appContext.getString(message))
}

@Synchronized
private fun writeSceneCacheFile(file: File, bytes: ByteArray) {
    val target = AtomicFile(file)
    val stream = target.startWrite()
    try {
        stream.write(bytes)
        target.finishWrite(stream)
    } catch (error: IOException) {
        target.failWrite(stream)
        throw error
    }
}
