package io.legado.app.ui.book.bgm

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import io.legado.app.R
import io.legado.app.help.bgm.BgmPlaybackState
import io.legado.app.help.bgm.BgmPlaybackStatus
import io.legado.app.help.bgm.BgmPreviewController
import io.legado.app.help.bgm.BgmPreviewProgress
import io.legado.app.help.bgm.MusicTrack
import io.legado.app.ui.design.components.compose.NgContentTypography
import io.legado.app.ui.design.components.compose.NgFormPanel
import io.legado.app.ui.design.components.compose.NgSlider
import io.legado.app.ui.design.components.compose.NgSliderVariant
import io.legado.app.ui.design.components.compose.ngDrawerContentCardColor
import io.legado.app.ui.design.theme.NgTheme
import kotlin.math.roundToInt

/** 截止文字放在进度条上半部，避开半径 8dp 的拖动圆点。 */
private val previewTrackHeight: Dp
    @Composable get() = with(LocalDensity.current) {
        maxOf(44.dp, (NgContentTypography.compactLabel.lineHeight.toDp() + 9.dp) * 2)
    }

/** 先让试听条按实际内容占位，曲库和导入列表只使用剩余高度，包含底部的批量操作栏。 */
@Composable
internal fun BgmPreviewLayout(
    track: MusicTrack?,
    state: BgmPlaybackState,
    controller: BgmPreviewController,
    content: @Composable () -> Unit,
) {
    val insets = if (track == null) Modifier else Modifier.navigationBarsPadding().imePadding()
    Column(Modifier.fillMaxSize().then(insets)) {
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        if (track != null) {
            BgmPreviewBar(track, state, controller, Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }
}

/** 按两字歌手名、片段标记和完整时间预留宽度。进度与音量变化时不重测，也不来回换行。 */
@Composable
private fun previewInlineMinWidth(duration: Long, scale: Long): Dp {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    val artist = LocalTextStyle.current.copy(fontSize = 12.sp, lineHeight = 16.sp)
    val volume = LocalTextStyle.current.copy(fontSize = 11.sp, lineHeight = 16.sp)
    val badge = NgContentTypography.compactLabel
    val time = NgContentTypography.smallSummary
    return remember(measurer, artist, volume, badge, time, duration, scale) {
        with(density) {
            fun width(text: String, style: TextStyle) =
                measurer.measure(text, style, maxLines = 1, softWrap = false).size.width.toDp()

            // 封面、间隔、两个操作按钮、歌手与标记的间隔和标记内边距。
            val infoWidth = 46.dp + 12.dp + 44.dp * 2 + 5.dp + 10.dp +
                width("歌手", artist) + width("片段试听", badge)
            val volumeWidth = maxOf(48.dp, 20.dp + 3.dp + 4.dp + width("100%", volume))
            val trackWidth = maxOf(48.dp, 4.dp + width("试听截止", badge))
            val rowWidth = width(previewTime(duration), time) + width(previewTime(scale), time) +
                trackWidth + volumeWidth + 2.dp * 3
            maxOf(infoWidth, rowWidth)
        }
    }
}

/** Frequent position/volume updates are collected here, outside the catalogue composition. */
@Composable
internal fun BgmPreviewBar(
    track: MusicTrack,
    state: BgmPlaybackState,
    controller: BgmPreviewController,
    modifier: Modifier = Modifier,
) {
    val progress = controller.progress.collectAsState()
    val volume = controller.volume.collectAsState()
    BgmPreviewControls(track, state.status, progress, volume, controller, modifier)
}

@Composable
internal fun BgmPreviewControls(
    track: MusicTrack,
    status: BgmPlaybackStatus,
    progress: State<BgmPreviewProgress>,
    volume: State<Float>,
    controller: BgmPreviewController,
    modifier: Modifier = Modifier,
) {
    var volumeOpen by remember(track.key) { mutableStateOf(false) }
    val primary = Color(NgTheme.colors.primary)
    // 整条仅依赖片段范围。高频的播放位置和音量分别在进度行、音量按钮中读取。
    val range by remember(progress) {
        derivedStateOf {
            val value = progress.value
            val duration = value.durationMs.coerceAtLeast(0)
            val scale = if (value.isPreview) maxOf(duration, value.fullDurationMs) else duration
            PreviewRange(duration, scale, value.isPreview)
        }
    }

    Box(modifier.fillMaxWidth()) {
        NgFormPanel {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 2.dp)) {
                val stacked = range.fragment && maxWidth < previewInlineMinWidth(range.duration, range.scale)
                val artist = if (status == BgmPlaybackStatus.LOADING) "加载中…" else track.artist
                val toggleVolume = { volumeOpen = !volumeOpen }
                Column {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        BgmCover(track.coverUrl, Modifier.size(46.dp), cornerRadius = 8.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(track.title, color = Color(NgTheme.colors.onSurface),
                                style = NgContentTypography.compactCardName,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                fontFamily = NgTheme.fontFamily)
                            if (!stacked) PreviewArtist(artist, range.fragment)
                        }
                        PreviewActionButton(
                            if (status == BgmPlaybackStatus.PAUSED) R.drawable.ic_play_24dp else R.drawable.ic_pause_24dp,
                            if (status == BgmPlaybackStatus.PAUSED) "继续试听" else "暂停试听",
                            controller::togglePause, primary,
                            enabled = status == BgmPlaybackStatus.PLAYING || status == BgmPlaybackStatus.PAUSED,
                        )
                        PreviewActionButton(R.drawable.ic_baseline_close, "关闭试听", controller::stop,
                            Color(NgTheme.colors.onSurface))
                    }
                    if (stacked) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PreviewArtist(artist, fragment = true, modifier = Modifier.weight(1f))
                            PreviewVolumeButton(volume, toggleVolume)
                        }
                    }
                    PreviewTimeline(track.key, status, range, progress, controller, stacked, volume, toggleVolume)
                }
            }
        }
        if (volumeOpen) PreviewVolumePopover(volume.value, controller::setVolume, controller::toggleMute,
            onDismiss = { volumeOpen = false })
    }
}

