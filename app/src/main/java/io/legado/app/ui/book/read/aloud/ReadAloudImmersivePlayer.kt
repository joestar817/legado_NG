package io.legado.app.ui.book.read.aloud

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgContentTypography
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

private const val QUICK_ACTION_TIMEOUT_MS = 4_300L

@Composable
internal fun ImmersivePlayer(
    state: ReadAloudPlayerUiState,
    compact: Boolean,
    toolbarTop: Dp,
    bottomPadding: Dp,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    var showActions by remember(state.bookUrl) { mutableStateOf(false) }
    var touching by remember { mutableStateOf(false) }
    val focused = LocalWindowInfo.current.isWindowFocused
    val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        QUICK_ACTION_TIMEOUT_MS, containsText = true, containsIcons = true, containsControls = true,
    ) ?: QUICK_ACTION_TIMEOUT_MS
    val autoHide = showActions && focused && !touching && state.isPlaying && !state.isPreparing
    LaunchedEffect(autoHide, timeout) {
        if (autoHide) {
            delay(timeout)
            showActions = false
        }
    }
    val side = if (compact) 18.dp else 21.dp
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            // 只观察触摸时长，不抢进度条的拖动或字幕滚动。
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                touching = true
                try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                    } while (event.changes.any { it.pressed })
                } finally {
                    touching = false
                }
            }
        }
    ) {
        Box(
            Modifier.matchParentSize().clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = stringResource(
                    if (showActions) R.string.read_aloud_player_hide_actions
                    else R.string.read_aloud_player_show_actions
                ),
            ) { showActions = !showActions }
        )
        AnimatedVisibility(
            visible = showActions,
            modifier = Modifier.align(Alignment.TopCenter)
                .padding(start = 62.dp, end = 62.dp, top = toolbarTop),
            enter = fadeIn(tween(230)),
            exit = fadeOut(tween(150)),
        ) {
            Column(
                modifier = Modifier.height(48.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    state.bookName,
                    color = ReadAloudPlayerColors.text,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = NgContentTypography.nameWeight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    state.chapterTitle,
                    color = Color(0xFFBBDAF1),
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).widthIn(max = 520.dp).fillMaxSize()
                .padding(start = side, end = side, bottom = bottomPadding, top = toolbarTop + 48.dp)
        ) {
            ImmersiveActionsOrSubtitle(
                state, compact, showActions, onAction, Modifier.fillMaxWidth().weight(1f),
            )
            PlayerBottomControls(state, compact, onAction)
        }
    }
}

@Composable
private fun ImmersiveActionsOrSubtitle(
    state: ReadAloudPlayerUiState,
    compact: Boolean,
    showActions: Boolean,
    onAction: (ReadAloudPlayerAction) -> Unit,
    modifier: Modifier,
) {
    Box(modifier, contentAlignment = Alignment.BottomCenter) {
        // 两组内容共用同一区域，先淡出，再显示下一组。
        AnimatedVisibility(
            visible = showActions,
            enter = fadeIn(tween(170, 125)) + slideInVertically(tween(240, 85)) { it / 7 },
            exit = fadeOut(tween(115)) + slideOutVertically(tween(125)) { it / 7 },
        ) {
            PlayerQuickActions(
                state, onAction, Modifier.padding(bottom = if (compact) 10.dp else 20.dp),
            )
        }
        AnimatedVisibility(
            visible = !showActions && state.displaySettings.immersiveSubtitle,
            enter = fadeIn(tween(180, 125)),
            exit = fadeOut(tween(115)),
        ) {
            ImmersiveSubtitle(state, compact)
        }
    }
}

@Composable
private fun ImmersiveSubtitle(state: ReadAloudPlayerUiState, compact: Boolean) {
    val lineHeight = if (compact) 24.sp else 29.sp
    val twoLines = with(LocalDensity.current) { lineHeight.toDp() * 2 }
    val shadow = Shadow(Color(0xF0001328), Offset(0f, 2f), 12f)
    Column(
        Modifier.fillMaxWidth().padding(bottom = if (compact) 7.dp else 21.dp),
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
private fun ChapterIndicator(playing: Boolean) {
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
                color = ReadAloudPlayerColors.accent,
                topLeft = Offset(4.dp.toPx() * index, (size.height - height) / 2f),
                size = Size(2.dp.toPx(), height),
                cornerRadius = CornerRadius(1.dp.toPx()),
            )
        }
    }
}
