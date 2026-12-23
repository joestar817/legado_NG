package io.legado.app.ui.book.character

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.ImageView
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.bumptech.glide.Glide
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.base.AppContextWrapper
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookCharacter
import io.legado.app.data.entities.BookCharacterTtsBinding
import io.legado.app.help.tts.BookTtsAutomationConfig
import io.legado.app.ui.config.TtsSheetLaunchDebouncer
import io.legado.app.ui.design.components.compose.NgDrawerBackdropSource
import io.legado.app.ui.design.components.view.NgBackdropSourceLayout
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BookCharacterDetailActivity : AppCompatActivity() {
    private var characters by mutableStateOf(emptyList<BookCharacter>())
    private var voiceCatalog by mutableStateOf(BookCharacterVoiceCatalog())
    private var voiceCatalogJob: Job? = null
    private val voiceSheetDebouncer = TtsSheetLaunchDebouncer()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppContextWrapper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(0x50000000),
            navigationBarStyle = SystemBarStyle.dark(0x50000000),
        )
        val workKey = intent.getStringExtra(BookCharacterActivity.EXTRA_WORK_KEY).orEmpty()
        val characterId = intent.getLongExtra(BookCharacterActivity.EXTRA_CHARACTER_ID, 0L)
        if (workKey.isBlank() || characterId <= 0L) {
            finish()
            return
        }
        val automaticStyle = intent.automaticCharacterSilhouetteStyle()
        val chapterBookUrl = intent.getStringExtra(EXTRA_CHAPTER_URL)
        setContent {
            NgAppTheme(updateSystemBars = false) {
                val silhouetteStyle = rememberBookCharacterSilhouetteStyle(workKey).resolve(automaticStyle)
                val ordered = characters
                if (ordered.isEmpty()) {
                    Box(Modifier.fillMaxSize().background(Color.Black))
                    return@NgAppTheme
                }
                val rolePager = rememberPagerState(initialPage = ordered.indexOfFirst { it.id == characterId }.coerceAtLeast(0)) {
                    ordered.size
                }
                val roleEngineId = voiceCatalog.roleEngineId
                val bindings by remember(workKey, roleEngineId) {
                    combine(appDb.bookCharacterDao.flowTtsBindings(workKey), appDb.bookCharacterDao.flowActiveVoiceStages(workKey)) { rows, stages ->
                        rows.roleVoiceSummaries(BookTtsAutomationConfig.stagedVoicesEnabled(workKey), roleEngineId, stages.toSet())
                    }
                        .flowOn(IO)
                }.collectAsStateWithLifecycle(initialValue = emptyMap())
                val rolesByCard by remember(workKey) {
                    appDb.bookCharacterDao.flowTtsCastRoles(workKey)
                        .map { roles -> roles.mapNotNull { role -> role.linkedCharacterId?.let { it to role } }.toMap() }
                        .flowOn(IO)
                }.collectAsStateWithLifecycle(initialValue = emptyMap())
                VerticalPager(
                    state = rolePager, modifier = Modifier.fillMaxSize(),
                    key = { index -> ordered.getOrNull(index)?.id ?: -(index.toLong() + 1) },
                ) { page ->
                    val value = ordered.getOrNull(page) ?: return@VerticalPager
                    var openGeneration by remember { mutableStateOf(false) }
                    var selectedId by remember { mutableStateOf<String?>(null) }
                    var requestedId by remember { mutableStateOf<String?>(null) }
                    var portraitGenerationTarget by remember { mutableStateOf<BookCharacter?>(null) }
                    val voiceRole = rolesByCard[value.id]
                    val voiceSummary = voiceRole?.id?.let(bindings::get)
                    BookCharacterDetail(
                        character = value,
                        currentRole = page == rolePager.currentPage,
                        settledRole = page == rolePager.settledPage,
                        silhouetteStyle = silhouetteStyle,
                        voiceSummary = getString(
                            R.string.character_tts_speaker_summary,
                            if (voiceRole?.ignored == true) {
                                getString(R.string.character_tts_blacklisted)
                            } else {
                                voiceCatalog.roleVoiceName(this@BookCharacterDetailActivity, voiceSummary)
                            },
                        ),
                        onBack = ::finish,
                        requestedId = requestedId,
                        onSelected = { selectedId = it },
                        onPositioned = { requestedId = null },
                        onAlbum = { openGeneration = false; portraitGenerationTarget = value },
                        onGeneratePortrait = { openGeneration = true; portraitGenerationTarget = value },
                        onEdit = {
                            showDialogFragment(BookCharacterEditDialog(value.workKey, value.id))
                        },
                        onChooseVoice = {
                            if (voiceRole?.ignored == true) {
                                toastOnUi(R.string.character_tts_blacklisted)
                            } else if (voiceSheetDebouncer.tryAcquire(SystemClock.elapsedRealtime())) {
                                showBookCharacterVoiceSheet(
                                    title = value.name,
                                    target = BookCharacterTtsBinding.castRole(value.workKey, voiceRole?.id ?: 0L),
                                    onCatalogRefreshed = ::reloadVoiceCatalog,
                                    resolveTarget = {
                                        appDb.bookCharacterDao.addCharacterToCasting(value)?.let {
                                            BookCharacterTtsBinding.castRole(it.workKey, it.id)
                                        }
                                    },
                                )
                            }
                        },
                    )
                    portraitGenerationTarget?.let { target ->
                        CharacterAlbumSheet(
                            initialCharacter = target, selectedId = selectedId, startGeneration = openGeneration,
                            onExtract = chapterBookUrl?.let { url ->
                                val paragraph = if (target.id == characterId) intent.getIntExtra(EXTRA_PARAGRAPH_INDEX, -1) else -1
                                CharacterPortraitChapter(target.workKey, url, intent.getIntExtra(EXTRA_CHAPTER_INDEX, -1), paragraph)
                                    .extractor(target.name, target.aliases())
                            },
                            onDismiss = { imageId ->
                                portraitGenerationTarget = null
                                requestedId = imageId
                            },
                        )
                    }
                }
            }
        }
        lifecycleScope.launch {
            appDb.bookCharacterDao.flowCharacters(workKey)
                .collect { rows ->
                    val ordered = rows.filter { it.enabled || it.id == characterId }
                    if (ordered.isEmpty() || (characters.isEmpty() && ordered.none { it.id == characterId })) {
                        finish()
                    } else {
                        characters = ordered
                    }
                }
        }
    }

    override fun onResume() {
        super.onResume()
        reloadVoiceCatalog()
    }

    private fun reloadVoiceCatalog() {
        voiceCatalogJob?.cancel()
        voiceCatalogJob = lifecycleScope.launch {
            val key = intent.getStringExtra(BookCharacterActivity.EXTRA_WORK_KEY) ?: return@launch
            voiceCatalog = withContext(IO) { BookCharacterVoiceCatalog.load(key) }
        }
    }

    companion object {
        private const val EXTRA_CHAPTER_URL = "portraitChapterBook"
        private const val EXTRA_CHAPTER_INDEX = "portraitChapterIndex"
        private const val EXTRA_PARAGRAPH_INDEX = "portraitParagraphIndex"
        internal fun open(
            context: Context,
            workKey: String,
            characterId: Long,
            automaticSilhouetteStyle: BookCharacterSilhouetteStyle,
            chapterBookUrl: String? = null,
            chapterIndex: Int = -1,
            paragraphIndex: Int = -1,
        ) {
            context.startActivity(Intent(context, BookCharacterDetailActivity::class.java).apply {
                putExtra(BookCharacterActivity.EXTRA_WORK_KEY, workKey)
                putExtra(BookCharacterActivity.EXTRA_CHARACTER_ID, characterId)
                putExtra(EXTRA_CHAPTER_URL, chapterBookUrl)
                putExtra(EXTRA_CHAPTER_INDEX, chapterIndex)
                putExtra(EXTRA_PARAGRAPH_INDEX, paragraphIndex)
                putAutomaticCharacterSilhouetteStyle(automaticSilhouetteStyle)
            })
        }
    }
}