private data class PreviewRange(val duration: Long, val scale: Long, val fragment: Boolean)

@Composable
private fun PreviewTimeline(
    trackKey: String,
    status: BgmPlaybackStatus,
    range: PreviewRange,
    progress: State<BgmPreviewProgress>,
    controller: BgmPreviewController,
    stacked: Boolean,
    volume: State<Float>,
    toggleVolume: () -> Unit,
) {
    var seekPosition by remember(trackKey) { mutableStateOf<Long?>(null) }
    val current = progress.value
    val position = (seekPosition ?: current.positionMs).coerceIn(0, range.duration)
    val seekEnabled = range.duration > 0 && current.canSeek && status != BgmPlaybackStatus.LOADING
    LaunchedEffect(seekEnabled) { if (!seekEnabled) seekPosition = null }
    Row(
        Modifier.fillMaxWidth().height(previewTrackHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        PreviewTime(previewTime(position))
        PreviewProgressTrack(
            trackKey, position, range.duration, range.scale, range.fragment, seekEnabled,
            onChange = { seekPosition = it },
            onFinished = {
                seekPosition?.let { controller.seekTo(it, trackKey) }
                seekPosition = null
            },
            onCancel = { seekPosition = null },
            modifier = Modifier.weight(1f),
        )
        PreviewTime(if (range.scale > 0) previewTime(range.scale) else "--:--")
        if (!stacked) PreviewVolumeButton(volume, toggleVolume)
    }
}

@Composable
private fun PreviewArtist(artist: String, fragment: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            artist, Modifier.weight(1f, fill = false), color = Color(NgTheme.colors.onSurfaceVariant),
            fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (fragment) {
            val primary = Color(NgTheme.colors.primary)
            Text(
                "片段试听", color = primary, style = NgContentTypography.compactLabel, maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(5.dp))
                    .background(primary.copy(alpha = .1f)).padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
}

@Composable
private fun PreviewVolumeButton(level: State<Float>, onClick: () -> Unit) {
    val volume = level.value
    val percent = "${(volume * 100).roundToInt()}%"
    Row(
        Modifier.height(44.dp).widthIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .semantics(mergeDescendants = true) {
                contentDescription = "试听音量"
                stateDescription = percent
            }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        PreviewVolumeIcon(volume == 0f, Color(NgTheme.colors.onSurface))
        Text(percent, color = Color(NgTheme.colors.onSurfaceVariant), fontSize = 11.sp, lineHeight = 16.sp, maxLines = 1)
    }
}

@Composable
private fun PreviewActionButton(icon: Int, description: String, onClick: () -> Unit,
    tint: Color, enabled: Boolean = true) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Box(Modifier.size(34.dp).background(tint.copy(alpha = .06f), CircleShape), Alignment.Center) {
            BgmIcon(icon, description, Modifier.size(20.dp), tint.copy(alpha = if (enabled) 1f else .38f))
        }
    }
}

