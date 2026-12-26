package io.legado.app.ui.book.read.aloud

import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.materialkolor.hct.Hct
import io.legado.app.R
import io.legado.app.help.bgm.BgmRepository
import io.legado.app.help.config.ListeningMotionEffect
import io.legado.app.help.config.ListeningMotionSettings
import io.legado.app.help.config.ReadAloudPlayerBackground
import io.legado.app.help.config.ReadAloudPlayerDisplaySettings
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.listen.ListeningCoverArtwork
import io.legado.app.ui.design.components.compose.NgContentTypography
import io.legado.app.ui.design.components.compose.NgDefaultBookCover
import io.legado.app.ui.design.components.compose.NgDrawerBackdropSource
import io.legado.app.ui.design.components.compose.NgLiquidGlassBackdropProvider
import io.legado.app.ui.design.components.compose.ngRecordLiquidGlassBackdrop
import io.legado.app.ui.design.components.compose.rememberNgLiquidGlassBackdrop
import io.legado.app.ui.design.theme.NgTheme
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class ReadAloudPlayerPage {
    COVER,
    TEXT,
}

internal data class ReadAloudPlayerUiState(
    val bookName: String = "阅读NG",
    val bookAuthor: String = "",
    val bookUrl: String = "",
    val chapterTitle: String = "正在准备朗读",
    val subtitle: String = "正在准备朗读…",
    val subtitleOffset: Int = 0,
    val coverPath: String? = null,
    val sourceOrigin: String? = null,
    val page: ReadAloudPlayerPage = ReadAloudPlayerPage.COVER,
    val paragraphs: List<ReadAloudParagraphUi> = emptyList(),
    val currentParagraphIndex: Int = 0,
    val progressMax: Int = 0,
    val progress: Int = 0,
    val bufferedProgress: Int = 0,
    val isPlaying: Boolean = false,
    val isPreparing: Boolean = false,
    val timerLabel: String = "定时",
    val speedLabel: String = "1.0x",
    val motionSettings: ListeningMotionSettings = ListeningMotionSettings(),
    val displaySettings: ReadAloudPlayerDisplaySettings = ReadAloudPlayerDisplaySettings(),
)

internal sealed interface ReadAloudPlayerAction {
    data object Close : ReadAloudPlayerAction
    data object BackgroundMusic : ReadAloudPlayerAction
    data object OpenBookInfo : ReadAloudPlayerAction
    data object Timer : ReadAloudPlayerAction
    data object Speed : ReadAloudPlayerAction
    data object Refresh : ReadAloudPlayerAction
    data object Original : ReadAloudPlayerAction
    data object More : ReadAloudPlayerAction
    data object Mode : ReadAloudPlayerAction
    data object Catalog : ReadAloudPlayerAction
    data object TogglePlay : ReadAloudPlayerAction
    data object PreviousChapter : ReadAloudPlayerAction
    data object NextChapter : ReadAloudPlayerAction
    data class SelectPage(val page: ReadAloudPlayerPage) : ReadAloudPlayerAction
    data class SeekPreview(val paragraphIndex: Int) : ReadAloudPlayerAction
    data object SeekFinished : ReadAloudPlayerAction
}

