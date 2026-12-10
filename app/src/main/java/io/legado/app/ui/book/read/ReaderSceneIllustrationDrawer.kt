package io.legado.app.ui.book.read

import android.os.SystemClock
import androidx.activity.ComponentDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.help.ai.AiIllustrationScene
import io.legado.app.help.ai.AiIllustrationShot
import io.legado.app.help.ai.AiImageGenerationHttpException
import io.legado.app.help.ai.AiSceneIllustration
import io.legado.app.help.ai.ManualSceneRange
import io.legado.app.help.ai.PreparedScenePicture
import io.legado.app.help.ai.ScenePictureOutput
import io.legado.app.help.ai.SceneIllustrationException
import io.legado.app.help.ai.SceneImageSourceChapter
import io.legado.app.help.ai.manualSceneText
import io.legado.app.help.book.ReaderScenePreferences
import io.legado.app.ui.book.character.readerCharacterHeaderAccentColor
import io.legado.app.ui.book.read.config.AiPurifyCaption
import io.legado.app.ui.book.read.config.AiPurifyDrawer
import io.legado.app.ui.book.read.config.showReadComposeDialog
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.api.IllustrationParagraph
import io.legado.app.ui.design.components.compose.NgFormActionButton
import io.legado.app.ui.design.components.compose.NgFormGroupDivider
import io.legado.app.ui.design.components.compose.NgFormPanel
import io.legado.app.ui.design.components.NgButtonVariant
import io.legado.app.ui.config.AiImagePreview
import io.legado.app.ui.design.theme.NgTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import io.legado.app.utils.toastOnUi