@Composable
private fun PreviewTime(text: String) {
    Text(text, color = Color(NgTheme.colors.onSurfaceVariant), style = NgContentTypography.smallSummary,
        maxLines = 1, modifier = Modifier.widthIn(min = 22.dp))
}

/** A local range-limited timeline; the generic slider has no separately shaded playable endpoint. */
@Composable
private fun PreviewProgressTrack(
    trackKey: String, position: Long, duration: Long, scale: Long, fragment: Boolean, enabled: Boolean,
    onChange: (Long) -> Unit, onFinished: () -> Unit, onCancel: () -> Unit, modifier: Modifier,
) {
    val primary = Color(NgTheme.colors.primary)
    val inactive = Color(NgTheme.colors.onSurface).copy(alpha = .16f)
    val surface = ngDrawerContentCardColor()
    val fraction = if (scale > 0) (position.toDouble() / scale).toFloat().coerceIn(0f, 1f) else 0f
    val cutoff = if (scale > 0) (duration.toDouble() / scale).toFloat().coerceIn(0f, 1f) else 0f
    val showCutoff = fragment && duration > 0 && scale > 0
    // 中文字体的实际行框可能高于标称行高，只在绘制时读取，不随播放进度反复测量。
    val labelHeight = remember { mutableIntStateOf(0) }
    val change by rememberUpdatedState(onChange)
    val finish by rememberUpdatedState(onFinished)
    val cancel by rememberUpdatedState(onCancel)
    Box(modifier.fillMaxHeight()) {
        if (showCutoff) {
            Text(
                text = "试听截止",
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val label = measurable.measure(constraints)
                        val width = constraints.maxWidth
                        val inset = 6.dp.toPx()
                        val center = inset + (width - 2 * inset).coerceAtLeast(0f) * cutoff
                        val start = (center - label.width / 2f).roundToInt().coerceIn(0, width - label.width)
                        layout(width, label.height) { label.placeRelative(start, 0) }
                    }
                    .widthIn(min = 48.dp)
                    .padding(horizontal = 2.dp),
                color = Color(NgTheme.colors.onSurfaceVariant),
                style = NgContentTypography.compactLabel,
                onTextLayout = { labelHeight.intValue = it.size.height },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        Canvas(Modifier.fillMaxSize().semantics {
            contentDescription = if (showCutoff) "试听进度，${previewTime(duration)}截止" else "试听进度"
            if (duration > 0) {
                progressBarRangeInfo = ProgressBarRangeInfo(position.toFloat(), 0f..duration.toFloat())
            } else progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            if (!enabled) disabled()
            setProgress { target ->
                if (!enabled || !target.isFinite()) false else {
                    change(target.toLong().coerceIn(0, duration)); finish(); true
                }
            }
        }.pointerInput(trackKey, enabled, duration, scale) {
            if (!enabled || scale <= 0) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                val inset = 6.dp.toPx()
                fun update(x: Float) {
                    val ratio = ((x - inset) / (size.width - 2 * inset).coerceAtLeast(1f)).coerceIn(0f, cutoff)
                    change((ratio * scale).toLong().coerceIn(0, duration))
                }
                down.consume()
                update(down.position.x)
                var released = false
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                        update(pointer.position.x)
                        pointer.consume()
                        if (!pointer.pressed) { released = true; break }
                    }
                    if (released) finish() else cancel()
                } finally {
                    if (!released) cancel()
                }
            }
        }) {
            val radius = 8.dp.toPx()
            val start = 6.dp.toPx()
            val length = (size.width - start * 2).coerceAtLeast(0f)
            val y = if (showCutoff) {
                maxOf(size.height / 2, labelHeight.intValue + radius + 1.dp.toPx())
                    .coerceAtMost(size.height - radius)
            } else {
                size.height / 2
            }
            val stroke = 3.dp.toPx()
            drawLine(inactive, Offset(start, y), Offset(start + length, y), stroke, StrokeCap.Round)
            if (scale > 0 && duration > 0) {
                val alpha = if (enabled) 1f else .45f
                drawLine(primary.copy(alpha = .22f * alpha), Offset(start, y),
                    Offset(start + length * cutoff, y), stroke, StrokeCap.Round)
                drawLine(primary.copy(alpha = alpha), Offset(start, y),
                    Offset(start + length * fraction, y), stroke, StrokeCap.Round)
                if (showCutoff) {
                    drawCircle(surface, 4.5.dp.toPx(), Offset(start + length * cutoff, y))
                    drawCircle(primary.copy(alpha = alpha), 3.dp.toPx(), Offset(start + length * cutoff, y))
                }
                drawCircle(surface, radius, Offset(start + length * fraction, y))
                drawCircle(primary.copy(alpha = alpha), 6.dp.toPx(), Offset(start + length * fraction, y))
            }
        }
    }
}

