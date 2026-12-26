package io.legado.app.ui.book.read.aloud

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.ui.design.components.compose.NgGlassStyle
import io.legado.app.ui.design.components.compose.NgLiquidGlassDefaults
import io.legado.app.ui.design.components.compose.NgMaterialRole
import io.legado.app.ui.design.components.compose.NgVisualSurface

/** 文字朗读的前景色独立于封面和动效包的色种，切换背景不会给控件染色。 */
internal object ReadAloudPlayerColors {
    val text = Color(0xFFF2F9FF)
    val secondary = Color(0xFFE0F0FF)
    val accent = Color(0xFF78D5FF)
    val playIcon = Color(0xFF0B3355)
    val track = Color(0x47C8E5FF)
    val buffered = Color(0x50EDFAFF)
    val progress = Brush.horizontalGradient(listOf(Color(0xFF4EBAFF), Color(0xFF80E1FF)))
}

/** 只给背景加磨砂，字幕和图标始终在清晰的前景层。 */
internal enum class PlayerGlassPanel(
    val role: NgMaterialRole,
    val radius: Dp,
    top: Color,
    bottom: Color,
    blur: Dp,
    saturation: Float,
) {
    SUBTITLE(NgMaterialRole.CONTENT, 15.dp, Color(0x8F183B63), Color(0x91041739), 15.dp, 1.15f),
    TRANSPORT(NgMaterialRole.BOTTOM_NAVIGATION, 19.dp, Color(0x4F4376A6), Color(0x660A2543), 14.dp, 1.30f);

    val style = NgGlassStyle(
        containerTop = top,
        containerBottom = bottom,
        accentGlow = Color.Transparent,
        borderColor = Color(0x12BEE3FF),
        edgeHighlight = Color(0x50D5F4FF),
        surfaceGloss = Color(0x0AD5F4FF),
        depthEdge = Color.Transparent,
        contentColor = ReadAloudPlayerColors.text,
        blurRadius = blur,
        shadowElevation = 0.dp,
        borderWidth = 0.5.dp,
        highlightWidth = 0.65.dp,
    )
    val spec = NgLiquidGlassDefaults.spec(role).copy(blurRadius = blur, saturation = saturation)
}

@Composable
internal fun PlayerGlassSurface(
    panel: PlayerGlassPanel,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    NgVisualSurface(
        modifier = modifier,
        role = panel.role,
        cornerRadius = panel.radius,
        style = panel.style,
        liquidSpecOverride = panel.spec,
    ) {
        content()
    }
}

internal fun Modifier.playerGlass(
    shape: RoundedCornerShape,
    start: Color,
    end: Color,
): Modifier = clip(shape)
    .background(Brush.linearGradient(listOf(start, end)))
    .border(
        0.7.dp,
        Brush.verticalGradient(listOf(Color(0x35D5F4FF), Color(0x0AC4E8FF))),
        shape,
    )

private data class QuickAction(
    @param:DrawableRes val iconRes: Int,
    val label: String,
    val action: ReadAloudPlayerAction,
)

@Composable
internal fun PlayerQuickActions(
    state: ReadAloudPlayerUiState,
    onAction: (ReadAloudPlayerAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val actions = remember(state.timerLabel, state.speedLabel) {
        listOf(
            QuickAction(R.drawable.ic_timer_black_24dp, state.timerLabel, ReadAloudPlayerAction.Timer),
            QuickAction(R.drawable.ic_read_aloud_speed, state.speedLabel, ReadAloudPlayerAction.Speed),
            QuickAction(R.drawable.ic_refresh_black_24dp, "刷新", ReadAloudPlayerAction.Refresh),
            QuickAction(R.drawable.ic_read_aloud_original, "原文", ReadAloudPlayerAction.Original),
            QuickAction(R.drawable.ic_more_horiz, "更多", ReadAloudPlayerAction.More),
        )
    }
    Row(modifier = modifier.fillMaxWidth().height(56.dp)) {
        actions.forEach { item ->
            PlayerLabeledAction(
                iconRes = item.iconRes,
                label = item.label,
                modifier = Modifier.weight(1f),
                quick = true,
                onClick = { onAction(item.action) },
            )
        }
    }
}

@Composable
private fun PlayerLabeledAction(
    @DrawableRes iconRes: Int,
    label: String,
    modifier: Modifier,
    quick: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier.fillMaxHeight().clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.Button,
            onClick = onClick,
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(
            if (quick) 5.dp else 2.dp, Alignment.CenterVertically,
        ),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = ReadAloudPlayerColors.text,
            modifier = Modifier.size(
                when {
                    iconRes == R.drawable.ic_more_horiz -> 21.dp
                    quick -> 23.dp
                    else -> 24.dp
                }
            ),
        )
        Text(
            text = label,
            color = ReadAloudPlayerColors.secondary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 1,
        )
    }
}

