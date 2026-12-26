package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadTipConfig
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.putPrefBoolean
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w372dp-h826dp-xxhdpi", application = InterfaceFontTestApplication::class)
class ReadTipSettingsUiTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun togglingEitherDialogPreservesTheOtherSettingAcrossReopenAndReload() {
        Robolectric.buildActivity(FragmentActivity::class.java).setup().use { controller ->
            val host = controller.get()
            fun toggle(dialog: DialogFragment, title: Int) {
                dialog.showNow(host.supportFragmentManager, "settings")
                composeRule.onNodeWithText(host.getString(title)).performScrollTo().performClick()
                composeRule.runOnIdle { dialog.dismissNow() }
            }
            fun toggleHeader() = toggle(TipConfigDialog.forHeader(), R.string.read_tip_show_information)
            fun toggleStatusBar() = toggle(MoreConfigDialog(), R.string.pt_hide_status_bar)

            fun checkSettings(headerMode: Int, hideStatusBar: Boolean) {
                assertEquals(headerMode, ReadTipConfig.headerMode)
                assertEquals(hideStatusBar, ReadBookConfig.hideStatusBar)
                assertEquals(hideStatusBar, host.getPrefBoolean(PreferKey.hideStatusBar, !hideStatusBar))
            }

            val originalMode = ReadTipConfig.headerMode
            val originalHidden = ReadBookConfig.hideStatusBar
            try {
                ReadTipConfig.headerMode = 2
                ReadBookConfig.hideStatusBar = false
                host.putPrefBoolean(PreferKey.hideStatusBar, false)
                toggleHeader()
                checkSettings(1, false)
                toggleStatusBar()
                checkSettings(1, true)
                toggleHeader()
                checkSettings(2, true)
                toggleHeader()
                checkSettings(1, true)
                toggleStatusBar()
                checkSettings(1, false)

                // 关闭页眉弹窗时异步保存排版。等写完后从文件重读，排除只改变界面状态。
                val file = File(ReadBookConfig.configFilePath)
                composeRule.waitUntil(5_000) {
                    synchronized(ReadBookConfig) {
                        file.isFile && JSONArray(file.readText())
                            .getJSONObject(ReadBookConfig.styleSelect).getInt("headerMode") == 1
                    }
                }
                ReadBookConfig.initConfigs()
                checkSettings(1, false)
                toggleHeader()
                checkSettings(2, false)
            } finally {
                ReadTipConfig.headerMode = originalMode
                ReadBookConfig.hideStatusBar = originalHidden
                host.putPrefBoolean(PreferKey.hideStatusBar, originalHidden)
            }
        }
    }

    @Test
    fun tabsSwitchWhileInformationSelectionAndSwitchesRemainIndependent() {
        var tab by mutableIntStateOf(0)
        var position by mutableIntStateOf(0)
        var value by mutableIntStateOf(1)
        var enabled by mutableStateOf(true)
        var backButton by mutableStateOf(true)
        var header by mutableStateOf(true)
        composeRule.setContent {
            NgAppTheme(updateSystemBars = false) {
                Column {
                    ReadTipSettingsTabs(tab, { tab = it }, "页眉")
                    if (tab == 0) {
                        ReadTipInformationPanel(
                            enabledTitle = "显示信息栏",
                            enabled = enabled,
                            onEnabledChanged = { enabled = it },
                            headerBackButton = if (header) backButton else null,
                            onHeaderBackButtonChanged = { backButton = it },
                            position = position,
                            onPositionChanged = { position = it },
                            positionSummaries = listOf("左内容", "中内容", "右内容"),
                            choices = listOf(
                                ReadTipChoiceUi(1, "标题", R.drawable.ic_check, value == 1, null),
                                ReadTipChoiceUi(2, "书名", R.drawable.ic_check, value == 2,
                                    if (value == 2) null else "已用于页脚 · 左"),
                            ),
                            onChoiceSelected = { value = it },
                            areaLabel = if (header) "页眉" else "页脚",
                        )
                    } else {
                        Text(if (tab == 1) "布局内容" else "图片内容")
                    }
                }
            }
        }

        composeRule.onNodeWithText("信息").assertIsSelected()
        composeRule.onNodeWithText("返回按钮").assertExists()
        composeRule.onNodeWithText("已用于页脚 · 左").assertExists()
        composeRule.onNodeWithText("中").performClick()
        composeRule.onNodeWithText("中").assertIsSelected()
        composeRule.onNodeWithText("书名").performClick()
        composeRule.onNodeWithText("书名").assertIsSelected()
        composeRule.runOnIdle { assertEquals(1, position); assertEquals(2, value) }

        composeRule.onNodeWithText("布局").performClick()
        composeRule.onNodeWithText("布局内容").assertExists()
        composeRule.onNodeWithText("图片").performClick()
        composeRule.onNodeWithText("图片内容").assertExists()
        composeRule.onNodeWithText("信息").performClick()
        composeRule.onNodeWithText("中").assertIsSelected()
        composeRule.onNodeWithText("书名").assertIsSelected()

        composeRule.onNodeWithText("显示信息栏").performClick()
        composeRule.onNodeWithText("书名").assertDoesNotExist()
        composeRule.onNodeWithText("显示信息栏").performClick()
        composeRule.onNodeWithText("书名").assertIsSelected()
        composeRule.runOnIdle { header = false }
        composeRule.onNodeWithText("返回按钮").assertDoesNotExist()
    }
}
