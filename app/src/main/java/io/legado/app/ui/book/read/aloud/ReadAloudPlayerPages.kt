package io.legado.app.ui.book.read.aloud

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

internal const val PLAYER_AUTO_HIDE_SECONDS = 5

@Composable
internal fun rememberPlayerControlsExpanded(state: ReadAloudPlayerUiState): MutableState<Boolean> =
    remember(state.bookUrl, state.displaySettings.autoHideControls) {
        mutableStateOf(!state.displaySettings.autoHideControls)
    }

/** 工具栏、进度和底栏由三页共用。切页只更换内容，不触发切换发音人或跳播。 */
@Composable
internal fun PlayerContent(
    state: ReadAloudPlayerUiState,
    artwork: ImageBitmap?,
    twoPane: Boolean,
    compact: Boolean,
    toolbarTop: Dp,
    bottomPadding: Dp,
    controlsExpanded: MutableState<Boolean> = rememberPlayerControlsExpanded(state),
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val display = state.displaySettings
    // 宽屏右侧已常驻正文，左侧只在封面和对白之间切换。
    val pages = remember(display.pages, twoPane) {
        if (twoPane) display.pages - ReadAloudPlayerPage.TEXT else display.pages
    }
    val pager = key(state.bookUrl, pages) {
        val initial = pages.indexOf(state.page).takeIf { it >= 0 } ?: pages.indexOf(ReadAloudPlayerPage.COVER)
        rememberPagerState(initialPage = initial) { pages.size }
    }
    val scope = key(pager) { rememberCoroutineScope() }
    val currentAction by rememberUpdatedState(onAction)
    val currentPage by rememberUpdatedState(state.page)
    LaunchedEffect(pager) {
        snapshotFlow { pages.getOrNull(pager.currentPage) }.collect { page ->
            if (page != null && currentPage != page) currentAction(ReadAloudPlayerAction.SelectPage(page))
        }
    }
    val preview = state.page == ReadAloudPlayerPage.DIALOGUE && state.dialoguePreviewHeight > 0
    val canHide = display.autoHideControls
    var expanded by controlsExpanded
    var interaction by remember { mutableIntStateOf(0) }
    var touching by remember { mutableStateOf(false) }
    val focused = LocalWindowInfo.current.isWindowFocused
    val delayMillis = PLAYER_AUTO_HIDE_SECONDS * 1000L
    val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        delayMillis, containsText = true, containsIcons = true, containsControls = true,
    ) ?: delayMillis
    val autoHide = canHide && expanded && !preview && focused && !touching &&
        !pager.isScrollInProgress && state.isPlaying && !state.isPreparing
    LaunchedEffect(autoHide, timeout, interaction) {
        if (autoHide) {
            delay(timeout)
            expanded = false
        }
    }
    val hideLabel = stringResource(R.string.read_aloud_player_hide_actions)
    val touch = if (!canHide || preview) Modifier else Modifier
        .semantics {
            if (expanded) {
                customActions = listOf(CustomAccessibilityAction(hideLabel) {
                    expanded = false
                    true
                })
            }
        }
        .pointerInput(Unit) {
            // 在初始分发阶段旁听按下和抬起，不消费拖动、翻页或点击事件。
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                touching = true
                try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                    } while (event.changes.any { it.pressed })
                } finally {
                    touching = false
                    interaction++
                }
            }
        }
        .pointerInput(state.bookUrl) {
            detectTapGestures(onTap = { expanded = !expanded })
        }
    val controlsHeight = PlayerControlSizes.total(compact)
    val controlsSide = when {
        twoPane -> 0.dp
        compact -> 20.dp
        else -> 24.dp
    }
    val textList = rememberLazyListState()
    Box(Modifier.fillMaxSize().then(touch)) {
        Row(
            Modifier.fillMaxSize()
                .padding(horizontal = if (twoPane) LISTENING_PANE_HORIZONTAL_PADDING_DP.dp else 0.dp)
                .padding(top = toolbarTop, bottom = bottomPadding),
            horizontalArrangement = Arrangement.spacedBy(LISTENING_PANE_GAP_DP.dp),
        ) {
            BoxWithConstraints(Modifier.weight(LISTENING_CONTROLS_PANE_WEIGHT).fillMaxHeight()) {
                val short = maxHeight + toolbarTop + bottomPadding < 605.dp
                val top = if (short) 48.dp else 52.dp
                val gap = when {
                    short -> 9.dp
                    compact -> 12.dp
                    else -> 24.dp
                }
                val previewInset = if (preview) with(LocalDensity.current) {
                    (state.dialoguePreviewHeight.toDp() - bottomPadding).coerceAtLeast(0.dp)
                } else 0.dp
                // 页数变化时一起重建分页布局和键索引，避免旧布局按旧页数访问新列表。
                key(pager) {
                    HorizontalPager(
                        state = pager,
                        userScrollEnabled = pages.size > 1 && !preview,
                        key = { index -> pages.getOrNull(index) ?: index },
                        flingBehavior = PagerDefaults.flingBehavior(
                            state = pager, snapPositionalThreshold = (64.dp / maxWidth).coerceIn(0f, .5f),
                        ),
                        modifier = Modifier.fillMaxSize().padding(bottom = previewInset),
                    ) { index ->
                        when (pages.getOrNull(index) ?: return@HorizontalPager) {
                            ReadAloudPlayerPage.COVER -> PlayerCoverPage(
                                state, artwork, compact, short, onAction,
                                modifier = Modifier.fillMaxSize().padding(top = top, bottom = controlsHeight + gap),
                                inPane = twoPane,
                            )
                            ReadAloudPlayerPage.TEXT -> {
                                val header by animateDpAsState(if (expanded) top else 0.dp, tween(210), label = "textTop")
                                val footer by animateDpAsState(
                                    if (expanded) controlsHeight + gap else 48.dp, tween(210), label = "textBottom",
                                )
                                val side = if (compact) 18.dp else 28.dp
                                PlayerTextScene(
                                    state, artwork, textList,
                                    modifier = Modifier.padding(start = side, end = side, top = header, bottom = footer),
                                    compact = compact, short = short, onAction = onAction,
                                )
                            }
                            ReadAloudPlayerPage.DIALOGUE -> display.dialogue?.let { settings ->
                                DialogueContent(
                                    state, settings, compact, onAction,
                                    modifier = Modifier.fillMaxSize().padding(
                                        horizontal = if (compact) 16.dp else 21.dp,
                                    ).padding(top = if (preview) 48.dp else 0.dp),
                                    expanded = expanded, controlsHeight = controlsHeight,
                                )
                            }
                        }
                    }
                }
                PlayerControlOverlay(
                    state, compact, controlsSide, expanded, preview,
                    onExpand = { expanded = true }, onAction = onAction,
                )
            }
            if (twoPane) {
                PlayerTextScene(
                    state, artwork, textList,
                    modifier = Modifier.weight(1f - LISTENING_CONTROLS_PANE_WEIGHT)
                        .padding(top = if (expanded || preview) 48.dp else 0.dp),
                    onAction = onAction,
                )
            }
        }
        AnimatedVisibility(
            visible = expanded || preview, modifier = Modifier.align(Alignment.TopCenter),
            enter = fadeIn(tween(180)) + slideInVertically(tween(210)) { -it / 10 },
            exit = fadeOut(tween(125)) + slideOutVertically(tween(160)) { -it / 10 },
        ) {
            PlayerTopBar(
                selectedPage = pages.getOrNull(pager.currentPage) ?: ReadAloudPlayerPage.COVER,
                toolbarTop = toolbarTop,
                pages = if (preview) emptyList() else pages,
                onPageClick = { index -> scope.launch { pager.animateScrollToPage(index) } },
                onAction = onAction,
            )
        }
    }
}