@Composable
internal fun ReadAloudPlayerScreen(
    state: ReadAloudPlayerUiState,
    windowEnvironment: ListeningWindowEnvironment,
    onPaneLayoutChanged: (ListeningPaneLayout?) -> Unit,
    onCoverPaletteChanged: (SoftLightPalette) -> Unit,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val reportPaneLayout by rememberUpdatedState(onPaneLayoutChanged)
    var windowBounds by remember { mutableStateOf<IntRect?>(null) }
    DisposableEffect(Unit) {
        onDispose { reportPaneLayout(null) }
    }
    val useNoCoverFallback = state.coverPath.isNullOrBlank()
    val artworkKey = remember(state.bookUrl, state.coverPath, state.sourceOrigin) {
        "${state.bookUrl}|${state.coverPath.orEmpty()}|${state.sourceOrigin.orEmpty()}"
    }
    // 换书时立即丢弃上本书的位图和色板，避免异步加载期间抽屉串色。
    val artwork by key(artworkKey) {
        ListeningCoverArtwork.remember(
            context = context,
            cacheKey = artworkKey,
            path = state.coverPath,
            sourceOrigin = state.sourceOrigin,
        )
    }
    val palette = rememberReadAloudCoverPalette(artwork)
    LaunchedEffect(palette) { onCoverPaletteChanged(palette) }
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().onGloballyPositioned { coordinates ->
            val position = coordinates.positionInWindow()
            val left = position.x.roundToInt()
            val top = position.y.roundToInt()
            windowBounds = IntRect(
                left, top, left + coordinates.size.width, top + coordinates.size.height,
            )
        },
    ) {
        val immersive = state.displaySettings.immersive
        val twoPane = !immersive &&
            shouldUseListeningTwoPane(windowEnvironment, maxWidth.value, maxHeight.value)
        val measuredBounds = windowBounds?.takeIf {
            it.width == constraints.maxWidth && it.height == constraints.maxHeight
        }
        val paneLayout = remember(twoPane, measuredBounds, density.density) {
            measuredBounds?.takeIf { twoPane }?.let { bounds ->
                calculateListeningPaneLayout(
                    windowLeftPx = bounds.left,
                    windowTopPx = bounds.top,
                    widthPx = bounds.width,
                    heightPx = bounds.height,
                    density = density.density,
                )
            }
        }
        LaunchedEffect(paneLayout) {
            reportPaneLayout(paneLayout)
        }
        val compact = maxHeight < 740.dp || twoPane
        val toolbarTop = (WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 3.dp)
            .coerceAtLeast(27.dp)
        val bottomPadding = (WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 8.dp)
            .coerceAtLeast(if (compact) 24.dp else 43.dp)
        val backdrop = rememberNgLiquidGlassBackdrop()
        val recordBackdrop = !immersive && NgTheme.usesLiquidGlass && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val background = state.displaySettings.background(state.motionSettings.enabled)
        val motionEnabled = background == ReadAloudPlayerBackground.MOTION
        // 抽屉在另一个窗口，仅共享背景，不要把字幕和播放控件一起录进去。
        NgDrawerBackdropSource(Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier.fillMaxSize()
                    .then(if (recordBackdrop) Modifier.ngRecordLiquidGlassBackdrop(backdrop) else Modifier),
            ) {
                if (background == ReadAloudPlayerBackground.SOFT_LIGHT) {
                    ReadAloudSoftLightBackground(palette)
                } else {
                    // 动效使用原来的封面底图和遮罩，柔光只用于静态背景。
                    val coverOnly = !immersive && !motionEnabled
                    ListeningPlayerBackground(
                        artwork = artwork,
                        useNoCoverFallback = useNoCoverFallback,
                        softenCoverShade = coverOnly,
                    )
                    if (motionEnabled) {
                        when (state.motionSettings.effect) {
                            ListeningMotionEffect.FLAME -> ReadAloudFireMotionBackground(state.motionSettings)
                            ListeningMotionEffect.FLUID -> ReadAloudFluidMotionBackground(state.motionSettings)
                            ListeningMotionEffect.PACKAGE -> ReadAloudEffectPackageBackground(
                                state.motionSettings, ReadBook.book, state.sourceOrigin,
                            )
                        }
                    }
                    if (!coverOnly) PlayerControlShade(immersive, compact)
                }
            }
        }
        if (immersive) {
            ImmersivePlayer(state, compact, toolbarTop, bottomPadding, onAction)
        } else {
            NgLiquidGlassBackdropProvider(backdrop) {
                PlayerContent(
                    state = state,
                    artwork = artwork,
                    twoPane = twoPane,
                    compact = compact,
                    contentTop = toolbarTop + if (compact) 47.dp else 52.dp,
                    bottomPadding = bottomPadding,
                    onAction = onAction,
                )
            }
        }
        PlayerTopBar(
            selectedPage = state.page,
            toolbarTop = toolbarTop,
            showPageIndicator = state.displaySettings.showPageIndicator && !twoPane && !immersive,
            onClose = { onAction(ReadAloudPlayerAction.Close) },
            onOpenBgm = { onAction(ReadAloudPlayerAction.BackgroundMusic) },
        )
    }
}

@Composable
internal fun ListeningPlayerBackground(
    artwork: ImageBitmap?,
    useNoCoverFallback: Boolean,
    softenCoverShade: Boolean = false,
) {
    if (useNoCoverFallback) {
        NoCoverPlayerBackground()
        return
    }
    val colors = NgTheme.colors
    val background = Color(colors.background)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (artwork == null) background else Color.Black),
    ) {
        if (artwork != null) {
            Image(
                bitmap = artwork,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(scaleX = 1.06f, scaleY = 1.06f)
                    .blur(8.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                    .alpha(0.76f),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(background.copy(alpha = if (artwork == null) 0f else 0.14f)),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.00f to Color.Black.copy(alpha = 0.18f),
                        0.42f to Color.Black.copy(alpha = 0.36f),
                        0.68f to Color.Black.copy(alpha = if (softenCoverShade) 0.48f else 0.76f),
                        1.00f to Color.Black.copy(alpha = if (softenCoverShade) 0.65f else 0.90f),
                    )
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.20f),
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.18f),
                        )
                    )
                ),
        )
    }
}

