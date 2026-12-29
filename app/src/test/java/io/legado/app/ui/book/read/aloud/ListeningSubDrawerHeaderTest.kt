package io.legado.app.ui.book.read.aloud

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.core.view.drawToBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.help.bgm.MusicPlatform
import io.legado.app.help.bgm.MusicPlaylist
import io.legado.app.help.config.ListeningMotionSettings
import io.legado.app.help.config.ReadAloudDialogueSettings
import io.legado.app.ui.book.bgm.BgmLibraryUiState
import io.legado.app.ui.book.bgm.BgmListeningLibraryHeader
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.ui.design.theme.NgLegacyThemeInput
import io.legado.app.ui.design.theme.NgThemeResolver
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w320dp-h640dp-xxhdpi", application = InterfaceFontTestApplication::class)
class ListeningSubDrawerHeaderTest {
    @get:Rule val compose = createComposeRule()

    private fun show(content: @Composable () -> Unit) {
        val snapshot = NgThemeResolver.resolve(NgLegacyThemeInput(
            primaryColor = 0xFFFFF1E8.toInt(), accentColor = 0xFF008577.toInt(),
            backgroundColor = 0xFFFFF9F5.toInt(), bottomBackground = 0xFFFFF1E8.toInt(),
            errorColor = 0xFFB3261E.toInt(), isDark = false, isEInk = false,
        ))
        compose.setContent {
            NgAppTheme(snapshot = snapshot, updateSystemBars = false) { content() }
        }
    }

    private fun checkBack(firstRow: String, description: String = "返回", divider: Float = 0f) {
        val back = compose.onNodeWithContentDescription(description)
        back.assertIsDisplayed().assertWidthIsEqualTo(40.dp).assertHeightIsEqualTo(40.dp)
        val row = compose.onNodeWithText(firstRow).getUnclippedBoundsInRoot()
        // 40dp 点击区下沿比 30dp 圆底多 5dp。
        val gap = row.top - back.getUnclippedBoundsInRoot().bottom
        assertEquals(9f + divider, gap.value, .5f)
    }

    @Test fun dialogueKeepsResetAndBackSeparate() {
        var resets = 0
        var backs = 0
        show {
            DialogueSettingsSheet(
                settings = ReadAloudDialogueSettings(), onBack = { backs++ },
                onPreview = {}, onCommit = { resets++ }, onPreviewHeight = {},
            )
        }
        checkBack("左右排列")
        compose.onNodeWithText("恢复默认").performClick()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.runOnIdle {
            assertEquals(1, resets)
            assertEquals(1, backs)
        }
    }

    @Test fun motionStartsAtTheSameDistanceWithOrWithoutTheEnableSwitch() {
        val audiobook = mutableStateOf(false)
        show {
            ReadAloudMotionSheetContent(
                state = ListeningMotionSettings(enabled = true), onBack = {},
                onEnabledChange = if (audiobook.value) ({ _ -> }) else null,
                onEffectChange = {}, onFireStyleChange = {}, onFluidTypeChange = {},
                requestedPackageId = null, onPackageRequestConsumed = {}, onPackageSelected = {},
                onPackageLibraryChanged = {}, onColorModeChange = {}, onCustomColorChange = {},
                onIntensityPreview = {}, onIntensityCommitted = {},
            )
        }
        checkBack("火焰")
        compose.runOnIdle { audiobook.value = true }
        checkBack("启用播放动效")
    }

    @Test fun colorPickerBalancesBackAndEyedropperAndKeepsItsTitleCentered() {
        var backs = 0
        show { ReadAloudMotionColorPicker(0xFF2680B5.toInt(), { backs++ }, {}) }
        checkBack("网格")
        val back = compose.onNodeWithContentDescription("返回")
        val picker = compose.onNodeWithContentDescription("吸管取色")
        val title = compose.onNodeWithText("自定义动效颜色").getUnclippedBoundsInRoot()
        fun DpRect.centerX() = (left.value + right.value) / 2
        val midpoint = (back.getUnclippedBoundsInRoot().centerX() + picker.getUnclippedBoundsInRoot().centerX()) / 2
        assertEquals(midpoint, title.centerX(), .5f)
        back.performClick()
        compose.runOnIdle { assertEquals(1, backs) }
    }

    @Test fun playlistUsesCompactCircleAndHonorsTheBusyState() {
        val busy = mutableStateOf(true)
        var backs = 0
        lateinit var root: View
        val playlist = MusicPlaylist("id", MusicPlatform.NETEASE, "我的歌单")
        show {
            root = LocalView.current
            Column(Modifier.background(Color.Black)) {
                BgmListeningLibraryHeader(
                    state = BgmLibraryUiState(playlist.platform, playlist = playlist),
                    onBack = { backs++ }, onTab = {}, onQuery = {}, onSearch = {},
                    onSearchExpandedChange = {}, enabled = !busy.value, menu = {},
                )
                Text("第一首")
            }
        }
        val back = compose.onNodeWithContentDescription("返回歌单")
        back.assertIsNotEnabled()
        compose.runOnIdle { busy.value = false }
        checkBack("第一首", "返回歌单", divider = .5f)
        val bounds = back.fetchSemanticsNode().boundsInRoot
        val image = compose.runOnIdle { root.drawToBitmap() }
        val rows = (bounds.top.toInt() until bounds.bottom.toInt()).filter { y ->
            Color(image.getPixel(bounds.center.x.toInt(), y)).red > .2f
        }
        assertEquals(30f, 40f * (rows.last() - rows.first() + 1) / bounds.height, .5f)
        back.performClick()
        compose.runOnIdle { assertEquals(1, backs) }
    }
}
