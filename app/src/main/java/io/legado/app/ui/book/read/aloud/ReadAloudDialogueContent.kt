package io.legado.app.ui.book.read.aloud

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.data.entities.BookCharacter
import io.legado.app.help.config.ReadAloudDialogueSettings
import io.legado.app.ui.book.character.BookCharacterAvatarImage
import io.legado.app.ui.design.components.compose.NgContentTypography
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
internal fun FollowPlaybackButton(modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.clip(CircleShape).background(Color(0xF5143F60))
            .border(1.dp, Color(0x3BCDF4FF), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(painterResource(R.drawable.ic_ai_locate_selected), null, Modifier.size(17.dp), Color(0xFFCAF0FF))
        Text(stringResource(R.string.read_aloud_dialogue_follow), color = Color(0xFFCAF0FF), fontSize = 13.sp)
    }
}

private val AvatarInset = 2.dp
private val AvatarGap = 10.dp

private fun avatarFrameSize(size: Int) = size.dp + AvatarInset * 2

@Composable
internal fun DialogueContent(
    state: ReadAloudPlayerUiState,
    settings: ReadAloudDialogueSettings,
    compact: Boolean,
    onAction: (ReadAloudPlayerAction) -> Unit,
    modifier: Modifier,
    expanded: Boolean,
    controlsHeight: Dp,
) {
    val chapter = state.dialogueChapter
    if (chapter == null || chapter.lines.isEmpty()) {
        val bottom = if (state.dialoguePreviewHeight > 0 || !expanded) 0.dp else controlsHeight
        Box(modifier.padding(bottom = bottom), contentAlignment = Alignment.Center) {
            Text(state.subtitle, color = ReadAloudPlayerColors.text, fontSize = 17.sp, maxLines = 4)
        }
        return
    }
    val measurer = rememberTextMeasurer()
    key(chapter) {
        val active = chapter.indexAt(state.subtitleCursor.start)
        val line = chapter.lines[active]
        val preview = state.dialoguePreviewHeight > 0
        var previewEnd by remember(line, preview, settings.reveal) { mutableIntStateOf(1) }
        val demo = preview && settings.reveal && !state.isPlaying && !state.isPreparing
        LaunchedEffect(demo, line) {
            if (!demo) return@LaunchedEffect
            while (true) {
                for (end in 1..line.text.length) {
                    previewEnd = end
                    delay(180L)
                }
                delay(800L)
            }
        }
        val end = line.visibleEnd(if (demo) line.displayStart + previewEnd else state.subtitleCursor.endExclusive)
        val list = rememberLazyListState()
        val dragged by list.interactionSource.collectIsDraggedAsState()
        var following by remember(state.dialogueSeek, preview) { mutableStateOf(true) }
        LaunchedEffect(dragged) { if (dragged) following = false }
        BoxWithConstraints(modifier) {
            val viewport = constraints.maxHeight
            val density = LocalDensity.current
            val gap = if (compact) 16.dp else 21.dp
            val before = maxHeight * if (settings.reveal && !preview) .61f else .5f
            val header = if (preview) 0.dp else 48.dp
            val footer = if (preview) 0.dp else controlsHeight + 4.dp
            val topInset by animateDpAsState(
                if (expanded) header else 0.dp, tween(210), label = "dialogueTop",
            )
            val bottomInset by animateDpAsState(
                if (expanded) footer else if (preview) 0.dp else 48.dp, tween(210), label = "dialogueBottom",
            )
            // 与 Row 和头像逐项取整，长气泡的远端对齐另一侧头像图片的外沿。
            val bubbleWidth = with(density) {
                val occupied = avatarFrameSize(settings.avatarSize).roundToPx() + AvatarGap.roundToPx()
                val oppositeInset = if (settings.separateSides) AvatarInset.roundToPx() else 0
                (constraints.maxWidth - occupied - oppositeInset).coerceAtLeast(1).toDp()
            }
            var lineCenter by remember(active) { mutableIntStateOf(0) }
            var rowHeight by remember(active) { mutableIntStateOf(0) }
            val target = with(density) {
                dialogueScrollOffset(
                    viewport, header.roundToPx(), footer.roundToPx(), before.roundToPx(),
                    rowHeight, lineCenter, settings.reveal && !preview,
                )
            }
            LaunchedEffect(active, following, rowHeight, target, viewport, state.dialogueSeek) {
                if (!following || dragged || viewport <= 0) return@LaunchedEffect
                val visible = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == active }
                when {
                    // 换人时先用列表已有的高度，避免按零高度跳一次再滚到句中。
                    visible != null && rowHeight == 0 -> rowHeight = visible.size
                    preview || visible == null -> list.scrollToItem(active, target)
                    else -> list.animateScrollToItem(active, target)
                }
            }
            LazyColumn(
                state = list,
                // 外层只裁掉工具栏占用的区域，列表的测量高度、滚动坐标和文字命中位置都不变。
                modifier = Modifier.fillMaxSize().padding(top = topInset, bottom = bottomInset)
                    .playbackTextFade().layout { measurable, bounds ->
                        val content = measurable.measure(bounds.copy(minHeight = viewport, maxHeight = viewport))
                        layout(content.width, bounds.maxHeight) {
                            content.placeRelative(0, -topInset.roundToPx())
                        }
                    },
                verticalArrangement = Arrangement.spacedBy(gap),
                contentPadding = PaddingValues(vertical = before),
            ) {
                items(
                    count = if (settings.reveal) active + 1 else chapter.lines.size,
                    key = { chapter.lines[it].start },
                    contentType = { chapter.lines[it].speaker != null },
                ) { index ->
                    val item = chapter.lines[index]
                    val current = index == active
                    val speaker = item.speaker
                    val right = settings.separateSides && speaker != null && speaker.key == chapter.rightSpeaker
                    DialogueRow(
                        line = item, settings = settings, right = right, maxBubble = bubbleWidth, measurer = measurer,
                        current = current, playing = state.isPlaying && !state.isPreparing,
                        previewing = demo && current, seek = state.dialogueSeek,
                        transitionMs = if (current && !demo) state.subtitleCursor.transitionMs else 100,
                        end = if (current) end else item.text.length,
                        alpha = if (current) 1f else if (index < active) .73f else .63f,
                        onPlay = {
                            following = true
                            onAction(ReadAloudPlayerAction.PlayLine(chapter, item))
                        },
                        onAvatar = {
                            if (speaker != null) onAction(ReadAloudPlayerAction.SpeakerLines(chapter, speaker))
                        },
                        onMeasured = { height, center ->
                            if (current) {
                                rowHeight = height
                                lineCenter = center
                            }
                        },
                    )
                }
            }
            if (!following && !preview) {
                FollowPlaybackButton(
                    modifier = Modifier.align(Alignment.BottomEnd)
                        .padding(end = if (expanded) 0.dp else 54.dp, bottom = if (expanded) footer + 5.dp else 5.dp),
                    onClick = { following = true },
                )
            }
        }
    }
}