@Composable
private fun BookCharacterDetail(
    character: BookCharacter,
    currentRole: Boolean,
    settledRole: Boolean,
    silhouetteStyle: BookCharacterSilhouetteStyle,
    voiceSummary: String,
    onBack: () -> Unit,
    requestedId: String?,
    onSelected: (String?) -> Unit,
    onPositioned: () -> Unit,
    onAlbum: () -> Unit,
    onGeneratePortrait: () -> Unit,
    onEdit: () -> Unit,
    onChooseVoice: () -> Unit,
) {
    val context = LocalContext.current
    val album = remember(character.portraitAlbumJson, character.portraitUri) { character.portraitAlbum() }
    val images = album.images
    val pager = rememberPagerState(initialPage = images.indexOfFirst { it.id == album.cover?.id }.coerceAtLeast(0)) {
        images.size.coerceAtLeast(1)
    }
    LaunchedEffect(settledRole) {
        if (!settledRole) return@LaunchedEffect
        val coverPage = images.indexOfFirst { it.id == album.cover?.id }.coerceAtLeast(0)
        if (pager.currentPage != coverPage) pager.scrollToPage(coverPage)
    }
    val active = images.getOrNull(pager.currentPage)
    LaunchedEffect(requestedId, images) {
        val dest = requestedId ?: return@LaunchedEffect
        val position = images.indexOfFirst { it.id == dest }
        if (position >= 0) { pager.scrollToPage(position); onPositioned() }
    }
    LaunchedEffect(active?.id) { onSelected(active?.id) }
    val silhouette = silhouetteStyle.forRole(character.roleTag, character.gender, hasPortrait = images.isNotEmpty())
    val role = BookCharacterLabels.roleLabel(context, character.roleTag)
    val overlayBackground = Color.Black.copy(alpha = 0.57f)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val infoHeight = maxHeight * 0.35f
        HorizontalPager(state = pager, modifier = Modifier.matchParentSize(),
            key = { images.getOrNull(it)?.id ?: "empty" }) { page ->
            val image = images.getOrNull(page)
            val uri = BookCharacterPortraits.localUri(image?.uri)
            if (uri != null) {
                AlbumPicturePage(uri, image?.title, silhouette, isCurrent = currentRole && pager.currentPage == page)
            } else if (currentRole) {
                NgDrawerBackdropSource(Modifier.fillMaxSize()) {
                    BookCharacterPortraitImage(null, silhouette, null, Modifier.fillMaxSize())
                }
            } else {
                BookCharacterPortraitImage(null, silhouette, null, Modifier.fillMaxSize())
            }
        }
        Box(
            Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.systemBars)
                .background(Color.Black.copy(alpha = 0.30f))
        )
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .padding(start = 9.dp, top = 2.dp, end = 13.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BookCharacterDetailBack(overlayBackground, onBack)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BookCharacterDetailAction(
                        label = stringResource(R.string.ai_image_generate),
                        background = overlayBackground,
                        onClick = onGeneratePortrait,
                        modifier = Modifier.testTag("character_detail_generate_portrait"),
                    ) { tint ->
                        Icon(
                            painterResource(R.drawable.ic_ai),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = tint,
                        )
                    }
                    BookCharacterDetailAction(
                        label = stringResource(R.string.edit),
                        background = overlayBackground,
                        onClick = onEdit,
                    ) { tint ->
                        Icon(Icons.Rounded.Edit, null, Modifier.size(18.dp), tint = tint)
                    }
                }
            }
            Column(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 20.dp)
                    .heightIn(max = infoHeight).clip(RoundedCornerShape(16.dp))
                    .background(overlayBackground)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(character.name, Modifier.widthIn(max = this@BoxWithConstraints.maxWidth * 0.32f),
                        color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (role.isNotEmpty()) {
                        val leadColor = when (character.roleTag) {
                            BookCharacter.RoleTag.MALE_LEAD -> colorResource(R.color.ng_tts_gender_male)
                            BookCharacter.RoleTag.FEMALE_LEAD -> colorResource(R.color.ng_tts_gender_female)
                            else -> null
                        }
                        val shape = if (leadColor != null) RoundedCornerShape(3.dp) else CircleShape
                        Text(
                            text = role,
                            modifier = Modifier.background(leadColor ?: Color(0x806078A7), shape).padding(horizontal = 6.dp),
                            color = Color.White,
                            fontSize = 11.sp,
                            lineHeight = if (leadColor != null) 14.sp else TextUnit.Unspecified,
                            maxLines = 1,
                        )
                    }
                    Row(Modifier.weight(1f).heightIn(min = 32.dp).clickable(role = Role.Button, onClick = onAlbum),
                        horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        Text(active?.title?.takeIf(String::isNotBlank) ?: stringResource(if (active == null) R.string.portrait_album else R.string.album_untitled),
                            Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End,
                            color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (images.size > 1) Text("  ${pager.currentPage + 1}/${images.size}", color = Color.White, fontSize = 11.sp)
                        Icon(painterResource(R.drawable.ic_chevron_right_20), null, Modifier.size(16.dp), tint = Color.White)
                    }
                }
                val intro = character.displayIntro()
                val aliases = remember(character.aliasesJson) { character.aliases().joinToString(" · ") }
                if (intro != null || aliases.isNotBlank()) {
                    Column(
                        Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (intro != null) Text(intro, color = Color.White, fontSize = 14.sp, lineHeight = 21.sp)
                        if (aliases.isNotBlank()) {
                            Text(stringResource(R.string.character_detail_aliases, aliases), Modifier.fillMaxWidth(),
                                color = Color.White, fontSize = 12.sp, lineHeight = 16.sp)
                        }
                    }
                }
                Row(
                    Modifier.testTag("character_detail_voice")
                        .clickable(role = Role.Button, onClick = onChooseVoice).heightIn(min = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(voiceSummary, Modifier.weight(1f, fill = false), color = Color.White, fontSize = 12.sp,
                        lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Icon(painterResource(R.drawable.ic_chevron_right_20), null,
                        Modifier.size(14.dp).testTag("character_detail_voice_arrow"), tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun AlbumPicturePage(
    uri: Uri,
    title: String?,
    silhouette: BookCharacterSilhouette,
    isCurrent: Boolean,
) {
    key(uri, silhouette) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                NgBackdropSourceLayout(context).apply {
                    setBackgroundColor(silhouette.background.toArgb())
                    val picture = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                    addView(picture, -1, -1)
                    Glide.with(context).load(uri).centerCrop().error(silhouette.drawable).into(picture)
                }
            },
            update = { view ->
                view.id = if (isCurrent) R.id.ng_drawer_backdrop_source else View.NO_ID
                view.contentDescription = title
            },
            onRelease = { view -> Glide.with(view.context.applicationContext).clear(view.getChildAt(0) as ImageView) },
        )
    }
}

@Composable
internal fun BookCharacterDetailBack(background: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(36.dp).background(background, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_chevron_left_20),
                contentDescription = stringResource(R.string.back),
                tint = Color.White,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

@Composable
internal fun BookCharacterDetailAction(
    label: String,
    background: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (Color) -> Unit,
) {
    val color = Color.White
    Box(
        modifier = modifier.heightIn(min = 48.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.heightIn(min = 36.dp).background(background, CircleShape)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            icon(color)
            Text(
                text = label,
                color = color,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