internal class ReaderManualIllustrationSession(
    private val activity: ReadBookActivity,
    book: Book,
    private val paragraphs: List<IllustrationParagraph>,
    private val inline: ReaderInlineIllustration,
    private val settings: ReaderScenePreferences,
) {
    private val first = paragraphs.first().chapter
    private val illustration = AiSceneIllustration(activity, book, first.chapter.url,
        SceneImageSourceChapter(first.chapter.index + 1, first.title, first.sourceParagraphs))
    private val text = paragraphs.map { manualSceneText(it.text) }
    private var dialog: ComponentDialog? = null
    private var job: Job? = null
    private var jobGeneration = 0
    private var ranges by mutableStateOf<List<ManualSceneRange>>(emptyList())
    private var active by mutableStateOf<ManualSceneRange?>(null)
    private var prepared by mutableStateOf<PreparedScenePicture?>(null)
    private var excerpt by mutableStateOf<ReaderSceneExcerpt?>(null)
    private var started by mutableStateOf<Long?>(null)
    private var stage by mutableStateOf(R.string.reader_scene_selection_running)
    private var error by mutableStateOf<String?>(null)

    fun open() {
        if (settings.simple && paragraphs.size == 1) {
            val scene = ManualSceneRange(first.title, 0..0)
            try {
                startInline(scene, illustration.manualOutput(settings.imageSizeKey), sceneExcerpt(scene))
            } catch (failure: SceneIllustrationException) {
                activity.toastOnUi(failure.message ?: activity.getString(R.string.reader_scene_image_failed))
            }
            return
        }
        dialog = showReadComposeDialog(activity, marginDp = 0, bottomAligned = true,
            cancelOnTouchOutside = false, onDismiss = {
                dialog = null
                jobGeneration++
                job?.cancel()
                activity.bottomDialog = (activity.bottomDialog - 1).coerceAtLeast(0)
            }) { dismiss ->
            val back: () -> Unit = {
                if (active != null && ranges.size > 1) {
                    jobGeneration++
                    job?.cancel()
                    job = null
                    prepared = null
                    excerpt = null
                    active = null
                    started = null
                    error = null
                } else dismiss()
            }
            BackHandler(onBack = back)
            val scene = active
            val draft = prepared
            val source = excerpt
            when {
                started == null && draft != null && source != null && scene != null ->
                    ReaderScenePictureEditor(scene.title, draft, draft.options, source, redraw = false, onBack = back) {
                        inline.startPrepared(paragraphs.last(), scene.title, source, illustration, draft, it)
                        dismiss()
                    }
                scene == null && ranges.size > 1 -> AiPurifyDrawer(
                    title = stringResource(R.string.reader_scene_choose_selection), onNavigate = back,
                ) {
                    NgFormPanel {
                        LazyColumn {
                            itemsIndexed(ranges, key = { _, item -> item.paragraphs.first }) { index, item ->
                                if (index > 0) NgFormGroupDivider(horizontalPadding = 14.dp)
                                Column(
                                    Modifier.fillMaxWidth().clickable(role = Role.Button) { generate(item) }
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    SceneTitle(item.title)
                                    AiPurifyCaption(stringResource(R.string.reader_scene_selected_range,
                                        item.paragraphs.first + 1, item.paragraphs.last + 1))
                                    Text(text[item.paragraphs.first], color = Color(NgTheme.colors.onSurfaceVariant),
                                        fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (item.paragraphs.last != item.paragraphs.first) {
                                        Text(text[item.paragraphs.last], color = Color(NgTheme.colors.onSurfaceVariant),
                                            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
                else -> SceneProgressDrawer(
                    title = stringResource(R.string.read_scene_book_settings),
                    subject = scene?.title ?: first.title,
                    stage = stringResource(stage),
                    startedAt = started,
                    error = error,
                    onNavigate = back,
                    onRetry = { if (scene != null) generate(scene) else analyze() },
                    back = scene != null && ranges.size > 1,
                )
            }
        }
        activity.bottomDialog++
        analyze()
    }

    fun dispose() {
        dialog?.dismiss()
    }

    private fun analyze() = launch(R.string.reader_scene_selection_running, R.string.reader_scene_analysis_failed) {
        ranges = illustration.splitSelection(text)
        ranges.singleOrNull()?.let { prepareFlow(it) }
    }

    private fun generate(scene: ManualSceneRange) =
        launch(R.string.reader_scene_prompt_running, R.string.reader_scene_prompt_failed) { prepareFlow(scene) }

    private fun sceneExcerpt(scene: ManualSceneRange): ReaderSceneExcerpt {
        val anchor = paragraphs.last()
        return ReaderSceneExcerpt(
            selected = paragraphs.slice(scene.paragraphs).map { it.text },
            chapterTitle = anchor.chapter.title,
            paragraphIndex = anchor.index,
            insertAfter = anchor.chapter.sourceParagraphs[anchor.index],
        )
    }

    private fun startInline(scene: ManualSceneRange, output: ScenePictureOutput, source: ReaderSceneExcerpt) {
        inline.start(paragraphs.last(), scene.title, source, illustration, output) { prepare(scene, output) }
    }

    private suspend fun prepareFlow(scene: ManualSceneRange) {
        active = scene
        val output = illustration.manualOutput(settings.imageSizeKey)
        val source = sceneExcerpt(scene)
        if (settings.simple) {
            startInline(scene, output, source)
            dialog?.dismiss()
        } else {
            if (stage != R.string.reader_scene_prompt_running) started = SystemClock.elapsedRealtime()
            stage = R.string.reader_scene_prompt_running
            val draft = prepare(scene, output)
            prepared = draft
            excerpt = source
        }
    }

    private suspend fun prepare(scene: ManualSceneRange, output: ScenePictureOutput): PreparedScenePicture {
        val targets = paragraphs.slice(scene.paragraphs)
        val context = targets.groupBy { it.chapter }.flatMap { (chapter, parts) ->
            val chapterText = chapter.sourceParagraphs
            val firstIndex = parts.first().index
            val lastIndex = parts.last().index
            val priorSceneInChapter = paragraphs.getOrNull(scene.paragraphs.first - 1)?.chapter === chapter
            val followingSceneInChapter = paragraphs.getOrNull(scene.paragraphs.last + 1)?.chapter === chapter
            val start = if (priorSceneInChapter) firstIndex else (firstIndex - 24).coerceAtLeast(0)
            val end = if (followingSceneInChapter) lastIndex else (lastIndex + 16).coerceAtMost(chapterText.lastIndex)
            chapterText.slice(start..end)
        }
        return illustration.prepareSelection(
            selected = text.slice(scene.paragraphs),
            selectedSourceParagraphs = targets.map { it.chapter.sourceParagraphs[it.index] },
            nearby = context,
            chapterNumber = targets.first().chapter.chapter.index + 1,
            output = output,
            settings = settings,
        )
    }

    private fun launch(label: Int, fallback: Int, work: suspend () -> Unit) {
        if (job?.isActive == true) return
        val generation = ++jobGeneration
        started = SystemClock.elapsedRealtime()
        stage = label
        error = null
        job = activity.lifecycleScope.launch {
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (generation != jobGeneration) return@launch
                error = when (failure) {
                    is SceneIllustrationException -> failure.message
                    is AiImageGenerationHttpException -> activity.getString(
                        R.string.ai_character_portrait_http_error, failure.statusCode)
                    else -> activity.getString(fallback)
                }
            } finally {
                if (generation == jobGeneration) started = null
            }
        }
    }
}

internal class ReaderSceneIllustrationSession(
    private val activity: ReadBookActivity,
    book: Book,
    chapter: TextChapter,
) {
    private val bookUrl = book.bookUrl
    private val chapterUrl = chapter.chapter.url
    private val chapterTitle = chapter.title
    private val chapterIndex = chapter.chapter.index
    private val paragraphs = chapter.sourceParagraphs
    private val illustration = AiSceneIllustration(
        activity, book, chapterUrl, SceneImageSourceChapter(chapterIndex + 1, chapterTitle, paragraphs),
    )
    private val listState = LazyListState()
    private var dialog: ComponentDialog? = null
    private var analysisJob: Job? = null
    private var imageJob: Job? = null
    private var analysisStarted by mutableStateOf<Long?>(null)
    private var analysisError by mutableStateOf<String?>(null)
    private var scenes by mutableStateOf<List<AiIllustrationScene>?>(null)
    private var images by mutableStateOf<Map<AiIllustrationShot, File>>(emptyMap())
    private var activeShot by mutableStateOf<AiIllustrationShot?>(null)
    private var sourceShot by mutableStateOf<AiIllustrationShot?>(null)
    private var generating by mutableStateOf<AiIllustrationShot?>(null)
    private var imageStage by mutableStateOf(R.string.reader_scene_prompt_running)
    private var imageStarted by mutableStateOf(0L)
    private var imageError by mutableStateOf<Pair<AiIllustrationShot, String>?>(null)

    fun matches(currentBookUrl: String, chapter: TextChapter): Boolean =
        currentBookUrl == bookUrl && chapter.chapter.url == chapterUrl && chapter.chapter.index == chapterIndex &&
            chapter.title == chapterTitle && chapter.sourceParagraphs == paragraphs

    fun open() {
        if (dialog != null || activity.isFinishing || activity.isDestroyed) return
        if (scenes == null && analysisError == null && analysisStarted == null) analyze()
        dialog = showReadComposeDialog(
            context = activity,
            marginDp = 0,
            bottomAligned = true,
            cancelOnTouchOutside = false,
            onDismiss = {
                dialog = null
                activity.bottomDialog = (activity.bottomDialog - 1).coerceAtLeast(0)
            },
        ) { dismiss ->
            BackHandler { back(dismiss) }
            Content(dismiss)
        }
        activity.bottomDialog++
    }

    fun dispose() {
        analysisJob?.cancel()
        imageJob?.cancel()
        dialog?.dismiss()
    }

    private fun analyze() {
        if (analysisJob?.isActive == true) return
        analysisError = null
        analysisStarted = SystemClock.elapsedRealtime()
        analysisJob = activity.lifecycleScope.launch {
            try {
                val result = illustration.storyboard()
                images = result.images
                scenes = result.scenes
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                analysisError = message(error, R.string.reader_scene_analysis_failed)
            } finally {
                analysisStarted = null
            }
        }
    }

    private fun generate(shot: AiIllustrationShot) {
        sourceShot = null
        activeShot = shot
        if (images.containsKey(shot) || imageJob?.isActive == true) return
        val scene = scenes?.firstOrNull { shot in it.shots } ?: return
        imageError = null
        generating = shot
        imageStage = R.string.reader_scene_prompt_running
        imageStarted = SystemClock.elapsedRealtime()
        imageJob = activity.lifecycleScope.launch {
            try {
                val image = illustration.generate(scene, shot) {
                    withContext(Main.immediate) { imageStage = R.string.reader_scene_image_running }
                }
                images = images + (shot to image)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                imageError = shot to message(error, R.string.reader_scene_image_failed)
            } finally {
                generating = null
            }
        }
    }

    private fun message(error: Exception, fallback: Int): String = when (error) {
        is SceneIllustrationException -> error.message.orEmpty()
        is AiImageGenerationHttpException -> activity.getString(R.string.ai_character_portrait_http_error, error.statusCode)
        else -> activity.getString(fallback)
    }

    private fun back(dismiss: () -> Unit) {
        when {
            sourceShot != null -> sourceShot = null
            activeShot != null -> activeShot = null
            else -> dismiss()
        }
    }

    @Composable
    private fun Content(dismiss: () -> Unit) {
        val currentScenes = scenes
        val source = sourceShot
        val shot = activeShot
        when {
            source != null -> SceneSourceDrawer(
                shot = source,
                paragraphs = paragraphs,
                hasImage = images.containsKey(source),
                generating = generating,
                onBack = { back(dismiss) },
                onGenerate = { generate(source) },
            )
            shot != null -> {
                val image = images[shot]
                if (image != null) {
                    SceneImageDrawer(shot.title, image, { back(dismiss) })
                } else {
                    SceneProgressDrawer(
                        title = stringResource(R.string.reader_scene_image_title),
                        subject = shot.title,
                        stage = stringResource(imageStage),
                        startedAt = imageStarted.takeIf { generating == shot },
                        error = imageError?.takeIf { it.first == shot }?.second,
                        onNavigate = { back(dismiss) },
                        back = true,
                        onRetry = { generate(shot) },
                        onCancel = {
                            imageJob?.cancel()
                            activeShot = null
                        },
                    )
                }
            }
            currentScenes != null -> SceneListDrawer(
                chapterTitle = chapterTitle,
                scenes = currentScenes,
                images = images,
                generating = generating,
                state = listState,
                onClose = dismiss,
                onSource = { sourceShot = it },
                onGenerate = ::generate,
            )
            else -> SceneProgressDrawer(
                title = stringResource(R.string.reader_scene_illustrate),
                subject = chapterTitle,
                stage = stringResource(R.string.reader_scene_analysis_running),
                startedAt = analysisStarted,
                error = analysisError,
                onNavigate = dismiss,
                onRetry = ::analyze,
                onCancel = {
                    analysisError = activity.getString(R.string.reader_scene_analysis_cancelled)
                    analysisJob?.cancel()
                },
            )
        }
    }
}

@Composable
private fun SceneProgressDrawer(
    title: String,
    subject: String,
    stage: String,
    startedAt: Long?,
    error: String?,
    onNavigate: () -> Unit,
    onRetry: () -> Unit,
    onCancel: (() -> Unit)? = null,
    back: Boolean = false,
) {
    AiPurifyDrawer(
        title = title,
        onNavigate = onNavigate,
        back = back,
        trailing = if (startedAt == null) null else {
            {
                CharacterCardHeaderElapsedTime(ReaderCharacterCardTiming(startedAt), readerCharacterHeaderAccentColor())
            }
        },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .heightIn(min = 152.dp).padding(horizontal = 16.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        ) {
            if (startedAt != null) CircularProgressIndicator(Modifier.size(31.dp), color = Color(NgTheme.colors.primary))
            SceneTitle(subject, textAlign = TextAlign.Center)
            if (startedAt != null || error != null) {
                Text(
                    if (startedAt != null) stage else error.orEmpty(),
                    color = Color(NgTheme.colors.onSurfaceVariant),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
            }
            if (startedAt == null) {
                NgFormActionButton(stringResource(R.string.retry), onRetry)
            } else if (onCancel != null) {
                NgFormActionButton(stringResource(R.string.cancel), onCancel)
            }
        }
    }
}

@Composable
private fun SceneListDrawer(
    chapterTitle: String,
    scenes: List<AiIllustrationScene>,
    images: Map<AiIllustrationShot, File>,
    generating: AiIllustrationShot?,
    state: LazyListState,
    onClose: () -> Unit,
    onSource: (AiIllustrationShot) -> Unit,
    onGenerate: (AiIllustrationShot) -> Unit,
) {
    AiPurifyDrawer(title = stringResource(R.string.reader_scene_list), onNavigate = onClose) {
        NgFormPanel {
            LazyColumn(state = state) {
                item("chapter") {
                    AiPurifyCaption(chapterTitle, Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
                    if (scenes.isEmpty()) {
                        Text(
                            stringResource(R.string.reader_scene_empty),
                            Modifier.padding(start = 14.dp, end = 14.dp, bottom = 16.dp),
                            color = Color(NgTheme.colors.onSurface),
                            fontSize = 15.sp,
                        )
                    }
                }
                for (scene in scenes) {
                    item("scene-${scene.paragraphs.first}") {
                        NgFormGroupDivider(horizontalPadding = 14.dp)
                        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp)) {
                            SceneTitle(scene.title)
                            AiPurifyCaption(paragraphLabel(scene.paragraphs))
                        }
                    }
                    itemsIndexed(scene.shots, key = { index, _ -> "shot-${scene.paragraphs.first}-$index" }) { _, shot ->
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                Modifier.weight(1f).heightIn(min = 48.dp)
                                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.reader_scene_source)) {
                                        onSource(shot)
                                    }.padding(vertical = 7.dp),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(shot.title, color = Color(NgTheme.colors.onSurface), fontSize = 15.sp)
                                AiPurifyCaption(paragraphLabel(shot.paragraphs))
                            }
                            SceneGenerateAction(shot, images.containsKey(shot), generating) { onGenerate(shot) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SceneGenerateAction(
    shot: AiIllustrationShot,
    hasImage: Boolean,
    generating: AiIllustrationShot?,
    onClick: () -> Unit,
) {
    NgFormActionButton(
        text = stringResource(
            when {
                hasImage -> R.string.reader_scene_preview
                generating == shot -> R.string.reader_scene_image_pending
                else -> R.string.reader_scene_generate
            },
        ),
        enabled = hasImage || generating == null || generating == shot,
        onClick = onClick,
        minimumWidth = 58.dp,
    )
}

@Composable
private fun SceneSourceDrawer(
    shot: AiIllustrationShot,
    paragraphs: List<String>,
    hasImage: Boolean,
    generating: AiIllustrationShot?,
    onBack: () -> Unit,
    onGenerate: () -> Unit,
) {
    AiPurifyDrawer(title = stringResource(R.string.reader_scene_source), onNavigate = onBack, back = true) {
        NgFormPanel {
            LazyColumn {
                item("title") {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            SceneTitle(shot.title)
                            AiPurifyCaption(paragraphLabel(shot.paragraphs))
                        }
                        SceneGenerateAction(shot, hasImage, generating, onGenerate)
                    }
                }
                items(shot.paragraphs.count(), key = { it }) { index ->
                    Text(
                        paragraphs[shot.paragraphs.first - 1 + index],
                        Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                        color = Color(NgTheme.colors.onSurface),
                        fontSize = 15.sp,
                        lineHeight = 23.sp,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun SceneImageDrawer(
    subject: String,
    image: File,
    onBack: () -> Unit,
) {
    var fullScreen by remember(image) { mutableStateOf(false) }
    if (fullScreen) AiImagePreview(image, onDismiss = { fullScreen = false })
    AiPurifyDrawer(title = stringResource(R.string.reader_scene_preview), onNavigate = onBack, back = true) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(
                Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SceneTitle(subject)
                val imageShape = RoundedCornerShape(NgTheme.shapes.mediumDp.dp)
                Box(
                    Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * .57f).dp)
                        .aspectRatio(2f / 3f, matchHeightConstraintsFirst = true)
                        .clip(imageShape)
                        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.reader_scene_full_screen)) {
                            fullScreen = true
                        },
                ) {
                    GlideImage(model = image, contentDescription = subject, contentScale = ContentScale.Fit,
                        modifier = Modifier.matchParentSize()) { it.error(R.drawable.image_loading_error) }
                    Icon(
                        painterResource(R.drawable.ic_fullscreen), null,
                        Modifier.align(Alignment.TopEnd).padding(8.dp)
                            .background(Color.Black.copy(alpha = .56f), RoundedCornerShape(8.dp))
                            .padding(7.dp).size(17.dp),
                        tint = Color.White,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
internal fun SceneCandidateVersions(versions: List<File>, selectedVersion: Int, onVersion: (Int) -> Unit) {
    AiPurifyCaption(stringResource(R.string.reader_scene_candidate_version, selectedVersion + 1, versions.size))
    LazyRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(versions, key = { _, file -> file.path }) { index, file ->
            val selected = index == selectedVersion
            val shape = RoundedCornerShape(7.dp)
            GlideImage(
                model = file,
                contentDescription = stringResource(R.string.reader_scene_candidate_version, index + 1, versions.size),
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(48.dp).clip(shape)
                    .selectable(selected, role = Role.RadioButton) { if (!selected) onVersion(index) }
                    .border(if (selected) 2.dp else 0.dp,
                        if (selected) Color(NgTheme.colors.primary) else Color.Transparent, shape),
            )
        }
    }
}

@Composable
private fun SceneTitle(title: String, textAlign: TextAlign = TextAlign.Start) {
    Text(
        title,
        color = Color(NgTheme.colors.onSurface),
        fontSize = 16.sp,
        fontWeight = FontWeight.Medium,
        textAlign = textAlign,
    )
}

@Composable
private fun paragraphLabel(range: IntRange): String =
    if (range.first == range.last) stringResource(R.string.reader_scene_paragraph, range.first)
    else stringResource(R.string.reader_scene_paragraphs, range.first, range.last)
