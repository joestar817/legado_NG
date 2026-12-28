package io.legado.app.ui.about

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.ui.design.theme.InterfaceFontTestApplication
import io.legado.app.ui.design.theme.NgAppTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h520dp-xxhdpi", application = InterfaceFontTestApplication::class)
class AboutUpdateChannelTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun changingChannelUpdatesTheRowAndLeavesCheckingToTheUpdateButton() {
        var channel by mutableStateOf("official_version")
        val selections = mutableListOf<String>()
        val checks = mutableListOf<String>()
        compose.setContent {
            NgAppTheme(updateSystemBars = false) {
                AboutScreen(
                    versionName = "3.26.122722",
                    updateToVariant = channel,
                    onUpdateToVariantChanged = {
                        selections += it
                        channel = it
                    },
                    onCheckUpdateClick = { checks += channel },
                    onContributorsClick = {},
                    onTelegramClick = {},
                    onPrivacyPolicyClick = {},
                    onLicenseClick = {},
                    onDisclaimerClick = {},
                    onCrashLogClick = {},
                    onSaveLogClick = {},
                    onCreateHeapDumpClick = {},
                )
            }
        }
        fun option(label: String) = compose.onNode(
            hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected),
        )

        val row = compose.onNodeWithText("更新版本")
        row.performScrollTo().assertIsDisplayed().assertTextContains("正式版").performClick()
        compose.onNode(isPopup()).assertExists()
        option("正式版").assertIsSelected()
        option("测试版").assertIsDisplayed().performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        row.assertTextContains("测试版")
        assertEquals(listOf("beta_release_version"), selections)
        assertEquals(emptyList<String>(), checks)
        compose.onNodeWithContentDescription("更新").performScrollTo().performClick()
        assertEquals(listOf("beta_release_version"), checks)
        row.performScrollTo().performClick()
        option("测试版").assertIsSelected()
        option("跟随安装包").performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        row.assertTextContains("跟随安装包")
        assertEquals(listOf("beta_release_version", "default_version"), selections)
    }
}