@Composable
private fun NoCoverPlayerBackground() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070706)),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = Color(0xFF8D6848).copy(alpha = 0.20f),
                radius = size.width * 0.72f,
                center = Offset(size.width * 0.50f, size.height * 0.18f),
            )
            drawCircle(
                color = Color(0xFF5A4635).copy(alpha = 0.12f),
                radius = size.width * 0.64f,
                center = Offset(size.width * 0.14f, size.height * 0.48f),
            )
        }
        Image(
            painter = painterResource(R.drawable.image_cover_default),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(scaleX = 1.16f, scaleY = 1.16f)
                .blur(36.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                .alpha(0.07f),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.00f to Color.Black.copy(alpha = 0.12f),
                        0.34f to Color.Black.copy(alpha = 0.30f),
                        0.68f to Color.Black.copy(alpha = 0.76f),
                        1.00f to Color.Black.copy(alpha = 0.94f),
                    )
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.34f),
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.30f),
                        )
                    )
                ),
        )
    }
}

/** 只托住前景内容，保留海面和画面中央的原始亮度。 */
@Composable
private fun PlayerControlShade(immersive: Boolean, compact: Boolean) {
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val height = (if (compact) 282.dp else 352.dp).toPx().coerceAtMost(size.height)
            val gradient = Brush.verticalGradient(
                0f to Color(0x0001132B),
                .23f to Color(0x49010F25),
                .4f to Color(0x7301132B),
                .7f to Color(0x96011127),
                1f to Color(0xBD000B1C),
                startY = size.height - height,
                endY = size.height,
            )
            val toolbar = Brush.verticalGradient(
                listOf(Color(0x3500091C), Color.Transparent),
                endY = 110.dp.toPx(),
            )
            onDrawBehind {
                drawRect(gradient, alpha = if (immersive) 1f else .92f)
                drawRect(toolbar)
            }
        }
    )
}