@Composable
private fun PreviewVolumePopover(volume: Float, onChange: (Float) -> Unit, onMute: () -> Unit, onDismiss: () -> Unit) {
    val margin = with(LocalDensity.current) { 12.dp.roundToPx() }
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    val position = remember(margin, gap) { PreviewPopoverPosition(margin, gap) }
    val percentStyle = LocalTextStyle.current.copy(fontSize = 11.sp, lineHeight = 16.sp)
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val density = LocalDensity.current
    // 滑动期间固定百分比占位，避免数位变化时滑轨和触摸映射跟着变。
    val percentWidth = remember(measurer, percentStyle) {
        with(density) {
            maxOf(32.dp, measurer.measure("100%", percentStyle, maxLines = 1, softWrap = false).size.width.toDp())
        }
    }
    val width = (LocalConfiguration.current.screenWidthDp - 24).coerceIn(0, 212).dp
    val surface = ngDrawerContentCardColor()
    Popup(position, onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, dismissOnBackPress = true, dismissOnClickOutside = true)) {
        Column(Modifier.width(width)) {
            NgFormPanel {
                Column(Modifier.padding(end = 12.dp, top = 10.dp, bottom = 2.dp)) {
                    Text("试听音量", Modifier.padding(start = 12.dp), color = Color(NgTheme.colors.onSurface),
                        fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
                    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(44.dp).clip(CircleShape).semantics {
                            contentDescription = if (volume == 0f) "取消试听静音" else "试听静音"
                        }.clickable(role = Role.Button, onClick = onMute), Alignment.Center) {
                            PreviewVolumeIcon(volume == 0f, Color(NgTheme.colors.onSurface))
                        }
                        NgSlider(volume, onChange, 0f..1f,
                            modifier = Modifier.weight(1f).height(44.dp).semantics { contentDescription = "试听音量滑块" },
                            variant = NgSliderVariant.AUDIO_PREVIEW)
                        Text("${(volume * 100).roundToInt()}%", Modifier.width(percentWidth),
                            color = Color(NgTheme.colors.onSurfaceVariant), style = percentStyle,
                            maxLines = 1, softWrap = false, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    }
                }
            }
            Canvas(Modifier.align(Alignment.End).padding(end = 26.dp).size(14.dp, 6.dp)) {
                drawPath(Path().apply { moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width / 2, size.height); close() }, surface)
            }
        }
    }
}

/** The audition entry and popover share the same light outline speaker. */
@Composable
private fun PreviewVolumeIcon(muted: Boolean, tint: Color) {
    Box(Modifier.size(20.dp)) {
        BgmIcon(R.drawable.ic_bgm_preview_volume, modifier = Modifier.fillMaxSize(), tint = tint)
        if (muted) Canvas(Modifier.fillMaxSize()) {
            drawLine(tint, Offset(size.width * .15f, size.height * .15f),
                Offset(size.width * .85f, size.height * .85f), 1.8.dp.toPx(), StrokeCap.Round)
        }
    }
}

private class PreviewPopoverPosition(private val margin: Int, private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
        popupContentSize: IntSize): IntOffset {
        val maxX = (windowSize.width - margin - popupContentSize.width).coerceAtLeast(margin)
        val maxY = (windowSize.height - margin - popupContentSize.height).coerceAtLeast(margin)
        val x = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.right - popupContentSize.width else anchorBounds.left
        return IntOffset(x.coerceIn(margin, maxX),
            (anchorBounds.top - gap - popupContentSize.height).coerceIn(margin, maxY))
    }
}

private fun previewTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
        else "%d:%02d".format(seconds / 60, seconds % 60)
}
