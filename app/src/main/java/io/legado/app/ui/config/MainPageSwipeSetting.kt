package io.legado.app.ui.config

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.legado.app.R
import io.legado.app.help.config.MainPageSwipeConfig
import io.legado.app.help.config.MainPageSwipeStyle
import io.legado.app.ui.design.components.compose.NgExpandableSettingsItem
import io.legado.app.ui.design.components.compose.NgFloatingTabBar
import io.legado.app.ui.design.components.compose.NgFloatingTabBarVariant
import io.legado.app.ui.design.components.compose.NgFloatingTabSpec
import io.legado.app.ui.design.components.compose.NgFormSwitchSettingRow
import io.legado.app.ui.design.components.compose.NgFormSwitchSettingRowVariant
import io.legado.app.ui.design.theme.NgDockSelectionColors
import io.legado.app.ui.design.theme.NgTheme
import io.legado.app.ui.main.MainPageIds
import io.legado.app.ui.main.MainPageTransition
import io.legado.app.ui.main.pageSwipeSettleDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

private val MainPageSwipeStyle.label: Int
    get() = when (this) {
        MainPageSwipeStyle.CLASSIC -> R.string.main_page_swipe_classic
        MainPageSwipeStyle.FLOAT -> R.string.main_page_swipe_float
        MainPageSwipeStyle.STACK -> R.string.main_page_swipe_stack
        MainPageSwipeStyle.ROTATE -> R.string.main_page_swipe_rotate
        MainPageSwipeStyle.PARALLAX -> R.string.main_page_swipe_parallax
    }

private val MainPageSwipeStyle.tabLabel: Int
    get() = when (this) {
        MainPageSwipeStyle.CLASSIC -> R.string.main_page_swipe_tab_classic
        MainPageSwipeStyle.FLOAT -> R.string.main_page_swipe_tab_float
        MainPageSwipeStyle.STACK -> R.string.main_page_swipe_tab_stack
        MainPageSwipeStyle.ROTATE -> R.string.main_page_swipe_tab_rotate
        MainPageSwipeStyle.PARALLAX -> R.string.main_page_swipe_tab_parallax
    }

@Composable
internal fun MainPageSwipeSetting(
    state: ThemeConfigScreenState,
    selectionColors: NgDockSelectionColors,
    onStyleChanged: (MainPageSwipeStyle) -> Unit,
    onLinkTabsChanged: (Boolean) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    NgExpandableSettingsItem(
        title = stringResource(R.string.main_page_swipe_effect),
        summary = stringResource(state.mainSwipeStyle.label),
        expanded = expanded,
        onExpandedChange = { expanded = it },
    ) {
        val scope = rememberCoroutineScope()
        val player = remember(state.showHome, state.showDiscovery, state.showRss, scope) {
            SwipePreviewPlayer(
                scope, MainPageIds.visible(state.showDiscovery, state.showRss, state.showHome),
            )
        }
        if (MainPageSwipeConfig.canAnimate(NgTheme.snapshot.isEInk)) {
            MainPageSwipePreview(state, expanded, player)
        }
        NgFloatingTabBar(
            items = MainPageSwipeStyle.entries.map {
                NgFloatingTabSpec(
                    text = stringResource(it.tabLabel),
                    contentDescription = stringResource(it.label),
                )
            },
            selectedIndex = state.mainSwipeStyle.ordinal,
            onTabSelected = { index ->
                val style = MainPageSwipeStyle.entries[index]
                if (style == state.mainSwipeStyle) player.replay() else onStyleChanged(style)
            },
            variant = NgFloatingTabBarVariant.APPEARANCE_SELECTION,
            selectionColors = selectionColors,
        )
        NgFormSwitchSettingRow(
            title = stringResource(R.string.main_page_swipe_link_tabs),
            checked = state.mainSwipeLinkTabs,
            onCheckedChange = onLinkTabsChanged,
            variant = NgFormSwitchSettingRowVariant.COMPACT_EDITOR,
        )
    }
}

