package io.legado.app.ui.video

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import kotlin.math.roundToInt
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.legado.app.R
import io.legado.app.model.VideoPlay
import io.legado.app.integration.video.NgVideoFeatureSettings
import io.legado.app.integration.video.NgVideoPreload
import io.legado.app.help.video.VideoPlaybackBridge
import io.legado.app.utils.toastOnUi
import io.legado.app.ui.design.components.NgDialogVariant
import io.legado.app.ui.design.components.compose.NgDialog
import io.legado.app.ui.design.components.compose.NgDialogTextActionButton
import io.legado.app.ui.design.theme.NgTheme

@Composable
internal fun VideoSettings(onDismiss: () -> Unit) {
    var auto by remember { mutableStateOf(VideoPlay.autoPlay) }
    var full by remember { mutableStateOf(VideoPlay.startFull) }
    var progress by remember { mutableStateOf(VideoPlay.fullBottomProgressBar) }
    var framePreview by remember { mutableStateOf(VideoPlay.framePreviewEnabled) }
    var speed by remember { mutableIntStateOf(VideoPlay.longPressSpeed) }
    var picker by rememberSaveable { mutableStateOf(false) }
    var decoderFallback by remember { mutableStateOf(VideoPlay.decoderFallback) }
    var preopen by remember { mutableStateOf(NgVideoPreload.enabled) }
    var detailPreload by remember { mutableStateOf(NgVideoPreload.detailEnabled) }
    val playback by VideoPlaybackBridge.state.collectAsState()
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    if (picker) {
        Dialog(onDismissRequest = { picker = false }) {
            VideoHoldSpeedPicker(speed, { picker = false }) {
                speed = it; VideoPlay.longPressSpeed = it; picker = false
            }
        }
    } else {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            VideoSettingsPanel(onDismiss, scrollState) {
                NgVideoFeatureSettings {
                    VideoSettingsDivider()
                    VideoSettingsSwitchRow("预加载下一集", "提前解析并预开，减少切集等待", preopen) {
                        preopen = it; NgVideoPreload.enabled = it
                    }
                    VideoSettingsDivider()
                    VideoSettingsSwitchRow("详情页预加载", "提前解析第一集或上次观看的剧集", detailPreload) {
                        detailPreload = it; NgVideoPreload.detailEnabled = it
                    }
                    VideoSettingsDivider()
                    VideoSettingsSwitchRow("解码器回退", "解码失败时尝试其他解码器，下次加载生效", decoderFallback) {
                        decoderFallback = it; VideoPlay.decoderFallback = it
                    }
                }
                VideoSettingsSection("广告跳过") {
                    VideoSettingsSwitchRow("自动识别并跳过广告", "识别播放源的广告标记和视频画面里的广告倒计时", playback.detectAds,
                        onCheckedChange = VideoPlaybackBridge::setAdDetection)
                    VideoSettingsDivider()
                    VideoSettingsSwitchRow("预扫内嵌广告", "缓冲充足时向前扫描，匹配已标记广告的声音", playback.previewAds,
                        enabled = playback.detectAds, onCheckedChange = VideoPlaybackBridge::setAdPreview)
                    VideoSettingsDivider()
                    VideoSettingsValueRow("已学习的广告", "清除", "只保存声音特征，下次按当前片源重新定位") {
                        VideoPlaybackBridge.clearLearnedAds()
                        context.toastOnUi("已清除广告声音特征")
                    }
                    VideoSettingsDivider()
                    VideoSettingsValueRow(
                        if (playback.adMarkStart == null) "标记广告开始" else "标记广告结束",
                        "使用当前进度", "拖到广告边界后标记，仅本次播放有效") {
                        context.toastOnUi(VideoPlaybackBridge.markAdBoundary())
                        onDismiss()
                    }
                    if (playback.adMarkStart != null) {
                        VideoSettingsDivider()
                        VideoSettingsValueRow("取消本次标记", "取消") { VideoPlaybackBridge.cancelAdMark() }
                    }
                    if (playback.manualAdCount > 0) {
                        VideoSettingsDivider()
                        VideoSettingsValueRow("手动标记的广告", "清除 ${playback.manualAdCount} 段") {
                            VideoPlaybackBridge.removeManualAds()
                        }
                    }
                }
                VideoSettingsSection("播放与手势") {
                    VideoSettingsSwitchRow(stringResource(R.string.auto_play), checked = auto) { auto = it; VideoPlay.autoPlay = it }
                    VideoSettingsDivider()
                    VideoSettingsSwitchRow(stringResource(R.string.start_full), "开启自动播放后生效", full, enabled = auto) {
                        full = it; VideoPlay.startFull = it
                    }
                    VideoSettingsDivider()
                    VideoSettingsSwitchRow("底部进度条", "全屏时显示播放进度", progress) { progress = it; VideoPlay.fullBottomProgressBar = it }
                    VideoSettingsDivider()
                    VideoSettingsSwitchRow(
                        "进度条画面预览",
                        "长按进度条显示画面；开启后可能额外耗用流量，网速较慢时可能影响主画面缓冲",
                        framePreview,
                    ) {
                        framePreview = it
                        VideoPlay.framePreviewEnabled = it
                    }
                    VideoSettingsDivider()
                    VideoSettingsValueRow(stringResource(R.string.press_speed), "${speed / 10f}×") { picker = true }
                }
            }
        }
    }
}
@Composable
private fun VideoHoldSpeedPicker(speed: Int, onCancel: () -> Unit, onConfirm: (Int) -> Unit) {
    val list = rememberLazyListState((speed - 5).coerceIn(0, 55))
    val selected by remember { derivedStateOf { (list.firstVisibleItemIndex + 5).coerceIn(5, 60) } }
    var input by rememberSaveable { mutableStateOf("${speed / 10f}") }
    var previousSelection by rememberSaveable { mutableIntStateOf(selected) }
    val focus = LocalFocusManager.current
    LaunchedEffect(selected) {
        if (previousSelection != selected) input = "${selected / 10f}"
        previousSelection = selected
    }
    val entered = input.toFloatOrNull()?.takeIf { it.isFinite() && it in .5f..6f }?.times(10)?.roundToInt()
    NgDialog(stringResource(R.string.press_speed), variant = NgDialogVariant.CLASSIC_CONFIRMATION,
        titleFontSize = 18.sp, titleFontWeight = FontWeight.Medium, actions = {
        NgDialogTextActionButton(stringResource(R.string.btn_default_s), {
            focus.clearFocus(); onConfirm(30)
        })
        NgDialogTextActionButton(stringResource(R.string.cancel), { focus.clearFocus(); onCancel() })
        NgDialogTextActionButton(stringResource(R.string.ok), {
            entered?.let { focus.clearFocus(); onConfirm(it) }
        }, enabled = entered != null)
    }) {
        // The dialog measures actions before this flexible viewport, including with the IME open.
        BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 144.dp)) {
            val wheelHeight = this.maxHeight
            LazyColumn(state = list, modifier = Modifier.fillMaxWidth().height(wheelHeight),
                contentPadding = PaddingValues(vertical = ((wheelHeight - 48.dp) / 2).coerceAtLeast(0.dp)),
                flingBehavior = rememberSnapFlingBehavior(list), horizontalAlignment = Alignment.CenterHorizontally) {
                items(56, key = { it + 5 }) { index ->
                    Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
                        Text("${(index + 5) / 10f}", color = if (selected == index + 5) Color.Transparent else Color(NgTheme.colors.onSurfaceVariant), fontSize = 20.sp)
                    }
                }
            }
            val inputLabel = stringResource(R.string.press_speed)
            BasicTextField(input, { input = it }, Modifier.align(Alignment.Center).width(80.dp).heightIn(min = 48.dp)
                .semantics { contentDescription = inputLabel },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                cursorBrush = SolidColor(Color(NgTheme.colors.primary)),
                decorationBox = { field -> Box(contentAlignment = Alignment.Center) { field() } },
                textStyle = TextStyle(color = Color(NgTheme.colors.primary), fontSize = 20.sp, textAlign = TextAlign.Center))
        }
    }
}