@Composable
private fun PlayerTopBar(
    selectedPage: ReadAloudPlayerPage,
    toolbarTop: Dp,
    showPageIndicator: Boolean,
    onClose: () -> Unit,
    onOpenBgm: () -> Unit,
) {
    Box(Modifier.fillMaxWidth().padding(start = 11.dp, top = toolbarTop, end = 11.dp)) {
        PlayerTopButton(
            R.drawable.ic_read_aloud_chevron_down, "关闭听书界面",
            ReadAloudPlayerColors.text, onClose, Modifier.align(Alignment.CenterStart),
        )
        ListeningBgmEntry(
            onClick = onOpenBgm,
            modifier = Modifier.align(Alignment.CenterEnd),
            forReadAloud = true,
        )
        if (showPageIndicator) {
            Row(
                modifier = Modifier.align(Alignment.Center).padding(top = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReadAloudPlayerPage.entries.forEach { page ->
                    val selected = page == selectedPage
                    Box(
                        Modifier.width(if (selected) 24.dp else 6.dp).height(5.dp)
                            .clip(CircleShape)
                            .background(ReadAloudPlayerColors.text.copy(alpha = if (selected) .82f else .28f))
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerTopButton(
    icon: Int,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    Box(
        modifier = modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(38.dp).playerGlass(CircleShape, Color(0x25AEDAFF), Color(0x185299E2)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), label, tint = tint, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
internal fun ListeningBgmEntry(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    forReadAloud: Boolean = false,
) {
    val settings by BgmRepository.settings.collectAsState()
    if (forReadAloud) {
        PlayerTopButton(
            R.drawable.ic_bgm_listening_entry, "配乐",
            if (settings.enabled) ReadAloudPlayerColors.accent else ReadAloudPlayerColors.text,
            onClick, modifier,
        )
        return
    }
    val contentColor = Color(if (settings.enabled) NgTheme.colors.primary else NgTheme.colors.onSurface)
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(48.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        PlayerTranslucentSurface(
            modifier = Modifier.size(38.dp),
            shape = CircleShape,
            containerAlpha = 0.54f,
            elevation = 3.dp,
        ) {}
        Icon(
            painter = painterResource(R.drawable.ic_bgm_listening_entry),
            contentDescription = "配乐",
            tint = contentColor,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun PlayerContent(
    state: ReadAloudPlayerUiState,
    artwork: ImageBitmap?,
    twoPane: Boolean,
    compact: Boolean,
    contentTop: Dp,
    bottomPadding: Dp,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    var horizontalDrag by remember { mutableFloatStateOf(0f) }
    val textListState = rememberLazyListState()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(state.page, state.displaySettings.showPageIndicator, twoPane) {
                if (twoPane || !state.displaySettings.showPageIndicator) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { horizontalDrag = 0f },
                    onHorizontalDrag = { _, amount -> horizontalDrag += amount },
                    onDragCancel = { horizontalDrag = 0f },
                    onDragEnd = {
                        when {
                            horizontalDrag < -64.dp.toPx() -> {
                                onAction(
                                    ReadAloudPlayerAction.SelectPage(ReadAloudPlayerPage.TEXT)
                                )
                            }
                            horizontalDrag > 64.dp.toPx() -> {
                                onAction(
                                    ReadAloudPlayerAction.SelectPage(ReadAloudPlayerPage.COVER)
                                )
                            }
                        }
                        horizontalDrag = 0f
                    },
                )
            },
    ) {
        if (twoPane) {
            PlayerTwoPane(
                state = state,
                artwork = artwork,
                textListState = textListState,
                contentTop = contentTop,
                bottomPadding = bottomPadding,
                onAction = onAction,
            )
            return@Box
        }
        Crossfade(
            targetState = if (state.displaySettings.showPageIndicator) state.page else ReadAloudPlayerPage.COVER,
            animationSpec = tween(durationMillis = 260),
            label = "readAloudPlayerPage",
        ) { page ->
            when (page) {
                ReadAloudPlayerPage.COVER -> PlayerCoverPage(
                    state = state,
                    artwork = artwork,
                    compact = compact,
                    modifier = Modifier.padding(top = contentTop, bottom = bottomPadding),
                    onAction = onAction,
                )
                ReadAloudPlayerPage.TEXT -> PlayerTextPage(
                    state = state,
                    artwork = artwork,
                    textListState = textListState,
                    compact = compact,
                    modifier = Modifier.padding(top = contentTop, bottom = bottomPadding),
                    onAction = onAction,
                )
            }
        }
    }
}

@Composable
private fun PlayerTwoPane(
    state: ReadAloudPlayerUiState,
    artwork: ImageBitmap?,
    textListState: LazyListState,
    contentTop: Dp,
    bottomPadding: Dp,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxSize()
            .padding(
                start = LISTENING_PANE_HORIZONTAL_PADDING_DP.dp,
                top = contentTop,
                end = LISTENING_PANE_HORIZONTAL_PADDING_DP.dp,
                bottom = bottomPadding,
            ),
        horizontalArrangement = Arrangement.spacedBy(LISTENING_PANE_GAP_DP.dp),
    ) {
        PlayerCoverPage(
            state = state,
            artwork = artwork,
            compact = true,
            inPane = true,
            modifier = Modifier.weight(LISTENING_CONTROLS_PANE_WEIGHT),
            onAction = onAction,
        )
        PlayerTextScene(
            state = state,
            artwork = artwork,
            listState = textListState,
            modifier = Modifier.weight(1f - LISTENING_CONTROLS_PANE_WEIGHT),
        )
    }
}

/** 下方操作区先测量。上方只有可见内容参与排列，极短窗口下允许滚动。 */
@Composable
private fun PlayerCoverPage(
    state: ReadAloudPlayerUiState,
    artwork: ImageBitmap?,
    compact: Boolean,
    onAction: (ReadAloudPlayerAction) -> Unit,
    modifier: Modifier = Modifier,
    inPane: Boolean = false,
) {
    val display = state.displaySettings
    val full = display.showCover && display.showBookName && display.showSubtitle
    Column(modifier = modifier.fillMaxSize()) {
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth()
                .padding(horizontal = if (inPane) 0.dp else 28.dp)
        ) {
            val coverHeight = (maxHeight * .46f).coerceIn(96.dp, 216.dp)
            val summaryHeight = (maxHeight * .41f).coerceIn(126.dp, 183.dp)
            val titleLineHeight = if (compact) 24.sp else 27.sp
            val titlePadding = if (full) 8.dp else 0.dp
            val maxTitleHeight = with(LocalDensity.current) { titleLineHeight.toDp() * 2 + titlePadding * 2 }
            // verticalScroll 会裁掉紧贴顶边的封面光晕。两行书名也能放下时无需滚动容器。
            val scroll = rememberScrollState()
            val fits = full && coverHeight + maxTitleHeight + summaryHeight <= maxHeight
            Column(
                modifier = Modifier.fillMaxWidth()
                    .then(if (fits) Modifier else Modifier.verticalScroll(scroll))
                    .heightIn(min = maxHeight),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = if (full) Arrangement.SpaceBetween
                    else Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
            ) {
                if (display.showCover) {
                    PlayerCover(
                        artwork = artwork,
                        fallbackTitle = if (display.showBookName) state.bookName else "",
                        fallbackAuthor = state.bookAuthor,
                        useNoCoverFallback = state.coverPath.isNullOrBlank(),
                        contentDescription = state.bookName,
                        modifier = Modifier.size(width = coverHeight * (152f / 216f), height = coverHeight)
                            .clickable { onAction(ReadAloudPlayerAction.OpenBookInfo) },
                        cornerRadius = 10.dp,
                        ambientGlow = true,
                    )
                }
                if (display.showBookName) {
                    Text(
                        text = state.bookName,
                        modifier = Modifier.fillMaxWidth().padding(vertical = titlePadding),
                        color = ReadAloudPlayerColors.text,
                        fontSize = if (compact) 17.sp else 19.sp,
                        lineHeight = titleLineHeight,
                        fontWeight = NgContentTypography.nameWeight,
                        style = TextStyle(shadow = Shadow(Color(0xFF00102D), Offset(0f, 3f), 16f)),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (display.showSubtitle) {
                    PlayerCoverInfoCard(state, summaryHeight, compact)
                }
            }
        }
        Spacer(Modifier.height(if (compact) 10.dp else 24.dp))
        PlayerBottomControls(
            state, compact, onAction,
            modifier = Modifier.padding(horizontal = if (inPane) 0.dp else 24.dp),
        )
    }
}

@Composable
private fun PlayerTextPage(
    state: ReadAloudPlayerUiState,
    artwork: ImageBitmap?,
    textListState: LazyListState,
    compact: Boolean,
    modifier: Modifier,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PlayerTextScene(
            state = state,
            artwork = artwork,
            listState = textListState,
            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
        )
        PlayerBottomControls(state, compact, onAction, modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable
private fun PlayerCoverInfoCard(state: ReadAloudPlayerUiState, height: Dp, compact: Boolean) {
    PlayerGlassSurface(PlayerGlassPanel.SUBTITLE, Modifier.fillMaxWidth().height(height)) {
        val shadow = with(LocalDensity.current) {
            Shadow(Color(0x66002245), Offset(0f, 1.dp.toPx()), 8.dp.toPx())
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(
                horizontal = if (compact) 13.dp else 17.dp,
                vertical = if (compact) 10.dp else 15.dp,
            ),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = state.chapterTitle,
                style = TextStyle(shadow = shadow),
                color = ReadAloudPlayerColors.text,
                fontSize = if (compact) 16.sp else 17.sp,
                lineHeight = if (compact) 21.sp else 24.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(if (compact) 10.dp else 20.dp))
            FollowingSubtitleText(
                text = state.subtitle,
                offset = state.subtitleOffset,
                playing = state.isPlaying,
                color = Color(0xFFE5F1FC),
                style = TextStyle(
                    shadow = shadow,
                    fontSize = if (compact) 15.sp else 16.sp,
                    lineHeight = if (compact) 23.sp else 26.sp,
                    textAlign = TextAlign.Center,
                ),
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
            )
        }
    }
}

/** The whole subtitle remains present and scrollable, including in the compact cover card. */
@Composable
internal fun FollowingSubtitleText(
    text: String,
    offset: Int,
    color: Color,
    style: TextStyle,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    playing: Boolean = false,
    linesPerStep: Int? = null,
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val resolvedStyle = LocalTextStyle.current.merge(style)
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val width = with(density) { maxWidth.roundToPx() }.coerceAtLeast(1)
        val height = with(density) { maxHeight.roundToPx() }
        val layout = remember(text, width, resolvedStyle, density.density, density.fontScale) {
            measurer.measure(text, style = resolvedStyle, constraints = Constraints(maxWidth = width))
        }
        val line = if (text.isEmpty()) 0 else layout.getLineForOffset(offset.coerceIn(0, text.lastIndex))
        val target = when {
            layout.lineCount == 0 -> 0
            // 沉浸字幕按完整的两行跟随，避免读到第二行时提前滚出半行。
            linesPerStep != null && linesPerStep > 0 ->
                layout.getLineTop(line / linesPerStep * linesPerStep).roundToInt()
            else -> readAloudSubtitleScrollOffset(
                layout.size.height, height,
                layout.getLineTop(line).roundToInt(),
                layout.getLineBottom(line).roundToInt(),
            )
        }
        LaunchedEffect(text, target, scrollState.maxValue, playing) {
            if (scrollState.maxValue != Int.MAX_VALUE) {
                scrollState.animateScrollTo(target.coerceIn(0, scrollState.maxValue))
            }
        }
        Text(
            text = text,
            modifier = Modifier.fillMaxWidth().verticalScroll(scrollState),
            color = color,
            style = resolvedStyle,
        )
    }
}

@Composable
internal fun PlayerTextScene(
    state: ReadAloudPlayerUiState,
    artwork: ImageBitmap?,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val display = state.displaySettings
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val activeParagraphStyle = TextStyle(
        fontFamily = NgTheme.fontFamily,
        fontSize = 23.sp,
        lineHeight = 34.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val inactiveParagraphStyle = TextStyle(
        fontFamily = NgTheme.fontFamily,
        fontSize = 17.sp,
        lineHeight = 27.sp,
        fontWeight = FontWeight.Normal,
    )
    var textViewportSize by remember { mutableStateOf(IntSize.Zero) }
    val currentIndex = state.currentParagraphIndex.takeIf {
        it in state.paragraphs.indices
    }
    val horizontalPadding = with(density) { 2 * 22.dp.roundToPx() }
    val verticalPadding = with(density) { 2 * 24.dp.roundToPx() }
    val paragraphSpacing = with(density) { 24.dp.roundToPx() }
    val textWidth = (textViewportSize.width - horizontalPadding).coerceAtLeast(1)
    val usableHeight = (textViewportSize.height - verticalPadding).coerceAtLeast(1)
    val activeLayout = remember(
        state.paragraphs, currentIndex, textViewportSize, density.density, density.fontScale, activeParagraphStyle,
    ) {
        if (currentIndex == null || textViewportSize == IntSize.Zero) null else textMeasurer.measure(
            text = state.paragraphs[currentIndex].text,
            style = activeParagraphStyle,
            constraints = Constraints(maxWidth = textWidth),
        )
    }
    // Short paragraphs retain the existing lyrics-style context above the active paragraph.
    val shortTarget = remember(
        state.paragraphs, currentIndex, activeLayout, usableHeight, textWidth,
        paragraphSpacing, inactiveParagraphStyle, density.density, density.fontScale,
    ) {
        if (currentIndex == null || activeLayout == null) null else {
            var target = currentIndex
            var occupiedHeight = activeLayout.size.height
            for (index in currentIndex - 1 downTo (currentIndex - 2).coerceAtLeast(0)) {
                val height = textMeasurer.measure(
                    text = state.paragraphs[index].text,
                    style = inactiveParagraphStyle,
                    constraints = Constraints(maxWidth = textWidth),
                ).size.height
                val nextHeight = occupiedHeight + paragraphSpacing + height
                if (nextHeight > usableHeight) break
                occupiedHeight = nextHeight
                target = index
            }
            target
        }
    }
    // A paragraph taller than the viewport advances only as its estimated spoken line reaches the lower edge.
    val scrollTarget = if (currentIndex != null && activeLayout != null && activeLayout.size.height > usableHeight) {
        val text = state.paragraphs[currentIndex].text
        val line = activeLayout.getLineForOffset(state.subtitleOffset.coerceIn(0, text.lastIndex.coerceAtLeast(0)))
        currentIndex to readAloudSubtitleScrollOffset(
            activeLayout.size.height, usableHeight,
            activeLayout.getLineTop(line).roundToInt(),
            activeLayout.getLineBottom(line).roundToInt(),
        )
    } else shortTarget?.let { it to 0 }
    LaunchedEffect(state.paragraphs, currentIndex, scrollTarget, state.isPlaying) {
        if (scrollTarget != null) {
            listState.animateScrollToItem(scrollTarget.first, scrollTarget.second)
        }
    }
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .padding(horizontal = 18.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (display.showCover) {
                PlayerCover(
                    artwork = artwork,
                    fallbackTitle = if (display.showBookName) state.bookName else "",
                    fallbackAuthor = state.bookAuthor,
                    useNoCoverFallback = state.coverPath.isNullOrBlank(),
                    contentDescription = null,
                    modifier = Modifier
                        .height(58.dp)
                        .aspectRatio(0.72f),
                    cornerRadius = 8.dp,
                    compactFallback = true,
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = if (display.showCover) 12.dp else 0.dp),
            ) {
                if (display.showBookName) {
                    Text(
                        text = state.bookName,
                        color = Color(NgTheme.colors.onSurface),
                        fontSize = 16.sp,
                        lineHeight = 20.sp,
                        fontWeight = NgContentTypography.nameWeight,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = state.chapterTitle,
                    modifier = Modifier.padding(top = if (display.showBookName) 4.dp else 0.dp),
                    color = Color(NgTheme.colors.onSurfaceVariant),
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!display.showSubtitle) {
            Spacer(modifier = Modifier.fillMaxSize())
        } else if (state.paragraphs.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = state.subtitle,
                    color = Color(NgTheme.colors.onSurfaceVariant),
                    fontSize = 17.sp,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { textViewportSize = it },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 22.dp,
                    vertical = 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                itemsIndexed(
                    items = state.paragraphs,
                    key = { index, item -> "${item.range.first}:$index" },
                ) { index, item ->
                    val active = index == state.currentParagraphIndex
                    Text(
                        text = item.text,
                        modifier = Modifier.fillMaxWidth(),
                        color = Color(NgTheme.colors.onSurface).copy(
                            alpha = if (active) 1f else 0.36f
                        ),
                        style = if (active) activeParagraphStyle else inactiveParagraphStyle,
                        textAlign = TextAlign.Start,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PlayerCover(
    artwork: ImageBitmap?,
    fallbackTitle: String,
    fallbackAuthor: String,
    useNoCoverFallback: Boolean,
    contentDescription: String?,
    modifier: Modifier,
    cornerRadius: androidx.compose.ui.unit.Dp = 16.dp,
    ambientGlow: Boolean = false,
    compactFallback: Boolean = false,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        if (ambientGlow) {
            if (artwork != null) {
                Image(
                    bitmap = artwork,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(scaleX = 1.06f, scaleY = 1.06f)
                        .blur(22.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                        .alpha(0.32f),
                )
            } else if (useNoCoverFallback) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(scaleX = 1.06f, scaleY = 1.06f)
                        .background(Color(0xFFD8B58B).copy(alpha = 0.24f), shape)
                        .blur(22.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .shadow(
                    elevation = if (ambientGlow) 7.dp else 4.dp,
                    shape = shape,
                    ambientColor = Color.Black.copy(alpha = 0.22f),
                    spotColor = Color.Black.copy(alpha = 0.26f),
                )
                .clip(shape)
                .background(Color(NgTheme.colors.surfaceContainerLow)),
            contentAlignment = Alignment.Center,
        ) {
            when {
                useNoCoverFallback -> NgDefaultBookCover(
                    baseArtwork = artwork,
                    title = fallbackTitle,
                    author = fallbackAuthor,
                    compact = compactFallback,
                )
                artwork != null -> Image(
                    bitmap = artwork,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                else -> Icon(
                    painter = painterResource(R.drawable.ic_toc),
                    contentDescription = contentDescription,
                    tint = Color(NgTheme.colors.onSurfaceVariant).copy(alpha = 0.54f),
                    modifier = Modifier.size(40.dp),
                )
            }
        }
    }
}

/** The audio-book player keeps its existing geometry and theme-derived track. */
internal enum class ListeningSliderStyle(val thumbRadius: Dp, val trackHeight: Dp) {
    AUDIO(11.dp, 6.dp),
    CLASSIC(7.dp, 4.dp),
    IMMERSIVE(6.dp, 3.dp),
}

@Composable
internal fun ReadAloudProgressSlider(
    value: Int,
    bufferedValue: Int,
    max: Int,
    enabled: Boolean,
    onValueChange: (Int) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
    style: ListeningSliderStyle = ListeningSliderStyle.AUDIO,
) {
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)
    val isAudio = style == ListeningSliderStyle.AUDIO
    val seed = NgTheme.colors.primary
    val (primary, inactive) = remember(seed, isAudio) {
        if (isAudio) {
            val hct = Hct.fromInt(seed)
            Color(Hct.from(hct.hue, max(hct.chroma, 48.0), 50.0).toInt()) to
                Color(Hct.from(hct.hue, max(hct.chroma, 40.0), 30.0).toInt())
        } else ReadAloudPlayerColors.accent to ReadAloudPlayerColors.track
    }
    val onSurface = Color(NgTheme.colors.onSurface)
    val safeMax = max.coerceAtLeast(1)
    val safeValue = value.coerceIn(0, safeMax)
    val valueFraction = safeValue.toFloat() / safeMax
    val bufferFraction = bufferedValue.coerceIn(safeValue, safeMax).toFloat() / safeMax
    Box(
        modifier = modifier
            .padding(horizontal = if (isAudio) 8.dp else 1.dp)
            .fillMaxWidth()
            .height(48.dp)
            .pointerInput(enabled, max, style) {
                if (!enabled || max <= 0) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var lastEmittedValue = Int.MIN_VALUE
                    fun valueAt(x: Float): Int {
                        val radius = style.thumbRadius.toPx()
                        val width = (size.width - radius * 2f).coerceAtLeast(1f)
                        return (((x - radius) / width).coerceIn(0f, 1f) * max)
                            .roundToInt()
                            .coerceIn(0, max)
                    }
                    fun emitValue(x: Float) {
                        val nextValue = valueAt(x)
                        if (nextValue == lastEmittedValue) return
                        lastEmittedValue = nextValue
                        currentOnValueChange(nextValue)
                    }
                    emitValue(down.position.x)
                    var pressed: Boolean
                    do {
                        val event = awaitPointerEvent()
                        event.changes.firstOrNull()?.let { change ->
                            if (change.pressed) emitValue(change.position.x)
                            change.consume()
                        }
                        pressed = event.changes.any { it.pressed }
                    } while (pressed)
                    currentOnFinished()
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val thumbRadius = style.thumbRadius.toPx()
            val innerRadius = 7.dp.toPx()
            val trackHeight = style.trackHeight.toPx()
            val trackStart = thumbRadius
            val trackWidth = (size.width - thumbRadius * 2f).coerceAtLeast(0f)
            val top = (size.height - trackHeight) / 2f
            val radius = trackHeight / 2f
            drawRoundRect(
                color = inactive,
                topLeft = Offset(trackStart - radius, top),
                size = Size(trackWidth + trackHeight, trackHeight),
                cornerRadius = CornerRadius(radius),
            )
            drawRoundRect(
                color = if (isAudio) primary.copy(alpha = 0.42f) else ReadAloudPlayerColors.buffered,
                topLeft = Offset(trackStart - radius, top),
                size = Size(
                    (trackWidth * bufferFraction + trackHeight).coerceAtLeast(trackHeight),
                    trackHeight,
                ),
                cornerRadius = CornerRadius(radius),
            )
            val playedSize = Size(
                (trackWidth * valueFraction + trackHeight).coerceAtLeast(trackHeight),
                trackHeight,
            )
            val thumb = Offset(trackStart + trackWidth * valueFraction, size.height / 2f)
            if (isAudio) {
                drawRoundRect(primary, Offset(trackStart - radius, top), playedSize, CornerRadius(radius))
                drawCircle(onSurface, thumbRadius, thumb)
                drawCircle(primary, innerRadius, thumb)
                drawCircle(primary.copy(alpha = .40f), thumbRadius, thumb, style = Stroke(1.dp.toPx()))
            } else {
                drawRoundRect(
                    ReadAloudPlayerColors.progress, Offset(trackStart - radius, top), playedSize,
                    CornerRadius(radius),
                )
                val glowRadius = thumbRadius + 10.dp.toPx()
                drawCircle(
                    Brush.radialGradient(
                        listOf(Color(0xB061D4FF), Color(0x0061D4FF)),
                        center = thumb, radius = glowRadius,
                    ),
                    glowRadius, thumb,
                )
                drawCircle(primary.copy(alpha = .23f), thumbRadius + 3.dp.toPx(), thumb)
                drawCircle(Color(0xFFE8F8FF), thumbRadius, thumb)
            }
        }
    }
}

@Composable
internal fun ListeningLoadingBars(contentColor: Color = Color(NgTheme.colors.onSurface)) {
    val transition = rememberInfiniteTransition(label = "readAloudLoading")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "readAloudLoadingPhase",
    )
    Canvas(modifier = Modifier.size(width = 32.dp, height = 28.dp)) {
        val barWidth = 4.dp.toPx()
        val gap = 5.dp.toPx()
        val totalWidth = barWidth * 3 + gap * 2
        repeat(3) { index ->
            val wave = (sin(phase + index * 1.3f) + 1f) / 2f
            val height = 9.dp.toPx() + 13.dp.toPx() * wave
            val left = (size.width - totalWidth) / 2f + index * (barWidth + gap)
            drawRoundRect(
                color = contentColor,
                topLeft = Offset(left, (size.height - height) / 2f),
                size = Size(barWidth, height),
                cornerRadius = CornerRadius(barWidth / 2f),
            )
        }
    }
}

@Composable
internal fun PlayerTranslucentSurface(
    modifier: Modifier,
    shape: Shape,
    containerAlpha: Float,
    elevation: androidx.compose.ui.unit.Dp,
    content: @Composable () -> Unit,
) {
    val colors = NgTheme.colors
    Box(
        modifier = modifier
            .shadow(
                elevation = elevation,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.22f),
                spotColor = Color.Black.copy(alpha = 0.30f),
            )
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(colors.surfaceContainerLow).copy(
                            alpha = (containerAlpha + 0.03f).coerceAtMost(1f)
                        ),
                        Color(colors.surfaceContainerLow).copy(alpha = containerAlpha),
                    )
                )
            ),
    ) {
        content()
    }
}