@Composable
private fun MainPageSwipePreview(
    state: ThemeConfigScreenState,
    expanded: Boolean,
    player: SwipePreviewPlayer,
) {
    val colors = NgTheme.colors
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val picture = remember(context, configuration, player, colors) {
        MainPageSwipeSample(context, player.pages, colors)
    }
    var visible by remember { mutableStateOf(false) }
    val enabled = expanded && visible
    LifecycleResumeEffect(player, enabled, state.mainSwipeStyle, state.mainSwipeLinkTabs) {
        if (enabled) player.start()
        onPauseOrDispose { player.stop() }
    }
    val hint = stringResource(R.string.main_page_swipe_preview)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier.widthIn(max = 440.dp).fillMaxWidth().aspectRatio(MainPageSwipeSample.ASPECT_RATIO)
                .clip(RoundedCornerShape(12.dp))
                .onGloballyPositioned {
                    player.width = it.size.width
                    visible = it.size.height > 0 && it.boundsInWindow().height > it.size.height * .5f
                }
                .semantics { contentDescription = hint }
                .clickable(
                    enabled = enabled,
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.main_page_swipe_replay),
                    onClick = player::replay,
                )
                .draggable(
                    state = rememberDraggableState { player.drag(it) },
                    orientation = Orientation.Horizontal,
                    enabled = enabled,
                    onDragStarted = { player.takeOver() },
                    onDragStopped = { player.settle(it) },
                ),
        ) {
            picture.draw(
                drawContext.canvas.nativeCanvas, size.width, size.height,
                state.mainSwipeStyle, player.position, player.transition.fromLeft,
                if (state.mainSwipeLinkTabs) player.position else player.settledPage,
                state.floatingBottomBar,
            )
        }
    }
}

/** Keep the sample legible on devices that shorten transitions. Slower scales still apply. */
internal fun swipePreviewDurationMillis(scale: Float): Int =
    if (scale <= 0f) 0 else (1150f / scale.coerceIn(.01f, 1f)).roundToInt()

/** All moving state is read by Canvas only. A new gesture replaces the one-shot demonstration. */
private class SwipePreviewPlayer(private val scope: CoroutineScope, val pages: Array<Int>) {
    private val startPage = pages.indexOf(MainPageIds.BOOKSHELF)
    private val lastPage = pages.lastIndex
    var width = 0
    var position by mutableFloatStateOf(startPage.toFloat())
        private set
    var settledPage = startPage.toFloat()
        private set
    val transition = MainPageTransition()
    private var playback: Job? = null
    private var active = false

    fun start() {
        active = true
        replay()
    }

    fun stop() {
        active = false
        takeOver()
    }

    fun takeOver() {
        playback?.cancel()
        playback = null
    }

    private fun move(value: Float) {
        val next = value.coerceIn(0f, lastPage.toFloat())
        transition.move(next.toInt(), next % 1f)
        if (next % 1f == 0f) settledPage = next
        position = next
    }

    fun replay() {
        if (!active) return
        playback?.cancel()
        playback = scope.launch {
            move(startPage.toFloat())
            val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
            val duration = swipePreviewDurationMillis(scale)
            if (duration == 0) return@launch
            val slide = tween<Float>(duration, easing = CubicBezierEasing(.22f, .02f, .78f, .98f))
            animate(position, startPage + 1f, animationSpec = slide) { value, _ -> move(value) }
            delay(360)
            animate(position, startPage.toFloat(), animationSpec = slide) { value, _ -> move(value) }
        }
    }

    fun drag(delta: Float) {
        if (!active || width <= 0) return
        move(position - delta / width)
    }

    fun settle(velocity: Float) {
        if (!active || width <= 0) return
        val target = when {
            velocity < -width -> ceil(position)
            velocity > width -> floor(position)
            else -> position.roundToInt().toFloat()
        }
        val remaining = abs(position - target)
        if (remaining == 0f) return
        val duration = pageSwipeSettleDuration(remaining, ((1f + remaining) * 100f).toInt())
        playback?.cancel()
        playback = scope.launch {
            val easing = Easing { 1f - (1f - it).pow(1.7f) }
            animate(position, target, animationSpec = tween(duration, easing = easing)) { value, _ ->
                move(value)
            }
        }
    }
}