/** 快捷操作在沉浸页占用字幕的位置。进度和主控不参与显隐动画。 */
@Composable
internal fun PlayerBottomControls(
    state: ReadAloudPlayerUiState,
    compact: Boolean,
    onAction: (ReadAloudPlayerAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val immersive = state.displaySettings.immersive
    val gap = if (compact) 5.dp else 13.dp
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!immersive) {
            PlayerQuickActions(state, onAction)
            Spacer(Modifier.height(gap))
        }
        ReadAloudProgressSlider(
            value = state.progress,
            bufferedValue = state.bufferedProgress,
            max = state.progressMax,
            enabled = state.progressMax > 0,
            onValueChange = { onAction(ReadAloudPlayerAction.SeekPreview(it)) },
            onValueChangeFinished = { onAction(ReadAloudPlayerAction.SeekFinished) },
            style = if (immersive) ListeningSliderStyle.IMMERSIVE else ListeningSliderStyle.CLASSIC,
        )
        Spacer(Modifier.height(gap))
        val bounds = Modifier.fillMaxWidth().height(if (compact) 58.dp else 66.dp)
        if (immersive) {
            PlayerTransportRow(state, compact, onAction, bounds)
        } else {
            PlayerGlassSurface(PlayerGlassPanel.TRANSPORT, bounds) {
                PlayerTransportRow(state, compact, onAction, Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun PlayerTransportRow(
    state: ReadAloudPlayerUiState,
    compact: Boolean,
    onAction: (ReadAloudPlayerAction) -> Unit,
    modifier: Modifier,
) {
    val immersive = state.displaySettings.immersive
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerLabeledAction(
            iconRes = R.drawable.ic_read_aloud_voices,
            label = stringResource(R.string.read_aloud_player_voices),
            modifier = Modifier.weight(1f),
            onClick = { onAction(ReadAloudPlayerAction.Mode) },
        )
        PlayerSkipButton(
            R.drawable.ic_skip_previous, "上一章", immersive, Modifier.weight(1f),
        ) { onAction(ReadAloudPlayerAction.PreviousChapter) }
        Box(
            modifier = Modifier.weight(1f).fillMaxHeight()
                .playButtonSurface(immersive, compact)
                .clickable(role = Role.Button) { onAction(ReadAloudPlayerAction.TogglePlay) },
            contentAlignment = Alignment.Center,
        ) {
            if (state.isPreparing) {
                ListeningLoadingBars(ReadAloudPlayerColors.playIcon)
            } else {
                Icon(
                    painter = painterResource(
                        if (state.isPlaying) R.drawable.ic_pause_24dp else R.drawable.ic_play_24dp
                    ),
                    contentDescription = if (state.isPlaying) "暂停" else "播放",
                    tint = ReadAloudPlayerColors.playIcon,
                    modifier = Modifier.size(if (immersive) 34.dp else 29.dp),
                )
            }
        }
        PlayerSkipButton(
            R.drawable.ic_skip_next, "下一章", immersive, Modifier.weight(1f),
        ) { onAction(ReadAloudPlayerAction.NextChapter) }
        PlayerLabeledAction(
            iconRes = R.drawable.ic_toc,
            label = "目录",
            modifier = Modifier.weight(1f),
            onClick = { onAction(ReadAloudPlayerAction.Catalog) },
        )
    }
}

@Composable
private fun PlayerSkipButton(
    @DrawableRes iconRes: Int,
    label: String,
    immersive: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier.fillMaxHeight().clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = label,
            tint = ReadAloudPlayerColors.text,
            modifier = Modifier.size(if (immersive) 35.dp else 32.dp),
        )
    }
}

private fun Modifier.playButtonSurface(immersive: Boolean, compact: Boolean) = drawWithCache {
    val diameter = when {
        immersive -> if (compact) 53.dp else 60.dp
        else -> if (compact) 43.dp else 48.dp
    }
    val radius = minOf(size.minDimension, diameter.toPx()) / 2f
    val center = Offset(size.width / 2f, size.height / 2f)
    val glow = Brush.radialGradient(
        listOf(Color(0x8367D8FF), Color(0x0067D8FF)),
        center = center, radius = radius + 18.dp.toPx(),
    )
    val fill = Brush.radialGradient(
        listOf(Color.White, Color(0xFFDFF8FF), Color(0xFFAFE6FF)),
        center = center - Offset(radius * .25f, radius * .9f), radius = radius * 2f,
    )
    val rim = Stroke(0.85.dp.toPx())
    onDrawBehind {
        drawCircle(glow, radius + 18.dp.toPx())
        if (immersive) drawCircle(Color(0x64C2F0FF), radius + 2.5.dp.toPx(), style = rim)
        drawCircle(fill, radius)
    }
}