@Composable
private fun BoxScope.PlayerControlOverlay(
    state: ReadAloudPlayerUiState,
    compact: Boolean,
    controlsSide: Dp,
    expanded: Boolean,
    preview: Boolean,
    onExpand: () -> Unit,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    AnimatedVisibility(
        visible = expanded && !preview, modifier = Modifier.align(Alignment.BottomCenter),
        enter = fadeIn(tween(160, 60)) + slideInVertically(tween(210)) { it / 12 },
        exit = fadeOut(tween(125)) + slideOutVertically(tween(160)) { it / 12 },
    ) {
        PlayerBottomControls(state, compact, onAction, Modifier.padding(horizontal = controlsSide))
    }
    AnimatedVisibility(
        visible = !expanded && !preview,
        modifier = Modifier.align(Alignment.BottomEnd).padding(end = controlsSide),
        enter = fadeIn(tween(160, 110)), exit = fadeOut(tween(90)),
    ) {
        ExpandPlayerButton(state.isPlaying, onExpand = onExpand, onAction = onAction)
    }
}

@Composable
private fun ExpandPlayerButton(
    playing: Boolean,
    onExpand: () -> Unit,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    var feedback by remember { mutableIntStateOf(0) }
    LaunchedEffect(feedback) {
        if (feedback != 0) {
            delay(800)
            feedback = 0
        }
    }
    PlayerTopButton(
        icon = if (feedback == 0) R.drawable.ic_expand_less else feedback,
        label = stringResource(R.string.read_aloud_player_show_actions),
        tint = ReadAloudPlayerColors.text, onClick = onExpand, modifier = Modifier,
        onLongClickLabel = stringResource(if (playing) R.string.pause else R.string.resume),
        onLongClick = {
            feedback = if (playing) R.drawable.ic_pause_24dp else R.drawable.ic_play_24dp
            onAction(ReadAloudPlayerAction.TogglePlay)
        },
    )
}

