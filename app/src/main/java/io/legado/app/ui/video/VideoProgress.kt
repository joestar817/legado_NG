package io.legado.app.ui.video

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.help.video.VideoPlaybackBridge
import io.legado.app.help.video.VideoPlaybackState
import io.legado.app.model.VideoPlay
import kotlin.math.abs
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun VideoProgress(state: VideoPlaybackState, onTouch: () -> Unit, onScrubbing: (Boolean) -> Unit) {
    val preview by VideoPlaybackBridge.framePreviewState.collectAsState()
    val framePreviewEnabled by VideoPlay.framePreviewEnabledFlow.collectAsState()
    var seeking by remember(state.mediaRevision) { mutableStateOf<Long?>(null) }
    var previewRequested by remember(state.mediaRevision) { mutableStateOf(false) }
    val latestState by rememberUpdatedState(state)
    val touch by rememberUpdatedState(onTouch)
    val scrubbing by rememberUpdatedState(onScrubbing)
    val enabled = state.prepared && !state.resolvingEpisode && state.error == null && state.duration > 0
    val range = 0f..state.duration.coerceAtLeast(1).toFloat()
    val position = (seeking ?: state.position).coerceIn(0, state.duration.coerceAtLeast(0))
    val progress = if (enabled) position.toFloat() / state.duration else 0f
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val longPressTimeout = LocalViewConfiguration.current.longPressTimeoutMillis
    val accent = videoContentColors().accent

    DisposableEffect(state.mediaRevision) {
        onDispose {
            scrubbing(false)
            VideoPlaybackBridge.cancelFramePreview()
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
                                VideoPlaybackBridge.finishFrameScrub(state.mediaRevision, adjusted, keepPreview = false)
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

                            val downPosition = down.position
                            val touchSlop = viewConfiguration.touchSlop
                            var previewStarted = false
                            var released = false
                            val first = target(downPosition.x)
                            scrubbing(true)
                            touch()
                            seeking = first
                            var finished = false
                            try {
                                val heldStill = if (framePreviewEnabled) {
                                    withTimeoutOrNull(longPressTimeout) {
                                        while (true) {
                                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                                ?: return@withTimeoutOrNull false
                                            if (change.changedToUp()) {
                                                change.consume()
                                                VideoPlaybackBridge.finishFrameScrub(
                                                    revision,
                                                    target(change.position.x),
                                                    keepPreview = false,
                                                )
                                                finished = true
                                                released = true
                                                return@withTimeoutOrNull false
                                            }
                                            if (!change.pressed) return@withTimeoutOrNull false
                                            change.consume()
                                            val dx = change.position.x - downPosition.x
                                            val dy = change.position.y - downPosition.y
                                            if (dx * dx + dy * dy > touchSlop * touchSlop) {
                                                seeking = target(change.position.x)
                                                return@withTimeoutOrNull false
                                            }
                                        }
                                        false
                                    } ?: true
                                } else false
                                if (heldStill && framePreviewEnabled && !released) {
                                    val tolerance = (touchSlop / trackWidth * duration).toLong()
                                    previewRequested = true
                                    VideoPlaybackBridge.beginFramePreview(revision, first, tolerance)
                                    previewStarted = true
                                }
                                while (!released) {
                                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                    if (change.isConsumed) break
                                    val next = target(change.position.x)
                                    if (change.changedToUp()) {
                                        change.consume()
                                        VideoPlaybackBridge.finishFrameScrub(revision, next, keepPreview = false)
                                        finished = true
                                        released = true
                                        break
                                    }
                                    if (!change.pressed) break
                                    change.consume()
                                    seeking = next
                                    if (previewStarted) {
                                        VideoPlaybackBridge.updateFramePreview(revision, next)
                                    }
                                }
                            } finally {
                                if (!finished) VideoPlaybackBridge.cancelFramePreview()
                                seeking = null
                                previewRequested = false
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

            if (framePreviewEnabled && previewRequested && preview.visible) {
                val previewWidth = 160.dp.coerceAtMost(maxWidth)
                val previewHeight = previewWidth * (1f / state.aspect.coerceIn(9f / 16f, 16f / 9f))
                val thumbnail = preview.thumbnail
                val landing = preview.landingPosition
                Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier
                            .offset(y = (-36).dp)
                            .wrapContentSize(Alignment.BottomCenter, unbounded = true)
                            .width(previewWidth)
                            .height(previewHeight.coerceAtMost(96.dp))
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.Black),
                    ) {
                        if (landing == null) VideoFramePreviewView(state, Modifier.fillMaxSize())
                        Box(Modifier.matchParentSize().background(Color.Black))
                        if (thumbnail != null) {
                            val image = remember(thumbnail) { thumbnail.bitmap.asImageBitmap() }
                            Image(image, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        }
                        Text(
                            videoTime(landing ?: thumbnail?.position ?: position),
                            color = Color.White,
                            fontSize = 11.sp,
                            modifier = Modifier.align(Alignment.BottomCenter)
                                .background(Color.Black.copy(alpha = .7f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                        if (thumbnail == null || (landing != null && abs(landing - thumbnail.position) > 100)) {
                            CircularProgressIndicator(
                                modifier = Modifier.align(Alignment.Center).size(20.dp),
                                color = Color.White,
                                strokeWidth = 2.dp,
                            )
                        }
                    }
                }
            }
        }
        Text(videoTime(state.duration), color = Color.White, fontSize = 11.sp)
    }
}

@Composable
private fun VideoFramePreviewView(state: VideoPlaybackState, modifier: Modifier) {
    val revision = state.mediaRevision
    AndroidView(
        modifier = modifier,
        factory = { context ->
            TextureView(context).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    private var output: Surface? = null

                    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                        output = Surface(texture).also { VideoPlaybackBridge.attachFramePreview(revision, it) }
                    }

                    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
                        val surface = output ?: return
                        val view = this@apply
                        VideoPlaybackBridge.captureFramePreview(surface) {
                            val longestEdge = maxOf(view.width, view.height)
                            if (longestEdge <= 0) return@captureFramePreview null
                            val scale = (256f / longestEdge).coerceAtMost(1f)
                            view.getBitmap((view.width * scale).toInt().coerceAtLeast(1),
                                (view.height * scale).toInt().coerceAtLeast(1))
                        }
                    }

                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                        output?.let {
                            VideoPlaybackBridge.detachFramePreview(it)
                            it.release()
                        }
                        output = null
                        return true
                    }
                }
            }
        },
        update = { texture ->
            val width = texture.width.toFloat()
            val height = texture.height.toFloat()
            if (width > 0 && height > 0) {
                val rotated = state.rotation % 180 != 0
                val fitWidth = minOf(width, height * state.aspect)
                val fitHeight = fitWidth / state.aspect
                val scaleX = fitWidth / if (rotated) height else width
                val scaleY = fitHeight / if (rotated) width else height
                texture.setTransform(Matrix().apply {
                    postRotate(state.rotation.toFloat(), width / 2, height / 2)
                    postScale(scaleX, scaleY, width / 2, height / 2)
                })
            }
        },
    )
}
