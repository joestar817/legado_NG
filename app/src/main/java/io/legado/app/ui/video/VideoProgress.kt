package io.legado.app.ui.video

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import io.legado.app.help.video.VideoPlaybackBridge
import io.legado.app.help.video.VideoPlaybackState
import io.legado.app.model.VideoPlay

@Composable
internal fun VideoProgress(state: VideoPlaybackState, onTouch: () -> Unit, onScrubbing: (Boolean) -> Unit) {
    val preview by VideoPlaybackBridge.framePreviewState.collectAsState()
    val framePreviewEnabled by VideoPlay.framePreviewEnabledFlow.collectAsState()
    var seeking by remember(state.mediaRevision) { mutableStateOf<Long?>(null) }
    val latestState by rememberUpdatedState(state)
    val touch by rememberUpdatedState(onTouch)
    val scrubbing by rememberUpdatedState(onScrubbing)
    val enabled = state.prepared && !state.resolvingEpisode && state.error == null && state.duration > 0
    val range = 0f..state.duration.coerceAtLeast(1).toFloat()
    val position = (seeking ?: state.position).coerceIn(0, state.duration.coerceAtLeast(0))
    val progress = if (enabled) position.toFloat() / state.duration else 0f
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val accent = videoContentColors().accent

    DisposableEffect(state.mediaRevision) {
        onDispose {
            scrubbing(false)
            VideoPlaybackBridge.cancelFramePreview(state.mediaRevision)
        }
    }

    val timeStyle = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(contentAlignment = Alignment.CenterEnd) {
            Text(
                videoTime(state.duration),
                modifier = Modifier.alpha(0f).clearAndSetSemantics { },
                fontSize = 11.sp,
                style = timeStyle,
            )
            Text(videoTime(position), color = Color.White, fontSize = 11.sp, style = timeStyle)
        }
        BoxWithConstraints(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            val trackInset = 7.dp.coerceAtMost(maxWidth / 2)
            Canvas(
                Modifier.fillMaxWidth().height(40.dp)
                    .semantics {
                        progressBarRangeInfo = ProgressBarRangeInfo(position.toFloat(), range)
                        if (enabled) setProgress { target ->
                            val adjusted = target.coerceIn(range).toLong()
                            if (adjusted == position) false else {
                                touch()
                                VideoPlaybackBridge.finishFrameScrub(state.mediaRevision, adjusted)
                                true
                            }
                        }
                    }
                    .pointerInput(state.mediaRevision, enabled, rtl, framePreviewEnabled) {
                        if (!enabled) return@pointerInput
                        val revision = state.mediaRevision
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            val duration = latestState.duration
                            val inset = 7.dp.toPx().coerceAtMost(size.width / 2f)
                            val trackWidth = (size.width - 2 * inset).coerceAtLeast(1f)
                            fun target(x: Float): Long {
                                val fraction = ((x - inset) / trackWidth).coerceIn(0f, 1f)
                                return ((if (rtl) 1f - fraction else fraction) * duration).toLong()
                            }

                            val first = target(down.position.x)
                            scrubbing(true)
                            touch()
                            seeking = first
                            try {
                                if (framePreviewEnabled) VideoPlaybackBridge.beginFramePreview(revision, first)
                                while (true) {
                                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                    if (change.isConsumed) break
                                    val next = target(change.position.x)
                                    if (change.changedToUp()) {
                                        change.consume()
                                        VideoPlaybackBridge.finishFrameScrub(revision, next)
                                        break
                                    }
                                    if (!change.pressed) break
                                    change.consume()
                                    seeking = next
                                    if (framePreviewEnabled) VideoPlaybackBridge.updateFramePreview(revision, next)
                                }
                            } finally {
                                VideoPlaybackBridge.cancelFramePreview(revision)
                                seeking = null
                                scrubbing(false)
                                touch()
                            }
                        }
                    },
            ) {
                val inset = trackInset.toPx()
                val start = if (rtl) size.width - inset else inset
                val end = if (rtl) inset else size.width - inset
                val y = center.y
                val stroke = 4.dp.toPx()
                val buffered = start + (end - start) * (state.buffered.coerceIn(0, 100) / 100f)
                val thumb = start + (end - start) * progress
                drawLine(accent.copy(alpha = .25f), Offset(start, y), Offset(end, y), stroke, StrokeCap.Round)
                drawLine(accent.copy(alpha = .55f), Offset(start, y), Offset(buffered, y), stroke, StrokeCap.Round)
                drawLine(accent, Offset(start, y), Offset(thumb, y), stroke, StrokeCap.Round)
                drawCircle(accent, inset, Offset(thumb, y))
            }

            if (framePreviewEnabled && seeking != null && preview.revision == state.mediaRevision) {
                val bitmap = preview.bitmap
                val previewWidth = 160.dp.coerceAtMost(maxWidth)
                val halfTravel = (maxWidth - previewWidth) / 2
                val offset = ((maxWidth - trackInset * 2) * (progress - .5f))
                    .coerceIn(-halfTravel, halfTravel)
                Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.offset(x = offset, y = (-36).dp)
                            .wrapContentSize(Alignment.BottomCenter, unbounded = true)
                            .width(previewWidth)
                            .then(if (bitmap == null) Modifier else Modifier.height(
                                (previewWidth / state.aspect.coerceIn(9f / 16f, 16f / 9f)).coerceAtMost(96.dp),
                            ))
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        if (bitmap != null) {
                            val image = remember(bitmap) { bitmap.asImageBitmap() }
                            Image(image, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        }
                        Text(
                            if (preview.nearby && bitmap != null) "${videoTime(position)} · 附近画面" else videoTime(position),
                            color = Color.White,
                            fontSize = 11.sp,
                            modifier = Modifier.background(Color.Black.copy(alpha = .7f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
        Text(videoTime(state.duration), color = Color.White, fontSize = 11.sp)
    }
}