internal fun Modifier.playbackTextFade(): Modifier =
    graphicsLayer {
        clip = true
        compositingStrategy = CompositingStrategy.Offscreen
    }.drawWithCache {
        val fade = Brush.verticalGradient(
            0f to Color.Transparent, .08f to Color.Black, .90f to Color.Black, 1f to Color.Transparent,
        )
        onDrawWithContent {
            drawContent()
            drawRect(fade, blendMode = BlendMode.DstIn)
        }
    }

@Composable
private fun DialogueRow(
    line: DialogueLine,
    settings: ReadAloudDialogueSettings,
    right: Boolean,
    maxBubble: Dp,
    measurer: TextMeasurer,
    current: Boolean,
    playing: Boolean,
    previewing: Boolean,
    seek: Int,
    transitionMs: Int,
    end: Int,
    alpha: Float,
    onPlay: () -> Unit,
    onAvatar: () -> Unit,
    onMeasured: (Int, Int) -> Unit,
) {
    val speaker = line.speaker
    val density = LocalDensity.current
    val tap = Modifier.clickable(
        role = Role.Button, onClickLabel = stringResource(R.string.read_aloud_dialogue_play_line), onClick = onPlay,
    )
    val font = if (speaker == null) 16 else settings.fontSize
    val textStyle = LocalTextStyle.current.copy(
        fontSize = font.sp, lineHeight = (font * if (speaker == null) 1.72f else 1.61f).sp,
    )
    val vertical = 8.dp
    val words: @Composable (Modifier) -> Unit = { modifier ->
        DialogueText(
            text = line.text, style = textStyle, modifier = modifier,
            current = current, advancing = playing || previewing, reveal = settings.reveal,
            end = end, seek = seek, alpha = alpha, transitionMs = transitionMs,
        ) { result, row ->
            val bottom = if (speaker == null) 0 else with(density) { vertical.roundToPx() }
            val top = if (speaker == null) 0 else with(density) { 18.sp.roundToPx() + 6.dp.roundToPx() + bottom }
            onMeasured(
                result.size.height + top + bottom,
                top + ((result.getLineTop(row) + result.getLineBottom(row)) / 2f).roundToInt(),
            )
        }
    }
    if (speaker == null) {
        Box(Modifier.fillMaxWidth()) {
            if (current) Box(Modifier.align(Alignment.CenterStart)) { ChapterIndicator(playing) }
            words(Modifier.fillMaxWidth().then(tap).padding(start = 20.dp))
        }
        return
    }

    val start = 11.dp
    val fit = remember(line.text, textStyle, maxBubble, density, measurer) {
        with(density) {
            val padding = start.roundToPx()
            measurer.fitDialogueBubble(
                line.text, textStyle, (maxBubble.roundToPx() - 2 * padding).coerceAtLeast(1),
                font.sp.toPx(), padding,
            )
        }
    }
    val name = speaker.name.ifBlank { stringResource(R.string.read_aloud_dialogue_unknown) }
    val shape = RoundedCornerShape(
        topStart = if (right) 16.dp else 5.dp, topEnd = if (right) 5.dp else 16.dp,
        bottomStart = 16.dp, bottomEnd = 16.dp,
    )
    val opacity = 1f - settings.transparency / 100f
    val fill = if (current) lerp(Color(0xFF7EF1FF), Color(0xFF124566), opacity)
        else lerp(Color(0xFFF1FFFF), Color(0xFF33597A), opacity)
    val border = if (current) Color(0xFF8DDBFF).copy(alpha = (opacity * 2.5f).coerceIn(.18f, .85f))
        else Color(0xFFDAEFFF).copy(alpha = opacity * .48f)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(AvatarGap, if (right) Alignment.End else Alignment.Start),
    ) {
        if (!right) DialogueAvatar(speaker, name, settings.avatarSize, current, onAvatar)
        Column(
            Modifier.widthIn(max = maxBubble),
            horizontalAlignment = if (right) Alignment.End else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (right && current) ChapterIndicator(playing)
                Text(
                    text = if (line.thought) name + " · " + stringResource(R.string.read_aloud_dialogue_thought) else name,
                    color = if (current) Color(0xFFA1E4FF) else Color(0xFFE5F3FF).copy(alpha = alpha),
                    fontSize = 13.sp, lineHeight = 18.sp, fontWeight = NgContentTypography.nameWeight,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                if (!right && current) ChapterIndicator(playing)
            }
            // 多行气泡铺到对侧头像边界，内部文本仍按原有的末行避孤字规则排版。
            val bubble = if (settings.separateSides && fit.multiline) Modifier.fillMaxWidth() else Modifier
            words(
                bubble.clip(shape).background(fill.copy(alpha = if (current) opacity else opacity * .38f))
                    .border(1.dp, border, shape).then(tap)
                    .padding(start = start, end = with(density) { fit.endPadding.toDp() }, top = vertical, bottom = vertical)
                    .wrapContentWidth(Alignment.Start)
                    .widthIn(max = with(density) { fit.textWidth.toDp() }),
            )
        }
        if (right) DialogueAvatar(speaker, name, settings.avatarSize, current, onAvatar)
    }
}

@Composable
private fun DialogueAvatar(
    speaker: DialogueSpeaker,
    name: String,
    size: Int,
    current: Boolean,
    onClick: () -> Unit,
) {
    val color = colorResource(
        when (speaker.gender) {
            BookCharacter.Gender.MALE -> R.color.character_avatar_male
            BookCharacter.Gender.FEMALE -> R.color.character_avatar_female
            else -> R.color.character_avatar_unknown
        },
    )
    val label = stringResource(R.string.read_aloud_dialogue_role_lines, name)
    Box(
        Modifier.size(avatarFrameSize(size)).clip(CircleShape)
            .border(1.dp, if (current) Color(0xFF94E1FF) else Color.Transparent, CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(AvatarInset).clip(CircleShape).background(color),
        contentAlignment = Alignment.Center,
    ) {
        BookCharacterAvatarImage(speaker.avatarUri, Modifier.fillMaxSize()) {
            Text(
                name.take(Character.charCount(name.codePointAt(0))),
                color = if (speaker.gender == BookCharacter.Gender.UNKNOWN) Color(0xFF294863) else Color.White,
                fontSize = (size / 2).sp, maxLines = 1,
            )
        }
    }
}