@Composable
internal fun SimpleSubtitle(state: ReadAloudPlayerUiState, compact: Boolean) {
    val lineHeight = if (compact) 24.sp else 29.sp
    val twoLines = with(LocalDensity.current) { lineHeight.toDp() * 2 }
    val shadow = Shadow(Color(0xF0001328), Offset(0f, 2f), 12f)
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ChapterIndicator(state.isPlaying && !state.isPreparing)
            Text(
                text = state.chapterTitle,
                color = Color(0xFFACDDFB),
                fontSize = 13.sp,
                lineHeight = 21.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(shadow = shadow),
            )
        }
        Spacer(Modifier.height(if (compact) 8.dp else 13.dp))
        FollowingSubtitleText(
            text = state.subtitle,
            offset = state.subtitleOffset,
            playing = state.isPlaying,
            color = ReadAloudPlayerColors.text,
            style = TextStyle(
                fontSize = if (compact) 16.sp else 18.sp,
                lineHeight = lineHeight,
                textAlign = TextAlign.Center,
                shadow = shadow,
            ),
            modifier = Modifier.fillMaxWidth().height(twoLines),
            linesPerStep = 2,
        )
    }
}

@Composable
internal fun ChapterIndicator(playing: Boolean, tint: Color = ReadAloudPlayerColors.accent) {
    val phase = if (playing) {
        val transition = rememberInfiniteTransition(label = "chapterIndicator")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing)),
            label = "chapterIndicatorPhase",
        )
    } else null
    Canvas(Modifier.size(width = 14.dp, height = 16.dp)) {
        repeat(4) { index ->
            val fraction = if (index == 1) .94f else if (index == 2) .7f else .42f
            val scale = phase?.let { .72f + .28f * sin(it.value + index * 1.8f) } ?: 1f
            val height = size.height * fraction * scale
            drawRoundRect(
                color = tint,
                topLeft = Offset(4.dp.toPx() * index, (size.height - height) / 2f),
                size = Size(2.dp.toPx(), height),
                cornerRadius = CornerRadius(1.dp.toPx()),
            )
        }
    }
}
